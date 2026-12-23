package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import su.kidoz.jetaprog.app.plugin.ProjectLanguageServers
import su.kidoz.jetaprog.plugins.python.PythonPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig

/** uv members use their workspace's interpreter and language server. */
internal class PythonServers(
    registry: LanguageRegistry,
    environments: PythonEnvironments,
    idleMillis: StateFlow<Long>,
    private val analysisSettings: () -> PythonAnalysisSettings = { PythonAnalysisSettings() },
) {
    private val servers =
        ProjectLanguageServers<PythonEnvironment>(
            registry = registry,
            idleMillis = idleMillis,
            languages = listOf("python"),
            rootOf = { it.manifest.workspaceRoot },
            resolveDocument = { path, known ->
                val manifest = environments.locate(path)
                val owner = known[manifest.workspaceRoot] ?: environments.resolve(manifest)
                owner.copy(manifest = manifest)
            },
            configurations = { env ->
                PythonPlugin.serverCommands.map { (kind, command) ->
                    LspServerConfig(
                        name = kind,
                        languageId = "python",
                        command = serverCommand(kind, command, env.executable),
                        environment = serverEnvironment(env.executable),
                        settings = interpreterSettings(kind, env.executable, analysisSettings()),
                    )
                }
            },
        )

    fun refresh() = servers.refresh()

    fun ruffFor(path: String): String? = servers.owner(path)?.ruffFor(path)

    fun pythonFor(path: String): String? = servers.owner(path)?.executable

    fun start(
        scope: CoroutineScope,
        beforeResolve: suspend () -> Unit = {},
    ): Job = servers.start(scope, beforeResolve)

    private fun serverCommand(
        kind: String,
        command: List<String>,
        interpreter: String?,
    ): List<String> {
        val binDir = interpreter?.let { java.io.File(it).parentFile } ?: return command
        val exeSuffix = if (System.getProperty("os.name").orEmpty().startsWith("win", ignoreCase = true)) ".exe" else ""
        val candidates =
            when (kind) {
                "pyright" -> listOf("pyright-langserver$exeSuffix", "pyright-langserver.cmd")
                else -> listOf("$kind$exeSuffix", "$kind.cmd")
            }
        val local =
            candidates.firstNotNullOfOrNull { name ->
                binDir.resolve(name).takeIf { it.isFile && it.canExecute() }
            }
        return if (local != null) listOf(local.absolutePath) + command.drop(1) else command
    }

    private fun serverEnvironment(interpreter: String?): Map<String, String> {
        val pythonFile = interpreter?.let { java.io.File(it) } ?: return emptyMap()
        val binDir = pythonFile.parentFile ?: return emptyMap()
        val venvRoot = binDir.parentFile?.takeIf { java.io.File(it, "pyvenv.cfg").isFile } ?: return emptyMap()
        val pathKey = System.getenv().keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
        val currentPath = System.getenv(pathKey).orEmpty()
        val newPath =
            if (currentPath.isBlank()) {
                binDir.absolutePath
            } else {
                binDir.absolutePath +
                    java.io.File.pathSeparator +
                    currentPath
            }
        return mapOf("VIRTUAL_ENV" to venvRoot.absolutePath, pathKey to newPath)
    }

    private fun interpreterSettings(
        kind: String,
        interpreter: String?,
        config: PythonAnalysisSettings = PythonAnalysisSettings(),
    ): Map<String, Any?> {
        if (kind == "pyright") {
            return pythonSettingsMap(config, interpreter)
        }
        val jedi = interpreter?.let { mapOf("environment" to it) }.orEmpty()
        return mapOf("pylsp" to mapOf("plugins" to mapOf("jedi" to jedi)))
    }
}
