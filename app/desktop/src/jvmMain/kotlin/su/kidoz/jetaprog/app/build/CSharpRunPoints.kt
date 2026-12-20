package su.kidoz.jetaprog.app.build

import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.csharp.CSharpLexer

/** One-based source locations. No SDK, test adapter or language server is started by the editor. */
internal data class CSharpRunPoints(
    val topLevel: Int?,
    val mains: List<CSharpMember>,
    val tests: List<CSharpMember>,
) {
    fun entryLine(startupObject: String?): Int? {
        if (topLevel != null) return topLevel
        return mains.singleOrNull { startupObject == null || it.owner == startupObject }?.line
    }
}

internal data class CSharpMember(
    val owner: String,
    val classLine: Int,
    val name: String,
    val line: Int,
)

private data class Part(
    val text: String,
    val line: Int,
)

private data class Scope(
    val name: String,
    val typeLine: Int? = null,
    val body: Boolean = false,
)

private val testAttributes =
    setOf("Fact", "Theory", "Test", "TestCase", "TestCaseSource", "TestMethod", "DataTestMethod")
private val boundaries = setOf("{", "}", ";")
private val types = setOf("class", "struct", "record", "interface", "enum", "union")
private val modifiers =
    setOf(
        "public",
        "private",
        "protected",
        "internal",
        "file",
        "partial",
        "sealed",
        "abstract",
        "static",
        "readonly",
        "ref",
        "unsafe",
        "new",
        "closed",
    )
private val mainArguments = Regex("""(?:string|(?:global::)?System\.String)\??\[\]\??@?[\p{L}_][\p{L}\p{N}_]*""")
private val mainReturns = setOf("void", "int", "Task", "Task<int>")

/** Skip comments, directives and literal contents before looking at declaration boundaries. */
internal fun csharpRunPoints(source: String): CSharpRunPoints {
    val scanner = DeclarationScanner()
    var directiveLine = -1
    for (token in CSharpLexer().tokenize(source)) {
        if (token.line == directiveLine) continue
        when (token.type) {
            TokenType.COMMENT_BLOCK, TokenType.COMMENT_DOC, TokenType.COMMENT_LINE -> {
                continue
            }

            TokenType.CHARACTER, TokenType.STRING -> {
                scanner.accept(Part("literal", token.line + 1))
            }

            else -> {
                val text = source.substring(token.start, token.end)
                if (text.startsWith('#')) directiveLine = token.line else scanner.accept(Part(text, token.line + 1))
            }
        }
    }
    return scanner.result()
}

private class DeclarationScanner {
    private val scopes = ArrayDeque<Scope>()
    private val header = mutableListOf<Part>()
    private val mains = mutableListOf<CSharpMember>()
    private val tests = mutableListOf<CSharpMember>()
    private var topLevel: Int? = null
    private var nesting = 0

    fun result() = CSharpRunPoints(topLevel, mains, tests)

    fun accept(part: Part) {
        if (scopes.lastOrNull()?.body == true) {
            when (part.text) {
                "{" -> scopes.addLast(Scope("", body = true))
                "}" -> scopes.removeLast()
            }
            return
        }
        when (part.text) {
            "(", "[" -> nesting++
            ")", "]" -> if (nesting > 0) nesting--
        }
        if (nesting != 0 || part.text !in boundaries) {
            header.add(part)
            return
        }
        if (part.text == "}") {
            scopes.removeLastOrNull()
        } else {
            val next = declaration()
            when {
                part.text == "{" -> scopes.addLast(next ?: Scope("", body = true))
                next != null && next.typeLine == null -> scopes.addLast(next)
            }
        }
        header.clear()
    }

    private fun declaration(): Scope? {
        val attributes = mutableSetOf<String>()
        var start = 0
        while (header.getOrNull(start)?.text == "[") {
            start = readAttributes(start, attributes)
        }
        val parts = header.subList(start, header.size)
        val words = parts.map { it.text }
        val first = words.firstOrNull() ?: return null
        if (first == "namespace") return Scope(words.drop(1).joinToString("").replace("@", ""))
        val kind = words.indexOfFirst { it !in modifiers }
        if (kind >= 0 && words[kind] in types) {
            val record = words[kind] == "record" && words.getOrNull(kind + 1) in listOf("class", "struct")
            val name = parts.getOrNull(kind + if (record) 2 else 1) ?: return null
            return Scope(name.text.removePrefix("@"), name.line)
        }
        val typeLine = scopes.lastOrNull()?.typeLine
        if (typeLine != null) {
            member(parts, words, typeLine, attributes)
        } else if (scopes.isEmpty() && topLevel == null && !isDirective(words, kind)) {
            topLevel = parts.first().line
        }
        return null
    }

    private fun readAttributes(
        start: Int,
        names: MutableSet<String>,
    ): Int {
        var depth = 0
        var index = start + 1
        while (index < header.size) {
            val word = header[index++].text
            when {
                depth == 0 && word == "]" -> {
                    break
                }

                word == "(" || word == "[" -> {
                    depth++
                }

                word == ")" || word == "]" -> {
                    depth--
                }

                depth == 0 && header.getOrNull(index)?.text in listOf("(", ",", "]") -> {
                    names.add(word.removeSuffix("Attribute"))
                }
            }
        }
        return index
    }

    private fun member(
        parts: List<Part>,
        words: List<String>,
        typeLine: Int,
        attributes: Set<String>,
    ) {
        val open = words.indexOf("(")
        if (open < 2 || words.take(open).any { it == "=" || it == "=>" }) return
        val name = parts[open - 1]
        val owner = scopes.joinToString(".") { it.name }
        val member = CSharpMember(owner, typeLine, name.text.removePrefix("@"), name.line)
        if (attributes.any { it in testAttributes }) tests.add(member)
        if (name.text != "Main" || "static" !in words.take(open)) return
        val returns =
            words
                .take(open - 1)
                .filterNot { it in modifiers || it == "async" }
                .joinToString("")
                .removePrefix("global::")
                .removePrefix("System.Threading.Tasks.")
        if (returns !in mainReturns || ("async" in words && !returns.startsWith("Task"))) return
        val close = words.indexOf(")")
        if (close <= open) return
        val args = words.subList(open + 1, close).dropWhile { it == "params" }.joinToString("")
        if (args.isEmpty() || mainArguments.matches(args)) mains.add(member)
    }

    private fun isDirective(
        words: List<String>,
        kind: Int,
    ): Boolean =
        words.first() == "extern" || words.getOrNull(kind) == "delegate" ||
            words.take(2) == listOf("global", "using") ||
            (words.first() == "using" && words.getOrNull(1) != "(" && words.indexOf("=") <= 2)
}
