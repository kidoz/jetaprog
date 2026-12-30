package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.WorktreePlan
import su.kidoz.jetaprog.app.ui.agent.AgentOption
import su.kidoz.jetaprog.app.ui.agent.AgentStopState

internal data class ParallelRequest(
    val agentId: String,
    val prompt: String,
    val valid: () -> Boolean,
    val claimed: (Int, String?, String) -> Unit,
)

internal data class ParallelPreview(
    val plans: List<WorktreePlan>,
    val agents: List<AgentOption>,
)

@Serializable
internal data class Alternative(
    val agent: AgentOption,
    val approach: String,
)

internal enum class RunPhase(
    val label: String,
    val busy: Boolean = false,
) {
    WAITING("Queued", true),
    CREATING("Creating worktree", true),
    STARTING("Starting agent", true),
    ACTIVE("Running", true),
    STOPPING("Stopping", true),
    STOPPED("Stopped"),
    FAILED("Failed"),
    DONE("Finished"),
    CLOSED("Closed"),
}

@Serializable
internal data class ParallelSlot(
    val tree: AgentWorktree,
    val option: Alternative,
    val phase: RunPhase = RunPhase.WAITING,
    @Transient val identity: Any? = null,
    @Transient val generation: Int? = null,
    val userId: String? = null,
    val attempt: Int = 1,
    val usage: AgentUsageReport? = null,
    val elapsedMillis: Long? = null,
    val record: String? = null,
    val problem: String? = null,
)

internal fun ParallelSlot.prompt(task: String): String = "$task\n\nApproach: ${option.approach.trim()}"

internal fun ParallelSlot.matches(owner: AgentSessionViewModel): Boolean {
    if (identity !== owner.parallelIdentity) return false
    val current = owner.state.value
    if (generation == null) return current.activeRecordId == null && current.turns.isEmpty()
    return generation == owner.workflowGeneration && current.activeRecordId == record
}

@Serializable
internal data class ParallelBatch(
    val prompt: String,
    val ref: String,
    val commit: String,
    val slots: List<ParallelSlot>,
    val preferred: String? = null,
    val startedAt: Long = 0L,
    val limits: ParallelLimits = ParallelLimits(),
    val previous: List<ParallelSlot> = emptyList(),
) {
    val busy: Boolean get() = slots.any { it.phase.busy }
}

/**
 * Main-dispatcher coordinator for a single project. Git metadata changes are sequential.
 * Each prompt runs in its owning session, independently of other turns and the monitor window.
 */
internal class ParallelAgents(
    private val scope: CoroutineScope,
    private val host: AgentSessionHost,
    private val trusted: () -> Boolean,
    private val prepare: suspend () -> Result<List<WorktreePlan>>,
    private val store: ParallelWorkspaceStore? = null,
    private val conflict: suspend (String, String, String?) -> String? = { _, _, _ -> null },
    private val create: suspend (WorktreePlan, String, String) -> Result<AgentWorktree>,
) {
    private val state = MutableStateFlow<ParallelBatch?>(null)
    val batch = state.asStateFlow()
    private val archived = MutableStateFlow<List<ParallelBatch>>(emptyList())
    val history = archived.asStateFlow()
    private var provisioning: Job? = null

    @Volatile
    private var closed = false

    private val saveFailed = MutableStateFlow(false)
    val storageWarning = saveFailed.asStateFlow()
    private var modified = false

    suspend fun restore() {
        if (closed || !trusted() || modified) return
        val saved = store?.read() ?: return
        if (!closed && !modified) {
            archived.value = saved.history
            state.value = saved.batch?.reconnect(host)
        }
    }

    private fun publish(next: ParallelBatch?) {
        state.value = next
        modified = true
        if (store != null && !closed) {
            scope.launch(Dispatchers.Main) {
                if (trusted() && !closed) saveFailed.value = !store.save({ archived.value }) { state.value }
            }
        }
    }

    suspend fun preview(): Result<ParallelPreview> {
        if (!trusted()) return Result.failure(IllegalStateException("Trust this project before running agents."))
        return try {
            host.main.loadAgents()
            val main = host.main.state.value
            val agents = main.availableAgents.sortedBy { it.id != main.agent?.id }
            check(agents.isNotEmpty()) { "Install an agent and refresh the agent menu." }
            val plans = prepare().getOrThrow()
            check(plans.size == 3 && plans.first().bases.isNotEmpty()) { "Refresh the worktree preview." }
            Result.success(ParallelPreview(plans, agents))
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            Result.failure(failure)
        }
    }

    /** Return a refusal before changing anything, or null once the batch has been accepted. */
    fun start(
        preview: ParallelPreview,
        ref: String,
        prompt: String,
        options: List<Alternative>,
        limits: ParallelLimits = ParallelLimits(),
    ): String? {
        if (!limits.valid) return "Check time and cost limits."
        if (closed || !trusted()) return "Project tools are disabled."
        if (host.restoring.value || state.value != null || provisioning?.isActive == true) return "Project is busy."
        val plans = preview.plans.take(options.size)
        val commit = plans.firstOrNull()?.bases?.get(ref) ?: return "Select a local branch."
        if (prompt.isBlank() || options.size !in 2..3 || plans.size != options.size ||
            options.any { it.agent !in preview.agents || it.approach.isBlank() } ||
            plans.distinctBy { it.tree.path }.size != plans.size ||
            plans.any {
                it.bases[ref] != commit || it.root != plans.first().root || it.included != plans.first().included
            }
        ) {
            return "Check the task, approaches and worktree preview."
        }
        val slots =
            options.mapIndexed { i, option ->
                val name = "${'A' + i} · ${option.approach.trim().take(72)}"
                ParallelSlot(plans[i].tree.copy(taskName = name), option)
            }
        val created = System.currentTimeMillis()
        publish(ParallelBatch(prompt.trim(), ref, commit, slots, startedAt = created, limits = limits))
        launchSlots(plans, ref, slots)
        return null
    }

    /** Replace one result only. Never reuse a previous checkout or continue a previous conversation. */
    fun retry(
        path: String,
        preview: ParallelPreview,
        option: Alternative,
    ): String? {
        val batch = state.value ?: return "Group closed."
        val index = batch.slots.indexOfFirst { it.tree.path == path }
        val previous = batch.slots.getOrNull(index) ?: return "Task changed."
        if (closed || !trusted() || previous.phase.busy || provisioning?.isActive == true || host.restoring.value) {
            return "Retry unavailable while setup is in progress or tools are disabled."
        }
        val plan = preview.plans.firstOrNull() ?: return "Refresh the worktree preview."
        if (plan.bases[batch.ref] != batch.commit) return "The base moved. Start a new group at the current commit."
        if (option.agent !in preview.agents || option.approach.isBlank()) return "Check the agent and approach."
        if (slot(plan.tree.path) != null || host.sessionAt(plan.tree.path) != null) return "Refresh the destination."
        val attempt = previous.attempt + 1
        val name = "${'A' + index} · Try $attempt · ${option.approach.trim().take(72)}"
        val next = ParallelSlot(plan.tree.copy(taskName = name), option, attempt = attempt)
        val slots = batch.slots.toMutableList().apply { set(index, next) }
        publish(
            batch.copy(
                slots = slots,
                preferred = batch.preferred?.takeUnless { it == path },
                previous =
                    (listOf(previous.copy(identity = null, generation = null)) + batch.previous)
                        .take(RUN_HISTORY_LIMIT),
            ),
        )
        launchSlots(listOf(plan), batch.ref, listOf(next))
        return null
    }

    private fun launchSlots(
        plans: List<WorktreePlan>,
        ref: String,
        slots: List<ParallelSlot>,
    ) {
        provisioning =
            scope.launch(Dispatchers.Main) {
                for ((i, plan) in plans.withIndex()) {
                    if (closed) break
                    val path = plan.tree.path
                    if (slot(path)?.phase != RunPhase.WAITING) continue
                    try {
                        provision(plan, ref, slots[i])
                    } catch (failure: Exception) {
                        currentCoroutineContext().ensureActive()
                        change(path) {
                            it.copy(phase = RunPhase.FAILED, problem = failure.message ?: "Worktree failed.")
                        }
                    }
                }
            }
    }

    private suspend fun provision(
        plan: WorktreePlan,
        ref: String,
        slot: ParallelSlot,
    ) {
        val path = plan.tree.path
        check(trusted() && host.sessionAt(path) == null) { "Checkout unavailable." }
        change(path) { it.copy(phase = RunPhase.CREATING) }
        val tree = create(plan, ref, checkNotNull(slot.tree.taskName)).getOrThrow()
        check(tree.path == path && host.sessionAt(path) == null) { "Checkout changed during creation." }
        host.attach(tree, activate = false)
        val owner = checkNotNull(host.sessionAt(path))
        change(path) { it.copy(identity = owner.parallelIdentity) }
        if (closed || slot(path)?.phase == RunPhase.STOPPING) {
            change(path) { it.copy(phase = RunPhase.STOPPED) }
            return
        }
        change(path) { it.copy(phase = RunPhase.STARTING) }
        val group = checkNotNull(state.value)
        val task = group.prompt
        var watcher: Job? = null
        val started = System.nanoTime()
        val request =
            ParallelRequest(
                slot.option.agent.id,
                slot.prompt(task),
                valid = {
                    !closed && trusted() && host.sessionAt(path) === owner && slot(path)?.phase == RunPhase.STARTING
                },
                claimed = { generation, id, user ->
                    change(path) {
                        it.copy(phase = RunPhase.ACTIVE, generation = generation, record = id, userId = user)
                    }
                    watcher =
                        scope.watchLimits(group.limits, owner) { reason ->
                            val current = slot(path)
                            if (current?.phase == RunPhase.ACTIVE && current.matches(owner) &&
                                owner.state.value.isStreaming
                            ) {
                                change(path) { it.copy(problem = reason) }
                                stop(path)
                            }
                        }
                },
            )
        owner.startAlternative(request) { failure ->
            watcher?.cancel()
            val result = owner.state.value
            change(path) {
                val status =
                    when {
                        host.sessionAt(path) !== owner -> RunPhase.CLOSED
                        it.phase == RunPhase.STOPPING || result.stopState != AgentStopState.NONE -> RunPhase.STOPPED
                        failure != null -> RunPhase.FAILED
                        result.interrupted -> RunPhase.STOPPED
                        else -> RunPhase.DONE
                    }
                it.copy(
                    phase = status,
                    problem = it.problem ?: failure.takeIf { status == RunPhase.FAILED },
                    elapsedMillis = (System.nanoTime() - started) / 1_000_000,
                    usage = result.lastUsage.takeIf { _ -> it.matches(owner) },
                )
            }
        }
    }

    private fun slot(path: String) = state.value?.slots?.singleOrNull { it.tree.path == path }

    private fun change(
        path: String,
        transform: (ParallelSlot) -> ParallelSlot,
    ) {
        val current = state.value ?: return
        publish(current.copy(slots = current.slots.map { if (it.tree.path == path) transform(it) else it }))
    }

    fun stop(path: String) {
        val target = slot(path) ?: return
        if (!target.phase.busy || target.phase == RunPhase.STOPPING) return
        val next = if (target.phase == RunPhase.WAITING) RunPhase.STOPPED else RunPhase.STOPPING
        change(path) { it.copy(phase = next) }
        val owner = host.sessionAt(path)
        if (owner != null && owner.parallelIdentity === target.identity) {
            target.generation?.let(owner::stopAlternative)
        }
    }

    fun stopAll() {
        state.value?.slots?.forEach { stop(it.tree.path) }
    }

    fun prefer(path: String) {
        val current = state.value ?: return
        val target = slot(path) ?: return
        val owner = host.sessionAt(path) ?: return
        if (target.phase != RunPhase.DONE || !target.matches(owner)) return
        publish(current.copy(preferred = path.takeUnless { current.preferred == it }))
    }

    private fun preferredOwner(path: String): AgentSessionViewModel {
        val slot = slot(path)
        check(!closed && trusted() && state.value?.preferred == path && slot?.phase == RunPhase.DONE) {
            "Select a finished approach in a trusted project."
        }
        val owner = host.sessionAt(path)
        check(owner != null && slot.matches(owner) && !owner.state.value.isStreaming) { STALE_COPY }
        return owner
    }

    suspend fun previewCopy(
        path: String,
        relative: String,
    ): MainCopy {
        val owner = preferredOwner(path)
        check(relative in owner.state.value.parallelFiles()) { "Choose a recorded file." }
        val main = host.main
        val generation = main.workflowGeneration
        val record = main.state.value.activeRecordId
        val before = main.copyText(relative)
        val after = owner.copyText(relative) ?: error("The worktree file is missing. No deletion will be applied.")
        check(after != before) { "Main already has this version." }
        val commit = checkNotNull(state.value).commit
        val warning = conflict(commit, relative, before)
        return MainCopy(path, relative, before, after, generation, record, warning)
    }

    suspend fun integrate(plan: MainCopy) = integrateAll(listOf(CopyDecision(plan)))

    /** Preflight the complete selection before any write, then validate each file again under its write lock. */
    suspend fun integrateAll(choices: List<CopyDecision>) {
        check(choices.isNotEmpty()) { "Select at least one file." }
        val source = choices.first().preview.worktree
        check(choices.distinctBy { it.preview.relative }.size == choices.size) { "Duplicate file." }
        for ((plan, text) in choices) {
            check(plan.worktree == source && text != plan.before && '\u0000' !in text) { "Invalid file choice." }
            check(previewCopy(source, plan.relative) == plan) { "${plan.relative} changed. Refresh the preview." }
        }
        var written = 0
        for (choice in choices) {
            try {
                integrateOne(choice)
                written++
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                val reason = failure.message ?: STALE_COPY
                if (written == 0) throw failure
                error("$written of ${choices.size} copied. Review in Main. ${choice.preview.relative} · $reason")
            }
        }
        host.reveal(host.main.state.value.workspacePath, openReview = true)
    }

    private suspend fun integrateOne(choice: CopyDecision) {
        val plan = choice.preview
        val owner = preferredOwner(plan.worktree)
        val main = host.main
        val original = owner.copyPath(plan.relative)
        val source = owner.state.value.turns
        val target = main.state.value.turns
        check(previewCopy(plan.worktree, plan.relative) == plan) { STALE_COPY }
        main.applyReviewedCopy(plan.copy(after = choice.text)) {
            preferredOwner(plan.worktree) === owner && owner.state.value.turns === source &&
                main.workflowGeneration == plan.mainGeneration && main.state.value.activeRecordId == plan.mainRecord &&
                main.state.value.turns === target && owner.copyPath(plan.relative) == original
        }
    }

    private fun archive(
        current: ParallelBatch,
        others: List<ParallelBatch>,
    ): List<ParallelBatch> {
        val detached = current.copy(slots = current.slots.map { it.copy(identity = null, generation = null) })
        return (listOf(detached) + others).take(RUN_HISTORY_LIMIT)
    }

    /** Swap only idle groups. Reusing the monitor never creates a worktree or replays a prompt. */
    fun reopen(saved: ParallelBatch): Boolean {
        val current = state.value
        if (closed || !trusted() || current?.busy == true || archived.value.none { it === saved }) return false
        val others = archived.value.filterNot { it === saved }
        archived.value = if (current == null) others else archive(current, others)
        publish(saved.reconnect(host))
        return true
    }

    fun forget(saved: ParallelBatch) {
        if (closed || !trusted() || archived.value.none { it === saved }) return
        archived.value = archived.value.filterNot { it === saved }
        publish(state.value)
    }

    fun reset() {
        val current = state.value ?: return
        if (current.busy || closed || !trusted()) return
        archived.value = archive(current, archived.value)
        publish(null)
    }

    suspend fun shutdown() {
        closed = true
        provisioning?.join()
        if (modified && trusted()) store?.save({ archived.value }) { state.value }
    }
}
