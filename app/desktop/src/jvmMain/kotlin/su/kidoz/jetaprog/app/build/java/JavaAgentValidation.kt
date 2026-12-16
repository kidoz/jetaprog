package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.quickfix.applyReplacements
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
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

/** A full-file syntax and platform API check. Only actual incompatibilities need a review action. */
internal data class JavaAgentValidation(
    val summary: String,
    val incompatible: Boolean = false,
    /** Only populated for an explicit fix request on this exact source buffer. */
    val fix: QuickFix? = null,
    /** Visible findings for which review can request a rewrite, keyed by source offset. */
    val fixLocations: Map<Int, String> = emptyMap(),
) {
    val warning: String? get() = summary.takeIf { incompatible }
}

/** Inspect bounded in-memory source without loading project code or executing the build. */
internal suspend fun validateAgentJava(
    path: String,
    source: String,
    level: LanguageLevel?,
    fixOffset: Int? = null,
): JavaAgentValidation {
    if (level == null || (level.version.toIntOrNull() ?: 0) <= 0) {
        return JavaAgentValidation("Java compatibility unchecked. The build language level is unknown.")
    }
    if (level.stale) return JavaAgentValidation("Java compatibility unchecked. Refresh the stale build model.")
    if (source.length > MAX_JAVA_REVIEW_CHARS) {
        return JavaAgentValidation("Java compatibility unchecked. File too large.")
    }
    return withContext(validationDispatcher) {
        if (ToolProvider.getSystemJavaCompiler() == null) {
            return@withContext JavaAgentValidation("Java compatibility unchecked. The JDK compiler is unavailable.")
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
            val report = renderValidation(level, source, syntax, apis)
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
            JavaAgentValidation("Java compatibility unchecked. The parser could not inspect this file.")
        }
    }
}

private fun renderValidation(
    level: LanguageLevel,
    source: String,
    syntax: List<JavaLevelIssue>,
    apis: JavaApiReport,
): JavaAgentValidation {
    val api = level.platformApi
    val version = level.version.toInt()
    val syntaxFindings =
        syntax.map { (range, feature) ->
            val preview = if (feature.available(version, true)) " or Java $version preview" else ""
            range to "${feature.title} · Java ${feature.since}+$preview"
        }
    val apiFindings =
        apis.issues.map { (range, symbol) ->
            range to "$symbol unavailable in the Java ${requireNotNull(api).release} API"
        }
    val findings = syntaxFindings + apiFindings
    val fixLocations = mutableMapOf<Int, String>()
    val summary =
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
            } else {
                var line = 1
                var lineStart = 0
                for ((range, message) in findings.sortedBy { it.first.startOffset }.take(MAX_JAVA_FINDINGS)) {
                    var newline = source.indexOf('\n', lineStart)
                    while (newline in lineStart until range.startOffset) {
                        line++
                        lineStart = newline + 1
                        newline = source.indexOf('\n', lineStart)
                    }
                    val column = range.startOffset - lineStart + 1
                    if (syntax.any { it.range == range && it.fix != null } || apis.issues.any { it.range == range }) {
                        fixLocations[range.startOffset] = "$line:$column"
                    }
                    append("\n$line:$column  $message")
                }
                if (findings.size > MAX_JAVA_FINDINGS) append("\n${findings.size - MAX_JAVA_FINDINGS} more findings")
            }
        }
    return JavaAgentValidation(summary, incompatible = findings.isNotEmpty(), fixLocations = fixLocations)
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
