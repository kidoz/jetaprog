package su.kidoz.jetaprog.app.editorconfig

import su.kidoz.jetaprog.settings.editorconfig.EditorConfigFile
import su.kidoz.jetaprog.settings.editorconfig.EditorConfigParser
import su.kidoz.jetaprog.settings.editorconfig.ResolvedEditorConfig
import java.io.File

/** Resolves `.editorconfig` settings for source files with per-config relative path matching. */
internal class EditorConfigResolver(
    private val rootPath: String,
) {
    /** Resolve merged editorconfig properties for [path], closest config files taking precedence. */
    fun resolveForPath(path: String): ResolvedEditorConfig {
        val file = File(path).canonicalFile
        val configs = mutableListOf<Pair<File, EditorConfigFile>>()
        var dir = file.parentFile
        var depth = 0
        val rootCanonical = runCatching { File(rootPath).canonicalFile }.getOrNull()

        while (dir != null && depth < MAX_DEPTH) {
            val candidate = File(dir, ".editorconfig")
            if (candidate.isFile && candidate.length() in 1..200_000L) {
                val parsed = runCatching { EditorConfigParser.parse(candidate.readText()) }.getOrNull()
                if (parsed != null) {
                    configs += dir.canonicalFile to parsed
                    if (parsed.isRoot) break
                }
            }
            if (rootCanonical != null && dir.canonicalFile == rootCanonical) break
            dir = dir.parentFile
            depth++
        }

        val resolved =
            configs.map { (baseDir, config) ->
                val relative =
                    runCatching { file.relativeTo(baseDir).invariantSeparatorsPath }.getOrDefault(file.name)
                relative to EditorConfigParser.resolve(relative, listOf(config))
            }

        fun pick(selector: (ResolvedEditorConfig) -> Int?): Int? = resolved.firstNotNullOfOrNull { selector(it.second) }

        return ResolvedEditorConfig(
            indentStyle = resolved.firstNotNullOfOrNull { it.second.indentStyle },
            indentSize = pick { it.indentSize },
            tabWidth = pick { it.tabWidth },
            endOfLine = resolved.firstNotNullOfOrNull { it.second.endOfLine },
            charset = resolved.firstNotNullOfOrNull { it.second.charset },
            trimTrailingWhitespace = resolved.firstNotNullOfOrNull { it.second.trimTrailingWhitespace },
            insertFinalNewline = resolved.firstNotNullOfOrNull { it.second.insertFinalNewline },
            maxLineLength = pick { it.maxLineLength },
        )
    }

    private companion object {
        const val MAX_DEPTH = 24
    }
}

private val String.invariantSeparatorsPath: String get() = replace('\\', '/')
