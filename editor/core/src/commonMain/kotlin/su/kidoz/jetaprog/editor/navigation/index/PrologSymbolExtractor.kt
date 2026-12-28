package su.kidoz.jetaprog.editor.navigation.index

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.prolog.PrologLexer

/** Workspace symbol registration for Prolog programs, CLR contracts and shared mappings. */
public val prologSymbols: SymbolExtractorDescriptor =
    SymbolExtractorDescriptor("dotprolog", setOf("pl", "pro", "dpli", "dplmap")) { PrologSymbolExtractor() }

/** Index the first clause of each predicate and the declarations in DotProlog CLR directives. */
public class PrologSymbolExtractor : SymbolExtractor {
    override val languageId: String = prologSymbols.languageId
    override val supportedExtensions: Set<String> = prologSymbols.extensions

    override fun extractSymbols(
        content: String,
        filePath: String,
    ): List<IndexedSymbol> {
        if (LanguageDefinitionRegistry.detect(filePath, content) == LanguageId.PERL) return emptyList()
        return PrologIndex(content, filePath).extract()
    }
}

private class PrologIndex(
    private val source: String,
    private val path: String,
) {
    private val symbols = mutableListOf<IndexedSymbol>()
    private val seen = mutableSetOf<String>()
    private var module: String? = null
    private val clause = mutableListOf<Token>()

    // The lexer already distinguishes full stops from decimals, quoted text and the =.. operator.
    fun extract(): List<IndexedSymbol> {
        for (token in PrologLexer().tokenize(source)) {
            if (token.type == TokenType.COMMENT_BLOCK || token.type == TokenType.COMMENT_LINE) continue
            if (token.type == TokenType.PUNCTUATION && source[token.start] == '.') {
                indexClause()
                clause.clear()
            } else {
                clause.add(token)
            }
        }
        indexClause()
        return symbols
    }

    private fun text(index: Int): String? = clause.getOrNull(index)?.let { source.substring(it.start, it.end) }

    private fun atom(index: Int): String? {
        val raw = text(index) ?: return null
        return when {
            raw.first().isLowerCase() -> raw
            raw.length >= 2 && raw.first() == '\'' && raw.last() == '\'' -> raw.drop(1).dropLast(1).replace("''", "'")
            else -> null
        }
    }

    private fun indexClause() {
        if (text(0) == ":-") {
            if (text(2) == "(") directive()
            return
        }
        val name = atom(0) ?: return
        var end = 1
        var arity = 0
        if (text(1) == "(") {
            var depth = 1
            end = 2
            if (text(end) != ")") arity++
            while (end < clause.size && depth > 0) {
                when (text(end++)) {
                    "(", "[", "{" -> depth++
                    ")", "]", "}" -> depth--
                    "," -> if (depth == 1) arity++
                }
            }
        }
        val tail = text(end)
        if (tail == null || tail == ":-" || tail == "-->") {
            val signature = if (tail == "-->") "$name//$arity" else "$name/$arity"
            add(0, NavigationSymbolKind.FUNCTION, signature)
        }
    }

    private fun directive() {
        when (text(1)) {
            "module", "clr_module" -> {
                module = atom(3)
                add(3, NavigationSymbolKind.MODULE, parent = null)
            }

            "clr_namespace" -> {
                add(3, NavigationSymbolKind.NAMESPACE, parent = null)
            }

            "clr_export" -> {
                predicate(3)
            }

            "clr_import" -> {
                predicate(7)
            }

            "clr_record" -> {
                val record = atom(3) ?: return
                add(3, NavigationSymbolKind.STRUCT)
                for (i in 9 until clause.size) {
                    if (text(i) == "field" &&
                        text(i + 1) == "("
                    ) {
                        add(i + 2, NavigationSymbolKind.FIELD, parent = record)
                    }
                }
            }
        }
    }

    private fun predicate(index: Int) {
        val name = atom(index) ?: return
        if (text(index + 1) != "/") return
        val arity = text(index + 2)?.toIntOrNull() ?: return
        add(index, NavigationSymbolKind.FUNCTION, "$name/$arity")
    }

    private fun add(
        index: Int,
        kind: NavigationSymbolKind,
        signature: String? = null,
        parent: String? = module,
    ) {
        val name = atom(index) ?: return
        val token = clause[index]
        val qualified = listOfNotNull(parent, signature ?: name).joinToString(".")
        if (!seen.add("$kind:$qualified")) return
        symbols +=
            IndexedSymbol(
                name = name,
                qualifiedName = qualified,
                kind = kind,
                filePath = path,
                offset = token.start,
                nameLength = token.length,
                line = token.line,
                column = token.start - source.lastIndexOf('\n', token.start - 1) - 1,
                containerName = parent,
                signature = signature,
                languageId = prologSymbols.languageId,
            )
    }
}
