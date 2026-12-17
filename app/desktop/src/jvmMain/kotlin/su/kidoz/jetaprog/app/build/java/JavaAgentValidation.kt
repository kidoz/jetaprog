package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.quickfix.applyReplacements
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.java.JavaApiIssue
import su.kidoz.jetaprog.plugins.java.JavaApiReport
import su.kidoz.jetaprog.plugins.java.JavaLevelIssue
import su.kidoz.jetaprog.plugins.java.inspectJavaApis
import su.kidoz.jetaprog.plugins.java.unsupportedJavaFeatures
import su.kidoz.jetaprog.plugins.java.verifiedJavaSyntaxFix
import java.io.File
import javax.tools.ToolProvider

internal const val MAX_JAVA_FINDINGS = 5
private val validationDispatcher = Dispatchers.Default.limitedParallelism(2)
internal const val MAX_JAVA_REVIEW_CHARS = 512 * 1024

/** Agent compatibility follows the compiler, including when a native editor override is active. */
internal fun JavaLevels.buildLevelFor(path: String): LanguageLevel? = forFile(path)?.effective(emptyMap())

/** Keep source text and edit payloads out of diagnostics sent to agents. */
internal sealed class JavaAgentFinding(
    val range: OffsetRange,
    val canRequestFix: Boolean,
    val highlightRange: OffsetRange,
) {
    abstract val message: String
    abstract val editorHint: String

    class Syntax(
        issue: JavaLevelIssue,
        level: LanguageLevel,
    ) : JavaAgentFinding(issue.range, issue.fix != null, issue.highlightRange) {
        private val version = level.version.toInt()
        val feature = issue.feature
        val previewAvailable = feature.available(version, true)
        override val message =
            "${feature.title} · Java ${feature.since}+" + if (previewAvailable) " or Java $version preview" else ""
        override val editorHint =
            buildString {
                append("${feature.title} · Requires Java ${feature.since}+")
                if (previewAvailable) append(" or Java $version preview")
                append(" · Build level Java $version")
                if (level.preview) append(" preview")
                if (level.estimated) append(" (estimated)")
            }
    }

    class PlatformApi(
        issue: JavaApiIssue,
        release: Int,
        inferred: Boolean,
    ) : JavaAgentFinding(issue.range, canRequestFix = true, highlightRange = issue.highlightRange) {
        val symbol = issue.symbol
        override val message = "$symbol unavailable in the Java $release API"
        override val editorHint = message + if (inferred) " (target inferred from source)" else ""
    }
}

internal data class JavaAgentDiagnostic(
    val finding: JavaAgentFinding,
    val line: Int,
    val column: Int,
)

internal enum class JavaCheckSkipped(
    val description: String,
) {
    UNKNOWN_LEVEL("The build language level is unknown."),
    STALE_MODEL("Refresh the stale build model."),
    FILE_TOO_LARGE("File too large."),
    COMPILER_UNAVAILABLE("The JDK compiler is unavailable."),
    PARSER_FAILURE("The parser could not inspect this file."),
}

/** A full-file syntax and platform API check. Only actual incompatibilities need a review action. */
internal data class JavaAgentValidation(
    val header: String,
    private val findings: List<JavaAgentDiagnostic> = emptyList(),
    val page: Int = 1,
    val uncheckedReason: JavaCheckSkipped? = null,
    val platformApiUncheckedReason: String? = null,
    /** Only populated for an explicit fix request on this exact source buffer. */
    val fix: QuickFix? = null,
) {
    val totalFindings: Int get() = findings.size
    val hasFixCandidates: Boolean get() = findings.any { it.finding.canRequestFix }

    // Only the visible slice is published. Page changes reuse the same inspected snapshot.
    private val start = minOf((page - 1L) * MAX_JAVA_FINDINGS, totalFindings.toLong()).toInt()
    private val end = minOf(start + MAX_JAVA_FINDINGS, totalFindings)
    val diagnostics: List<JavaAgentDiagnostic> = findings.subList(start, end)

    fun selectPage(number: Int): JavaAgentValidation? {
        if (number == page || number < 1 || (number - 1L) * MAX_JAVA_FINDINGS >= totalFindings) return null
        return copy(page = number, fix = null)
    }

    /** The panel already shows the range and total in its navigation controls. */
    val panelText: String get() = render(includeRange = false)
    val summary: String get() = render(includeRange = true)

    private fun render(includeRange: Boolean): String =
        buildString {
            append(header)
            if (includeRange && page > 1 && start < end) {
                append("\nPage $page · findings ${start + 1}–$end of $totalFindings")
            }
            for ((finding, row, column) in diagnostics) {
                append("\n$row:$column  ${finding.message}")
            }
            if (includeRange && end < totalFindings) append("\n${totalFindings - end} more findings")
        }

    val incompatible: Boolean get() = totalFindings > 0
    val warning: String? get() = summary.takeIf { incompatible }

    /** Visible findings for which review can request a rewrite, once per source offset. */
    val fixCandidates: List<JavaAgentDiagnostic> =
        diagnostics.filter { it.finding.canRequestFix }.distinctBy { it.finding.range.startOffset }
    val fixLocations: Map<Int, String> =
        fixCandidates.associate { it.finding.range.startOffset to "${it.line}:${it.column}" }
}

/** Inspect bounded in-memory source without loading project code or executing the build. */
internal suspend fun validateAgentJava(
    path: String,
    source: String,
    level: LanguageLevel?,
    fixOffset: Int? = null,
    page: Int = 1,
): JavaAgentValidation {
    require(page > 0)

    fun unchecked(reason: JavaCheckSkipped) =
        JavaAgentValidation(
            "Java compatibility unchecked. ${reason.description}",
            page = page,
            uncheckedReason = reason,
        )

    if (level == null || (level.version.toIntOrNull() ?: 0) <= 0) {
        return unchecked(JavaCheckSkipped.UNKNOWN_LEVEL)
    }
    if (level.stale) return unchecked(JavaCheckSkipped.STALE_MODEL)
    if (source.length > MAX_JAVA_REVIEW_CHARS) {
        return unchecked(JavaCheckSkipped.FILE_TOO_LARGE)
    }
    return withContext(validationDispatcher) {
        if (ToolProvider.getSystemJavaCompiler() == null) {
            return@withContext unchecked(JavaCheckSkipped.COMPILER_UNAVAILABLE)
        }
        try {
            val descriptor = File(path).name == "module-info.java"
            val syntax = unsupportedJavaFeatures(source, level, descriptor)
            val apis =
                if (descriptor) {
                    JavaApiReport(uncheckedReason = "Module descriptor.")
                } else {
                    inspectJavaApis(source, level, fixOffset)
                }
            val report = renderValidation(level, source, syntax, apis, page)
            if (fixOffset == null || descriptor) return@withContext report
            val syntaxIssue = syntax.singleOrNull { fixOffset in it.range }
            val fix =
                if (syntaxIssue != null) {
                    verifiedJavaSyntaxFix(source, level, syntaxIssue)
                } else {
                    apis.issues.singleOrNull { fixOffset in it.range }?.fix
                }
            report.copy(fix = fix)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            unchecked(JavaCheckSkipped.PARSER_FAILURE)
        }
    }
}

private fun renderValidation(
    level: LanguageLevel,
    source: String,
    syntax: List<JavaLevelIssue>,
    apis: JavaApiReport,
    page: Int,
): JavaAgentValidation {
    val api = level.platformApi
    val findings =
        syntax.map { JavaAgentFinding.Syntax(it, level) } +
            apis.issues.map {
                requireNotNull(api)
                JavaAgentFinding.PlatformApi(it, api.release, api.inferredFromSource)
            }
    var line = 1
    var lineStart = 0
    var newline = source.indexOf('\n')
    val diagnostics =
        findings.sortedBy { it.range.startOffset }.map { finding ->
            val offset = finding.range.startOffset
            while (newline in lineStart until offset) {
                line++
                lineStart = newline + 1
                newline = source.indexOf('\n', lineStart)
            }
            JavaAgentDiagnostic(finding, line, offset - lineStart + 1)
        }
    val header =
        buildString {
            append("Java ${level.version}")
            if (level.preview) append(" preview")
            if (level.estimated) append(" (estimated)")
            append(" · ${level.sourceSet.javaContextLabel()} · full file")
            if (apis.uncheckedReason != null) {
                append("\nPlatform APIs unchecked. ${apis.uncheckedReason}")
            } else if (api != null) {
                append(" · Java ${api.release} API")
                if (api.inferredFromSource) append(" (portability inferred from source)")
            }
            if (findings.isEmpty()) {
                append("\nNo unsupported syntax detected among the checked features.")
                if (apis.uncheckedReason == null) append(" No confirmed platform API issues.")
                append(" Project dependencies were not checked.")
            }
        }
    return JavaAgentValidation(
        header,
        diagnostics,
        page = page,
        platformApiUncheckedReason = apis.uncheckedReason,
    )
}

/** Edits keyed by original finding offset, in right-to-left application order. */
internal class JavaFixBatch(
    val updated: String,
    val fixes: Map<Int, QuickFix>,
)

/**
 * Check each candidate against the draft including all previously accepted changes.
 * Reject nested or touching edits so every accepted range still addresses the original source.
 */
internal suspend fun verifyJavaFixes(
    path: String,
    source: String,
    level: LanguageLevel?,
    offsets: Set<Int>,
): JavaFixBatch {
    var updated = source
    var boundary = Int.MAX_VALUE
    val fixes = mutableMapOf<Int, QuickFix>()
    for (offset in offsets.sortedDescending()) {
        currentCoroutineContext().ensureActive()
        if (offset >= boundary) continue
        val fix = validateAgentJava(path, updated, level, fixOffset = offset).fix ?: continue
        if (fix.edits.any { it.endOffset >= boundary }) continue
        updated = applyReplacements(updated, fix.edits)
        fixes[offset] = fix
        boundary = fix.edits.minOf { it.startOffset }
    }
    return JavaFixBatch(updated, fixes)
}
