package su.kidoz.jetaprog.configuration.discovery

import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.build.cmake.CMakeBuildType
import su.kidoz.jetaprog.build.cmake.CMakePresetCatalog
import su.kidoz.jetaprog.build.cmake.CMakePresetLoader
import su.kidoz.jetaprog.build.cmake.CMakeProject
import su.kidoz.jetaprog.build.cmake.CMakeTarget
import su.kidoz.jetaprog.build.cmake.CMakeTargetType
import su.kidoz.jetaprog.build.cmake.JvmCMakeRunner
import su.kidoz.jetaprog.build.meson.JvmMesonRunner
import su.kidoz.jetaprog.build.meson.MesonProject
import su.kidoz.jetaprog.build.meson.MesonTargetType
import su.kidoz.jetaprog.configuration.BeforeLaunchTask
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.execution.NativeExecutablePaths
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File

public data class NativeDiscoverySettings(
    val cmakeExecutable: String = "cmake",
    val cmakeBuildDir: String = "build",
    val cmakeBuildType: String = "Debug",
    val mesonExecutable: String = "meson",
    val mesonBuildDir: String = "builddir",
    val mesonBuildType: String = "debug",
    val preferredPreset: String = "",
)

/**
 * Discovers runnable CMake and Meson executables and tests, and resolves build artifacts
 * before run or debug sessions.
 */
public class NativeTargetCatalog(
    private val processExecutor: ProcessExecutor,
    private val settings: () -> NativeDiscoverySettings = { NativeDiscoverySettings() },
) {
    private val json = Json { ignoreUnknownKeys = true }

    public suspend fun discover(
        rootPath: String,
        existingNames: Set<String>,
    ): List<RunConfiguration> {
        val root = File(rootPath)
        val used = existingNames.toMutableSet()
        val result = mutableListOf<RunConfiguration>()
        if (root.resolve("CMakeLists.txt").isFile) {
            result += discoverCMake(root, used)
        }
        if (root.resolve("meson.build").isFile) {
            result += discoverMeson(root, used)
        }
        return result
    }

    public suspend fun prepare(
        config: RunConfiguration,
        workspacePath: String,
        debug: Boolean,
    ): RunConfiguration {
        return when (val current = config.settings) {
            is ConfigurationSettings.CMakeBuild -> {
                if (debug) resolveCMakeBuildDebug(config, current, workspacePath) else config
            }

            is ConfigurationSettings.MesonBuild -> {
                if (debug && !current.target.isNullOrBlank()) {
                    val mesonSettings =
                        ConfigurationSettings.MesonRun(
                            buildDirectory = current.buildDirectory,
                            executable = current.target,
                            mesonExecutable = current.mesonExecutable,
                        )
                    val runConfig =
                        config.copy(
                            type = ConfigurationType.MESON_RUN,
                            settings = mesonSettings,
                            beforeLaunch =
                                listOf(
                                    nativeMesonTask(current.buildDirectory, current.buildType.value, current.target),
                                ),
                        )
                    prepare(runConfig, workspacePath, debug = false)
                } else {
                    config
                }
            }

            is ConfigurationSettings.MesonRun -> {
                val projectDir = workspacePath
                val resolved =
                    NativeExecutablePaths.resolveMesonExecutable(
                        workspacePath = projectDir,
                        buildDirectory = current.buildDirectory,
                        executable = current.executable,
                        executablePath = current.executablePath,
                    )
                config.copy(settings = current.copy(executablePath = resolved))
            }

            is ConfigurationSettings.Application -> {
                val targetName = current.nativeTarget ?: return config
                when (current.nativeBuildKind) {
                    "cmake" -> resolveCMakeApplication(config, current, targetName, workspacePath)
                    "meson" -> resolveMesonApplication(config, current, targetName, workspacePath)
                    else -> config
                }
            }

            else -> {
                config
            }
        }
    }

    private suspend fun discoverCMake(
        root: File,
        used: MutableSet<String>,
    ): List<RunConfiguration> {
        val opts = settings()
        val runner = JvmCMakeRunner(processExecutor, cmakePath = opts.cmakeExecutable)
        val catalog = runCatching { CMakePresetLoader.load(root) }.getOrNull() ?: CMakePresetCatalog()
        val presets =
            buildList {
                val preferred = opts.preferredPreset.takeIf { it.isNotBlank() }?.let { catalog.resolveConfigure(it) }
                if (preferred != null && !preferred.hidden) add(preferred)
                catalog.availableConfigurePresets
                    .filter { candidate -> none { it.name == candidate.name } }
                    .take(MAX_PRESETS)
                    .forEach { add(it) }
            }
        val out = mutableListOf<RunConfiguration>()

        if (presets.isEmpty()) {
            val defaultDir = absoluteBuildDir(root, opts.cmakeBuildDir).absolutePath
            out += cmakeConfigurationsForDirectory(root, runner, null, null, defaultDir, opts.cmakeBuildType, used)
        } else {
            for (preset in presets) {
                val resolved = catalog.resolveConfigure(preset.name) ?: preset
                val binaryDir = runCatching { catalog.configureBinaryDir(resolved, root.path) }.getOrNull() ?: continue
                val buildPreset =
                    catalog.buildPresets.values
                        .filter { !it.hidden && catalog.resolveBuild(it.name)?.configurePreset == preset.name }
                        .mapNotNull { catalog.resolveBuild(it.name) }
                        .let { builds ->
                            builds.firstOrNull { it.name == preset.name }?.name
                                ?: builds.firstOrNull()?.name
                        }
                val buildType =
                    catalog.resolveBuild(preset.name)?.configuration
                        ?: buildPreset?.let { catalog.resolveBuild(it)?.configuration }
                        ?: opts.cmakeBuildType
                out +=
                    cmakeConfigurationsForDirectory(
                        root = root,
                        runner = runner,
                        presetName = preset.name,
                        buildPreset = buildPreset,
                        binaryDir = binaryDir,
                        buildType = buildType,
                        used = used,
                    )
            }
        }
        return out
    }

    private suspend fun cmakeConfigurationsForDirectory(
        root: File,
        runner: JvmCMakeRunner,
        presetName: String?,
        buildPreset: String?,
        binaryDir: String,
        buildType: String,
        used: MutableSet<String>,
    ): List<RunConfiguration> {
        val absBuildDir = absoluteBuildDir(root, binaryDir)
        val project =
            CMakeProject(
                rootPath = root.path,
                buildDir = absBuildDir.path,
                buildType = cmakeBuildType(buildType),
                preset = presetName,
                buildPreset = buildPreset,
            )
        val introspected =
            if (File(absBuildDir, "CMakeCache.txt").isFile) {
                runner.introspect(project).getOrNull()
            } else {
                null
            }
        val discoveredTargets = introspected?.targets.orEmpty().filter { it.type == CMakeTargetType.EXECUTABLE }
        val names =
            if (discoveredTargets.isNotEmpty()) {
                discoveredTargets.map { it.name }
            } else {
                regexTargets(File(root, "CMakeLists.txt"), ADD_EXECUTABLE_PATTERN)
            }
        val out = mutableListOf<RunConfiguration>()
        val task =
            BeforeLaunchTask.NativeBuild(
                buildSystem = "cmake",
                sourceDirectory = root.path,
                buildDirectory = binaryDir,
                configuration = buildType,
                preset = presetName,
                buildPreset = buildPreset,
            )
        for (name in names) {
            val target = discoveredTargets.firstOrNull { it.name == name }
            val executablePath =
                target?.let { expectedArtifact(it, absBuildDir.path, buildType) }
                    ?: expectedExecutablePath(absBuildDir.path, name, buildType)
            val label = if (presetName != null) "$name ($presetName)" else name
            if (!used.add(label)) continue
            out.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = label,
                    type = ConfigurationType.APPLICATION,
                    settings =
                        ConfigurationSettings.Application(
                            executablePath = executablePath,
                            nativeBuildKind = "cmake",
                            nativeTarget = name,
                            nativeBuildDirectory = absBuildDir.path,
                            nativeProjectDir = root.path,
                            nativeBuildType = buildType,
                            nativePreset = presetName,
                        ),
                    beforeLaunch = listOf(task),
                    storeAsProjectFile = true,
                ),
            )
        }
        val ctestFile = File(absBuildDir, "CTestTestfile.cmake")
        if (ctestFile.isFile || File(root, "CTestTestfile.cmake").isFile) {
            out += ctestTestConfigs(project, root.path, buildType, presetName, task, used)
        }
        return out
    }

    private suspend fun ctestTestConfigs(
        project: CMakeProject,
        rootPath: String,
        buildType: String,
        presetName: String?,
        task: BeforeLaunchTask.NativeBuild,
        used: MutableSet<String>,
    ): List<RunConfiguration> {
        val command =
            buildList {
                add("ctest")
                val preset = project.effectiveTestPreset
                if (preset != null) {
                    add("--preset")
                    add(preset)
                } else {
                    val dir = File(project.buildDir)
                    add("--test-dir")
                    add(if (dir.isAbsolute) dir.absolutePath else File(rootPath, project.buildDir).absolutePath)
                    add("-C")
                    add(buildType)
                }
                add("--show-only=json-v1")
            }
        val result =
            processExecutor
                .executeRaw(
                    ProcessConfig(command, workingDirectory = rootPath, timeoutMillis = 30_000),
                ).getOrNull()
                ?: return emptyList()
        if (result.exitCode != 0) return emptyList()
        val tests =
            runCatching {
                json
                    .parseToJsonElement(result.stdout)
                    .jsonObject["tests"]
                    ?.jsonArray
                    .orEmpty()
            }.getOrDefault(emptyList())
        val out = mutableListOf<RunConfiguration>()
        val absBuildDir = File(project.buildDir).let { if (it.isAbsolute) it else File(rootPath, project.buildDir) }
        for (element in tests.take(MAX_TESTS)) {
            val obj = element.jsonObject
            val testName = (obj["name"] as? JsonPrimitive)?.contentOrNull ?: continue
            val cmd = (obj["command"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (cmd.isEmpty()) continue
            val first = File(cmd.first())
            val exe =
                if (first.isAbsolute) {
                    first.path
                } else {
                    val candidates =
                        listOf(File(absBuildDir, cmd.first()), File(rootPath, cmd.first())) +
                            if (System.getProperty("os.name").orEmpty().startsWith("win", true)) {
                                listOf(File(absBuildDir, cmd.first() + ".exe"))
                            } else {
                                emptyList()
                            }
                    (candidates.firstOrNull { it.isFile } ?: candidates.first()).absolutePath
                }
            val label = "Test: $testName" + (presetName?.let { " ($it)" } ?: "")
            if (!used.add(label)) continue
            out.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = label,
                    type = ConfigurationType.APPLICATION,
                    settings =
                        ConfigurationSettings.Application(
                            executablePath = exe,
                            programArguments = cmd.drop(1),
                            workingDirectory = absBuildDir.absolutePath,
                            nativeBuildKind = "ctest",
                        ),
                    beforeLaunch = listOf(task),
                    storeAsProjectFile = true,
                ),
            )
        }
        return out
    }

    private suspend fun discoverMeson(
        root: File,
        used: MutableSet<String>,
    ): List<RunConfiguration> {
        val opts = settings()
        val buildDir = resolveMesonBuildDir(root, opts.mesonBuildDir)
        val runner = JvmMesonRunner(processExecutor, mesonPath = opts.mesonExecutable)
        val project = MesonProject(rootPath = root.path, buildDir = buildDir)
        val buildType = opts.mesonBuildType
        val task = nativeMesonTask(buildDir, buildType, null)
        val introspected =
            if (File(
                    root,
                    "$buildDir/meson-private/coredata.dat",
                ).isFile
            ) {
                runner.introspect(project).getOrNull()
            } else {
                null
            }
        val executableTargets = introspected?.targets.orEmpty().filter { it.type == MesonTargetType.EXECUTABLE }
        val names =
            if (executableTargets.isNotEmpty()) {
                executableTargets.map { it.name }
            } else {
                regexTargets(File(root, "meson.build"), MESON_EXECUTABLE_PATTERN)
            }
        val out = mutableListOf<RunConfiguration>()
        for (name in names) {
            if (!used.add(name)) continue
            val target = executableTargets.firstOrNull { it.name == name }
            val output = target?.outputPath?.let { outputFile(root, buildDir, it)?.absolutePath }
            out.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.MESON_RUN,
                    settings =
                        ConfigurationSettings.MesonRun(
                            buildDirectory = buildDir,
                            executable = name,
                            executablePath = output,
                        ),
                    beforeLaunch = listOf(task.copy(target = name)),
                    storeAsProjectFile = true,
                ),
            )
        }
        if (File(root, "$buildDir/meson-private/coredata.dat").isFile) {
            val tests = runner.discoverTests(project).getOrDefault(emptyList())
            for (test in tests.take(MAX_TESTS)) {
                val cmd = test.command
                if (cmd.isEmpty()) continue
                val label = "Test: ${test.name}"
                if (!used.add(label)) continue
                out.add(
                    RunConfiguration(
                        id = ConfigurationId.generate(),
                        name = label,
                        type = ConfigurationType.APPLICATION,
                        settings =
                            ConfigurationSettings.Application(
                                executablePath = cmd.first(),
                                programArguments = cmd.drop(1),
                                workingDirectory = File(root, buildDir).absolutePath,
                                nativeBuildKind = "meson-test",
                            ),
                        beforeLaunch = listOf(task),
                        storeAsProjectFile = true,
                    ),
                )
            }
        }
        return out
    }

    private suspend fun resolveCMakeBuildDebug(
        config: RunConfiguration,
        build: ConfigurationSettings.CMakeBuild,
        workspacePath: String,
    ): RunConfiguration {
        val rootDir = File(workspacePath)
        val runner =
            JvmCMakeRunner(processExecutor, cmakePath = build.cmakeExecutable.ifBlank { settings().cmakeExecutable })
        val project =
            CMakeProject(
                rootPath = workspacePath,
                buildDir = build.buildDirectory,
                buildType = cmakeBuildType(build.buildType),
                preset = build.preset,
                buildPreset = build.buildPreset,
            )
        val introspected =
            runner.introspect(project).getOrNull()
                ?: run {
                    if (runner.compileCommandsDirectory(project) == null) {
                        runner.configure(project).getOrThrow().toList()
                        runner.introspect(project).getOrNull()
                    } else {
                        null
                    }
                }
        val targetName =
            build.targets.firstOrNull()
                ?: introspected
                    ?.targets
                    .orEmpty()
                    .firstOrNull { it.type == CMakeTargetType.EXECUTABLE }
                    ?.name
                ?: regexTargets(File(rootDir, "CMakeLists.txt"), ADD_EXECUTABLE_PATTERN).firstOrNull()
                ?: error("No executable CMake target found to debug. Create a native target run configuration.")
        val app =
            ConfigurationSettings.Application(
                executablePath = "",
                nativeBuildKind = "cmake",
                nativeTarget = targetName,
                nativeBuildDirectory = build.buildDirectory,
                nativeProjectDir = workspacePath,
                nativeBuildType = build.buildType,
                nativePreset = build.preset,
            )
        val resolved =
            resolveCMakeApplication(config.copy(settings = app), app, targetName, workspacePath)
                .settings as ConfigurationSettings.Application
        return config.copy(
            type = ConfigurationType.APPLICATION,
            settings = resolved,
            beforeLaunch =
                listOf(
                    BeforeLaunchTask.NativeBuild(
                        buildSystem = "cmake",
                        sourceDirectory = workspacePath,
                        buildDirectory = build.buildDirectory,
                        configuration = build.buildType,
                        target = targetName,
                        preset = build.preset,
                        buildPreset = build.buildPreset,
                    ),
                ),
        )
    }

    private suspend fun resolveCMakeApplication(
        config: RunConfiguration,
        current: ConfigurationSettings.Application,
        targetName: String,
        workspacePath: String,
    ): RunConfiguration {
        val rootPath = current.nativeProjectDir ?: workspacePath
        val buildDir = current.nativeBuildDirectory ?: settings().cmakeBuildDir
        val projectDir = File(rootPath)
        val runner = JvmCMakeRunner(processExecutor, cmakePath = settings().cmakeExecutable)
        val cmakeProject =
            CMakeProject(
                rootPath = projectDir.path,
                buildDir = buildDir,
                buildType = cmakeBuildType(current.nativeBuildType ?: settings().cmakeBuildType),
                preset = current.nativePreset,
            )
        val absBuildDir =
            File(buildDir).let { if (it.isAbsolute) it else File(projectDir, buildDir) }.absoluteFile
        var introspected = runner.introspect(cmakeProject).getOrNull()
        var target = introspected?.targets.orEmpty().firstOrNull { it.name == targetName }
        if (!File(absBuildDir, "CMakeCache.txt").isFile || target == null) {
            runner.configure(cmakeProject).getOrThrow().toList()
            introspected = runner.introspect(cmakeProject).getOrNull()
            target = introspected?.targets.orEmpty().firstOrNull { it.name == targetName }
        }
        val candidatePaths = mutableListOf<File>()
        target?.let {
            val rel = it.artifactFor(current.nativeBuildType ?: settings().cmakeBuildType)
            rel?.let { artifact ->
                val af = File(artifact)
                if (af.isAbsolute) candidatePaths.add(af) else candidatePaths.add(File(absBuildDir, artifact))
            }
        }
        candidatePaths.addAll(
            executableCandidatesInBuildDir(
                absBuildDir,
                targetName,
                current.nativeBuildType ?: settings().cmakeBuildType,
            ),
        )
        val chosen =
            candidatePaths.firstOrNull { it.isFile } ?: candidatePaths.firstOrNull()
                ?: error("Could not determine artifact path for CMake target $targetName")
        val presetEnv =
            current.nativePreset
                ?.let { preset ->
                    runCatching { CMakePresetLoader.load(projectDir).resolveConfigure(preset)?.environment }.getOrNull()
                }.orEmpty()
        return config.copy(
            settings =
                current.copy(
                    executablePath = chosen.absolutePath,
                    environment = presetEnv + current.environment,
                ),
        )
    }

    private suspend fun resolveMesonApplication(
        config: RunConfiguration,
        current: ConfigurationSettings.Application,
        targetName: String,
        workspacePath: String,
    ): RunConfiguration {
        val buildDir = current.nativeBuildDirectory ?: settings().mesonBuildDir
        val rootPath = current.nativeProjectDir ?: workspacePath
        val absBuildDir = File(buildDir).let { if (it.isAbsolute) it else File(rootPath, buildDir) }.absoluteFile
        val runner = JvmMesonRunner(processExecutor, mesonPath = settings().mesonExecutable)
        val project = MesonProject(rootPath = absBuildDir.parent, buildDir = absBuildDir.name)
        val target =
            runner
                .introspect(project)
                .getOrNull()
                ?.targets
                .orEmpty()
                .firstOrNull { it.name == targetName }
        val candidate =
            target?.outputPath?.let { outputFile(File(rootPath), buildDir, it) }
                ?: File(absBuildDir, NativeExecutablePaths.executableCandidates(targetName).first())
        return config.copy(settings = current.copy(executablePath = candidate.absolutePath))
    }

    private fun nativeMesonTask(
        buildDir: String,
        buildType: String,
        target: String?,
    ): BeforeLaunchTask.NativeBuild =
        BeforeLaunchTask.NativeBuild(
            buildSystem = "meson",
            buildDirectory = buildDir,
            configuration = buildType,
            target = target,
        )

    private fun absoluteBuildDir(
        root: File,
        buildDir: String,
    ): File {
        val dir = File(buildDir)
        return if (dir.isAbsolute) dir else File(root, buildDir)
    }

    private fun resolveMesonBuildDir(
        root: File,
        configured: String,
    ): String {
        if (File(root, "$configured/meson-private/coredata.dat").isFile) return configured
        return listOf("builddir", "build").firstOrNull { File(root, "$it/meson-private/coredata.dat").isFile }
            ?: configured
    }

    private fun expectedExecutablePath(
        binaryDir: String,
        name: String,
        buildType: String,
    ): String {
        val abs = File(binaryDir).absolutePath
        val candidates = executableCandidatesInBuildDir(File(abs), name, buildType)
        return (candidates.firstOrNull { it.isFile } ?: candidates.first()).absolutePath
    }

    private fun executableCandidatesInBuildDir(
        buildDir: File,
        name: String,
        buildType: String,
    ): List<File> {
        val ext = if (System.getProperty("os.name").orEmpty().startsWith("win", true)) ".exe" else ""
        return listOf(File(buildDir, "$name$ext"), File(buildDir, "$buildType/$name$ext"))
    }

    private fun expectedArtifact(
        target: CMakeTarget,
        binaryDir: String,
        buildType: String,
    ): String {
        val artifact = target.artifactFor(buildType) ?: return expectedExecutablePath(binaryDir, target.name, buildType)
        val file = File(artifact)
        return (if (file.isAbsolute) file else File(binaryDir, artifact)).absolutePath
    }

    private fun outputFile(
        root: File,
        buildDir: String,
        output: String,
    ): File? {
        val file = File(output)
        if (file.isAbsolute) return file
        val absBuild = File(buildDir).let { if (it.isAbsolute) it else File(root, buildDir) }
        val fromBuild = File(absBuild, output)
        if (fromBuild.isFile) return fromBuild
        val fromRoot = File(root, output)
        return if (fromRoot.isFile) fromRoot else fromBuild
    }

    private fun regexTargets(
        file: File,
        pattern: Regex,
    ): List<String> {
        if (!file.isFile) return emptyList()
        return runCatching {
            pattern
                .findAll(file.readText())
                .map { it.groupValues[1] }
                .distinct()
                .toList()
        }.getOrDefault(emptyList())
    }

    private fun cmakeBuildType(value: String): CMakeBuildType =
        CMakeBuildType.entries.firstOrNull { it.cmakeName.equals(value, ignoreCase = true) } ?: CMakeBuildType.DEBUG

    private companion object {
        const val MAX_PRESETS = 6
        const val MAX_TESTS = 100
        val ADD_EXECUTABLE_PATTERN =
            Regex("""add_executable\s*\(\s*["']?([A-Za-z0-9_.+-]+)["']?""", RegexOption.IGNORE_CASE)
        val MESON_EXECUTABLE_PATTERN = Regex("""executable\s*\(\s*['"]([^'"]+)['"]""")
    }
}
