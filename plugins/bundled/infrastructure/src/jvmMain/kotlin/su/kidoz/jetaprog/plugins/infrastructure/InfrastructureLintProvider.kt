package su.kidoz.jetaprog.plugins.infrastructure

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider

/** Offline inspections shared by all sessions. No processes, cluster calls or mutable project state. */
public class InfrastructureLintProvider :
    AbstractLintProvider(
        "infrastructure",
        "Kubernetes and HCL",
        listOf("yaml", "json", "terraform", "terraform-vars", "hcl"),
    ) {
    init {
        registerRule(
            ConfigurationRule("yaml/manifest", "YAML and Kubernetes", listOf("yaml", "json")) { context ->
                manifestProblems(context.uri, context.content, context.languageId == "json")
            },
        )
        registerRule(
            ConfigurationRule("hcl/syntax", "HCL syntax", listOf("terraform", "terraform-vars", "hcl")) {
                listOfNotNull(hclProblem(it.content))
            },
        )
    }
}

private class ConfigurationRule(
    id: String,
    title: String,
    languages: List<String>,
    private val inspect: (LintContext) -> List<Problem>,
) : AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId(id),
            name = title,
            description = "Checks $title in the editor buffer",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.ERROR,
            languages = languages,
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> =
        inspect(context).map {
            createResult(it.message, it.range, if (it.info) LintSeverity.INFO else LintSeverity.ERROR)
        }
}

internal fun manifestProblems(
    path: String,
    text: String,
    json: Boolean = false,
): List<Problem> {
    if (isTemplate(path, text) || (json && ("\"apiVersion\"" !in text || "\"kind\"" !in text))) return emptyList()
    val parser = Manifest(text)
    val documents = parser.parse()
    if (parser.problems.isNotEmpty()) return if (json && documents.isEmpty()) emptyList() else parser.problems
    val engine = Kubernetes(documents, uri = path)
    engine.inspect()
    return engine.problems
}

internal fun hclProblem(text: String): Problem? {
    if (text.length > 1_000_000) return null
    val stack = ArrayDeque<Pair<Char, TextRange>>()
    var state = LexerState.Initial
    var last = TextRange(TextPosition.Zero, TextPosition.Zero)
    var assignment: TextRange? = null
    for ((row, line) in text.splitToSequence('\n').withIndex()) {
        val (tokens, next) = BuiltinLexers.hcl.tokenizeLine(line, row, 0, state)
        state = next
        for (token in tokens) {
            if (token.type in ignored) continue
            val ch = line[token.start]
            last = TextRange(TextPosition(row, token.start), TextPosition(row, token.end))
            if (token.type == TokenType.BRACKET) {
                val index = "([{".indexOf(ch)
                if (index >= 0) {
                    stack.addLast(")]}"[index] to last)
                } else {
                    assignment?.let { return Problem("Expected an expression after '='", it) }
                    if (stack.removeLastOrNull()?.first != ch) return Problem("Unexpected '$ch'", last)
                }
            }
            assignment = if (token.type == TokenType.OPERATOR && ch == '=') last else null
        }
    }
    val message =
        when {
            state.inBlockComment -> "Unclosed block comment"
            state.stringDelimiter.isNotEmpty() -> "Missing heredoc terminator ${state.stringDelimiter}"
            state.hclTemplates.isNotEmpty() -> "Unclosed template expression"
            state.inMultilineString -> "Unclosed quoted string"
            assignment != null -> "Expected an expression after '='"
            stack.isNotEmpty() -> return Problem("Expected '${stack.last().first}'", stack.last().second)
            else -> return null
        }
    return Problem(message, last)
}

internal val ignored = setOf(TokenType.WHITESPACE, TokenType.COMMENT_BLOCK, TokenType.COMMENT_LINE)
