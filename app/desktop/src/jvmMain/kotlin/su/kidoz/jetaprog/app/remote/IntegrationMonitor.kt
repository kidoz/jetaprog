package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.TrustDecision
import su.kidoz.jetaprog.app.agent.CiStatus
import su.kidoz.jetaprog.app.agent.GitHubPull
import su.kidoz.jetaprog.app.agent.PullCheckout
import su.kidoz.jetaprog.app.agent.PullReport
import su.kidoz.jetaprog.app.notification.NotificationCenter

internal class WatchProject(
    val scope: CoroutineScope,
    val trust: StateFlow<TrustDecision>,
    val notifications: NotificationCenter,
    val read: suspend (PullCheckout, Int) -> GitHubPull,
)

internal data class PullWatch(
    val report: PullReport,
    val checked: Long? = null,
    val refreshing: Boolean = false,
    val unavailable: Boolean = false,
) {
    val pull get() = checkNotNull(report.pull)
    val active get() = pull.open
    val badge get() =
        when {
            unavailable -> {
                "#${pull.number} · Status unavailable"
            }

            !report.current -> {
                "#${pull.number} · Head changed"
            }

            else -> {
                pull.badge +
                    when (pull.reviewDecision) {
                        "APPROVED" -> " · Approved"
                        "CHANGES_REQUESTED" -> " · Changes requested"
                        else -> ""
                    }
            }
        }
}

/** Shared across dashboards. Each poll runs in the target project's lifetime. */
internal class IntegrationMonitor(
    private val archive: StateFlow<TaskArchive>,
    private val owner: (String) -> WatchProject?,
) {
    private val mutable = MutableStateFlow<Map<String, PullWatch>>(emptyMap())
    val state = mutable.asStateFlow()
    private val jobs = mutableMapOf<String, Job>()
    private val requests = mutableMapOf<String, Channel<Unit>>()

    @Synchronized
    fun start(view: IntegrationPull): Boolean {
        val plan = view.plan
        val link = plan.pull ?: return false
        val report = view.report ?: return false
        val checkout = report.checkout
        val project = owner(checkout.path) ?: return false
        if (!plan.verified || !report.current || !link.valid() || report.pull?.open != true ||
            link.number != report.pull.number ||
            link.repository != checkout.repository || checkout.branch != plan.publicationBranch ||
            checkout.sha != plan.target.head || !valid(project, plan)
        ) {
            return false
        }
        val id = plan.id
        if (state.value[id]?.active == true) return true
        stop(id)
        val requestsForPull = Channel<Unit>(Channel.CONFLATED)
        val job =
            project.scope.launch(start = CoroutineStart.LAZY) {
                // Keep the final closed/merged result visible until the plan or project goes away.
                launch {
                    combine(archive, project.trust) { saved, trust ->
                        saved.integrations.contains(plan) && trust == TrustDecision.TRUSTED
                    }.first { !it }
                    finish(id, requestsForPull)
                }
                while (isActive) {
                    withTimeoutOrNull(POLL_MS) { requestsForPull.receive() }
                    if (!valid(project, plan) || !beginRead(id, requestsForPull)) break
                    val result =
                        try {
                            project.read(checkout, link.number)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                    if (!isActive || !valid(project, plan)) break
                    if (!record(id, requestsForPull, result, project.notifications)) break
                }
            }
        jobs[id] = job
        requests[id] = requestsForPull
        mutable.value += id to PullWatch(report)
        job.invokeOnCompletion { finish(id, requestsForPull) }
        job.start()
        return job.isActive
    }

    @Synchronized
    private fun beginRead(
        id: String,
        request: Channel<Unit>,
    ): Boolean {
        if (requests[id] !== request || jobs[id]?.isActive != true) return false
        mutable.value += id to state.value.getValue(id).copy(refreshing = true)
        return true
    }

    private fun valid(
        project: WatchProject,
        plan: IntegrationPlan,
    ) = project.scope.isActive && project.trust.value == TrustDecision.TRUSTED &&
        archive.value.integrations.contains(plan)

    @Synchronized
    fun refresh(id: String): Boolean {
        if (state.value[id]?.active != true) return false
        return requests[id]?.trySend(Unit)?.isSuccess == true
    }

    @Synchronized
    fun stop(id: String) {
        requests.remove(id)
        mutable.value -= id
        jobs.remove(id)?.cancel()
    }

    @Synchronized
    private fun finish(
        id: String,
        request: Channel<Unit>,
    ) {
        if (requests[id] === request) stop(id)
    }

    @Synchronized
    private fun record(
        id: String,
        request: Channel<Unit>,
        result: GitHubPull?,
        center: NotificationCenter,
    ): Boolean {
        if (requests[id] !== request || jobs[id]?.isActive != true) return false
        val old = state.value.getValue(id)
        val next =
            if (result == null) {
                old.copy(unavailable = true, refreshing = false)
            } else {
                PullWatch(old.report.copy(base = result.baseRefName, pull = result), System.currentTimeMillis())
            }
        mutable.value += id to next
        center.changes(old, next)
        return next.active
    }
}

private const val POLL_MS = 60_000L

private fun NotificationCenter.changes(
    old: PullWatch,
    next: PullWatch,
) {
    val pull = next.pull
    val name = "${next.report.checkout.repository} #${pull.number}"
    val detail = "$name · ${pull.headRefOid.take(12)}"
    when {
        next.unavailable -> {
            if (!old.unavailable) warning("PR status unavailable", "$name · Retrying in one minute")
        }

        !next.active -> {
            info("Pull request ${pull.state.lowercase()}", detail)
        }

        !next.report.current -> {
            if (old.report.current) warning("PR head changed", "$name · Review the new commit on GitHub")
        }

        else -> {
            if (pull.ci == CiStatus.FAILED && (old.pull.ci != CiStatus.FAILED || !old.report.current)) {
                warning("CI failed", detail)
            }
            if (pull.reviewDecision == "CHANGES_REQUESTED" && old.pull.reviewDecision != pull.reviewDecision) {
                warning("Changes requested", detail)
            }
            val approvals = pull.approvals() - old.pull.approvals()
            when {
                pull.reviewDecision == "APPROVED" && old.pull.reviewDecision != "APPROVED" -> {
                    success(
                        "PR approved",
                        detail,
                    )
                }

                approvals.isNotEmpty() -> {
                    success("New review approval", "$name · ${approvals.joinToString { "@$it" }}")
                }
            }
        }
    }
}

private fun GitHubPull.approvals() =
    latestReviews.filter { it.state == "APPROVED" }.mapNotNull { it.author?.login }.toSet()
