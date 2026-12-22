package su.kidoz.jetaprog.plugins.python.lint

/** One parsed mypy diagnostic line (1-based line and column). */
internal data class MypyDiagnostic(
    val line: Int,
    val column: Int,
    val severity: String,
    val message: String,
    val code: String?,
)

internal object MypyOutputParser {
    private val lineRegex = Regex("""^.*:(\d+):(\d+):\s+(error|warning|note):\s+(.*)$""")
    private val codeSuffix = Regex("""\s*\[([a-zA-Z0-9_-]+)\]$""")

    fun parse(output: String): List<MypyDiagnostic> =
        output
            .lineSequence()
            .mapNotNull { raw ->
                val match = lineRegex.find(raw.trimEnd('\r')) ?: return@mapNotNull null
                val severity = match.groupValues[3]
                if (severity == "note") return@mapNotNull null
                val line = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                val col = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                if (line < 1 || col < 1) return@mapNotNull null
                val tail = match.groupValues[4]
                val codeMatch = codeSuffix.find(tail)
                val code = codeMatch?.groupValues?.get(1)
                val message = if (codeMatch != null) tail.removeRange(codeMatch.range).trim() else tail
                MypyDiagnostic(line, col, severity, message, code)
            }.toList()
}
