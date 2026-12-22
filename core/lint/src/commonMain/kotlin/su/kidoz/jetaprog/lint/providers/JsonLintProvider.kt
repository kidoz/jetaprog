package su.kidoz.jetaprog.lint.providers

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.syntax.json.JsonSyntax
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider

/** Native syntax checks for strict JSON documents. */
public class JsonLintProvider :
    AbstractLintProvider(
        id = LanguageId.JSON.value,
        name = "JSON",
        languages = listOf(LanguageId.JSON.value),
    ) {
    init {
        registerRule(JsonSyntaxRule())
    }
}

private class JsonSyntaxRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of(LanguageId.JSON.value, "syntax"),
            name = "JSON syntax",
            description = "Checks for a single valid JSON value",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.ERROR,
            languages = listOf(LanguageId.JSON.value),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        val problem = JsonSyntax.validate(context.content) ?: return emptyList()
        return listOf(createResult(problem.message, problem.range))
    }
}
