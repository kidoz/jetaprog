package su.kidoz.jetaprog.plugins.cfamily

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import su.kidoz.jetaprog.build.cmake.CMakeCacheKeys
import su.kidoz.jetaprog.build.cmake.CMakeOutput
import su.kidoz.jetaprog.build.cmake.CMakePresetLoader
import su.kidoz.jetaprog.build.cmake.CMakeProject
import su.kidoz.jetaprog.build.cmake.CMakeRunner
import su.kidoz.jetaprog.build.cmake.CTestOutcome
import su.kidoz.jetaprog.build.cmake.DiagnosticSeverity
import su.kidoz.jetaprog.build.cmake.JvmCMakeRunner
import su.kidoz.jetaprog.build.meson.JvmMesonRunner
import su.kidoz.jetaprog.build.meson.MesonOptions
import su.kidoz.jetaprog.build.meson.MesonOutput
import su.kidoz.jetaprog.build.meson.MesonProject
import su.kidoz.jetaprog.build.meson.MesonRunner
import su.kidoz.jetaprog.platform.process.CommandResolver
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.WorkspaceService
import java.io.File

/** Build diagnostic surfaced to the Problems view. */
public data class CFamilyBuildDiagnostic(
    val severity: String,
    val message: String,
    val file: String?,
    val line: Int?,
    val column: Int?,
)

/**
 * Build system integration shared by the C and C++ plugins.
 *
 * Detects CMake or Meson and exposes configure/build/test/clean/install over the
 * detected project. Project-owned language standards are respected unless
 * `overrideProjectStandards` is explicitly enabled.
 */
public class CFamilyBuildSupport private constructor(
    private val workspacePath: String,
    private val options: CFamilyToolOptions,
    private val initialCMake: CMakePair?,
    private val meson: MesonPair?,
    private val processExecutor: ProcessExecutor,
    private val onDiagnostic: (CFamilyBuildDiagnostic) -> Unit,
) {
    private data class CMakePair(
        val runner: CMakeRunner,
        val project: CMakeProject,
    )

    private data class MesonPair(
        val runner: MesonRunner,
        val project: MesonProject,
    )

    @Volatile
    private var activeCMake: CMakePair? = initialCMake

    /** The build system detected for this workspace. */
    public val kind: Kind
        get() =
            when {
                activeCMake != null -> Kind.CMAKE
                meson != null -> Kind.MESON
                else -> Kind.NONE
            }

    public enum class Kind {
        CMAKE,
        MESON,
        NONE,
    }

    /** Directory containing the selected `compile_commands.json`, if present. */
    public fun compileCommandsDirectory(): String? =
        activeCMake?.let { runnerDir(it) }
            ?: CFamilyProject.databaseDirectory(File(workspacePath), options)

    private fun runnerDir(pair: CMakePair): String? {
        val candidate = File(pair.project.buildDir)
        val dir = if (candidate.isAbsolute) candidate else File(pair.project.rootPath, pair.project.buildDir)
        return if (File(dir, CFamilyFiles.COMPILE_COMMANDS).isFile) dir.absolutePath else null
    }

    /** Configures the build directory (or preset) and enables compilation database export. */
    public suspend fun configure(preset: String? = null): String =
        when {
            hasCMakeFile() -> {
                val pair = selectCMakePair(preset)
                activeCMake = pair
                collectCMake(baseDir(pair.project)) { pair.runner.configure(pair.project) }
            }

            meson != null -> {
                val buildDir = File(meson.project.rootPath, meson.project.buildDir)
                val configured = File(buildDir, "meson-private/coredata.dat").isDirectory
                collectMeson { meson.runner.setup(meson.project, reconfigure = configured) }
            }

            else -> {
                NO_BUILD_SYSTEM
            }
        }

    /** Builds the project, optionally overriding the preset for this invocation. */
    public suspend fun build(
        targets: List<String> = emptyList(),
        preset: String? = null,
        parallel: Int? = null,
    ): String {
        val cmakePair = activeCMake
        if (cmakePair != null) {
            val pair = if (preset != null) selectCMakePair(preset) else cmakePair
            activeCMake = pair
            return collectCMake(
                baseDir(pair.project),
            ) { pair.runner.build(pair.project, targets = targets, parallel = parallel) }
        }
        return when {
            meson != null -> collectMeson { meson.runner.compile(meson.project, targets = targets) }
            else -> NO_BUILD_SYSTEM
        }
    }

    public suspend fun test(
        filter: String? = null,
        preset: String? = null,
    ): String =
        when {
            activeCMake != null -> {
                val pair = if (preset != null) selectCMakePair(preset) else activeCMake!!
                activeCMake = pair
                collectCMake(baseDir(pair.project)) { pair.runner.test(pair.project, filter = filter) }
            }

            meson != null -> {
                collectMeson { meson.runner.test(meson.project, args = listOfNotNull(filter)) }
            }

            else -> {
                NO_BUILD_SYSTEM
            }
        }

    public suspend fun clean(): String =
        when {
            activeCMake != null -> {
                collectCMake(baseDir(activeCMake!!.project)) {
                    activeCMake!!.runner.clean(activeCMake!!.project)
                }
            }

            meson != null -> {
                collectMeson { meson.runner.clean(meson.project) }
            }

            else -> {
                NO_BUILD_SYSTEM
            }
        }

    /** Installs the project. [prefix] sets the install prefix, never a packaging `DESTDIR`. */
    public suspend fun install(prefix: String? = null): String =
        when {
            activeCMake != null -> {
                collectCMake(baseDir(activeCMake!!.project)) {
                    activeCMake!!.runner.install(activeCMake!!.project, prefix = prefix)
                }
            }

            meson != null -> {
                collectMeson { meson.runner.installWithPrefix(meson.project, prefix = prefix) }
            }

            else -> {
                NO_BUILD_SYSTEM
            }
        }

    /** Runs `conan install` for CMake dependency integration and refreshes preset state. */
    public suspend fun conanInstall(
        buildType: String = "Debug",
        buildMissing: Boolean = true,
    ): String {
        if (!File(workspacePath, "conanfile.py").isFile && !File(workspacePath, "conanfile.txt").isFile) {
            return "No conanfile.py or conanfile.txt found in $workspacePath."
        }
        val conan = CommandResolver.find("conan") ?: return "Conan was not found on PATH."
        val args =
            buildList {
                add(conan)
                add("install")
                add(".")
                add("-s")
                add("build_type=$buildType")
                if (buildMissing) add("--build=missing")
            }
        val result =
            processExecutor
                .executeRaw(ProcessConfig(args, workingDirectory = workspacePath, timeoutMillis = 1_800_000))
                .getOrElse { return "Failed to run conan: ${it.message}" }
        if (hasCMakeFile()) {
            activeCMake = buildCMakePair(workspacePath, options.cmakePreset.ifBlank { null }, options, processExecutor)
        }
        val output = listOf(result.stdout, result.stderr).filter { it.isNotBlank() }.joinToString("\n")
        return buildString {
            append(output)
            if (output.isNotEmpty()) append('\n')
            append(
                if (result.exitCode ==
                    0
                ) {
                    "Conan install succeeded. Generated presets are now discoverable."
                } else {
                    "Conan install failed (exit ${result.exitCode})."
                },
            )
        }
    }

    /** Captures a Make build with Bear or intercept-build so clangd gets a compilation database. */
    public suspend fun captureMakeCompilationDatabase(targets: List<String> = emptyList()): String {
        val make =
            CommandResolver.find("make") ?: CommandResolver.find("gmake")
                ?: return "GNU Make was not found on PATH."
        val bear = CommandResolver.find("bear")
        val intercept = CommandResolver.find("intercept-build")
        val args =
            when {
                bear != null -> {
                    listOf(bear, "--", make) + targets
                }

                intercept != null -> {
                    listOf(intercept, make) + targets
                }

                else -> {
                    return "Neither Bear nor intercept-build was found on PATH. " +
                        "Install Bear (brew/apt install bear) or compiledb, then run make and re-run this command."
                }
            }
        val result =
            processExecutor
                .executeRaw(ProcessConfig(args, workingDirectory = workspacePath, timeoutMillis = 1_800_000))
                .getOrElse { return "Failed to capture compilation database: ${it.message}" }
        val dir = File(workspacePath, CFamilyFiles.COMPILE_COMMANDS).absolutePath
        val suffix =
            if (result.exitCode == 0) {
                "\nCompilation database available at $dir."
            } else {
                "\nMake failed (exit ${result.exitCode}); see compiler output above."
            }
        return (result.stdout + result.stderr).trim() + suffix
    }

    public fun cancel() {
        activeCMake?.runner?.cancel()
        meson?.runner?.cancel()
    }

    private fun hasCMakeFile(): Boolean = File(workspacePath, CFamilyFiles.CMAKE_LISTS).isFile

    private fun selectCMakePair(presetOverride: String?): CMakePair {
        val presetName = presetOverride?.takeIf { it.isNotBlank() } ?: options.cmakePreset.takeIf { it.isNotBlank() }
        val existing = activeCMake
        if (presetName == null && existing != null) {
            return if (existing.project.preset != null) {
                existing.copy(project = existing.project.copy(preset = null, buildPreset = null, testPreset = null))
            } else {
                existing
            }
        }
        return buildCMakePair(workspacePath, presetName, options, processExecutor)
    }

    private fun baseDir(project: CMakeProject): String {
        val dir = File(project.buildDir)
        return (if (dir.isAbsolute) dir else File(project.rootPath, project.buildDir)).absolutePath
    }

    private suspend fun collectCMake(
        baseDir: String,
        command: suspend () -> Result<Flow<CMakeOutput>>,
    ): String =
        command().fold(
            onSuccess = { flow ->
                val items = flow.toList()
                for (item in items.filterIsInstance<CMakeOutput.Diagnostic>()) {
                    val file =
                        item.file?.let { path ->
                            val f = File(path)
                            (if (f.isAbsolute) f else File(baseDir, path)).normalize().path
                        }
                    onDiagnostic(
                        CFamilyBuildDiagnostic(
                            severity = item.severity.name.lowercase(),
                            message = item.message,
                            file = file,
                            line = item.line,
                            column = item.column,
                        ),
                    )
                }
                items.joinToString("\n") { format(it) }
            },
            onFailure = { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                "Command failed: ${error.message}"
            },
        )

    private suspend fun collectMeson(command: suspend () -> Result<Flow<MesonOutput>>): String =
        command().fold(
            onSuccess = { flow ->
                val items = flow.toList()
                for (item in items) {
                    val raw =
                        when (item) {
                            is MesonOutput.Stdout -> item.line
                            is MesonOutput.Stderr -> item.line
                            else -> null
                        }
                    raw?.let { line -> parseDiagnosticLine(line)?.let(onDiagnostic) }
                }
                items.joinToString("\n") { format(it) }
            },
            onFailure = { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                "Command failed: ${error.message}"
            },
        )

    private fun parseDiagnosticLine(line: String): CFamilyBuildDiagnostic? {
        val match = DIAGNOSTIC_PATTERN.matchEntire(line.trim()) ?: return null
        return CFamilyBuildDiagnostic(
            severity = match.groupValues[4].let { if (it.endsWith("error")) "error" else it },
            message = match.groupValues[5],
            file = match.groupValues[1],
            line = match.groupValues[2].toIntOrNull(),
            column = match.groupValues[3].toIntOrNull(),
        )
    }

    private fun format(output: CMakeOutput): String =
        when (output) {
            is CMakeOutput.Stdout -> output.line
            is CMakeOutput.Stderr -> "[stderr] ${output.line}"
            is CMakeOutput.CommandStarted -> "Running: ${output.command} ${output.args.joinToString(" ")}"
            is CMakeOutput.ConfigureProgress -> "-- ${output.message}"
            is CMakeOutput.BuildProgress -> "[${output.percent}%] ${output.message}"
            is CMakeOutput.Compiling -> "Compiling ${output.target}"
            is CMakeOutput.Linking -> "Linking ${output.target}"
            is CMakeOutput.Diagnostic -> formatDiagnostic(output)
            is CMakeOutput.TestStarted -> "Running test: ${output.testName}"
            is CMakeOutput.TestCompleted -> formatTestResult(output)
            is CMakeOutput.TestSummary -> formatTestSummary(output)
            is CMakeOutput.CommandFinished -> formatCommandFinished(output)
        }

    private fun formatTestSummary(output: CMakeOutput.TestSummary): String =
        "test result: ${output.passed} passed; ${output.failed} failed; ${output.total} total"

    private fun formatCommandFinished(output: CMakeOutput.CommandFinished): String =
        "Command ${if (output.success) "SUCCESS" else "FAILED"} (exit code: ${output.exitCode})"

    private fun formatDiagnostic(diagnostic: CMakeOutput.Diagnostic): String =
        buildString {
            append(
                when (diagnostic.severity) {
                    DiagnosticSeverity.ERROR -> "[error] "
                    DiagnosticSeverity.WARNING -> "[warning] "
                    DiagnosticSeverity.NOTE -> "[note] "
                },
            )
            diagnostic.file?.let { file ->
                append(file)
                diagnostic.line?.let { append(":$it") }
                diagnostic.column?.let { append(":$it") }
                append(": ")
            }
            append(diagnostic.message)
        }

    private fun formatTestResult(result: CMakeOutput.TestCompleted): String =
        buildString {
            append("test ${result.testName} ... ")
            append(
                when (result.outcome) {
                    CTestOutcome.PASSED -> "ok"
                    CTestOutcome.FAILED -> "FAILED"
                    CTestOutcome.TIMEOUT -> "TIMEOUT"
                    CTestOutcome.SKIPPED -> "skipped"
                    CTestOutcome.NOT_RUN -> "not run"
                },
            )
            result.durationSeconds?.let { append(" (${it}s)") }
        }

    private fun format(output: MesonOutput): String =
        when (output) {
            is MesonOutput.Stdout -> {
                output.line
            }

            is MesonOutput.Stderr -> {
                "[stderr] ${output.line}"
            }

            is MesonOutput.CompileStarted -> {
                "Compiling ${output.target}..."
            }

            is MesonOutput.CompileProgress -> {
                "[${output.current}/${output.total}] ${output.target}"
            }

            is MesonOutput.CompileCompleted -> {
                "Compiled ${output.target}: ${if (output.success) "OK" else "FAILED"}"
            }

            is MesonOutput.TestStarted -> {
                "Running test: ${output.testName}"
            }

            is MesonOutput.TestCompleted -> {
                "test ${output.testName} ... ${output.outcome.name.lowercase()}" +
                    (output.duration?.let { " (${it}ms)" } ?: "")
            }

            is MesonOutput.BuildFinished -> {
                "Build ${if (output.success) "SUCCESS" else "FAILED"} (exit code: ${output.exitCode})"
            }
        }

    public companion object {
        private const val NO_BUILD_SYSTEM =
            "No CMake or Meson project found. Add a CMakeLists.txt or meson.build to the project root."
        private val DIAGNOSTIC_PATTERN =
            Regex("""^(.+?):(\d+):(\d+):\s+(fatal error|error|warning|note):\s+(.+)$""")

        public const val MESON_BUILD_DIR: String = "builddir"

        public suspend fun detect(
            workspace: WorkspaceService,
            workspacePath: String,
            processExecutor: ProcessExecutor,
            options: CFamilyToolOptions = CFamilyToolOptions(),
            onDiagnostic: (CFamilyBuildDiagnostic) -> Unit = {},
        ): CFamilyBuildSupport {
            val hasCMake = workspace.exists("$workspacePath/${CFamilyFiles.CMAKE_LISTS}")
            val hasMeson = workspace.exists("$workspacePath/${CFamilyFiles.MESON_BUILD}")

            val cmake =
                if (hasCMake) {
                    buildCMakePair(workspacePath, options.cmakePreset.ifBlank { null }, options, processExecutor)
                } else {
                    null
                }

            val meson =
                if (!hasCMake && hasMeson) {
                    val mesonBuildDir = resolveMesonBuildDir(workspacePath, options.mesonBuildDir)
                    MesonPair(
                        runner = JvmMesonRunner(processExecutor, options.mesonExecutable),
                        project =
                            MesonProject(
                                rootPath = workspacePath,
                                buildDir = mesonBuildDir,
                                buildType = options.mesonBuildType,
                                backend = options.mesonBackend,
                                options =
                                    if (options.overrideProjectStandards) {
                                        mesonOptions(options.overrideCStandard, options.overrideCppStandard, true)
                                    } else {
                                        emptyMap()
                                    },
                            ),
                    )
                } else {
                    null
                }

            return CFamilyBuildSupport(workspacePath, options, cmake, meson, processExecutor, onDiagnostic)
        }

        private fun resolveMesonBuildDir(
            root: String,
            configured: String,
        ): String {
            val configuredHasCache = File(root, "$configured/meson-private/coredata.dat").isFile
            if (configuredHasCache) return configured
            return listOf("builddir", "build").firstOrNull { name ->
                File(root, "$name/meson-private/coredata.dat").isFile
            } ?: configured
        }

        private fun buildCMakePair(
            root: String,
            presetName: String?,
            options: CFamilyToolOptions,
            processExecutor: ProcessExecutor,
        ): CMakePair {
            val cacheEntries =
                cmakeCacheEntries(
                    options.overrideCStandard,
                    options.overrideCppStandard,
                    options.overrideProjectStandards,
                ).toMutableMap()
            if (options.vcpkgToolchainFile.isNotBlank()) {
                cacheEntries["CMAKE_TOOLCHAIN_FILE"] = options.vcpkgToolchainFile
            } else if (presetName == null && File(root, "vcpkg.json").isFile) {
                val vcpkgRoot = System.getenv("VCPKG_ROOT")
                if (!vcpkgRoot.isNullOrBlank()) {
                    val toolchain = File(vcpkgRoot, "scripts/buildsystems/vcpkg.cmake")
                    if (toolchain.isFile) cacheEntries["CMAKE_TOOLCHAIN_FILE"] = toolchain.absolutePath
                }
            }
            if (presetName != null) {
                val catalog = runCatching { CMakePresetLoader.load(File(root)) }.getOrNull()
                val resolved = catalog?.resolveConfigure(presetName)
                val buildDir =
                    if (catalog != null && resolved != null) {
                        catalog.configureBinaryDir(resolved, root)
                    } else {
                        options.cmakeBuildDir
                    }
                val buildPresetName = presetName.takeIf { catalog?.resolveBuild(it) != null }
                val testPresetName = presetName.takeIf { catalog?.resolveTest(it) != null }
                val presetEnv = resolved?.environment.orEmpty()
                return CMakePair(
                    runner = JvmCMakeRunner(processExecutor, cmakePath = options.cmakeExecutable),
                    project =
                        CMakeProject(
                            rootPath = root,
                            buildDir = buildDir,
                            buildType = options.cmakeBuildType,
                            cacheEntries = cacheEntries,
                            preset = presetName,
                            buildPreset = buildPresetName,
                            testPreset = testPresetName,
                            environment = presetEnv,
                        ),
                )
            }
            return CMakePair(
                runner = JvmCMakeRunner(processExecutor, cmakePath = options.cmakeExecutable),
                project =
                    CMakeProject(
                        rootPath = root,
                        buildDir = options.cmakeBuildDir,
                        buildType = options.cmakeBuildType,
                        customGenerator = options.cmakeGenerator,
                        generator =
                            if (options.cmakeGenerator == null && CommandResolver.find("ninja") != null) {
                                su.kidoz.jetaprog.build.cmake.CMakeGenerator.NINJA
                            } else {
                                null
                            },
                        cacheEntries = cacheEntries,
                    ),
            )
        }

        internal fun cmakeCacheEntries(
            cStandard: CStandard,
            cppStandard: CppStandard,
            overrideStandards: Boolean = false,
        ): Map<String, String> =
            buildMap {
                put(CMakeCacheKeys.EXPORT_COMPILE_COMMANDS, "ON")
                if (overrideStandards) {
                    put(CMakeCacheKeys.C_STANDARD, cStandard.cmakeValue)
                    put(CMakeCacheKeys.CXX_STANDARD, cppStandard.cmakeValue)
                }
            }

        internal fun mesonOptions(
            cStandard: CStandard,
            cppStandard: CppStandard,
            overrideStandards: Boolean = false,
        ): Map<String, String> =
            if (overrideStandards) {
                mapOf(
                    MesonOptions.C_STD to cStandard.flag,
                    MesonOptions.CPP_STD to cppStandard.flag,
                )
            } else {
                emptyMap()
            }
    }
}
