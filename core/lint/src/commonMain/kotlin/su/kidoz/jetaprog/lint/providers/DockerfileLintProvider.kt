package su.kidoz.jetaprog.lint.providers

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.syntax.dockerfile.DockerfileSyntax
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider

/** Native syntax checks for Dockerfile documents. */
public class DockerfileLintProvider :
    AbstractLintProvider(
        id = LanguageId.DOCKERFILE.value,
        name = "Dockerfile",
        languages = listOf(LanguageId.DOCKERFILE.value),
    ) {
    init {
        registerRule(DockerfileSyntaxRule())
    }
}

private class DockerfileSyntaxRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of(LanguageId.DOCKERFILE.value, "syntax"),
            name = "Dockerfile syntax",
            description = "Checks Dockerfile instructions, arguments, directives and here-documents",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.ERROR,
            languages = listOf(LanguageId.DOCKERFILE.value),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> =
        DockerfileSyntax.validate(context.lines).map { createResult(it.message, it.range) }
}
