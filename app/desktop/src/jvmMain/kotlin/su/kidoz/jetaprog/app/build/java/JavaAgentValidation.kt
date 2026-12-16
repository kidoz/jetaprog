package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.java.JavaLevelIssue
import su.kidoz.jetaprog.plugins.java.unsupportedJavaFeatures
import java.io.File
import javax.tools.ToolProvider

private const val MAX_FINDINGS = 5
private val validationDispatcher = Dispatchers.Default.limitedParallelism(2)
internal const val MAX_JAVA_REVIEW_CHARS = 512 * 1024

/** Agent compatibility follows the compiler, including when a native editor override is active. */
internal fun JavaLevels.buildLevelFor(path: String): LanguageLevel? = forFile(path)?.effective(emptyMap())

/** A full-file syntax check. Only actual incompatibilities need a review action. */
internal data class JavaAgentValidation(
    val summary: String,
    val incompatible: Boolean = false,
) {
    val warning: String? get() = summary.takeIf { incompatible }
}

/** Inspect bounded in-memory source without loading project code or executing the build. */
internal suspend fun validateAgentJava(
    path: String,
    source: String,
    level: LanguageLevel?,
): JavaAgentValidation {
    if (level == null || (level.version.toIntOrNull() ?: 0) <= 0) {
        return JavaAgentValidation("Java syntax unchecked. The build language level is unknown.")
    }
    if (level.stale) return JavaAgentValidation("Java syntax unchecked. Refresh the stale build model.")
    if (source.length > MAX_JAVA_REVIEW_CHARS) return JavaAgentValidation("Java syntax unchecked. File too large.")
    return withContext(validationDispatcher) {
        if (ToolProvider.getSystemJavaCompiler() == null) {
            return@withContext JavaAgentValidation("Java syntax unchecked. The JDK compiler is unavailable.")
        }
        try {
            val findings = unsupportedJavaFeatures(source, level, File(path).name == "module-info.java")
            renderValidation(level, source, findings)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            JavaAgentValidation("Java syntax unchecked. The parser could not inspect this file.")
        }
    }
}

private fun renderValidation(
    level: LanguageLevel,
    source: String,
    findings: List<JavaLevelIssue>,
): JavaAgentValidation {
    val summary =
        buildString {
            append("Java ${level.version}")
            if (level.preview) append(" preview")
            if (level.estimated) append(" (estimated)")
            append(" · ${level.sourceSet.javaContextLabel()} · full file")
            if (findings.isEmpty()) {
                append(
                    "\nNo unsupported syntax detected among the checked features. Compilation and APIs were not checked.",
                )
            } else {
                var line = 1
                var lineStart = 0
                for ((range, feature) in findings.sortedBy { it.range.startOffset }.take(MAX_FINDINGS)) {
                    var newline = source.indexOf('\n', lineStart)
                    while (newline in lineStart until range.startOffset) {
                        line++
                        lineStart = newline + 1
                        newline = source.indexOf('\n', lineStart)
                    }
                    val column = range.startOffset - lineStart + 1
                    append("\n$line:$column  ${feature.title} · Java ${feature.since}+")
                    if (feature.available(level.version.toInt(), true)) append(" or Java ${level.version} preview")
                }
                if (findings.size > MAX_FINDINGS) append("\n${findings.size - MAX_FINDINGS} more findings")
            }
        }
    return JavaAgentValidation(summary, incompatible = findings.isNotEmpty())
}
