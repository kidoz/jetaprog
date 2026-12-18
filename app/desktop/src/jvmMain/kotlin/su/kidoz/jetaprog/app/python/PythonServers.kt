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
                        command = command,
                        settings = interpreterSettings(kind, env.executable),
                    )
                }
            },
        )

    fun refresh() = servers.refresh()

    fun ruffFor(path: String): String? = servers.owner(path)?.ruffFor(path)

    fun start(scope: CoroutineScope): Job = servers.start(scope)

    private fun interpreterSettings(
        kind: String,
        interpreter: String?,
    ): Map<String, Any?> {
        if (kind == "pyright") {
            val python = interpreter?.let { mapOf("pythonPath" to it) }.orEmpty()
            return mapOf("python" to python)
        }
        val jedi = interpreter?.let { mapOf("environment" to it) }.orEmpty()
        return mapOf("pylsp" to mapOf("plugins" to mapOf("jedi" to jedi)))
    }
}
