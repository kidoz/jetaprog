package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry

/** Route only C# compilations belonging to the selected, evaluated build, including linked sources. */
internal fun DotNetWorkspace.roslynDocuments(uris: Set<String>): Map<String, String> {
    val scope = entry ?: return emptyMap()
    if (!evaluated || problem != null) return emptyMap()
    return uris
        .filter { uri ->
            val path = uri.filePath()
            targets.any { it.path.endsWith(".csproj", ignoreCase = true) && path in it.sources }
        }.associateWith { scope }
}

/** A CLI command or dependency can keep the plugin active after the last C# document closes. */
internal fun CoroutineScope.observeRoslynDocuments(
    plugin: DotNetPlugin,
    registry: LanguageRegistry,
    workspace: StateFlow<DotNetWorkspace>,
    idleMillis: StateFlow<Long>,
): Job =
    launch {
        val sources =
            registry.openDocuments
                .map { open ->
                    open.filterValues { it == "csharp" }.keys
                }.distinctUntilChanged()
        var selected: String? = null
        try {
            combine(workspace, sources, idleMillis, ::Triple).collectLatest { (model, uris, timeout) ->
                if (model.loading) return@collectLatest
                val owners = model.roslynDocuments(uris)
                registry.routeDocuments("csharp", owners)
                if (selected != model.entry || !model.evaluated || model.problem != null) {
                    plugin.synchronize(null)
                    selected = null
                }
                if (owners.isNotEmpty()) {
                    selected = model.entry
                    plugin.synchronize(model, selected)
                } else if (selected != null && timeout > 0) {
                    delay(timeout)
                    plugin.synchronize(null)
                    selected = null
                }
            }
        } finally {
            withContext(NonCancellable) { registry.routeDocuments("csharp", emptyMap()) }
        }
    }
