package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import su.kidoz.jetaprog.app.agent.PullState
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentSessionHost
import su.kidoz.jetaprog.app.viewmodel.Alternative
import su.kidoz.jetaprog.app.viewmodel.ParallelAgents
import su.kidoz.jetaprog.app.viewmodel.ParallelBatch
import su.kidoz.jetaprog.app.viewmodel.ParallelLimits
import su.kidoz.jetaprog.app.viewmodel.ParallelPreview
import su.kidoz.jetaprog.app.viewmodel.ParallelSlot
import su.kidoz.jetaprog.app.viewmodel.RunPhase
import su.kidoz.jetaprog.app.viewmodel.matches
import su.kidoz.jetaprog.app.viewmodel.parallelFiles

@Composable
internal fun ParallelAgentsDialog(
    window: ProjectWindow,
    manager: ParallelAgents,
    host: AgentSessionHost,
    github: Map<String, PullState>,
    onOpen: (String, ActivityTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val navigation: ParallelNavigation = { page, back ->
        RunBrowser(window, manager, onDismiss, page, back)
    }
    val current by manager.batch.collectAsState()
    val batch = current
    var retryPath by remember { mutableStateOf<String?>(null) }
    var copyPath by remember { mutableStateOf<String?>(null) }
    val storageWarning by manager.storageWarning.collectAsState()
    val retryIndex = batch?.slots?.indexOfFirst { it.tree.path == retryPath } ?: -1
    if (batch == null || retryIndex >= 0) {
        val back = if (batch == null) onDismiss else ({ retryPath = null })
        var attempt by remember { mutableIntStateOf(0) }
        var result by remember(attempt) { mutableStateOf<Result<ParallelPreview>?>(null) }
        LaunchedEffect(attempt) { result = manager.preview() }
        val preview = result?.getOrNull()
        if (preview == null) {
            ParallelWindow(back, navigation.takeIf { batch == null }) {
                val error = result?.exceptionOrNull()
                val message = error?.message ?: "Reading local branches and agents…"
                Text(message, color = LocalIntelliJColors.current.textPrimary)
                if (error != null) IntelliJButton("Retry", { attempt++ })
            }
        } else if (batch != null) {
            RetryAlternative(batch, retryIndex, preview, { option ->
                manager.retry(batch.slots[retryIndex].tree.path, preview, option)
            }, back)
        } else {
            ParallelSetup(preview, { ref, task, options, limits ->
                manager.start(preview, ref, task, options, limits)
            }, onDismiss, navigation)
        }
        return
    }

    val trees by host.worktrees.collectAsState()
    val evidence =
        batch.slots.map { slot ->
            val owner = trees.singleOrNull { it.tree.path == slot.tree.path }?.session
            key(owner, slot.tree.path) {
                if (owner == null || slot.identity == null) {
                    RunEvidence(unavailable = if (slot.identity == null) null else "Closed")
                } else {
                    val state by owner.state.collectAsState()
                    if (slot.matches(owner)) {
                        rememberEvidence(slot, state, github[slot.tree.path])
                    } else {
                        RunEvidence(unavailable = "Session changed")
                    }
                }
            }
        }
    val copyIndex = batch.slots.indexOfFirst { it.tree.path == copyPath && it.tree.path == batch.preferred }
    if (copyIndex >= 0) {
        val tree = batch.slots[copyIndex].tree
        MainCopyDialog(
            tree.branch,
            evidence[copyIndex].eligible,
            { manager.previewCopy(tree.path, it) },
            manager::integrateAll,
            { copyPath = null },
            onDismiss,
        )
        return
    }
    ParallelMonitor(
        batch,
        evidence,
        manager::stop,
        manager::stopAll,
        manager::prefer,
        manager::reset,
        { path, target ->
            val slot = batch.slots.single { it.tree.path == path }
            if (host.sessionAt(path)?.let(slot::matches) == true) onOpen(path, target)
        },
        onDismiss,
        retry = { retryPath = it },
        integrate = { copyPath = it },
        storageWarning = storageWarning,
        navigation = navigation,
    )
}

internal data class RunEvidence(
    val task: ReviewTask? = null,
    val activity: SessionActivity? = null,
    val reply: String? = null,
    val unavailable: String? = null,
    val usage: AgentUsageReport? = null,
    val eligible: List<String> = emptyList(),
)

@Composable
private fun rememberEvidence(
    slot: ParallelSlot,
    state: AgentUiState,
    pull: PullState?,
): RunEvidence {
    val tree = slot.tree
    val summary = checkoutSummary(AgentCheckout.WORKTREE, state, false, tree.branch, tree.taskName)
    val activity = SessionActivity(summary.withActivity(state, pull), github = pull)
    val task = rememberReviewTask(state, tree.taskName ?: tree.branch, tree.branch, pull?.badge)
    val reply =
        remember(state.turns) {
            (state.turns.lastOrNull() as? Turn.Agent)
                ?.blocks
                ?.filterIsInstance<Block.Text>()
                ?.lastOrNull { !it.thought && it.text.isNotBlank() }
                ?.text
                ?.trim()
                ?.take(500)
        }
    val eligible = remember(state.turns, state.reviewRevisions) { state.parallelFiles() }
    return RunEvidence(task, activity, reply, usage = state.lastUsage, eligible = eligible)
}

@Composable
internal fun ParallelWindow(
    close: () -> Unit,
    navigation: ParallelNavigation? = null,
    title: String? = null,
    content: @Composable () -> Unit,
) {
    var page by remember { mutableStateOf<RunPage?>(null) }
    if (navigation != null && page != null) {
        navigation(checkNotNull(page)) { page = null }
        return
    }
    val colors = LocalIntelliJColors.current
    DialogOverlay(true, close) {
        val size = Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp)
        DialogContainer(size) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact = maxWidth < Dimensions.dialogMinWidth.dp
                val links: @Composable () -> Unit = {
                    IntelliJButton("History", { page = RunPage.HISTORY })
                    IntelliJButton("Projects", { page = RunPage.PROJECTS })
                }
                Column {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            title ?: "Parallel agents",
                            Modifier.weight(1f),
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (navigation != null && !compact) links()
                        IntelliJButton(if (title != null) "Back" else "Close", close)
                    }
                    if (navigation != null && compact) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) { links() }
                    }
                }
            }
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) { content() }
        }
    }
}

private val approaches =
    listOf(
        "Make the smallest safe change.",
        "Simplify the design for maintainability.",
        "Optimize for performance and measure the result.",
    )

@Composable
internal fun ParallelSetup(
    preview: ParallelPreview,
    onStart: (String, String, List<Alternative>, ParallelLimits) -> String?,
    onDismiss: () -> Unit,
    navigation: ParallelNavigation? = null,
) {
    val plan = preview.plans.first()
    val colors = LocalIntelliJColors.current
    var task by remember { mutableStateOf("") }
    var ref by remember { mutableStateOf(plan.bases.keys.first()) }
    var error by remember { mutableStateOf<String?>(null) }
    var count by remember { mutableIntStateOf(2) }
    var options by remember {
        mutableStateOf(approaches.mapIndexed { i, text -> Alternative(preview.agents[i % preview.agents.size], text) })
    }
    var limits by remember { mutableStateOf(LimitInputs()) }
    ParallelWindow(onDismiss, navigation) {
        IntelliJTextField(
            task,
            { task = it },
            Modifier.fillMaxWidth(),
            label = "Shared task",
            placeholder = "What should each agent solve?",
            singleLine = false,
            inputModifier = Modifier.heightIn(max = Dimensions.agentIntroMinHeight.dp),
        )
        IntelliJDropdown(
            ref,
            plan.bases.keys.toList(),
            { ref = it },
            Modifier.fillMaxWidth(),
            label = "Start from",
            itemToString = { it.removePrefix("refs/heads/") + "  ·  " + plan.bases.getValue(it).take(10) },
        )
        if (plan.included.isNotEmpty()) {
            Text(
                "Copied to every worktree from .worktreeinclude\n" + plan.included.joinToString("\n"),
                color = colors.warning,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val selected = options.take(count)
        selected.forEachIndexed { index, option ->
            val tree = preview.plans[index].tree
            HorizontalDivider(color = colors.border)
            AlternativeEditor('A' + index, option, preview.agents) { changed ->
                options = options.toMutableList().apply { set(index, changed) }
            }
            Text(
                tree.branch + "   ·   " + tree.path,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        HorizontalDivider(color = colors.border)
        Text(
            "Each agent gets a new worktree at this commit and may incur separate usage charges.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        LimitFields(limits) { limits = it }
        error?.let { Text(it, color = colors.error) }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            IntelliJButton(
                "Run $count agents",
                { error = onStart(ref, task, selected, limits.value) },
                style = ButtonStyle.PRIMARY,
                enabled = limits.value.valid && task.isNotBlank() && selected.none { it.approach.isBlank() },
            )
            IntelliJButton(
                if (count == 2) "Add third agent" else "Remove third agent",
                { count = if (count == 2) 3 else 2 },
            )
        }
    }
}

@Composable
internal fun AlternativeEditor(
    letter: Char,
    option: Alternative,
    agents: List<AgentOption>,
    update: (Alternative) -> Unit,
) {
    val picker: @Composable (Modifier) -> Unit = { modifier ->
        IntelliJDropdown(
            option.agent,
            agents,
            { update(option.copy(agent = it)) },
            modifier,
            label = "Agent $letter",
            itemToString = { it.name },
        )
    }
    val approach: @Composable (Modifier) -> Unit = { modifier ->
        IntelliJTextField(option.approach, { update(option.copy(approach = it)) }, modifier, label = "Approach $letter")
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < Dimensions.dialogMinWidth.dp) {
            Column {
                picker(Modifier.fillMaxWidth())
                approach(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                picker(Modifier.weight(1f))
                approach(Modifier.weight(2f))
            }
        }
    }
}

@Composable
internal fun ParallelMonitor(
    batch: ParallelBatch,
    evidence: List<RunEvidence>,
    stop: (String) -> Unit,
    stopAll: () -> Unit,
    prefer: (String) -> Unit,
    reset: () -> Unit,
    open: (String, ActivityTarget) -> Unit,
    close: () -> Unit,
    retry: ((String) -> Unit)? = null,
    integrate: ((String) -> Unit)? = null,
    storageWarning: Boolean = false,
    navigation: ParallelNavigation? = null,
) {
    var pair by remember { mutableStateOf<Pair<String, String>?>(null) }
    val comparison = pair
    if (comparison != null) {
        val tasks =
            evidence.mapNotNull { it.task }.filter {
                it.path == comparison.first || it.path == comparison.second
            }
        CompareTasksDialog(comparison.first, tasks, comparison.second) { pair = null }
        return
    }
    val colors = LocalIntelliJColors.current
    ParallelWindow(close, navigation) {
        Text(batch.prompt, color = colors.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        val base = batch.ref.removePrefix("refs/heads/") + "  ·  " + batch.commit.take(10)
        val busy = batch.slots.count { it.phase.busy }
        Text(
            if (busy > 0) {
                "$base    /    $busy active    /    Runs continue when you close this window."
            } else {
                "$base    /    ${batch.slots.size} approaches    /    No agents running in this group"
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        RunLimitsSummary(batch)
        if (storageWarning) Text("Could not save this group locally.", color = colors.warning)
        val usage = batch.slots.mapIndexed { i, slot -> slot.usageRow(evidence[i]) }
        val totals = usage.costTotals()
        if (totals.isNotEmpty()) {
            val cost = totals.entries.joinToString(" + ") { displayAmount(it.key, it.value) }
            val count = usage.count { it.cost != null }
            Text(
                "Current attempts   ·   $cost   ·   $count of ${usage.size} reporting",
                color = colors.textPrimary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        for ((index, slot) in batch.slots.withIndex()) {
            HorizontalDivider(color = colors.border)
            val path = slot.tree.path
            RunRow(
                'A' + index,
                slot,
                evidence[index],
                batch.preferred == path,
                { stop(path) },
                { prefer(path) },
                retry,
                integrate,
            ) { open(path, it) }
        }
        HorizontalDivider(color = colors.border)
        EarlierAttempts(batch)
        val paths =
            evidence.flatMap {
                it.task
                    ?.files
                    ?.keys
                    .orEmpty()
            }
        val shared =
            paths
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        if (shared.isNotEmpty()) {
            Text(
                "Shared paths  ·  " + shared.sorted().joinToString(", "),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            "Compare recorded edits only. A preference marks your choice without applying changes.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            for ((i, left) in evidence.withIndex()) {
                val first = left.task ?: continue
                for (j in i + 1 until evidence.size) {
                    val second = evidence[j].task ?: continue
                    IntelliJButton(
                        "Compare ${'A' + i} + ${'A' + j}",
                        { pair = first.path to second.path },
                        enabled = first.files.isNotEmpty() || second.files.isNotEmpty(),
                    )
                }
            }
            if (batch.busy) {
                val canStop = batch.slots.any { it.phase.busy && it.phase != RunPhase.STOPPING }
                IntelliJButton("Stop all", stopAll, enabled = canStop)
            } else {
                IntelliJButton("New run", reset)
            }
        }
    }
}

@Composable
private fun RunRow(
    letter: Char,
    slot: ParallelSlot,
    evidence: RunEvidence,
    preferred: Boolean,
    stop: () -> Unit,
    prefer: () -> Unit,
    retry: ((String) -> Unit)?,
    integrate: ((String) -> Unit)?,
    open: (ActivityTarget) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val activity = evidence.activity
    val task = evidence.task
    val waiting = activity?.let(ActivityFilter.WAITING::matches) == true
    val failed = activity?.let(ActivityFilter.FAILED::matches) == true
    val status =
        when {
            evidence.unavailable != null -> evidence.unavailable
            activity != null && (waiting || failed || slot.phase == RunPhase.ACTIVE) -> activity.statusText()
            else -> slot.phase.label
        }
    val tint =
        when {
            evidence.unavailable != null -> colors.textSecondary
            waiting -> colors.warning
            slot.phase == RunPhase.FAILED || failed -> colors.error
            slot.phase == RunPhase.DONE -> colors.success
            slot.phase.busy -> colors.accent
            else -> colors.textSecondary
        }
    val attempt = if (slot.attempt > 1) "   ·   Try ${slot.attempt}" else ""
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$letter   ${slot.option.agent.name}$attempt   ·   ${slot.tree.branch}",
            Modifier.weight(1f),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(status, color = tint)
    }
    Text(slot.option.approach, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val active = activity?.summary?.activitySummary?.takeIf { waiting || slot.phase.busy }
    val detail = slot.problem ?: active ?: evidence.reply
    detail?.let {
        Text(
            it,
            color = if (slot.problem == null) colors.textSecondary else colors.error,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val usage = slot.usageRow(evidence)
    Text(
        slot.resourceSummary(usage),
        color = if (usage.highContext) colors.warning else colors.textSecondary,
        style = MaterialTheme.typography.bodySmall,
    )
    if (task != null) {
        val facts = listOfNotNull("${task.files.size} recorded", "Checks · ${task.checks}", task.pull)
        Text(facts.joinToString("   /   "), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        if (task != null) {
            IntelliJButton(
                if (waiting) "View request $letter" else "Open $letter",
                { open(ActivityTarget.CHAT) },
                style = if (waiting) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
            )
            if (task.files.isNotEmpty()) IntelliJButton("Review $letter", { open(ActivityTarget.REVIEW) })
            if (activity?.summary?.failedCheck == true) {
                IntelliJButton("Checks $letter", { open(ActivityTarget.CHECKS) })
            }
            if (task.pull != null) IntelliJButton("GitHub $letter", { open(ActivityTarget.GITHUB) })
            if (slot.phase == RunPhase.DONE) {
                IntelliJButton(
                    if (preferred) "Preferred $letter" else "Prefer $letter",
                    prefer,
                    icon = if (preferred) Icons.Default.Check else null,
                )
            }
        }
        if (preferred && task != null && integrate != null) {
            IntelliJButton(
                "Bring to Main…",
                { integrate(slot.tree.path) },
                style = ButtonStyle.PRIMARY,
                enabled = evidence.eligible.isNotEmpty(),
            )
        }
        if (!slot.phase.busy && retry != null) IntelliJButton("Retry $letter…", { retry(slot.tree.path) })
        if (slot.phase.busy && slot.phase != RunPhase.STOPPING) IntelliJButton("Stop $letter", stop)
    }
}
