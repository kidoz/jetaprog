package su.kidoz.jetaprog.configuration.execution

import java.io.File

public object NativeExecutablePaths {
    public fun resolveMesonExecutable(
        workspacePath: String,
        buildDirectory: String,
        executable: String,
        executablePath: String? = null,
    ): String {
        executablePath?.takeIf { it.isNotBlank() }?.let { explicit ->
            val file = File(explicit)
            return (if (file.isAbsolute) file else File(workspacePath, explicit)).path
        }
        val buildDir = File(buildDirectory).let { if (it.isAbsolute) it else File(workspacePath, buildDirectory) }
        val names = executableCandidates(executable)
        val direct = names.map { File(buildDir, it) }.firstOrNull { it.isFile }
        if (direct != null) return direct.absolutePath
        if (buildDir.isDirectory) {
            val matches =
                buildDir
                    .walkTopDown()
                    .maxDepth(6)
                    .onEnter { dir -> dir.name != "meson-private" && dir.name != "meson-info" }
                    .filter { it.isFile && it.name in names }
                    .toList()
            matches.minByOrNull { it.absolutePath.length }?.let { return it.absolutePath }
        }
        return File(buildDir, names.first()).absolutePath
    }

    public fun isNinjaAvailable(): Boolean {
        val windows = System.getProperty("os.name").orEmpty().startsWith("win", ignoreCase = true)
        val name = if (windows) "ninja.exe" else "ninja"
        return System
            .getenv("PATH")
            .orEmpty()
            .split(File.pathSeparatorChar)
            .filter { it.isNotBlank() }
            .any { dir -> File(dir, name).isFile }
    }

    public fun executableCandidates(name: String): List<String> {
        if (File(name).extension.isNotEmpty()) return listOf(name)
        val windows = System.getProperty("os.name").orEmpty().startsWith("win", ignoreCase = true)
        return if (windows) listOf("$name.exe", name) else listOf(name)
    }
}

public data class CompilerDiagnostic(
    val filePath: String,
    val line: Int,
    val column: Int?,
    val severity: String,
    val message: String,
)

public object CompilerDiagnosticParser {
    private val clangStyle =
        Regex("""^\s*(.+?):(\d+)(?::(\d+))?:\s*(fatal error|error|warning|note):\s*(.+)$""")
    private val msvcStyle =
        Regex("""^\s*(.+?)\((\d+)(?:,\d+)?\)\s*:\s*(fatal error|error|warning|note)\s+[A-Za-z0-9]+:\s*(.+)$""")

    public fun parse(
        line: String,
        baseDirectory: String,
    ): CompilerDiagnostic? {
        val match = clangStyle.matchEntire(line)
        val path: String
        val row: Int?
        val col: Int?
        val kind: String
        val text: String
        if (match != null) {
            path = match.groupValues[1]
            row = match.groupValues[2].toIntOrNull()
            col = match.groupValues[3].toIntOrNull()
            kind = match.groupValues[4]
            text = match.groupValues[5]
        } else {
            val msvc = msvcStyle.matchEntire(line) ?: return null
            path = msvc.groupValues[1]
            row = msvc.groupValues[2].toIntOrNull()
            col = null
            kind = msvc.groupValues[3]
            text = msvc.groupValues[4]
        }
        val rowNumber = row ?: return null
        if (path.startsWith("<") || path.startsWith("CMake")) return null
        val file = File(path)
        val resolved = (if (file.isAbsolute) file else File(baseDirectory, path)).normalize().absolutePath
        val severity =
            when {
                kind.endsWith("error") -> "error"
                kind == "warning" -> "warning"
                else -> "note"
            }
        return CompilerDiagnostic(resolved, rowNumber, col, severity, text)
    }
}
