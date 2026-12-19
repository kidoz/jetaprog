package su.kidoz.jetaprog.plugins.go

import su.kidoz.jetaprog.build.go.GoWorkParser
import java.io.File
import java.io.IOException

/**
 * Directories for Go tools operating on a single document.
 *
 * @property directory Nearest module or the fallback folder for an unowned file.
 * @property workspaceFile The go.work file that includes this module, if any.
 */
public data class GoRoots(
    val directory: String,
    val workspaceFile: String?,
) {
    /** Members of a workspace share one gopls process. */
    public val serverRoot: String get() = workspaceFile?.let { File(it).parent } ?: directory

    /** Prevent Go from attaching an independent module to an unrelated ancestor workspace. */
    public val goWork: String get() = workspaceFile ?: "off"

    public companion object {
        /** Resolve the nearest module and applicable workspace without starting a Go process. */
        public fun resolve(
            workspace: String,
            path: String,
            goWork: String? = System.getenv("GOWORK"),
        ): GoRoots {
            val base = File(workspace).absoluteFile.normalize()
            val file = File(path).absoluteFile.normalize()
            if (!file.toPath().startsWith(base.toPath())) return GoRoots(file.parent, null)
            val ancestors = generateSequence(file.parentFile) { if (it == base) null else it.parentFile }
            val module = ancestors.firstOrNull { it.resolve("go.mod").isFile }
            val work =
                when (goWork) {
                    "off" -> null
                    null, "", "auto" -> ancestors.map { it.resolve("go.work") }.firstOrNull(File::isFile)
                    else -> File(goWork).normalize().takeIf { it.toPath().startsWith(base.toPath()) && it.isFile }
                }
            return when {
                work != null && file == work -> GoRoots(work.parent, work.path)
                work != null && module != null && includes(work, module) -> GoRoots(module.path, work.path)
                else -> GoRoots(module?.path ?: base.path, null)
            }
        }

        private fun includes(
            work: File,
            module: File,
        ): Boolean =
            try {
                GoWorkParser.parse(work.readText()).use.any { work.parentFile.resolve(it).normalize() == module }
            } catch (_: IOException) {
                false
            }
    }
}
