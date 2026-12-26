package su.kidoz.jetaprog.app.agent

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

private const val POLL_INTERVAL = 60000L
private const val RECENT_EVENTS = 4

@Immutable
internal data class PullState(
    val report: PullReport? = null,
    val busy: Boolean = false,
    val watching: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val comments: List<PullComment>? = null,
    val log: Pair<PullCheck, String>? = null,
    val events: List<String> = emptyList(),
) {
    val badge: String? get() = if (error == null) report?.pull?.badge else "GitHub unavailable"
    val failed: Boolean get() = error == null && report?.pull?.let { it.open && it.ci == CiStatus.FAILED } == true

    fun refreshed(
        next: PullReport,
        message: String?,
    ): PullState {
        val old = report?.pull
        val pull = next.pull
        val same =
            old != null && old.number == pull?.number && next.checkout == report.checkout &&
                old.headRefOid == pull.headRefOid
        val event =
            when {
                message != null -> message
                pull == null -> null
                old?.badge != pull.badge -> pull.badge
                old.reviewDecision != pull.reviewDecision -> pull.reviewDecision
                else -> null
            }
        val recent =
            if (report?.checkout?.branch == next.checkout.branch &&
                report.checkout.repository == next.checkout.repository
            ) {
                events
            } else {
                emptyList()
            }
        return copy(
            report = next,
            error = null,
            notice = message,
            comments = comments.takeIf { same },
            log = log?.takeIf { same && it.first in pull.checks },
            events = (listOfNotNull(event) + recent).take(RECENT_EVENTS),
        )
    }
}

/** Per-project, opt-in monitoring. Closing a checkout drops its cached remote text and stops its requests. */
internal class GitHubWorkspace(
    private val scope: CoroutineScope,
    private val client: GitHubPulls,
    private val trusted: () -> Boolean,
    private val open: (String) -> Boolean,
    private val pollMillis: Long = POLL_INTERVAL,
) {
    private val entries = MutableStateFlow<Map<String, PullState>>(emptyMap())
    val states = entries.asStateFlow()
    private val requests = mutableMapOf<String, Job>()
    private val monitors = mutableMapOf<String, Job>()
    private var closed = false

    @Synchronized
    fun watch(
        path: String,
        enabled: Boolean,
    ) {
        monitors.remove(path)?.cancel()
        if (closed || !open(path)) return
        val current = entries.value[path] ?: return
        val watch = enabled && trusted() && current.report != null
        entries.update { it + (path to current.copy(watching = watch)) }
        if (watch) {
            monitors[path] =
                scope.launch {
                    while (isActive) {
                        delay(pollMillis)
                        if (entries.value[path]?.watching == true) submit(path, PullAction.Refresh)
                    }
                }
        }
    }

    @Synchronized
    fun submit(
        path: String,
        action: PullAction,
        expected: PullReport? = null,
        cleanup: suspend (PullReport) -> Unit = { error("Cleanup unavailable.") },
    ) {
        if (closed || path in requests || !open(path)) return
        val current = entries.value[path] ?: PullState()
        if (!trusted()) {
            entries.update { it + (path to PullState(error = "GitHub requires a trusted project.")) }
            return
        }
        if (action != PullAction.Refresh && (expected == null || current.report != expected)) {
            entries.update { it + (path to current.copy(error = "The preview changed. Refresh first.")) }
            return
        }
        entries.update { it + (path to current.copy(busy = true, error = null, notice = null)) }
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                val result =
                    try {
                        perform(path, current, action, cleanup)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: SerializationException) {
                        current.copy(error = "Unexpected GitHub response. Check your gh version.", notice = null)
                    } catch (failure: Exception) {
                        val reason =
                            if (failure is IllegalStateException ||
                                failure is IllegalArgumentException
                            ) {
                                failure.message
                            } else {
                                null
                            }
                        current
                            .copy(
                                error = reason ?: "Could not read GitHub data. Check origin and gh authentication.",
                                notice = null,
                            )
                    }
                synchronized(this@GitHubWorkspace) {
                    if (requests[path] === coroutineContext[Job] && open(path)) {
                        val watching = entries.value[path]?.watching == true
                        entries.update { it + (path to result.copy(busy = false, watching = watching)) }
                    }
                }
            }
        requests[path] = job
        job.invokeOnCompletion {
            synchronized(this) { requests.remove(path, job) }
        }
        job.start()
    }

    private suspend fun perform(
        path: String,
        current: PullState,
        action: PullAction,
        cleanup: suspend (PullReport) -> Unit,
    ): PullState {
        if (action == PullAction.Refresh) return current.refreshed(client.load(path), null)
        val report = checkNotNull(current.report)
        val message =
            when (action) {
                PullAction.Refresh -> {
                    null
                }

                PullAction.Comments -> {
                    return current.copy(comments = client.comments(report), error = null, notice = null)
                }

                is PullAction.Log -> {
                    return current
                        .copy(log = action.check to client.failedLog(report, action.check), error = null, notice = null)
                }

                is PullAction.Retry -> {
                    client.retry(report, action.check)
                    "Requested a retry for ${action.check.label}"
                }

                is PullAction.Create -> {
                    client.create(report, action)
                    "Created pull request"
                }

                PullAction.Push -> {
                    client.publish(report)
                    "Pushed ${report.revision}"
                }

                PullAction.Merge -> {
                    client.merge(report)
                    "Merged #${report.pull?.number}"
                }

                PullAction.Cleanup -> {
                    client.checkCleanup(report)
                    cleanup(report)
                    return current
                }
            }
        return try {
            current.refreshed(client.load(path), message)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            current.copy(notice = message, error = "Status unavailable. Refresh before taking another action.")
        }
    }

    @Synchronized
    fun forget(path: String) {
        monitors.remove(path)?.cancel()
        requests.remove(path)?.cancel()
        entries.update { it - path }
    }

    suspend fun shutdown() {
        val jobs =
            synchronized(this) {
                closed = true
                val active = requests.values.toList() + monitors.values
                entries.value = emptyMap()
                active
            }
        jobs.forEach { it.cancel() }
        jobs.joinAll()
    }
}
