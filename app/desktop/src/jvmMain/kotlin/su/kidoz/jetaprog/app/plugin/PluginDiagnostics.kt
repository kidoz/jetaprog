package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import su.kidoz.jetaprog.plugins.runtime.lifecycle.PluginInfo
import su.kidoz.jetaprog.plugins.runtime.lifecycle.PluginState
import su.kidoz.jetaprog.plugins.runtime.manager.BundledPlugin
import su.kidoz.jetaprog.plugins.support.LanguageServerManager

/** Actual state of one bundle, independent of unapplied settings changes. */
public data class PluginStatus(
    val id: String,
    val name: String,
    val active: Boolean,
    val detail: String,
)

/** A live language server and CPU time accumulated since it started, when the OS exposes it. */
public data class ServerUsage(
    val name: String,
    val pid: Long,
    val cpuMillis: Long?,
)

/** One project snapshot. Heap usage applies to the whole IDE process. */
public data class PluginReport(
    val plugins: List<PluginStatus>,
    val servers: List<ServerUsage>,
    val heapMiB: Long,
    val loadedFeatures: List<String> = emptyList(),
)

internal fun pluginStatuses(
    bundles: List<BundledPlugin>,
    installed: List<PluginInfo>,
    reasons: Map<String, String>,
): List<PluginStatus> {
    val entries = installed.associateBy { it.id }
    return bundles.map { bundle ->
        val id = bundle.manifest.id
        val info = entries[id]
        val reason = reasons[id]
        val detail =
            when {
                reason == null -> {
                    "Checking project"
                }

                info == null -> {
                    reason
                }

                info.activationFailed -> {
                    "Activation failed · $reason"
                }

                info.state == PluginState.Activating -> {
                    "Starting · $reason"
                }

                info.state == PluginState.Deactivating -> {
                    "Stopping"
                }

                info.state == PluginState.Active -> {
                    val time = info.activationMillis?.let { if (it == 0L) "<1 ms" else "$it ms" }
                    listOfNotNull("Active", reason, time?.let { "Started in $it" }).joinToString(" · ")
                }

                else -> {
                    "Inactive · No current demand"
                }
            }
        PluginStatus(id, bundle.manifest.name, info?.state == PluginState.Active, detail)
    }
}

/** Sample only while the project plugin panel is visible or a diagnostic collector is running. */
internal fun pluginReports(
    statuses: Flow<List<PluginStatus>>,
    servers: LanguageServerManager,
    loadedFeatures: () -> List<String>,
): Flow<PluginReport> {
    val samples =
        flow {
            val runtime = Runtime.getRuntime()
            while (true) {
                val heap = (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576
                val usage =
                    servers.runningProcesses().toSortedMap().map { (name, pid) ->
                        val cpu = ProcessHandle.of(pid).flatMap { it.info().totalCpuDuration() }.orElse(null)
                        ServerUsage(name, pid, cpu?.toMillis())
                    }
                emit(PluginReport(emptyList(), usage, heap, loadedFeatures()))
                delay(1000)
            }
        }
    return statuses
        .combine(samples) { plugins, sample -> sample.copy(plugins = plugins) }
        .flowOn(Dispatchers.Default)
}
