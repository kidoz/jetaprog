package su.kidoz.jetaprog.plugins.cfamily

import su.kidoz.jetaprog.build.cmake.CMakePresetLoader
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
    val toolOptions: CFamilyToolOptions = CFamilyToolOptions(),
) {
    /** Use the same clangd arguments and SDK fallback for C and C++. */
    public fun serverConfig(): LspServerConfig {
        val options =
            ClangdOptions(
                executable = toolOptions.clangdExecutable,
                compileCommandsDir = database,
                clangTidy = toolOptions.clangTidy,
                sysroot = sysroot,
                queryDriver = toolOptions.queryDriver.ifBlank { null },
                argumentPlaceholders = toolOptions.argumentPlaceholders,
                headerInsertion = toolOptions.headerInsertion,
                modulesSupport = toolOptions.modulesSupport,
                fileStatus = toolOptions.fileStatus,
                extraArguments = toolOptions.clangdArguments,
            )
        return LspServerConfig(
            name = ClangdCoordinator.SERVER_NAME,
            languageId = "c",
            languageIds = listOf("c", "cpp"),
            workingDirectory = root,
            command = options.command(),
            initializationOptions = options.initializationOptions(),
            languageIdOverrides = LANGUAGE_ID_OVERRIDES,
            clangdExtensions = true,
        )
    }

    public companion object {
        private const val CMAKE_BUILD = "build"
        private val buildFolders = listOf(CMAKE_BUILD, CFamilyBuildSupport.MESON_BUILD_DIR)
        private val projectDeclaration = Regex("""^\s*project\s*\(""", RegexOption.IGNORE_CASE)
        private val sysroot by lazy { ClangdOptions.detectMacosSysroot() }

        private val LANGUAGE_ID_OVERRIDES: Map<String, String> =
            buildMap {
                put("m", "objective-c")
                put("mm", "objective-cpp")
                for (extension in listOf(
                    "hpp",
                    "hh",
                    "hxx",
                    "h++",
                    "inl",
                    "ipp",
                    "tpp",
                    "cppm",
                    "ixx",
                    "ccm",
                    "cxxm",
                )) {
                    put(extension, "cpp")
                }
            }

        /** Files whose creation or deletion may change source ownership. */
        public val markers: Set<String> =
            setOf(
                CFamilyFiles.CMAKE_LISTS,
                CFamilyFiles.MESON_BUILD,
                CFamilyFiles.COMPILE_COMMANDS,
                "CMakePresets.json",
                "CMakeUserPresets.json",
                "compile_flags.txt",
                ".clangd",
                "conanfile.py",
                "conanfile.txt",
                "vcpkg.json",
            )

        /** Select a project by walking only the document's ancestors inside the open folder. */
        public fun resolve(
            workspace: String,
            path: String,
            toolOptions: CFamilyToolOptions = CFamilyToolOptions(),
        ): CFamilyProject {
            val base = File(workspace).absoluteFile.normalize()
            val file = File(path).absoluteFile.normalize()
            val parent = file.parentFile
            if (parent == null || !file.toPath().startsWith(base.toPath())) {
                return CFamilyProject(file.parent ?: base.path, null, toolOptions)
            }
            val directory = parent
            val buildAncestor = enclosingBuildDirectory(directory, base)
            if (buildAncestor != null) {
                val sourceRoot = sourceRootForBuildDir(buildAncestor)?.let { File(it).absoluteFile.normalize() }
                if (sourceRoot == null || sourceRoot.toPath().startsWith(base.toPath())) {
                    return CFamilyProject((sourceRoot ?: buildAncestor).path, buildAncestor.path, toolOptions)
                }
            }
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
                val database = databaseDirectory(root, toolOptions)
                if (database != null) return CFamilyProject(root.path, database, toolOptions)
                if (declaresProject(root)) return CFamilyProject(root.path, null, toolOptions)
                if (fallback == null && markers.any { root.resolve(it).isFile }) fallback = root
            }
            return CFamilyProject((fallback ?: base).path, null, toolOptions)
        }

        private fun enclosingBuildDirectory(
            start: File,
            base: File,
        ): File? {
            for (dir in generateSequence(start) { if (it == base) null else it.parentFile }) {
                if (!dir.resolve(CFamilyFiles.COMPILE_COMMANDS).isFile) continue
                val cache = dir.resolve("CMakeCache.txt").isFile
                val meson = dir.resolve("meson-private/coredata.dat").isFile
                if (cache || meson) return dir
            }
            return null
        }

        internal fun sourceRootForBuildDir(buildDir: File): String? {
            val cache = File(buildDir, "CMakeCache.txt")
            if (!cache.isFile) return null
            return runCatching {
                cache.useLines { lines ->
                    lines.firstNotNullOfOrNull { line ->
                        line.removePrefix("CMAKE_HOME_DIRECTORY:INTERNAL=").takeIf {
                            it.length != line.length && it.isNotBlank()
                        }
                    }
                }
            }.getOrNull()
        }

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

        internal fun databaseDirectory(
            root: File,
            toolOptions: CFamilyToolOptions = CFamilyToolOptions(),
        ): String? {
            val isMesonOnly =
                root.resolve(CFamilyFiles.MESON_BUILD).isFile && !root.resolve(CFamilyFiles.CMAKE_LISTS).isFile
            val orderedNames = if (isMesonOnly) buildFolders.asReversed() else buildFolders
            val candidates = linkedSetOf<File>()
            orderedNames.forEach { name -> candidates.add(root.resolve(name)) }

            val catalog = runCatching { CMakePresetLoader.load(root) }.getOrNull()
            val presets =
                catalog
                    ?.let { loaded ->
                        loaded.availableConfigurePresets.mapNotNull { preset ->
                            runCatching { loaded.configureBinaryDir(preset, root.path) }.getOrNull()
                        }
                    }.orEmpty()
            presets.forEach { path -> candidates.add(File(path)) }

            if (toolOptions.cmakePreset.isNotBlank()) {
                val explicitDir =
                    catalog
                        ?.resolveConfigure(toolOptions.cmakePreset)
                        ?.let { preset ->
                            runCatching { File(catalog.configureBinaryDir(preset, root.path)) }.getOrNull()
                        }
                if (explicitDir != null && File(explicitDir, CFamilyFiles.COMPILE_COMMANDS).isFile &&
                    ownsDatabase(root, explicitDir)
                ) {
                    return explicitDir.path
                }
            }

            val found =
                candidates.filter { dir -> File(dir, CFamilyFiles.COMPILE_COMMANDS).isFile && ownsDatabase(root, dir) }

            val extraSorted =
                findNestedDatabaseDirs(root)
                    .filter { dir -> ownsDatabase(root, dir) && dir !in found }
                    .sortedByDescending { File(it, CFamilyFiles.COMPILE_COMMANDS).lastModified() }
            return (found + extraSorted).firstOrNull()?.path
                ?: root.takeIf { it.resolve(CFamilyFiles.COMPILE_COMMANDS).isFile }?.path
        }

        private fun ownsDatabase(
            root: File,
            dir: File,
        ): Boolean {
            val sourceRoot = sourceRootForBuildDir(dir) ?: return true
            return File(sourceRoot).absoluteFile.normalize() == root.absoluteFile.normalize()
        }

        private fun findNestedDatabaseDirs(root: File): List<File> {
            if (!root.isDirectory) return emptyList()
            val results = mutableListOf<File>()
            var visited = 0
            val queue = ArrayDeque<Pair<File, Int>>()
            queue.add(root to 0)
            while (queue.isNotEmpty() && visited < 300) {
                val (dir, depth) = queue.removeFirst()
                visited++
                if (depth > 0 && File(dir, CFamilyFiles.COMPILE_COMMANDS).isFile) results.add(dir)
                if (depth >= 3) continue
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (!child.isDirectory) continue
                    if (child.name in
                        setOf(".git", ".hg", ".svn", ".gradle", ".idea", "node_modules", "CMakeFiles", "meson-private")
                    ) {
                        continue
                    }
                    queue.add(child to depth + 1)
                }
            }
            return results
        }
    }
}
