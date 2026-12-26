package su.kidoz.jetaprog.plugins.kotlin.lint

import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintFix
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import su.kidoz.jetaprog.plugins.kotlin.KotlinContextNominator
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinDiagnosticSeverity
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinPsiAnalyzer
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzerProvider
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticDiagnostic

/**
 * Reports Kotlin parser syntax errors as lint diagnostics.
 *
 * Backed by the embedded compiler PSI ([KotlinPsiAnalyzer]); this is the
 * content-driven diagnostics path that surfaces parse errors in the editor.
 */
public class KotlinSyntaxRule(
    private val analyzer: KotlinPsiAnalyzer,
) : AbstractLintRule(DESCRIPTOR) {
    override suspend fun check(context: LintContext): List<LintResult> =
        analyzer.syntaxErrors(context.content, script = context.uri.endsWith(".kts")).map { error ->
            createResult(
                message = error.message,
                range = context.rangeFromOffsets(error.startOffset, error.endOffset),
                severity = LintSeverity.ERROR,
            )
        }

    private companion object {
        private val DESCRIPTOR =
            LintRuleDescriptor(
                id = LintRuleId.of("kotlin", "syntax-error"),
                name = "Syntax error",
                description = "Reports Kotlin syntax errors detected by the compiler parser.",
                category = LintCategory.CORRECTNESS,
                defaultSeverity = LintSeverity.ERROR,
                languages = listOf("kotlin"),
            )
    }
}

/**
 * Reports imports that are never used in the file.
 *
 * Detection is shared with the editor's quick fix, so the warning and the
 * "Remove unused import" action always agree.
 */
public class KotlinUnusedImportRule : AbstractLintRule(DESCRIPTOR) {
    override suspend fun check(context: LintContext): List<LintResult> =
        KotlinUnusedImports.find(context.content).map { unused ->
            createResult(
                message = "Unused import: ${unused.fqName}",
                range = context.rangeFromOffsets(unused.startOffset, unused.endOffset),
                severity = LintSeverity.WARNING,
            )
        }

    override suspend fun fix(
        context: LintContext,
        result: LintResult,
    ): LintFix? {
        val unused =
            KotlinUnusedImports.find(context.content).firstOrNull { candidate ->
                "Unused import: ${candidate.fqName}" == result.message
            } ?: return null
        return LintFix.Delete(
            description = "Remove import ${unused.fqName}",
            uri = context.uri,
            range = context.rangeFromOffsets(unused.startOffset, unused.endOffset),
        )
    }

    private companion object {
        private val DESCRIPTOR =
            LintRuleDescriptor(
                id = LintRuleId.of("kotlin", "unused-import"),
                name = "Unused import",
                description = "Reports imports whose name never appears in the file.",
                category = LintCategory.STYLE,
                defaultSeverity = LintSeverity.WARNING,
                languages = listOf("kotlin"),
                hasFix = true,
            )
    }
}

/**
 * Lint provider contributing Kotlin syntax-error diagnostics.
 */
public class KotlinSyntaxLintProvider(
    analyzer: KotlinPsiAnalyzer,
) : AbstractLintProvider(
        id = "kotlin-syntax",
        name = "Kotlin Syntax",
        languages = listOf("kotlin"),
    ) {
    init {
        registerRule(KotlinSyntaxRule(analyzer))
        registerRule(KotlinUnusedImportRule())
    }
}

/**
 * Reports Kotlin semantic diagnostics (unresolved references, type errors) from
 * classpath-aware frontend analysis.
 *
 * No diagnostics are produced until the classpath is available, to avoid false
 * "unresolved" reports during project import. The classpath holds jars only, so
 * the file is analyzed together with the project sources the [nominator] picks
 * for it; unresolved references to names the index knows but that fell outside
 * that set are dropped rather than shown as errors.
 */
public class KotlinSemanticRule(
    private val analyzer: KotlinSemanticAnalyzerProvider,
    private val nominator: KotlinContextNominator? = null,
) : AbstractLintRule(DESCRIPTOR) {
    override suspend fun check(context: LintContext): List<LintResult> {
        val filePath = context.uri.filePath()
        // The regular .kt analysis session lacks Gradle's script receiver and plugin extensions.
        // Keep script PSI checks and use Gradle compiler output for semantic errors.
        if (filePath.endsWith(".gradle.kts")) return emptyList()
        val semantics = analyzer.forFile(filePath) ?: return emptyList()
        val contextFiles = nominator?.nominate(context.content, filePath, MAX_CONTEXT_FILES).orEmpty()
        return semantics
            .diagnostics(context.content, filePath, contextFiles)
            .filterNot { diagnostic -> isKnownProjectSymbol(diagnostic, context.content) }
            .map { diagnostic ->
                createResult(
                    message = diagnostic.message,
                    range = context.rangeFromOffsets(diagnostic.startOffset, diagnostic.endOffset),
                    severity =
                        when (diagnostic.severity) {
                            KotlinDiagnosticSeverity.ERROR -> LintSeverity.ERROR
                            KotlinDiagnosticSeverity.WARNING -> LintSeverity.WARNING
                            KotlinDiagnosticSeverity.INFO -> LintSeverity.INFO
                        },
                )
            }
    }

    private suspend fun isKnownProjectSymbol(
        diagnostic: KotlinSemanticDiagnostic,
        content: String,
    ): Boolean {
        val index = nominator ?: return false
        if (diagnostic.factoryName !in UNRESOLVED_FACTORIES) return false
        val name =
            content
                .substring(
                    diagnostic.startOffset.coerceIn(0, content.length),
                    diagnostic.endOffset.coerceIn(0, content.length),
                ).substringAfterLast('.')
                .trim()
        return name.isNotEmpty() && index.declares(name)
    }

    private companion object {
        /** Cap on index-nominated context files analyzed with each document. */
        const val MAX_CONTEXT_FILES = 16

        val UNRESOLVED_FACTORIES =
            setOf("UNRESOLVED_REFERENCE", "UNRESOLVED_REFERENCE_WRONG_RECEIVER", "UNRESOLVED_IMPORT")

        private val DESCRIPTOR =
            LintRuleDescriptor(
                id = LintRuleId.of("kotlin", "semantic"),
                name = "Semantic error",
                description = "Reports Kotlin semantic errors (unresolved references, type mismatches).",
                category = LintCategory.CORRECTNESS,
                defaultSeverity = LintSeverity.ERROR,
                languages = listOf("kotlin"),
            )
    }
}

/**
 * Lint provider contributing classpath-aware Kotlin semantic diagnostics.
 */
public class KotlinSemanticLintProvider(
    analyzer: KotlinSemanticAnalyzerProvider,
    nominator: KotlinContextNominator? = null,
) : AbstractLintProvider(
        id = "kotlin-semantic",
        name = "Kotlin Semantics",
        languages = listOf("kotlin"),
    ) {
    init {
        registerRule(KotlinSemanticRule(analyzer, nominator))
    }
}
