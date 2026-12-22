package su.kidoz.jetaprog.lint.providers

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.syntax.makefile.MakefileSyntax
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider

/** Native syntax checks for Makefile documents. */
public class MakefileLintProvider :
    AbstractLintProvider(
        id = LanguageId.MAKEFILE.value,
        name = "Makefile",
        languages = listOf(LanguageId.MAKEFILE.value),
    ) {
    init {
        registerRule(MakefileSyntaxRule())
    }
}

private class MakefileSyntaxRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of(LanguageId.MAKEFILE.value, "syntax"),
            name = "Makefile syntax",
            description = "Checks GNU Make rules, recipe indentation, references and directives",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.ERROR,
            languages = listOf(LanguageId.MAKEFILE.value),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> =
        MakefileSyntax.validate(context.lines).map { createResult(it.message, it.range) }
}
