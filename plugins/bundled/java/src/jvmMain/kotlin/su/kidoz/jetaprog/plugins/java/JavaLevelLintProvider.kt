package su.kidoz.jetaprog.plugins.java

import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import java.io.File

/** Editor syntax and build platform checks, independent of language server configuration. */
internal class JavaLevelLintProvider(
    build: BuildModelService,
) : AbstractLintProvider(id = "java", name = "Java language level", languages = listOf("java")) {
    init {
        registerRule(JavaLevelRule(build))
        registerRule(JavaPlatformApiRule(build))
    }
}

private class JavaLevelRule(
    private val build: BuildModelService,
) : AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("java", "language-level"),
            name = "Java language level",
            description = "Syntax unavailable at the file's Java language level",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.WARNING,
            languages = listOf("java"),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        val path = context.uri.filePath()
        val level = build.languageLevel(path, "java") ?: return emptyList()
        val issues = unsupportedJavaFeatures(context.content, level, File(path).name == "module-info.java")
        val evidence = if (level.estimated) " (estimated)" else ""
        return issues.map { (range, feature) ->
            val preview =
                if (feature.available(level.version.toInt(), true)) " or enable Java ${level.version} preview" else ""
            createResult(
                message =
                    "${feature.title} · use Java ${feature.since}+$preview. " +
                        "Current level is Java ${level.version} from ${level.origin}$evidence.",
                severity = if (level.estimated) LintSeverity.WARNING else LintSeverity.ERROR,
                range = context.rangeFromOffsets(range.startOffset, range.endOffset),
            )
        }
    }
}

private class JavaPlatformApiRule(
    private val build: BuildModelService,
) : AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("java", "platform-api"),
            name = "Java platform API compatibility",
            description = "Standard library symbols unavailable at the file's Java release",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.WARNING,
            languages = listOf("java"),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        val path = context.uri.filePath()
        if (File(path).name == "module-info.java") return emptyList()
        val level = build.languageLevel(path, "java") ?: return emptyList()
        val api = level.platformApi ?: return emptyList()
        val evidence =
            when {
                api.inferredFromSource -> "Portability check inferred from the source level."
                api.estimated -> "Estimated build release."
                else -> "Build release ${api.release}."
            }
        val advisory = api.inferredFromSource || api.estimated
        return inspectJavaApis(context.content, level).issues.map { (range, symbol) ->
            createResult(
                message = "$symbol is unavailable in the Java ${api.release} API. $evidence",
                severity = if (advisory) LintSeverity.WARNING else LintSeverity.ERROR,
                range = context.rangeFromOffsets(range.startOffset, range.endOffset),
            )
        }
    }
}
