package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.python.PythonBuildTool
import su.kidoz.jetaprog.build.python.PythonManifest
import su.kidoz.jetaprog.build.python.PythonProjects
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.DotEnv
import su.kidoz.jetaprog.configuration.PoetryCommand
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.UvCommand
import su.kidoz.jetaprog.configuration.defaultPythonInterpreter
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File
import java.util.UUID
import java.util.prefs.Preferences

internal data class PythonEnvironment(
    val manifest: PythonManifest,
    val executable: String?,
    val origin: String,
    val version: String?,
    val warning: String?,
    val override: String?,
    val preference: PythonBuildTool?,
) {
    val root get() = manifest.project.rootPath

    /** An interpreter override may select a venv, but must never turn sync into a global install. */
    fun managerVariables(tool: PythonBuildTool): Map<String, String> {
        if (override == null) return emptyMap()
        val directory = executable?.let { File(it).parentFile?.parentFile }
        require(directory != null && directory.resolve("pyvenv.cfg").isFile) {
            "Select a virtual environment or clear the interpreter override before managing packages."
        }
        val key = if (tool == PythonBuildTool.UV) "UV_PROJECT_ENVIRONMENT" else "VIRTUAL_ENV"
        return mapOf(key to directory.absolutePath)
    }

    fun ruffFor(path: String): String? {
        val bin = executable?.let { File(it).parentFile } ?: return null
        if (!File(path).normalize().toPath().startsWith(File(root).toPath())) return null
        val name = if (File.separatorChar == '\\') "ruff.exe" else "ruff"
        return bin.resolve(name).takeIf { it.isFile && it.canExecute() }?.absolutePath
    }

    val label get() =
        listOfNotNull(
            when (manifest.project.buildTool) {
                PythonBuildTool.UV -> "uv"
                PythonBuildTool.POETRY -> "Poetry"
                else -> null
            },
            "Python",
            if (executable == null) "· Set up" else version ?: origin,
        ).joinToString(" ")
}

/** Machine-local choices, shared by discovery, Python language services and execution. */
internal class PythonEnvironments(
    private val workspace: String,
    files: FileSystem,
    private val executor: ProcessExecutor,
    private val variables: Map<String, String> = System.getenv(),
    private val trusted: () -> Boolean = { true },
) {
    private val preferences by lazy { Preferences.userRoot().node("su/kidoz/jetaprog/python") }

    private fun key(root: String) = UUID.nameUUIDFromBytes(File(root).absolutePath.toByteArray()).toString()

    private fun preference(root: String) =
        preferences.get("manager-" + key(root), null)?.let { name -> PythonBuildTool.entries.find { it.name == name } }

    val projects = PythonProjects(files, ::preference)

    fun select(
        root: String,
        manager: PythonBuildTool?,
        interpreter: String?,
    ) {
        val id = key(root)
        if (manager == null) preferences.remove("manager-$id") else preferences.put("manager-$id", manager.name)
        if (interpreter.isNullOrBlank()) preferences.remove(id) else preferences.put(id, interpreter)
    }

    suspend fun locate(path: String?): PythonManifest =
        withContext(Dispatchers.IO) {
            val base = File(workspace).absoluteFile.normalize()
            val active = path?.let { File(it).absoluteFile.normalize() }
            val candidates = projects.workspace(workspace)
            val owner =
                candidates
                    .filter { active?.toPath()?.startsWith(File(it.project.rootPath).toPath()) == true }
                    .maxByOrNull { it.project.rootPath.length } ?: candidates.first()
            var directory = active?.parentFile
            while (directory != null && directory != base && directory.toPath().startsWith(base.toPath())) {
                if (directory.path == owner.project.rootPath) break
                if (directory.resolve(".venv/pyvenv.cfg").isFile ||
                    directory.resolve("venv/pyvenv.cfg").isFile ||
                    directory.resolve("setup.py").isFile ||
                    directory.resolve("uv.lock").isFile ||
                    directory.resolve("poetry.lock").isFile
                ) {
                    return@withContext projects.read(directory.path)
                }
                if (directory.resolve("pyproject.toml").isFile) {
                    val nested = projects.read(directory.path)
                    if (nested.isProject || nested.errors.isNotEmpty()) return@withContext nested
                }
                directory = directory.parentFile
            }
            owner
        }

    suspend fun resolve(manifest: PythonManifest): PythonEnvironment =
        withContext(Dispatchers.IO) {
            if (!trusted()) return@withContext PythonEnvironment(manifest, null, "Restricted", null, null, null, null)
            val root = manifest.workspaceRoot
            val tool = manifest.project.buildTool
            val override = preferences.get(key(root), null)
            val windows = File.separatorChar == '\\'
            val relative = if (windows) "Scripts/python.exe" else "bin/python"
            val folder = if (tool == PythonBuildTool.UV) variables["UV_PROJECT_ENVIRONMENT"] ?: ".venv" else ".venv"
            val local = File(root).resolve(folder).resolve(relative)
            val poetry =
                if (tool == PythonBuildTool.POETRY && override == null && manifest.errors.isEmpty()) {
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf("poetry", "--no-plugins", "--no-interaction", "env", "info", "--executable"),
                                root,
                                timeoutMillis = 5000,
                                unsetEnvironment = inheritedEnvironments,
                            ),
                        ).getOrNull()
                        ?.takeIf { it.isSuccess }
                        ?.stdout
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?.let(::File)
                } else {
                    null
                }
            val (candidate, origin) =
                when {
                    override != null -> File(override) to "Selected"
                    poetry != null -> poetry to "Poetry"
                    local.isFile || tool == PythonBuildTool.UV -> local to folder
                    tool == PythonBuildTool.POETRY -> null to "Poetry"
                    File(root, "venv/$relative").isFile -> File(root, "venv/$relative") to "venv"
                    else -> null to "System"
                }
            val executable =
                if (origin == "System") {
                    defaultPythonInterpreter()
                } else {
                    candidate
                        ?.takeIf {
                            it.isFile && it.canExecute()
                        }?.absolutePath
                }
            val config = candidate?.parentFile?.parentFile?.resolve("pyvenv.cfg")
            val version =
                config?.takeIf { it.isFile }?.let {
                    runCatching {
                        it.useLines { lines ->
                            lines
                                .firstOrNull { line ->
                                    line.substringBefore('=').trim() in
                                        setOf("version", "version_info")
                                }?.substringAfter('=')
                                ?.trim()
                                ?.split('.')
                                ?.take(3)
                                ?.joinToString(".")
                        }
                    }.getOrNull()
                }
            val active = variables["VIRTUAL_ENV"]?.let { File(it).absoluteFile }
            val mismatch = versionWarning(version, manifest.project.pythonVersion, manifest.versionRequest)
            val warning =
                manifest.warning ?: when {
                    executable == null -> {
                        "No interpreter found. Select an existing environment or create one."
                    }

                    mismatch != null -> {
                        mismatch
                    }

                    active != null && candidate != null && active != candidate.parentFile.parentFile -> {
                        "The inherited virtual environment differs from the project environment."
                    }

                    else -> {
                        null
                    }
                }
            PythonEnvironment(manifest, executable, origin, version, warning, override, preference(root))
        }

    suspend fun prepare(
        config: RunConfiguration,
        debug: Boolean,
    ): RunConfiguration {
        val settings = config.settings
        val directory =
            when (settings) {
                is ConfigurationSettings.Python -> settings.workingDirectory
                is ConfigurationSettings.Uv -> settings.workingDirectory
                is ConfigurationSettings.Poetry -> settings.workingDirectory
                else -> return config
            } ?: workspace
        val projectRoot = locate(File(directory, "pyproject.toml").path).workspaceRoot
        if (settings is ConfigurationSettings.Python &&
            settings.pythonInterpreter != defaultPythonInterpreter()
        ) {
            return config.copy(
                settings = settings.copy(environment = DotEnv.mergedEnvironment(settings, projectRoot)),
            )
        }
        val environment = resolve(locate(File(directory, "pyproject.toml").path))
        val executable = environment.executable
        if (settings is ConfigurationSettings.Python) {
            val withEnv =
                settings.copy(
                    environment = DotEnv.mergedEnvironment(settings, environment.manifest.workspaceRoot),
                )
            return config.copy(
                settings =
                    withEnv.copy(
                        pythonInterpreter =
                            requireNotNull(executable) {
                                environment.warning.orEmpty()
                            },
                    ),
            )
        }
        val generated = config.id.value.startsWith("python:")
        if (!debug) {
            if (environment.override == null) return config
            val selected =
                when (settings) {
                    is ConfigurationSettings.Uv -> {
                        if ("--script" in settings.arguments) return config
                        val vars = environment.managerVariables(PythonBuildTool.UV)
                        settings.copy(environment = vars + settings.environment)
                    }

                    is ConfigurationSettings.Poetry -> {
                        val vars = environment.managerVariables(PythonBuildTool.POETRY)
                        settings.copy(environment = vars + settings.environment)
                    }
                }
            return config.copy(settings = selected)
        }
        val args =
            when {
                settings is ConfigurationSettings.Uv && settings.command == UvCommand.RUN -> settings.arguments
                settings is ConfigurationSettings.Poetry && settings.command == PoetryCommand.RUN -> settings.arguments
                else -> error("Choose a Python script, module or installed entry point to debug.")
            }
        val command =
            if (generated) {
                args.dropWhile { it == "--locked" }.let {
                    if (it.firstOrNull() == "--package") it.drop(2) else it
                }
            } else {
                args
            }
        val program = command.firstOrNull() ?: error("Choose a Python target.")
        val python =
            ConfigurationSettings.Python(
                scriptPath = "",
                pythonInterpreter = requireNotNull(executable) { environment.warning.orEmpty() },
                workingDirectory = directory,
                environment =
                    when (settings) {
                        is ConfigurationSettings.Uv -> settings.environment
                        is ConfigurationSettings.Poetry -> settings.environment
                    },
            )
        val resolved =
            when {
                program == "python" && command.getOrNull(1) == "-m" && command.size >= 3 -> {
                    python.copy(module = command[2], scriptArguments = command.drop(3))
                }

                program == "python" && command.getOrNull(1)?.endsWith(".py") == true -> {
                    python.copy(scriptPath = command[1], scriptArguments = command.drop(2))
                }

                program.endsWith(".py") -> {
                    python.copy(scriptPath = program, scriptArguments = command.drop(1))
                }

                program == "pytest" -> {
                    python.copy(module = "pytest", scriptArguments = command.drop(1))
                }

                environment.manifest.project.scripts
                    .any { it.name == program } -> {
                    python.copy(consoleScript = program, scriptArguments = command.drop(1))
                }

                else -> {
                    error("Choose a Python script, module or installed entry point to debug.")
                }
            }
        return config.copy(
            settings =
                resolved.copy(
                    environment = DotEnv.mergedEnvironment(resolved, environment.manifest.workspaceRoot),
                ),
        )
    }

    companion object {
        val inheritedEnvironments = setOf("VIRTUAL_ENV", "CONDA_PREFIX", "CONDA_DEFAULT_ENV", "POETRY_ACTIVE")
    }
}
