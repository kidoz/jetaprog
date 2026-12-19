package su.kidoz.jetaprog.plugins.cfamily

import su.kidoz.jetaprog.plugins.support.LspServerConfig
import java.io.File
import java.io.IOException

/**
 * One C or C++ source tree.
 *
 * @property root Directory for build commands and the clangd workspace.
 * @property database Directory containing the selected compilation database.
 */
public data class CFamilyProject(
    val root: String,
    val database: String?,
) {
    /** Use the same clangd arguments and SDK fallback for C and C++. */
    public fun serverConfig(): LspServerConfig {
        val options = ClangdOptions(compileCommandsDir = database, sysroot = sysroot)
        return LspServerConfig(
            name = ClangdCoordinator.SERVER_NAME,
            languageId = "c",
            command = options.command(),
            initializationOptions = options.initializationOptions(),
        )
    }

    public companion object {
        private const val CMAKE_BUILD = "build"
        private val buildFolders = listOf(CMAKE_BUILD, CFamilyBuildSupport.MESON_BUILD_DIR)
        private val projectDeclaration = Regex("""^\s*project\s*\(""", RegexOption.IGNORE_CASE)
        private val sysroot by lazy { ClangdOptions.detectMacosSysroot() }

        /** Files whose creation or deletion may change source ownership. */
        public val markers: Set<String> =
            setOf(
                CFamilyFiles.CMAKE_LISTS,
                CFamilyFiles.MESON_BUILD,
                CFamilyFiles.COMPILE_COMMANDS,
                "compile_flags.txt",
                ".clangd",
            )

        /** Select a project by walking only the document's ancestors inside the open folder. */
        public fun resolve(
            workspace: String,
            path: String,
        ): CFamilyProject {
            val base = File(workspace).absoluteFile.normalize()
            val file = File(path).absoluteFile.normalize()
            if (!file.toPath().startsWith(base.toPath())) return CFamilyProject(file.parent, null)
            val directory = file.parentFile
            val start =
                if (directory != base && directory.name in buildFolders &&
                    file.name == CFamilyFiles.COMPILE_COMMANDS
                ) {
                    directory.parentFile
                } else {
                    directory
                }
            val ancestors = generateSequence(start) { if (it == base) null else it.parentFile }
            var fallback: File? = null
            for (root in ancestors) {
                val database = databaseDirectory(root)
                if (database != null) return CFamilyProject(root.path, database)
                if (declaresProject(root)) return CFamilyProject(root.path, null)
                if (fallback == null && markers.any { root.resolve(it).isFile }) fallback = root
            }
            return CFamilyProject((fallback ?: base).path, null)
        }

        // CMake and Meson subdirectories often have their own build scripts. A project()
        // declaration separates an unconfigured nested build from its parent's database.
        private fun declaresProject(root: File): Boolean {
            val script =
                root.resolve(CFamilyFiles.CMAKE_LISTS).takeIf { it.isFile }
                    ?: root.resolve(CFamilyFiles.MESON_BUILD).takeIf { it.isFile }
                    ?: return false
            return try {
                script.useLines { lines -> lines.any(projectDeclaration::containsMatchIn) }
            } catch (_: IOException) {
                false
            }
        }

        internal fun databaseDirectory(root: File): String? {
            val folders =
                if (root.resolve(CFamilyFiles.MESON_BUILD).isFile &&
                    !root.resolve(CFamilyFiles.CMAKE_LISTS).isFile
                ) {
                    buildFolders.asReversed()
                } else {
                    buildFolders
                }
            for (name in folders) {
                val build = root.resolve(name)
                if (build.resolve(CFamilyFiles.COMPILE_COMMANDS).isFile) return build.path
            }
            return root.takeIf { it.resolve(CFamilyFiles.COMPILE_COMMANDS).isFile }?.path
        }
    }
}
