package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlin.time.TimeSource

/** Counts at the last review. SSH probes never refresh this snapshot. */
@Serializable
internal data class SyncSummary(
    val checkedAt: Long,
    val incoming: Int,
    val outgoing: Int,
    val conflicts: Int,
    val missing: Int,
    val skipped: Int,
)

internal fun List<RemoteChange>.summary(skipped: Int): SyncSummary =
    SyncSummary(
        System.currentTimeMillis(),
        count { it.direction == SyncDirection.PULL },
        count { it.direction == SyncDirection.PUSH },
        count { it.direction == SyncDirection.CONFLICT },
        count { it.direction == SyncDirection.MISSING },
        skipped,
    )

internal data class SavedWorkspace(
    val target: SshEndpoint,
    val path: String,
    val available: Boolean,
    val summary: SyncSummary? = null,
    val pending: Int = 0,
    val resolved: String = target.folder,
)

internal data class ConnectionCheck(
    val finished: Long? = null,
    val elapsedMs: Long = 0,
    val failure: String? = null,
)

@Immutable
internal data class DashboardState(
    val workspaces: List<SavedWorkspace> = emptyList(),
    val loading: Boolean = true,
    val selected: SshEndpoint? = null,
    val query: String = "",
    val checks: Map<SshEndpoint, ConnectionCheck> = emptyMap(),
    val error: String? = null,
    val coordination: CoordinationState? = null,
    val history: TaskFilters? = null,
    val archive: TaskArchive = TaskArchive(),
    val comparison: TaskComparison? = null,
    val guide: GuidedMerge? = null,
    val integrations: Boolean = false,
    val summary: IntegrationPlan? = null,
    val pull: IntegrationPull? = null,
    val watches: Map<String, PullWatch> = emptyMap(),
) {
    val visible get() = workspaces.filter { it.target.label.contains(query.trim(), ignoreCase = true) }
    val checking get() = checks.values.any { it.finished == null }
}

internal sealed interface DashboardIntent {
    data class Search(
        val query: String,
    ) : DashboardIntent

    data class Select(
        val target: SshEndpoint,
    ) : DashboardIntent

    data class Check(
        val target: SshEndpoint,
    ) : DashboardIntent

    data object CheckAll : DashboardIntent

    data class Open(
        val target: SshEndpoint,
    ) : DashboardIntent
}

/** The dialog owns the SSH checks. Explicit PR watches belong to the target project. */
internal class DashboardModel(
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    launchTasks: (
        SavedWorkspace,
        List<SavedWorkspace>,
        List<TaskAssignment>,
    ) -> String? = { _, _, _ -> "No agent host." },
    private val journal: TaskJournal? = null,
    agentBusy: (Set<String>) -> Boolean = { false },
    verifier: MergeVerifier? = null,
    pulls: IntegrationPulls? = null,
    monitor: IntegrationMonitor? = null,
    private val onOpen: (String) -> Unit,
) {
    private val mutable = MutableStateFlow(DashboardState())
    val state = mutable.asStateFlow()
    private val permits = Semaphore(3)
    private val guidedMerge = GuidedMergeModel(copies, scope, mutable, agentBusy, verifier, journal)
    private val publication = IntegrationPullModel(copies, scope, mutable, journal, verifier, pulls, agentBusy, monitor)
    private val comparison = TaskComparisonModel(copies, scope, mutable)
    private val coordination = WorktreeCoordination(copies, scope, mutable, launchTasks)

    suspend fun load(current: String?) {
        journal?.load()
        val saved = copies.overview().sortedByDescending { it.path == current }
        mutable.update { it.copy(workspaces = saved, loading = false, selected = saved.firstOrNull()?.target) }
    }

    fun dispatch(intent: DashboardIntent) {
        if (state.value.pull != null && intent !is IntegrationPullIntent) return
        if (state.value.guide != null && intent !is GuideIntent && intent !is IntegrationPullIntent) return
        if (state.value.integrations && intent !is PlanIntent && intent !is GuideIntent &&
            intent !is IntegrationPullIntent
        ) {
            return
        }
        when (intent) {
            is IntegrationPullIntent -> {
                publication.dispatch(intent)
            }

            is PlanIntent -> {
                guidedMerge.history(intent)
            }

            is GuideIntent -> {
                guidedMerge.dispatch(intent)
            }

            is ComparisonIntent -> {
                comparison.dispatch(intent, journal?.state?.value ?: return)
            }

            is JournalIntent -> {
                when (intent) {
                    is JournalIntent.History -> {
                        mutable.update { it.copy(history = intent.filters, error = null) }
                    }

                    is JournalIntent.Remove -> {
                        journal?.remove(scope, intent.id)
                    }

                    is JournalIntent.Template -> {
                        journal?.template(scope, intent.name, intent.text)
                    }

                    is JournalIntent.Restore -> {
                        val record =
                            journal
                                ?.state
                                ?.value
                                ?.records
                                ?.singleOrNull { it.task.id == intent.id } ?: return
                        coordination.restore(record, intent.retryWith)
                    }
                }
            }

            is CoordinationIntent -> {
                coordination.dispatch(intent)
            }

            is DashboardIntent.Search -> {
                mutable.update { it.copy(query = intent.query) }
            }

            is DashboardIntent.Select -> {
                mutable.update { it.copy(selected = intent.target, error = null) }
            }

            is DashboardIntent.Check -> {
                checkHost(intent.target)
            }

            DashboardIntent.CheckAll -> {
                state.value.visible.forEach { checkHost(it.target) }
            }

            is DashboardIntent.Open -> {
                scope.launch {
                    val path =
                        try {
                            copies.localPath(intent.target)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            mutable.update {
                                it.copy(error = "Local copy unavailable. Check the directory and compare files.")
                            }
                            return@launch
                        }
                    onOpen(path)
                }
            }
        }
    }

    private fun checkHost(target: SshEndpoint) {
        val previous = state.value.checks[target]
        if (previous != null && previous.finished == null) return
        mutable.update { it.copy(checks = it.checks + (target to ConnectionCheck())) }
        scope.launch {
            val result =
                permits.withPermit {
                    val started = TimeSource.Monotonic.markNow()
                    val reason =
                        try {
                            copies.checkConnection(target)
                            null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            (failure as? IllegalStateException)?.message ?: "Unable to check this workspace."
                        }
                    ConnectionCheck(System.currentTimeMillis(), started.elapsedNow().inWholeMilliseconds, reason)
                }
            mutable.update { it.copy(checks = it.checks + (target to result)) }
        }
    }
}
