package su.kidoz.jetaprog.build.cargo

/** A rustc or Clippy diagnostic with a one-based primary source location. */
public data class RustDiagnostic(
    val severity: String,
    val code: String?,
    val message: String,
    val path: String,
    val line: Int,
    val column: Int,
)

/** One parser per stderr stream. Keep the original text available for the console. */
public class RustDiagnostics {
    private var heading: MatchResult? = null

    /** Match a rustc heading and its primary arrow, including Windows paths. */
    public fun accept(line: String): RustDiagnostic? {
        val text = ansi.replace(line, "")
        val previous = heading
        heading = header.matchEntire(text)
        if (previous == null) return null
        val (path, row, column) = location.matchEntire(text)?.destructured ?: return null
        val (severity, code, message) = previous.destructured
        return RustDiagnostic(
            severity,
            code.ifBlank { null },
            message,
            path,
            row.toIntOrNull()?.takeIf { it > 0 } ?: return null,
            column.toIntOrNull()?.takeIf { it > 0 } ?: return null,
        )
    }

    private companion object {
        val ansi = Regex("""\x1B\[[0-9;]*m""")
        val header = Regex("""(error|warning)(?:\[([^\]]+)])?: (.+)""")
        val location = Regex("""\s*-->\s+(.+):(\d+):(\d+)\s*""")
    }
}
