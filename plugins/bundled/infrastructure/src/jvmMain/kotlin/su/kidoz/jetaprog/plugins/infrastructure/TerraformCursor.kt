package su.kidoz.jetaprog.plugins.infrastructure

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.TokenType

private val blockLabels =
    mapOf(
        "resource" to 2,
        "data" to 2,
        "variable" to 1,
        "output" to 1,
        "module" to 1,
        "provider" to 1,
        "terraform" to 0,
        "locals" to 0,
        "import" to 0,
        "moved" to 0,
        "removed" to 0,
        "check" to 1,
        "ephemeral" to 2,
        "action" to 2,
    )

internal class TerraformCursor(
    private val text: String,
    private val offset: Int,
    private val position: TextPosition,
    private val variables: Boolean,
) {
    private val prefix = text.substring(text.lastIndexOf('\n', offset - 1) + 1, offset)
    val traversal = prefix.takeLastWhile { it.isLetterOrDigit() || it in "_-." }
    private val suffix = text.substring(offset).substringBefore('\n')
    private val tail = suffix.takeWhile { it.isLetterOrDigit() || it in "_-" }
    private val range =
        TextRange(
            TextPosition(position.line, position.column - traversal.length),
            TextPosition(position.line, position.column + tail.length),
        )
    private val before = prefix.dropLast(traversal.length).trimEnd()
    private val after = suffix.drop(tail.length).trimStart()

    fun complete(module: TerraformModule): CompletionList? {
        val tokens = BuiltinLexers.hcl.tokenize(text)
        val current = tokens.tokenAt((offset - 1).coerceAtLeast(0))
        if (current?.type in suppressed && offset > 0) return null
        var depth = 0
        for (token in tokens) {
            if (token.start >= offset) break
            if (token.type != TokenType.BRACKET) continue
            if (text[token.start] == '{') depth++
            if (text[token.start] == '}') depth--
        }
        val topLevel = depth == 0
        val items =
            when {
                variables && topLevel && before.isEmpty() -> {
                    val assigned =
                        tokens
                            .filter { it.type == TokenType.PROPERTY && it.start != offset - traversal.length }
                            .map { text.substring(it.start, it.end) }
                            .toSet()
                    module.variables.filterKeys { it !in assigned && identifier.matches(it) }.map { (name, type) ->
                        val value =
                            when (type) {
                                "string" -> "\"\$1\""
                                "bool" -> "\${1:true}"
                                "number" -> "\${1:0}"
                                "list", "set", "tuple" -> "[\$1]"
                                "object", "map" -> "{\$1}"
                                else -> "\$1"
                            }
                        val insert = if (after.startsWith('=')) name else "$name = $value"
                        CompletionItem(
                            name,
                            CompletionItemKind.Variable,
                            type,
                            insertText = insert,
                            insertTextIsSnippet = true,
                            range = range,
                        )
                    }
                }

                variables -> {
                    emptyList()
                }

                topLevel && before.isEmpty() -> {
                    blockLabels.map { (name, count) ->
                        val labels = (1..count).joinToString("") { " \"\$$it\"" }
                        val snippet = if (after.isEmpty()) "$name$labels {\n  \$0\n}" else name
                        CompletionItem(
                            name,
                            CompletionItemKind.Snippet,
                            insertText = snippet,
                            insertTextIsSnippet = true,
                            range = range,
                        )
                    }
                }

                before.isNotEmpty() || '.' in traversal -> {
                    val names = module.references + module.variables.keys.map { "var.$it" }
                    names.filter { it.startsWith(traversal) && it.split('.').all(identifier::matches) }.map {
                        CompletionItem(
                            it,
                            CompletionItemKind.Reference,
                            range = range,
                            filterText = it.substringAfterLast('.'),
                        )
                    }
                }

                else -> {
                    emptyList()
                }
            }
        return items.takeIf { it.isNotEmpty() }?.let { CompletionList(it) }
    }

    private companion object {
        val suppressed =
            setOf(TokenType.COMMENT_BLOCK, TokenType.COMMENT_LINE, TokenType.STRING, TokenType.STRING_ESCAPE)
    }
}
