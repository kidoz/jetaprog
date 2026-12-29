package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.agent.GitHubPulls
import su.kidoz.jetaprog.app.agent.PullAction
import su.kidoz.jetaprog.app.agent.PullCheckout
import su.kidoz.jetaprog.app.agent.PullReport
import su.kidoz.jetaprog.app.agent.githubRepository
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor

private const val RECHECK_PULL = "The branch or pull request changed. Refresh and review again."
private const val UNKNOWN_RESULT = "Publication unconfirmed. Check GitHub and refresh before retrying."
private val draftWrites = Mutex()

@Serializable
internal data class IntegrationLink(
    val repository: String,
    val number: Int,
) {
    fun valid(): Boolean = number > 0 && githubRepository("https://github.com/$repository.git") == repository
}

@Immutable
internal data class IntegrationPull(
    val plan: IntegrationPlan,
    val report: PullReport? = null,
    val published: Boolean = false,
    val draft: PullAction.Create = PullAction.Create("", "", ""),
    val reviewing: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
) {
    val writing get() = busy && reviewing
    val canReview get() =
        report != null && report.pull == null && !busy && plan.verified &&
            "refs/heads/${draft.base}".localRef() && draft.base != plan.publicationBranch &&
            draft.title.isNotBlank() && draft.title.none(Char::isISOControl) && '\u0000' !in draft.body
}

internal sealed interface IntegrationPullIntent : DashboardIntent {
    data class Open(
        val id: String,
    ) : IntegrationPullIntent

    data object Refresh : IntegrationPullIntent

    data class Watch(
        val enabled: Boolean,
    ) : IntegrationPullIntent

    data class Edit(
        val draft: PullAction.Create,
    ) : IntegrationPullIntent

    data object Review : IntegrationPullIntent

    data class Confirm(
        val review: IntegrationPull,
    ) : IntegrationPullIntent

    data object Back : IntegrationPullIntent
}

@Serializable
private data class PublicationReply(
    val repository: String? = null,
    val error: String? = null,
)

/** Git runs on the SSH host. The local GitHub CLI handles all GitHub API calls. */
internal class IntegrationPulls(
    private val processes: ProcessExecutor,
) {
    private val github = GitHubPulls(processes)

    private suspend fun origin(
        plan: IntegrationPlan,
        publish: String? = null,
    ): String {
        val branch = plan.target
        val input =
            buildJsonObject {
                put("root", branch.endpoint.folder)
                put("resolved", branch.resolved)
                put("ref", branch.ref)
                put("head", branch.head)
                put("maxBytes", MAX_FILE_BYTES)
                if (publish != null) put("publish", publish)
            }
        val config =
            ProcessConfig(
                command = branch.endpoint.publicationCommand(),
                standardInput = input.toString(),
                timeoutMillis = 60000L,
            )
        val result = processes.executeRaw(config).getOrThrow()
        check(result.isSuccess) { "Unable to check the SSH host. Verify the connection." }
        val reply = Json.decodeFromString<PublicationReply>(result.stdout)
        val repository = checkNotNull(reply.repository) { reply.error ?: "Check origin on the SSH host." }
        check(IntegrationLink(repository, 1).valid()) { "Expected a GitHub.com origin." }
        return repository
    }

    suspend fun read(
        view: IntegrationPull,
        target: MergeCheckout,
    ): IntegrationPull {
        val plan = view.plan
        check(plan.verified)
        val link = plan.pull
        val repository = link?.repository ?: origin(plan)
        if (view.reviewing) check(repository == view.report?.checkout?.repository) { RECHECK_PULL }
        val checkout = PullCheckout(target.copy.path, repository, plan.publicationBranch, plan.target.head)
        val report =
            if (link != null) {
                val tracked = github.tracked(checkout, link.number)
                PullReport(checkout, tracked.baseRefName, tracked)
            } else {
                github.load(checkout, reviews = true)
            }
        val published = report.pull != null || github.published(checkout)
        val draft =
            if (view.draft == PullAction.Create("", "", "")) {
                PullAction.Create(report.base, "Integrate ${plan.sources.joinToString { it.name }}", "")
            } else {
                view.draft
            }
        return view.copy(report = report, published = published, draft = draft, error = null)
    }

    suspend fun create(
        view: IntegrationPull,
        target: MergeCheckout,
        current: () -> Boolean,
    ): IntegrationPull =
        draftWrites.withLock {
            check(view.reviewing && view.canReview && current()) { CHANGED_PLAN }
            val checkout = checkNotNull(view.report).checkout
            val latest = read(view, target)
            github.checkBase(checkout, view.draft.base)
            check(latest.report == view.report && latest.published == view.published && current()) { RECHECK_PULL }
            try {
                if (!latest.published) {
                    check(origin(view.plan, checkout.repository) == checkout.repository)
                }
                check(current())
                val number = github.draft(checkout, view.draft)
                val pull = github.tracked(checkout, number)
                check(pull.headRefOid == checkout.sha && pull.baseRefName == view.draft.base && pull.isDraft)
                view.copy(report = PullReport(checkout, pull.baseRefName, pull), published = true, reviewing = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error(UNKNOWN_RESULT)
            }
        }
}

internal class IntegrationPullModel(
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val dashboard: MutableStateFlow<DashboardState>,
    private val journal: TaskJournal?,
    private val verifier: MergeVerifier?,
    private val client: IntegrationPulls?,
    private val agentBusy: (Set<String>) -> Boolean,
    private val monitor: IntegrationMonitor?,
) {
    private var reading: Job? = null

    init {
        if (monitor != null) {
            scope.launch {
                monitor.state.collect { watches ->
                    dashboard.update { state ->
                        val view = state.pull
                        val watch = watches[view?.plan?.id]
                        val updated =
                            if (view != null && watch != null && !view.busy) {
                                view.copy(report = watch.report, error = null)
                            } else if (view != null && !view.busy && state.watches[view.plan.id]?.unavailable == true) {
                                view.copy(report = null, error = "Status unavailable. Refresh to check GitHub.")
                            } else {
                                view
                            }
                        state.copy(watches = watches, pull = updated)
                    }
                }
            }
        }
    }

    fun dispatch(intent: IntegrationPullIntent) {
        val state = dashboard.value
        if (state.summary != null || journal == null) return
        val view = state.pull
        if (view == null) {
            if (intent is IntegrationPullIntent.Open) {
                val plan =
                    journal.state.value.integrations
                        .singleOrNull { it.id == intent.id && it.verified } ?: return
                if (state.guide != null && (state.guide.busy || state.guide.saved?.id != plan.id)) return
                val watch = monitor?.state?.value?.get(plan.id)
                if (watch?.active == true) {
                    publish(IntegrationPull(plan, watch.report, published = true))
                } else if (state.integrations || state.guide != null) {
                    if (watch != null) monitor.stop(plan.id)
                    request(IntegrationPull(plan))
                }
            }
            return
        }
        if (view.writing) return
        if (intent == IntegrationPullIntent.Back) {
            reading?.cancel()
            publish(if (view.reviewing) view.copy(reviewing = false) else null)
            return
        }
        if (view.busy) return
        when (intent) {
            is IntegrationPullIntent.Edit -> {
                if (view.report?.pull == null && !view.reviewing) {
                    publish(view.copy(draft = intent.draft))
                }
            }

            IntegrationPullIntent.Review -> {
                if (!view.reviewing && view.canReview) publish(view.copy(reviewing = true))
            }

            is IntegrationPullIntent.Confirm -> {
                if (view.reviewing && intent.review === view) request(view)
            }

            IntegrationPullIntent.Refresh -> {
                if (!view.reviewing && monitor?.refresh(view.plan.id) != true) {
                    monitor?.stop(view.plan.id)
                    request(view)
                }
            }

            is IntegrationPullIntent.Watch -> {
                if (!intent.enabled) {
                    monitor?.stop(view.plan.id)
                } else if (monitor?.start(view) != true) {
                    publish(view.copy(error = "Open and trust the saved target project, then refresh."))
                }
            }

            else -> {
                return
            }
        }
    }

    private fun publish(next: IntegrationPull?) =
        dashboard.update {
            val guide =
                if (next != null && it.guide?.saved?.id == next.plan.id) {
                    it.guide.copy(saved = next.plan)
                } else {
                    it.guide
                }
            it.copy(pull = next, guide = guide, error = null)
        }

    private fun request(view: IntegrationPull) {
        val storage = journal ?: return
        val pending = view.copy(busy = true, error = null)
        publish(pending)
        reading =
            scope.launch {
                val plan = view.plan

                fun current() =
                    storage.state.value.integrations
                        .any { it === plan }
                val result =
                    try {
                        check(current()) { CHANGED_PLAN }
                        val target = plan.target.checkout(copies.overview())
                        check(verifier?.trusted?.invoke(target) == true && client != null) {
                            "Open and trust the target project to use GitHub."
                        }
                        val next =
                            if (view.reviewing) {
                                check(target.copy.pending == 0 && !agentBusy(setOf(target.copy.path))) {
                                    "Resolve pending sync and stop active agents before publishing."
                                }
                                client.create(view, target, ::current)
                            } else {
                                client.read(view, target)
                            }
                        check(current()) { CHANGED_PLAN }
                        val report = checkNotNull(next.report)
                        val pull = report.pull
                        if (plan.pull == null && pull != null && report.current) {
                            val linked = plan.copy(pull = IntegrationLink(report.checkout.repository, pull.number))
                            storage.integration(scope, plan, linked).join()
                            check(
                                storage.state.value.integrations
                                    .any { it === linked },
                            ) { CHANGED_PLAN }
                            next.copy(plan = linked)
                        } else {
                            next
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        val reason =
                            (failure as? IllegalStateException)?.message ?: "Unable to read GitHub. Check SSH and gh."
                        view.copy(report = null, reviewing = false, error = reason)
                    }
                if (dashboard.value.pull === pending) {
                    val watch = monitor?.state?.value?.get(plan.id)
                    publish(if (watch == null) result else result.copy(report = watch.report, error = null))
                }
            }
    }
}
