package su.kidoz.jetaprog.app.mcp

import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.java.JavaLexer
import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit
import su.kidoz.jetaprog.plugins.support.LanguageRegistry

/** Discovery and both review checks must use exactly the same providers and fallback rules. */
internal suspend fun LanguageRegistry.reviewableActions(
    document: TextDocument,
    range: TextRange,
): List<CodeAction> {
    val provided = provideCodeActions(document, range, CodeActionContext(emptyList()))
    val kotlin =
        when (document.languageId.value) {
            "java" -> false
            "kotlin" -> true
            else -> return provided
        }
    val text = document.getText()
    if (text.length > 256 * 1024 || '\\' in text || '`' in text) return provided
    val offered =
        provided
            .filter { it.command == null && (it.edit != null || it.resolveEdit != null) }
            .mapNotNull { it.refactoring() }
            .toSet()
    val local = JvmRefactorings(document, range, kotlin).actions()
    return provided + local.filter { it.refactoring() !in offered }
}

private const val NAME = "[a-zA-Z_][a-zA-Z_0-9]*"
private const val INT = "(?:0|[1-9][0-9]{0,9})"

// Only transform complete straight-line Int bodies. In particular, never drop or move a
// call, an arbitrary initializer, or a reference that might resolve outside this block.
private class JvmRefactorings(
    private val document: TextDocument,
    range: TextRange,
    private val kotlin: Boolean,
) {
    private val text = document.getText()
    private val start = document.offsetAt(range.start)
    private val end = document.offsetAt(range.end)
    private val newline = if ("\r\n" in text) "\r\n" else "\n"
    private val actions = mutableListOf<CodeAction>()

    private fun selected(group: MatchGroup): Boolean =
        start in group.range && (end == start || (start == group.range.first && end == group.range.last + 1))

    private fun edit(
        from: Int,
        to: Int,
        replacement: String,
    ) = TextEdit(TextRange(document.positionAt(from), document.positionAt(to)), replacement)

    private fun offer(
        kind: CodeActionKind,
        title: String,
        edits: List<TextEdit>,
    ) {
        actions += CodeAction(title, kind, edit = WorkspaceEdit(mapOf(document.uri.value to edits)))
    }

    fun actions(): List<CodeAction> {
        val lexer = if (kotlin) KotlinLexer() else JavaLexer()
        val tokens = lexer.tokenize(text)
        val token = tokens.tokenAt(start) ?: return emptyList()
        if (token.type in setOf(TokenType.COMMENT_BLOCK, TokenType.COMMENT_DOC, TokenType.COMMENT_LINE) ||
            token.type.name.startsWith("STRING")
        ) {
            return emptyList()
        }
        val open = text.lastIndexOf('{', start)
        val blockStart = if (open < 0 || text.indexOf('}', open) in 0 until start) start else open
        val declaration = if (kotlin) """val\s+($NAME)(?:\s*:\s*Int)?""" else """(?:final\s+)?int\s+($NAME)"""
        val separator = if (kotlin) """(?:[ \t]*;|[ \t]*\r?\n)""" else """\s*;"""
        val terminator = if (kotlin) ";?" else ";"
        val body = Regex("""\{\s*(?:$declaration\s*=\s*($INT)$separator\s*)?return\s+($INT|$NAME)\s*$terminator\s*}""")
        val match = body.matchAt(text, blockStart)
        if (match != null && tokens.tokenAt(blockStart)?.length == 1) {
            val name = match.groups[1]
            val returned = requireNotNull(match.groups[3])
            if (name != null) {
                val value = requireNotNull(match.groups[2])
                val target = selected(name) || (selected(returned) && returned.value == name.value)
                if (value.value.toIntOrNull() != null && target) {
                    val first = (blockStart + 1 until name.range.first).first { !text[it].isWhitespace() }
                    val remove = edit(first, text.lastIndexOf("return", returned.range.first), "")
                    if (returned.value == name.value) {
                        val inline = edit(returned.range.first, returned.range.last + 1, value.value)
                        offer(CodeActionKind.InlineVariable, "Inline local ${name.value}", listOf(remove, inline))
                    } else if (returned.value.toIntOrNull() != null) {
                        offer(CodeActionKind.SafeDelete, "Delete unused local ${name.value}", listOf(remove))
                    }
                }
            } else if (selected(returned) && returned.value.toIntOrNull() != null) {
                extract(match, returned)
            }
        }
        signature()
        return actions
    }

    private fun extract(
        body: MatchResult,
        value: MatchGroup,
    ) {
        val before = text.substring(0, body.range.first).trimEnd()
        val header = if (kotlin) """fun\s+$NAME\s*\(\s*\)\s*:\s*Int""" else """int\s+$NAME\s*\(\s*\)"""
        if (!Regex("""\b$header$""").containsMatchIn(before)) return
        val from = text.lastIndexOf("return", value.range.first)
        val indentation = text.substring(0, from).substringAfterLast('\n')
        val gap = if (indentation.isBlank()) newline + indentation else " "
        val literal = value.value
        if ("extractedValue" !in text) {
            val local = if (kotlin) "val extractedValue = $literal" else "final int extractedValue = $literal;"
            val split = if (kotlin && gap == " ") "; " else gap
            val change = edit(from, value.range.last + 1, "$local${split}return extractedValue")
            offer(CodeActionKind.ExtractVariable, "Extract local extractedValue", listOf(change))
        }
        if ("extractedMethod" in text || !plainClass() || depth(body.range.first) != 1) return
        // A public inline function cannot call a new private helper.
        if (kotlin && Regex("""\binline\b""").containsMatchIn(text)) return
        val method =
            if (kotlin) {
                "private fun extractedMethod(): Int = $literal"
            } else {
                "private static int extractedMethod() { return $literal; }"
            }
        val call = edit(value.range.first, value.range.last + 1, "extractedMethod()")
        val after = body.range.last + 1
        val indent = before.substringAfterLast('\n').takeWhile { it == ' ' || it == '\t' }
        val add = edit(after, after, "$newline$newline$indent$method$newline")
        offer(CodeActionKind.ExtractMethod, "Extract function extractedMethod", listOf(call, add))
    }

    private fun depth(offset: Int): Int {
        var depth = 0
        for (i in 0 until offset) {
            if (text[i] == '{') depth++
            if (text[i] == '}') depth--
        }
        return depth
    }

    private fun plainClass(): Boolean {
        val header = text.substringBefore('{')
        return Regex("""\s*(?:package\s+[\w.]+\s*;?\s*)?(?:public\s+)?(?:final\s+)?class\s+$NAME\s*""")
            .matches(header) && text.none { it in "/\"'@:" && !(kotlin && it == ':') } &&
            !Regex("""\b(class|object|interface|enum|record)\b""").containsMatchIn(text.substringAfter('{'))
    }

    // Remove one unused parameter only from a private constant function with fully
    // accounted-for, direct return calls. Refuse overloads, references and effectful arguments.
    private fun signature() {
        if (!plainClass() || text.any { it.code > 127 || it == '$' }) return
        val head =
            if (kotlin) {
                """private\s+fun\s+($NAME)\s*\(\s*($NAME)\s*:\s*Int\s*\)\s*:\s*Int"""
            } else {
                """private\s+(?:static\s+)?int\s+($NAME)\s*\(\s*int\s+($NAME)\s*\)"""
            }
        val pattern = Regex("""\b$head\s*\{\s*return\s+$INT\s*;?\s*}""")
        val declaration =
            pattern.findAll(text).firstOrNull {
                selected(requireNotNull(it.groups[1])) || selected(requireNotNull(it.groups[2]))
            } ?: return
        val method = requireNotNull(declaration.groups[1])
        val name = method.value
        val reserved = setOf("hashCode", "toString", "getClass", "clone", "notify", "notifyAll", "wait", "finalize")
        if (name in reserved) return
        // Kotlin property accessors can introduce a zero-argument JVM method absent from the source.
        if (kotlin && (name.startsWith("get") || name.startsWith("is")) &&
            Regex("""\b(val|var)\b""").containsMatchIn(text)
        ) {
            return
        }
        val calls = Regex("""\breturn\s+($name)\s*\(\s*$INT\s*\)""").findAll(text).toList()
        if (calls.isEmpty() || calls.size > 100 || depth(method.range.first) != 1) return
        if (calls.any { depth(it.range.first) != 2 }) return
        val uses = calls.map { requireNotNull(it.groups[1]).range.first } + method.range.first
        if (Regex("""\b$name\b""").findAll(text).map { it.range.first }.toSet() != uses.toSet()) return
        val edits =
            (calls + declaration).map {
                val open = text.indexOf('(', it.range.first)
                edit(open + 1, text.indexOf(')', open), "")
            }
        offer(CodeActionKind.ChangeSignature, "Remove unused parameter ${declaration.groupValues[2]} from $name", edits)
    }
}
