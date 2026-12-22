package su.kidoz.jetaprog.configuration

import java.io.File

/**
 * Minimal dotenv parser compatible with common `.env` files.
 *
 * Supports comments, `export KEY=value`, single-quoted literal values,
 * double-quoted values with standard escapes, and inline `#` comments on
 * unquoted values. Later assignments win over earlier ones.
 */
public object DotEnv {
    /**
     * Parses dotenv text into an ordered key/value map.
     */
    public fun parse(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            val trimmed = line.trimStart()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
            val body =
                if (trimmed.startsWith("export ") || trimmed.startsWith("export\t")) {
                    trimmed.substringAfter(' ').trimStart()
                } else {
                    trimmed
                }
            val eq = body.indexOf('=')
            if (eq <= 0) continue
            val key = body.substring(0, eq).trim()
            if (!KEY_REGEX.matches(key)) continue
            val rawValue = body.substring(eq + 1).trim()
            result[key] = parseValue(rawValue)
        }
        return result
    }

    /**
     * Reads a dotenv file, returning an empty map when it cannot be read.
     */
    public fun readFile(file: File): Map<String, String> =
        if (file.isFile) runCatching { parse(file.readText()) }.getOrDefault(emptyMap()) else emptyMap()

    /**
     * Resolves the dotenv file for a Python run or debug launch and merges its
     * variables with explicit [settings.environment]. Explicit variables win.
     *
     * When [ConfigurationSettings.Python.envFile] is null, `.env` in the working
     * directory is used if present, otherwise `.env` in [projectRoot].
     */
    public fun mergedEnvironment(
        settings: ConfigurationSettings.Python,
        projectRoot: String?,
    ): Map<String, String> {
        val workingDir = settings.workingDirectory?.takeIf { it.isNotBlank() }?.let(::File)
        val explicit = settings.envFile?.takeIf { it.isNotBlank() }
        val envFile: File? =
            when {
                explicit != null -> {
                    val f = File(explicit)
                    val base: File = workingDir ?: projectRoot?.let(::File) ?: File(".")
                    if (f.isAbsolute) f else File(base, explicit)
                }

                workingDir != null && File(workingDir, ".env").isFile -> {
                    File(workingDir, ".env")
                }

                projectRoot != null && File(projectRoot, ".env").isFile -> {
                    File(projectRoot, ".env")
                }

                else -> {
                    null
                }
            }
        val dotEnvVars = envFile?.let(::readFile).orEmpty()
        if (dotEnvVars.isEmpty()) return settings.environment
        return dotEnvVars + settings.environment
    }

    private fun parseValue(raw: String): String {
        if (raw.isEmpty()) return ""
        return when (raw.first()) {
            '\'' -> {
                val end = raw.indexOf('\'', 1)
                if (end > 0) raw.substring(1, end) else raw.substring(1)
            }

            '"' -> {
                var end = -1
                var p = 1
                while (p < raw.length) {
                    if (raw[p] == '\\' && p + 1 < raw.length) {
                        p += 2
                        continue
                    }
                    if (raw[p] == '"') {
                        end = p
                        break
                    }
                    p++
                }
                val inner = if (end > 0) raw.substring(1, end) else raw.substring(1)
                unescapeDoubleQuoted(inner)
            }

            else -> {
                val comment = INLINE_COMMENT_REGEX.find(raw)?.range?.first ?: raw.length
                raw.substring(0, comment).trimEnd()
            }
        }
    }

    private fun unescapeDoubleQuoted(value: String): String {
        if ('\\' !in value) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    '"' -> out.append('"')
                    '\\' -> out.append('\\')
                    else -> out.append('\\').append(value[i + 1])
                }
                i += 2
            } else {
                out.append(value[i])
                i++
            }
        }
        return out.toString()
    }

    private val KEY_REGEX = Regex("""[A-Za-z_][A-Za-z0-9_.]*""")
    private val INLINE_COMMENT_REGEX = Regex("""\s+#""")
}
