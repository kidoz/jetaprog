package su.kidoz.jetaprog.app.python

import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.defaultPythonInterpreter
import java.io.File

internal data class PythonFrameworkDiscovery(
    val managePyPath: String? = null,
    val settingsModule: String? = null,
    val celeryAppTarget: String? = null,
    val flaskAppModule: String? = null,
)

internal fun settingsModuleFromRelativeSettingsPath(relativePath: String): String? {
    val normalized = relativePath.replace('\\', '/')
    if (!normalized.endsWith("settings.py")) return null
    val module = normalized.removeSuffix(".py").replace('/', '.')
    return module.ifBlank { null }?.takeIf { !it.startsWith('.') && ".venv." !in it && "site-packages" !in it }
}

internal fun djangoManageRunConfig(
    managePyPath: String,
    command: String,
    extraArgs: List<String> = emptyList(),
    pythonExe: String? = null,
    workingDir: String,
    settingsModule: String? = null,
    noReload: Boolean = false,
): RunConfiguration {
    val cleanExtra = extraArgs.filter { it.isNotBlank() }
    val args =
        listOf(command) + cleanExtra +
            if (command == "runserver" && noReload) listOf("--noreload") else emptyList()
    return RunConfiguration(
        ConfigurationId.generate(),
        "Django: $command",
        ConfigurationType.PYTHON,
        settings =
            ConfigurationSettings.Python(
                scriptPath = managePyPath,
                pythonInterpreter = pythonExe ?: defaultPythonInterpreter(),
                scriptArguments = args,
                workingDirectory = workingDir,
                environment =
                    settingsModule
                        ?.takeIf { it.isNotBlank() }
                        ?.let {
                            mapOf(
                                "DJANGO_SETTINGS_MODULE" to it,
                            )
                        }.orEmpty(),
            ),
    )
}

internal fun celeryRunConfig(
    appTarget: String,
    mode: String,
    pythonExe: String? = null,
    workingDir: String,
): RunConfiguration =
    RunConfiguration(
        ConfigurationId.generate(),
        "Celery $mode ($appTarget)",
        ConfigurationType.PYTHON,
        settings =
            ConfigurationSettings.Python(
                scriptPath = "",
                pythonInterpreter = pythonExe ?: defaultPythonInterpreter(),
                module = "celery",
                scriptArguments = listOf("-A", appTarget, mode, "--loglevel=INFO"),
                workingDirectory = workingDir,
            ),
    )

internal fun flaskRunConfig(
    appModule: String?,
    host: String,
    port: Int,
    flaskDebug: Boolean,
    pythonExe: String? = null,
    workingDir: String,
): RunConfiguration {
    val env = linkedMapOf<String, String>()
    if (!appModule.isNullOrBlank()) env["FLASK_APP"] = appModule
    if (flaskDebug) env["FLASK_DEBUG"] = "1"
    return RunConfiguration(
        ConfigurationId.generate(),
        "Flask run ($host:$port)",
        ConfigurationType.PYTHON,
        settings =
            ConfigurationSettings.Python(
                scriptPath = "",
                pythonInterpreter = pythonExe ?: defaultPythonInterpreter(),
                module = "flask",
                scriptArguments = listOf("run", "--host", host, "--port", port.toString()),
                workingDirectory = workingDir,
                environment = env,
            ),
    )
}

internal fun scanPythonFrameworks(projectRoot: String): PythonFrameworkDiscovery {
    val rootDir = File(projectRoot)
    val manageFile =
        sequenceOf(
            File(rootDir, "manage.py"),
            File(rootDir, "src/manage.py"),
        ).firstOrNull { it.isFile }
            ?: rootDir
                .listFiles { f ->
                    f.isDirectory && File(f, "manage.py").isFile
                }?.firstOrNull()
                ?.let { File(it, "manage.py") }

    val settingsModule =
        manageFile?.let { mf ->
            val baseDir = mf.parentFile ?: rootDir
            val candidates =
                sequenceOf(
                    File(baseDir, "mysite/settings.py"),
                    File(baseDir, "config/settings.py"),
                    File(baseDir, "settings.py"),
                ).toList() +
                    (
                        baseDir
                            .listFiles { f ->
                                f.isDirectory && File(f, "settings.py").isFile
                            }?.map { File(it, "settings.py") }
                            ?: emptyList()
                    )
            candidates.firstOrNull { it.isFile }?.let { sf ->
                settingsModuleFromRelativeSettingsPath(sf.relativeTo(baseDir).path)
            }
        }

    var celeryTarget: String? = null
    var flaskApp: String? = null
    val pyFiles =
        rootDir
            .walkTopDown()
            .maxDepth(6)
            .filter { f ->
                if (f.isDirectory) {
                    f.name !in setOf(".git", ".venv", "venv", "__pycache__", "node_modules")
                } else {
                    f.extension == "py" && f.length() < 200_000L
                }
            }.take(300)
            .toList()
    for (file in pyFiles) {
        val text = runCatching { file.readText() }.getOrNull() ?: continue
        if (celeryTarget == null && "Celery(" in text) {
            val module =
                file
                    .relativeTo(rootDir)
                    .path
                    .removeSuffix(".py")
                    .replace('/', '.')
            val appVar = Regex("""(\w+)\s*=\s*(?:[A-Za-z_.]+\.)?Celery\s*\(""").find(text)?.groupValues?.get(1) ?: "app"
            celeryTarget = "$module:$appVar"
        }
        if (flaskApp == null && "Flask(" in text && "flask" in text.lowercase()) {
            val module =
                file
                    .relativeTo(rootDir)
                    .path
                    .removeSuffix(".py")
                    .replace('/', '.')
            val appVar = Regex("""(\w+)\s*=\s*Flask\s*\(""").find(text)?.groupValues?.get(1) ?: "app"
            flaskApp = "$module:$appVar"
        }
        if (celeryTarget != null && flaskApp != null) break
    }
    return PythonFrameworkDiscovery(manageFile?.path, settingsModule, celeryTarget, flaskApp)
}
