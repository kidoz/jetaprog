package su.kidoz.jetaprog.editor.navigation.index

import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.rust.RustLexer
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind as Kind

/** Lazy workspace index registration for Rust source files. */
public val rustSymbols: SymbolExtractorDescriptor =
    SymbolExtractorDescriptor("rust", setOf("rs")) { RustSymbolExtractor() }

/** Index Rust items without expanding macros, compiling a crate or starting a server. */
internal class RustSymbolExtractor : SymbolExtractor {
    override val languageId: String = rustSymbols.languageId
    override val supportedExtensions: Set<String> = rustSymbols.extensions

    override fun extractSymbols(
        content: String,
        filePath: String,
    ): List<IndexedSymbol> = RustItems(content, filePath).extract()
}

private val declarations =
    mapOf(
        "fn" to Kind.FUNCTION,
        "mod" to Kind.MODULE,
        "struct" to Kind.STRUCT,
        "union" to Kind.STRUCT,
        "enum" to Kind.ENUM,
        "trait" to Kind.TRAIT,
        "type" to Kind.TYPE_ALIAS,
        "const" to Kind.CONSTANT,
        "static" to Kind.VARIABLE,
        "macro_rules!" to Kind.MACRO,
    )

private class RustItems(
    private val source: String,
    private val path: String,
) {
    private val tokens =
        RustLexer().tokenize(source).filterNot {
            it.type == TokenType.COMMENT_LINE || it.type == TokenType.COMMENT_BLOCK ||
                it.type == TokenType.COMMENT_DOC || it.type == TokenType.ANNOTATION
        }
    private val scopes = mutableListOf<Scope>()
    private val items = mutableListOf<IndexedSymbol>()
    private var pending: Scope? = null
    private var skipped = 0

    private data class Scope(
        val name: String,
        val methods: Boolean,
    )

    private fun text(i: Int): String? = tokens.getOrNull(i)?.let { source.substring(it.start, it.end) }

    fun extract(): List<IndexedSymbol> {
        for (i in tokens.indices) {
            when (val word = text(i)) {
                "{" -> {
                    val scope = pending
                    if (scope == null) skipped++ else scopes.add(scope)
                    pending = null
                }

                "}" -> {
                    if (skipped > 0) skipped-- else scopes.removeLastOrNull()
                }

                ";" -> {
                    pending = null
                }

                else -> {
                    if (skipped == 0 && pending == null) item(i, word)
                }
            }
        }
        return items
    }

    private fun item(
        index: Int,
        keyword: String?,
    ) {
        if (keyword == "impl") {
            pending = implType(index + 1)?.let { Scope(it, true) }
            return
        }
        val kind = declarations[keyword] ?: return
        val next = index + 1
        val nameIndex = if (keyword == "static" && text(next) == "mut") next + 1 else next
        val nameToken = tokens.getOrNull(nameIndex) ?: return
        if (!nameToken.isName()) return
        val name = source.substring(nameToken.start, nameToken.end).removePrefix("r#")
        val owner = scopes.lastOrNull()
        val actual = if (kind == Kind.FUNCTION && owner?.methods == true) Kind.METHOD else kind
        val offset = nameToken.end - name.length
        items.add(
            IndexedSymbol(
                name = name,
                qualifiedName = (scopes.map { it.name } + name).joinToString("::"),
                kind = actual,
                filePath = path,
                offset = offset,
                line = nameToken.line,
                column = offset - source.lastIndexOf('\n', offset - 1) - 1,
                containerName = owner?.name,
                languageId = "rust",
            ),
        )
        if (kind == Kind.MODULE || kind == Kind.TRAIT) pending = Scope(name, kind == Kind.TRAIT)
    }

    // Ignore generic parameters and take the implementing type after an optional trait path.
    private fun implType(start: Int): String? {
        var depth = 0
        var name: String? = null
        for (i in start until tokens.size) {
            when (val part = text(i)) {
                "where", "{", "}", ";" -> break
                "<" -> depth++
                ">" -> depth--
                ">>" -> depth -= 2
                "for" -> if (depth == 0) name = null
                else -> if (depth == 0 && tokens[i].isName()) name = part?.removePrefix("r#")
            }
        }
        return name
    }

    private fun Token.isName(): Boolean =
        type == TokenType.IDENTIFIER || type == TokenType.FUNCTION || (type == TokenType.TYPE && source[start] != '\'')
}
