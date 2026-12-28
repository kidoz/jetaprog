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

internal data class MergeCheckout(
    val copy: SavedWorkspace,
    val ref: String,
    val head: String,
) {
    val branch get() = ref.removePrefix("refs/heads/")

    fun incoming(source: MergeCheckout) = IntegrationTarget(ref, head, source.ref, source.head)
}

@Immutable
internal data class GuidedMerge(
    val targets: List<MergeCheckout> = emptyList(),
    val target: MergeCheckout? = null,
    val sources: List<MergeCheckout> = emptyList(),
    val completed: Int = 0,
    val preview: IntegrationState? = null,
    val busy: Boolean = false,
    val writing: Boolean = false,
    val attempted: Boolean = false,
    val verification: Verification = Verification(),
    val message: String? = null,
    val error: String? = null,
) {
    val finished get() =
        sources.isNotEmpty() && completed == sources.size && !verification.failed &&
            verification.running == null
    val current get() = sources.getOrNull(completed)
}

internal sealed interface GuideIntent : DashboardIntent {
    data object Open : GuideIntent

    data object Back : GuideIntent

    data object Refresh : GuideIntent

    data class Select(
        val target: MergeCheckout,
    ) : GuideIntent

    data class Review(
        val action: GitAction,
    ) : GuideIntent

    data class Approve(
        val review: IntegrationState,
    ) : GuideIntent
}

private const val STALE_PLAN = "A worktree changed. Compare the tasks again before merging."
private const val OTHER_OPERATION = "Finish the existing Git operation in Merge / rebase on the target first."
private val guidedWrites = Mutex()

/** Each approval is bound to the displayed preview. A lost reply requires fresh host state. */
internal class GuidedMergeModel(
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val dashboard: MutableStateFlow<DashboardState>,
    private val agentBusy: (Set<String>) -> Boolean,
    private val verifier: MergeVerifier?,
) {
    private var reading: Job? = null

    fun dispatch(intent: GuideIntent) {
        val state = dashboard.value
        val comparison = state.comparison ?: return
        if (comparison.busy || comparison.detail != null || comparison.results.size !in 2..MAX_COMPARE_TASKS) return
        val guide = state.guide
        if (guide == null) {
            if (intent == GuideIntent.Open) {
                request(GuidedMerge()) { targets(comparison.results) }
            }
            return
        }
        if (intent == VerificationIntent.Stop && guide.verification.running != null) {
            reading?.cancel()
            val stopped = CheckResult(error = "Stopped waiting. Check the host for a running command before retrying.")
            val attempt = CheckAttempt(guide.verification.running, stopped, 0)
            publish(guide.copy(busy = false, writing = false, verification = guide.verification.record(attempt)))
            return
        }
        if (guide.writing) return
        if (intent == GuideIntent.Back) {
            reading?.cancel()
            when {
                guide.verification.reporting || guide.verification.choices != null -> {
                    publish(guide.copy(verification = guide.verification.copy(reporting = false, choices = null)))
                }

                guide.preview?.review != null -> {
                    publish(guide.copy(preview = guide.preview.copy(review = null)))
                }

                guide.attempted -> {
                    dashboard.update {
                        it.copy(guide = null, comparison = TaskComparison(comparison.ids))
                    }
                }

                guide.target != null -> {
                    publish(GuidedMerge(targets = guide.targets))
                }

                else -> {
                    publish(null)
                }
            }
            return
        }
        if (guide.busy) return
        if (intent is VerificationIntent) {
            verification(guide, intent)
            return
        }
        if (guide.verification.failed || guide.verification.reporting || guide.verification.choices != null) return
        when (intent) {
            is VerificationIntent -> {
                return
            }

            GuideIntent.Open, GuideIntent.Back -> {
                return
            }

            is GuideIntent.Select -> {
                if (guide.target != null || intent.target !in guide.targets) return
                val dest = intent.target
                val sources =
                    comparison.results.filter { it.record.resolved != dest.copy.resolved }.map { result ->
                        val saved =
                            state.workspaces.single {
                                it.target == result.record.target && it.resolved == result.record.resolved
                            }
                        MergeCheckout(saved, "refs/heads/${result.task.branch}", result.status.head)
                    }
                val next = guide.copy(target = dest, sources = sources)
                request(next) { preview(next) }
            }

            GuideIntent.Refresh -> {
                if (guide.preview?.review != null) return
                if (guide.target == null) {
                    request(GuidedMerge()) { targets(comparison.results) }
                } else {
                    request(guide) { preview(guide.copy(message = null), refresh = true) }
                }
            }

            is GuideIntent.Review -> {
                val view = guide.preview ?: return
                if (view.review != null || !view.permits(intent.action) || intent.action == GitAction.REBASE) return
                publish(guide.copy(preview = view.copy(review = intent.action)))
            }

            is GuideIntent.Approve -> {
                val view = guide.preview ?: return
                if (view !== intent.review || view.review == null || !view.permits(view.review)) return
                request(guide.copy(attempted = true), writing = true) {
                    if (view.review != GitAction.ABORT_INTEGRATION && guide.verification.selected.isNotEmpty()) {
                        checkNotNull(verifier).authorize(checkNotNull(guide.target), guide.verification.selected)
                    }
                    guidedWrites.withLock { apply(guide, view) }
                }
            }
        }
    }

    private fun verification(
        guide: GuidedMerge,
        intent: VerificationIntent,
    ) {
        val target = guide.target ?: return
        val checks = guide.verification
        if (guide.preview?.review != null || checks.reporting) return
        when (intent) {
            VerificationIntent.Configure -> {
                if (checks.failed || guide.preview == null || checks.choices != null) return
                val choices = verifier?.choices?.invoke(target).orEmpty()
                val selected = checks.selected.filter { choices.any(it::matches) }
                publish(guide.copy(verification = checks.copy(choices = choices, selected = selected)))
            }

            is VerificationIntent.Toggle -> {
                val option = checks.choices?.singleOrNull { it.id == intent.id } ?: return
                val selected =
                    if (checks.selected.any { it.id == option.id }) {
                        checks.selected.filterNot { it.id == option.id }
                    } else {
                        checks.selected + option
                    }
                publish(guide.copy(verification = checks.copy(selected = selected)))
            }

            VerificationIntent.Done -> {
                publish(guide.copy(verification = checks.copy(choices = null)))
            }

            VerificationIntent.Report -> {
                if (checks.choices == null) publish(guide.copy(verification = checks.copy(reporting = true)))
            }

            VerificationIntent.Retry -> {
                if (!checks.failed || checks.receipts.last().head != target.head) return
                request(guide, writing = true, retry = true) { guide.copy(message = null) }
            }

            VerificationIntent.Stop -> {
                return
            }
        }
    }

    private fun publish(next: GuidedMerge?) = dashboard.update { it.copy(guide = next) }

    private fun request(
        before: GuidedMerge,
        writing: Boolean = false,
        retry: Boolean = false,
        block: suspend () -> GuidedMerge,
    ) {
        var pending = before.copy(preview = null, busy = true, writing = writing, message = null, error = null)
        publish(pending)
        reading =
            scope.launch {
                var confirmed: GuidedMerge? = null
                val result =
                    try {
                        val next = block().copy(busy = false, writing = false, error = null)
                        if (retry || (writing && next.completed > before.completed)) {
                            val verified =
                                verify(next) { progress ->
                                    pending = progress
                                    publish(progress)
                                }
                            confirmed = verified
                            if (verified.finished || verified.verification.failed) {
                                verified
                            } else {
                                pending = verified.copy(busy = true, writing = true)
                                publish(pending)
                                preview(verified)
                            }
                        } else {
                            next
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        val reason =
                            (failure as? IllegalStateException)?.message
                                ?: "Unable to verify the merge. Check Git and SSH."
                        val text =
                            when {
                                confirmed != null -> "Next preview stopped. $reason"
                                writing -> "$reason Check the host and Git history before retrying."
                                else -> reason
                            }
                        (confirmed ?: pending).copy(busy = false, writing = false, error = text)
                    }
                dashboard.update { if (it.guide === pending) it.copy(guide = result) else it }
            }
    }

    private suspend fun verify(
        guide: GuidedMerge,
        progress: (GuidedMerge) -> Unit,
    ): GuidedMerge {
        val target = checkNotNull(guide.target)
        var checks = guide.verification
        for (command in checks.selected.drop(checks.receipts.last().passed)) {
            progress(guide.copy(busy = true, writing = true, verification = checks.copy(running = command.label)))
            val attempt =
                try {
                    val runner = checkNotNull(verifier)
                    runner.authorize(target, listOf(command))
                    validate(guide, refresh = false)
                    runner.execute(target, command)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    val problem = (failure as? IllegalStateException)?.message ?: "Unable to verify the target."
                    CheckAttempt(command.label, CheckResult(error = problem), 0)
                }
            checks = checks.record(attempt)
            if (!attempt.result.passed) break
        }
        return guide.copy(verification = checks)
    }

    private suspend fun targets(results: List<TaskResult>): GuidedMerge {
        val first = results.first().record
        val list = checkNotNull(copies.git(first.target, first.resolved, GitRequest(GitAction.WORKTREES)).worktrees)
        val saved = copies.overview()
        for (result in results) {
            val row = list.entries.singleOrNull { it.path == result.record.resolved }
            check(row != null && row.branch == result.task.branch && row.head == result.status.head) { STALE_PLAN }
        }
        val choices =
            list.entries.mapNotNull { row ->
                if (!row.available || row.locked || row.ref.isEmpty() ||
                    !gitObject.matches(row.head)
                ) {
                    return@mapNotNull null
                }
                val endpoint = first.target.copy(folder = row.path)
                val copy = saved.firstOrNull { it.checkout() == endpoint } ?: return@mapNotNull null
                MergeCheckout(copy, row.ref, row.head)
            }
        check(choices.isNotEmpty()) { "Save an available branch checkout in Remote Workspaces first." }
        return GuidedMerge(targets = choices)
    }

    private suspend fun MergeCheckout.git(query: GitRequest) = copies.git(copy.target, copy.resolved, query)

    private suspend fun validate(
        guide: GuidedMerge,
        refresh: Boolean,
    ): MergeCheckout {
        val target = checkNotNull(guide.target)
        val saved = copies.overview()
        val checkouts = guide.sources + target
        val paths = mutableSetOf<String>()
        for (item in checkouts) {
            val aliases = saved.filter { it.checkout() == item.copy.checkout() }
            check(aliases.any { it.target == item.copy.target }) { STALE_PLAN }
            check(aliases.none { it.pending > 0 }) { "Resolve pending sync for ${item.branch} first." }
            paths.addAll(aliases.map { it.path })
        }
        val list = checkNotNull(target.git(GitRequest(GitAction.WORKTREES)).worktrees)
        val active = list.active
        check(
            active.path == target.copy.resolved && active.ref == target.ref && !active.locked &&
                (refresh || active.head == target.head),
        ) { STALE_PLAN }
        for (source in guide.sources) {
            val row = list.entries.singleOrNull { it.path == source.copy.resolved }
            check(row != null && row.available && !row.locked && row.ref == source.ref && row.head == source.head) {
                STALE_PLAN
            }
            check(row.changes == 0) { "Commit or stash changes on ${row.branch} and compare again." }
        }
        check(!agentBusy(paths)) { "Wait for active agents and stop agent terminals before merging." }
        return target.copy(head = active.head)
    }

    private suspend fun preview(
        guide: GuidedMerge,
        refresh: Boolean = false,
    ): GuidedMerge {
        val target = validate(guide, refresh)
        val live = target.git(GitRequest(GitAction.INTEGRATION))
        check(live.head == target.head && live.branch == target.branch) { STALE_PLAN }
        val operation = checkNotNull(live.integration)
        val paused = operation.paused

        fun refreshed(
            count: Int,
            view: IntegrationState? = null,
        ): GuidedMerge {
            // A host refresh can move the plan backwards if a prior merge was undone externally.
            val included = guide.sources.take(count)
            val checks = guide.verification
            val retained = checks.receipts.filter { it.source in included }
            return guide.copy(
                target = target,
                completed = count,
                preview = view,
                verification = checks.copy(receipts = retained),
            )
        }
        if (paused != null) {
            val index = guide.sources.indexOfFirst { it.head == paused.onto }
            check(
                index >= 0 && paused.operation == GitAction.MERGE &&
                    paused.current == target.ref && paused.original == target.head,
            ) { OTHER_OPERATION }
            // Reopening the dashboard loses the cursor. Verify every earlier tip is in HEAD before restoring it.
            for (prior in guide.sources.take(index)) {
                if (prior.head == target.head) continue
                val query = HistoryQuery(anchor = target.head, revision = target.head, base = prior.head)
                val history = target.git(GitRequest(GitAction.HISTORY, history = query))
                check(history.branch == target.branch && history.history?.detail?.parent == prior.head) { STALE_PLAN }
            }
            return refreshed(index, IntegrationState(operation))
        }
        var completed = if (refresh) 0 else guide.completed
        while (completed < guide.sources.size) {
            val order = guide.sources.drop(completed).map(target::incoming)
            val query = GitRequest(GitAction.INTEGRATION, target = order.first(), order = order)
            val snapshot = checkNotNull(target.git(query).integration)
            val included = snapshot.forecast.takeWhile { it.kind == MergeKind.INCLUDED }.size
            if (included == 0) return refreshed(completed, IntegrationState(snapshot))
            completed += included
        }
        return refreshed(completed)
    }

    private suspend fun apply(
        guide: GuidedMerge,
        view: IntegrationState,
    ): GuidedMerge {
        val target = validate(guide, refresh = false)
        val action = checkNotNull(view.review)
        val snapshot = view.snapshot
        val point = snapshot.comparison?.target
        if (action == GitAction.MERGE) {
            check(point == target.incoming(checkNotNull(guide.current))) { STALE_PLAN }
        } else {
            check(action == GitAction.CONTINUE_INTEGRATION || action == GitAction.ABORT_INTEGRATION)
            check(snapshot.paused?.onto == guide.current?.head) { OTHER_OPERATION }
        }
        val result = target.git(GitRequest(action, target = point, token = snapshot.token))
        check(result.branch == target.branch) { STALE_PLAN }
        val next = guide.copy(target = target.copy(head = result.head), attempted = true, preview = null)
        val operation = checkNotNull(result.integration)
        if (operation.paused != null) {
            check(operation.paused.operation == GitAction.MERGE && operation.paused.onto == guide.current?.head)
            return next.copy(preview = IntegrationState(operation), message = null)
        }
        if (action == GitAction.ABORT_INTEGRATION) {
            check(result.head == target.head)
            return next.copy(message = "Merge aborted. Earlier completed merges are unchanged.")
        }
        val source = checkNotNull(guide.current)
        val checks = guide.verification
        val receipt = MergeReceipt(source, result.head)
        return next.copy(
            completed = guide.completed + 1,
            verification = checks.copy(receipts = checks.receipts + receipt),
            message = "Merged ${source.branch} into ${target.branch}.",
        )
    }
}
