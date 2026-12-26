package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.app.viewmodel.TerminalState

@Serializable
internal data class HostResources(
    val cores: Int?,
    val load: Double?,
    val diskTotal: Long,
    val diskFree: Long,
    val memoryTotal: Long?,
    val memoryAvailable: Long?,
    val freeOnly: Boolean,
) {
    fun validated(): HostResources {
        check(diskTotal > 0 && diskFree in 0..diskTotal)
        check(cores == null || cores > 0)
        check(load == null || (load.isFinite() && load >= 0))
        check(
            if (memoryTotal == null) {
                memoryAvailable == null
            } else {
                memoryTotal > 0 && memoryAvailable != null && memoryAvailable in 0..memoryTotal
            },
        )
        return this
    }
}

/** Only SSH terminals owned by this project can be shown or closed here. */
internal data class RemoteService(
    val tab: Int,
    val navigationId: String,
    val label: String,
    val running: Boolean,
    val exitCode: Int?,
)

internal fun TerminalState.services(): List<RemoteService> =
    tabs.filter { it.remote }.map {
        RemoteService(it.id, it.navigationId, it.customName ?: it.name, it.isRunning, it.exitCode)
    }

@Immutable
internal data class EnvironmentState(
    val resources: HostResources? = null,
    val updated: Long? = null,
    val monitoring: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val local: String = "",
    val remote: String = "",
) {
    val validPorts get() = local.toIntOrNull() in 1024..65535 && remote.toIntOrNull() in 1..65535
}

internal sealed interface EnvironmentIntent {
    data object Refresh : EnvironmentIntent

    data object ToggleMonitor : EnvironmentIntent

    data class Local(
        val port: String,
    ) : EnvironmentIntent

    data class Remote(
        val port: String,
    ) : EnvironmentIntent

    data object Forward : EnvironmentIntent

    data class StopForward(
        val port: Int,
    ) : EnvironmentIntent
}

/** Monitoring is dialog-scoped. Established forwards and terminals belong to the project. */
internal class EnvironmentModel(
    private val target: SshEndpoint,
    private val scope: CoroutineScope,
    private val ports: PortForwards,
    private val sample: suspend (SshEndpoint) -> HostResources,
) {
    private val mutable = MutableStateFlow(EnvironmentState())
    val state = mutable.asStateFlow()
    private var polling: Job? = null

    fun dispatch(intent: EnvironmentIntent) {
        val current = state.value
        when (intent) {
            EnvironmentIntent.Refresh -> {
                if (!current.monitoring && !current.refreshing) refresh(false)
            }

            EnvironmentIntent.ToggleMonitor -> {
                if (current.monitoring) {
                    polling?.cancel()
                    mutable.update { it.copy(monitoring = false, refreshing = false) }
                } else if (!current.refreshing) {
                    refresh(true)
                }
            }

            is EnvironmentIntent.Local -> {
                mutable.update { it.copy(local = intent.port) }
            }

            is EnvironmentIntent.Remote -> {
                mutable.update { it.copy(remote = intent.port) }
            }

            EnvironmentIntent.Forward -> {
                if (current.validPorts) {
                    ports.start(target, current.local.toInt(), current.remote.toInt())
                }
            }

            is EnvironmentIntent.StopForward -> {
                ports.stop(intent.port)
            }
        }
    }

    private fun refresh(repeat: Boolean) {
        mutable.update { it.copy(monitoring = repeat, refreshing = true) }
        polling =
            scope.launch {
                do {
                    mutable.update { it.copy(refreshing = true) }
                    try {
                        val result = sample(target)
                        mutable.update {
                            it
                                .copy(
                                    resources = result,
                                    updated = System.currentTimeMillis(),
                                    error = null,
                                    refreshing = false,
                                )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        mutable.update {
                            it
                                .copy(
                                    error = "Refresh failed. Check SSH and folder access.",
                                    monitoring = false,
                                    refreshing = false,
                                )
                        }
                        break
                    }
                    if (repeat) delay(15000L)
                } while (repeat)
            }
    }
}
