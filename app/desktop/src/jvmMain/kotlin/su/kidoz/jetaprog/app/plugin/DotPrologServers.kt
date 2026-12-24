package su.kidoz.jetaprog.app.plugin

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.dotnet.prolog.DotPrologPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import su.kidoz.jetaprog.settings.model.DotNetToolSettings

private val logger = KotlinLogging.logger {}

/** Use one analysis context for all open buffers, including linked contracts and includes. */
internal fun DotNetWorkspace.dotPrologProject(): String? {
    val paths = if (entry == null) entries else targets.map { it.path }
    val projects = paths.filter { it.endsWith(".dplproj", true) }.distinct()
    return startup?.path?.takeIf { it in projects } ?: projects.singleOrNull()
}

internal fun DotNetToolchain.prologOptions(project: String?): List<String> =
    if (project == null) listOf("--mode", dotPrologMode) else listOf("--project", project, "--configuration", "Debug")

internal fun DotNetToolchain.prologServers(project: String?): List<LspServerConfig> {
    val command = dotPrologCommand ?: return emptyList()
    val contexts = if (project == null) listOf(null) else listOf(project, null)
    return contexts.map { target ->
        LspServerConfig(
            name = "dotprolog-lsp",
            languageId = "dotprolog",
            command = command + prologOptions(target),
            environment = dotPrologEnvironment,
            languageIdOverrides = mapOf("dpli" to "dotprolog-contract", "dplmap" to "dotprolog-contract"),
        )
    }
}

/** Keep document support independent of the command-only .NET and DotProlog plugins. */
internal class DotPrologServers(
    private val root: String,
    private val registry: LanguageRegistry,
    private val idleMillis: StateFlow<Long>,
    private val tools: (DotNetToolSettings) -> DotNetToolchain,
) {
    private val revision = MutableStateFlow(0)

    fun restart() = revision.update { it + 1 }

    fun start(
        scope: CoroutineScope,
        workspace: StateFlow<DotNetWorkspace>,
        settings: Flow<DotNetToolSettings>,
        disabled: Flow<Set<String>>,
        trust: suspend () -> Unit,
    ): Job =
        scope.launch {
            val projects = workspace.map { it.dotPrologProject() }.distinctUntilChanged()
            val enabled =
                disabled
                    .map { DotPrologPlugin.PLUGIN_ID !in it && DotNetPlugin.PLUGIN_ID !in it }
                    .distinctUntilChanged()
            combine(projects, settings.distinctUntilChanged(), enabled, revision) { project, config, active, _ ->
                project to config.takeIf { active }
            }.collectLatest { (project, config) ->
                if (config == null) return@collectLatest
                registry.openDocuments.first { "dotprolog" in it.values }
                val candidates = withContext(Dispatchers.IO) { tools(config).prologServers(project) }
                if (candidates.isEmpty()) return@collectLatest
                coroutineScope {
                    ProjectLanguageServers(
                        registry = registry,
                        idleMillis = idleMillis,
                        languages = listOf("dotprolog"),
                        rootOf = { it },
                        resolveDocument = { _, _ -> root },
                        configurations = { candidates },
                    ).start(this, trust)
                }
            }
        }

    suspend fun changed(
        path: String,
        type: FileSystemEventType,
    ) {
        if (!registry.hasLspServer("dotprolog")) return
        val change =
            when (type) {
                FileSystemEventType.CREATED -> 1
                FileSystemEventType.MODIFIED -> 2
                FileSystemEventType.DELETED -> 3
                FileSystemEventType.RESCAN -> return restart()
            }
        val params =
            buildJsonObject {
                putJsonArray("changes") {
                    add(
                        buildJsonObject {
                            put("uri", fileUri(path))
                            put("type", change)
                        },
                    )
                }
            }
        try {
            registry.notifyExtension("dotprolog-lsp · $root", "workspace/didChangeWatchedFiles", params)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A server can be released while the workspace watcher is delivering an event.
            logger.debug(failure) { "Cannot notify DotProlog about $path" }
        }
    }
}
