package su.kidoz.jetaprog.plugins.java

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionSource
import su.kidoz.jetaprog.editor.completion.SnippetExpander
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.java.JavaLexer
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel

/**
 * Restrict syntax suggestions to the effective level. Missing or stale evidence leaves
 * provider results intact. Only module descriptors accept module declaration keywords.
 */
public fun javaCompletionFilter(
    level: LanguageLevel?,
    descriptor: Boolean,
    afterImport: Boolean = false,
): ((CompletionItem) -> Boolean)? {
    val version = level?.version?.toIntOrNull() ?: return null
    if (level.stale || version <= 0) return null
    return JavaCompletionFilter(version, level.preview, descriptor, afterImport)
}

private class JavaCompletionFilter(
    private val version: Int,
    private val preview: Boolean,
    private val descriptor: Boolean,
    private val afterImport: Boolean,
) : (CompletionItem) -> Boolean {
    private val lexer = JavaLexer()

    override fun invoke(item: CompletionItem): Boolean {
        val syntax =
            item.kind == CompletionItemKind.Keyword || item.kind == CompletionItemKind.Operator ||
                item.kind == CompletionItemKind.Snippet || item.source == CompletionSource.Keywords ||
                item.source == CompletionSource.Templates || item.source == CompletionSource.PostfixTemplates
        // A server can attach tab stops to any symbol. Ordinary calls such as record() are identifiers.
        val text = item.insertText
        if (!syntax && !item.insertTextIsSnippet && "<>" !in text && "::" !in text && "->" !in text) return true
        val insertion = (if (item.insertTextIsSnippet) SnippetExpander.expand(text).text else text).trim()
        if (syntax || item.kind == CompletionItemKind.Text) {
            keywordFeature(insertion)?.let { return allowed(it) }
        }
        if (insertion.isEmpty() || insertion.all { it.isJavaIdentifierPart() }) return true
        if (!syntax && insertion.endsWith("()") && insertion.dropLast(2).all { it.isJavaIdentifierPart() }) return true
        return acceptsSyntax(insertion)
    }

    private fun allowed(feature: JavaFeature): Boolean =
        (feature != JavaFeature.MODULES || descriptor) && feature.available(version, preview)

    private fun keywordFeature(word: String): JavaFeature? =
        when (word) {
            "record" -> JavaFeature.RECORDS
            "sealed", "non-sealed", "permits" -> JavaFeature.SEALED
            "var" -> JavaFeature.VAR
            "->", "::" -> JavaFeature.LAMBDAS
            "<>" -> JavaFeature.DIAMOND
            "yield" -> JavaFeature.YIELD
            "when" -> JavaFeature.WHEN
            "_" -> JavaFeature.UNNAMED
            "module" -> if (afterImport) JavaFeature.MODULE_IMPORTS else JavaFeature.MODULES
            "open", "requires", "transitive", "exports", "opens" -> JavaFeature.MODULES
            "to", "uses", "provides", "with" -> JavaFeature.MODULES
            else -> null
        }

    /** Inspect only the inserted fragment. No javac tasks or source file scans while typing. */
    private fun acceptsSyntax(text: String): Boolean {
        val words =
            lexer.tokenize(text).mapNotNull { token ->
                when (token.type) {
                    TokenType.COMMENT_LINE, TokenType.COMMENT_BLOCK, TokenType.COMMENT_DOC -> {
                        null
                    }

                    TokenType.STRING -> {
                        if (text.startsWith("\"\"\"", token.start) && !allowed(JavaFeature.TEXT_BLOCKS)) return false
                        "literal"
                    }

                    else -> {
                        text.substring(token.start, token.end)
                    }
                }
            }
        var caseLabel = false
        for ((i, word) in words.withIndex()) {
            val feature = words.featureAt(i, caseLabel)
            if (feature != null && !allowed(feature)) return false
            when (word) {
                "case", "default" -> caseLabel = true
                ":", ";", "->" -> caseLabel = false
            }
        }
        return true
    }

    private fun moduleFeature(
        previous: String?,
        next: String?,
    ): JavaFeature? =
        when {
            previous == "import" || afterImport -> JavaFeature.MODULE_IMPORTS
            (previous == null || previous == "open") && next != "(" -> JavaFeature.MODULES
            else -> null
        }

    private fun List<String>.featureAt(
        i: Int,
        caseLabel: Boolean,
    ): JavaFeature? {
        val next = getOrNull(i + 1)
        val previous = getOrNull(i - 1)
        if (previous == ".") return null
        return when (val word = this[i]) {
            "case", "instanceof" -> patternFeature(i)
            "->" -> if (caseLabel) JavaFeature.SWITCH else JavaFeature.LAMBDAS
            "::" -> JavaFeature.LAMBDAS
            "<" -> if (next == ">") diamondFeature(i) else null
            "try" -> if (next == "(") resourceFeature(i + 2) else null
            "module" -> moduleFeature(previous, next)
            "var" -> varFeature(i)
            "record" -> JavaFeature.RECORDS.takeIf { next.isName() || (next == "(" && last() == "}") }
            "sealed", "non-sealed" -> JavaFeature.SEALED.takeIf { next == "class" || next == "interface" }
            "when" -> JavaFeature.WHEN.takeIf { caseLabel }
            "yield" -> JavaFeature.YIELD.takeIf { next != "(" && (i == 0 || previous == "{") }
            "_" -> JavaFeature.UNNAMED.takeIf { next == "=" || next == "->" }
            else -> if (i == 0 && next.isName()) keywordFeature(word) else null
        }
    }
}

private fun String?.isName(): Boolean = this?.firstOrNull()?.isJavaIdentifierStart() == true

private fun List<String>.resourceFeature(first: Int): JavaFeature {
    var start = first
    var depth = 0
    for (i in first until size) {
        if (depth == 0 && (this[i] == ";" || this[i] == ")")) {
            if (i > start && "=" !in subList(start, i)) return JavaFeature.EXISTING_RESOURCE
            if (this[i] == ")") break
            start = i + 1
        } else if (this[i] == "(") {
            depth++
        } else if (this[i] == ")") {
            depth--
        }
    }
    return JavaFeature.RESOURCES
}

private fun List<String>.patternFeature(index: Int): JavaFeature? {
    if (!getOrNull(index + 1).isName()) return null
    val binding = getOrNull(index + 2)
    if (binding == "(") return JavaFeature.RECORD_PATTERNS
    if (this[index] == "instanceof") return JavaFeature.INSTANCEOF.takeIf { binding.isName() }
    return JavaFeature.PATTERN_SWITCH.takeIf { binding.isName() || this[index + 1] == "null" }
}

private fun List<String>.diamondFeature(index: Int): JavaFeature {
    var depth = 0
    for (i in index + 2 until size) {
        if (this[i] == "(") depth++
        if (this[i] == ")") depth--
        if (depth == 0) return if (getOrNull(i + 1) == "{") JavaFeature.ANONYMOUS_DIAMOND else JavaFeature.DIAMOND
    }
    return JavaFeature.DIAMOND
}

private fun List<String>.varFeature(index: Int): JavaFeature? {
    val next = getOrNull(index + 1)
    if (!next.isName() && next != "=" && next != ")") return null
    val previous = getOrNull(index - 1)
    if ((previous == "(" || previous == ",") && "->" in this) return JavaFeature.LAMBDA_VAR
    return JavaFeature.VAR.takeIf { next != ")" }
}
