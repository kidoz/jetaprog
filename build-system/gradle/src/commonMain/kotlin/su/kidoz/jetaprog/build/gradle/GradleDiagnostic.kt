package su.kidoz.jetaprog.build.gradle

import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition

/**
 * A diagnostic (error/warning) from Gradle build output.
 */
public data class GradleDiagnostic(
    /** Severity of the diagnostic. */
    val severity: GradleDiagnosticSeverity,
    /** Path to the source file. */
    val filePath: String,
    /** Position in the file where the issue occurred. */
    val position: TextPosition,
    /** Diagnostic message. */
    val message: String,
    /** Error code if available (e.g., Kotlin compiler error code). */
    val code: String? = null,
)

/**
 * Severity level of a Gradle diagnostic.
 */
public enum class GradleDiagnosticSeverity {
    ERROR,
    WARNING,
    INFO,
}

/**
 * Parser for extracting diagnostics from Gradle/Kotlin compiler output.
 */
public object GradleDiagnosticsParser {
    // Kotlin compiler error pattern: e: file:///path/to/File.kt:10:5 message
    private val kotlinErrorPattern =
        Regex(
            """^([ew]):\s*(.+?):(\d+):(\d+):?\s+(.+)$""",
        )

    // Gradle task failure pattern: > Task :module:task FAILED
    private val taskFailedPattern =
        Regex(
            """^>\s*Task\s+([:A-Za-z0-9_.-]+)\s+FAILED$""",
        )

    /**
     * Parses a single line of Gradle output for diagnostics.
     */
    public fun parseLine(line: String): GradleDiagnostic? {
        if (!line.startsWith("e:") && !line.startsWith("w:")) return groovyError(line, null)
        kotlinErrorPattern.matchEntire(line)?.let { match ->
            val groups = match.groupValues
            val severity =
                when (groups[1]) {
                    "e" -> GradleDiagnosticSeverity.ERROR
                    "w" -> GradleDiagnosticSeverity.WARNING
                    else -> GradleDiagnosticSeverity.INFO
                }
            return GradleDiagnostic(
                severity = severity,
                filePath = diagnosticPath(groups[2]),
                position =
                    TextPosition(
                        line = groups[3].toIntOrNull()?.minus(1)?.coerceAtLeast(0) ?: 0,
                        column = groups[4].toIntOrNull()?.minus(1)?.coerceAtLeast(0) ?: 0,
                    ),
                message = groups[5],
            )
        }
        return null
    }

    private fun diagnosticPath(raw: String): String =
        try {
            raw.filePath()
        } catch (_: IllegalArgumentException) {
            raw.removePrefix("file://")
        }

    private val header = Regex("""(?i)(?:build file|settings file|initialization script|script) '(.+)' line: \d+""")
    private val groovyLocation = Regex("""(.+?)\s+@ line (\d+), column (\d+)\.?\s*""")
    private val groovyPrefix =
        Regex("""(?i)(?:build file|settings file|initialization script|script) '(.+)': \d+:\s*(.*)""")

    private fun groovyError(
        line: String,
        currentFile: String?,
    ): GradleDiagnostic? {
        if ("@ line " !in line) return null
        val match = groovyLocation.matchEntire(line.trim()) ?: return null
        val prefix = groovyPrefix.matchEntire(match.groupValues[1])
        val path = prefix?.groupValues?.get(1) ?: currentFile ?: return null
        val row = match.groupValues[2].toIntOrNull() ?: return null
        val column = match.groupValues[3].toIntOrNull() ?: return null
        return GradleDiagnostic(
            GradleDiagnosticSeverity.ERROR,
            diagnosticPath(path),
            TextPosition((row - 1).coerceAtLeast(0), (column - 1).coerceAtLeast(0)),
            prefix?.groupValues?.get(2) ?: match.groupValues[1],
        )
    }

    /** Per-build state for headers and repeated compiler messages across stdout and stderr. */
    public class Stream {
        private var file: String? = null
        private val seen = mutableSetOf<GradleDiagnostic>()

        /** Returns a new diagnostic when enough location information has arrived. */
        public fun accept(line: String): GradleDiagnostic? {
            val text = line.trim()
            if (text == "* Where:" || text == "* Try:") file = null
            header.matchEntire(text)?.let { file = it.groupValues[1] }
            val diagnostic = parseLine(text) ?: file?.let { groovyError(text, it) }
            return diagnostic?.takeIf(seen::add)
        }
    }

    /**
     * Parses multiple lines of output and extracts all diagnostics.
     */
    public fun parseOutput(output: List<String>): List<GradleDiagnostic> = output.mapNotNull(Stream()::accept)

    /**
     * Checks if a line indicates a task failure.
     */
    public fun isTaskFailure(line: String): Boolean = taskFailedPattern.matches(line.trim())

    /**
     * Extracts the failed task path from a line.
     */
    public fun extractFailedTask(line: String): String? =
        taskFailedPattern.matchEntire(line.trim())?.groupValues?.get(1)
}
