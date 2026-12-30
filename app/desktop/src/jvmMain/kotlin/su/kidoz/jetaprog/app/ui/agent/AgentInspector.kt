package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

internal enum class InspectorPage(
    val label: String,
) {
    SESSION("Session"),
    FILES("Files"),
    CHECKS("Checks"),
    USAGE("Usage"),
    TIMELINE("Timeline"),
}

/** Inspect the active session without changing its conversation, review scope or prompt. */
@Composable
internal fun AgentInspector(
    state: AgentUiState,
    checks: List<AgentCheck>,
    dispatch: (AgentIntent) -> Unit,
    switcher: AgentWorkspaceSwitcherState? = null,
    actions: AgentWorkspaceSwitcherActions? = null,
    confirmAccess: () -> Unit = {},
    close: (() -> Unit)? = null,
    layout: AgentTaskSidebarState? = null,
    jump: (TimelineEntry) -> Unit = {},
    availableWidth: androidx.compose.ui.unit.Dp = Dimensions.agentInspectorBreakpoint.dp,
) {
    val colors = LocalIntelliJColors.current
    val floating = close != null
    val width =
        if (!floating && layout != null) {
            AgentPaneHandle(layout, availableWidth, inspector = true)
        } else {
            Dimensions.toolWindowDefaultWidth.dp
        }
    val size = if (floating) Modifier.fillMaxSize() else Modifier.width(width)
    val send: (AgentIntent) -> Unit = {
        if (it is AgentIntent.ReviewPath || it is AgentIntent.RevealChecks || it == AgentIntent.ShowContext) {
            close?.invoke()
        }
        dispatch(it)
    }
    Row(size.fillMaxHeight().background(colors.surface).semantics { contentDescription = "Agent inspector" }) {
        if (!floating) VerticalDivider(thickness = Dimensions.dividerThickness.dp, color = colors.divider)
        Column(Modifier.weight(1f)) {
            var localPage by remember { mutableStateOf(InspectorPage.SESSION) }
            val page = layout?.page ?: localPage
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.Start,
                ) {
                    InspectorTabs(page, checks.size) {
                        localPage = it
                        layout?.page = it
                    }
                }
                if (close != null) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    IconActionButton(Icons.Default.Close, "Close inspector", close, Modifier.focusRequester(focus))
                }
            }
            InlineDivider()
            key(state.workspacePath, state.activeRecordId, page) {
                when (page) {
                    InspectorPage.SESSION -> {
                        AgentTaskPanel(
                            state,
                            checks,
                            send,
                            Modifier.fillMaxSize(),
                            switcher,
                            actions,
                            onRequestEnableFullAccess = {
                                close?.invoke()
                                confirmAccess()
                            },
                            showDivider = false,
                        )
                    }

                    InspectorPage.TIMELINE -> {
                        AgentTimeline(state, jump, send)
                    }

                    InspectorPage.FILES -> {
                        InspectorFiles(state, send)
                    }

                    InspectorPage.CHECKS -> {
                        InspectorChecks(checks, send)
                    }

                    InspectorPage.USAGE -> {
                        InspectorUsage(
                            state,
                            send,
                            actions?.onUsage?.let { show ->
                                {
                                    close?.invoke()
                                    show()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorTabs(
    page: InspectorPage,
    count: Int,
    select: (InspectorPage) -> Unit,
) {
    val tabs = InspectorPage.entries
    val focus = remember { tabs.map { FocusRequester() } }
    for ((index, tab) in tabs.withIndex()) {
        val title = if (tab == InspectorPage.CHECKS) "Checks ($count)" else tab.label
        val keyboard =
            Modifier.focusRequester(focus[index]).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || event.isAltPressed || event.isCtrlPressed ||
                    event.isMetaPressed || event.isShiftPressed
                ) {
                    return@onPreviewKeyEvent false
                }
                val next =
                    when (event.key) {
                        Key.DirectionLeft -> (index + tabs.size - 1) % tabs.size
                        Key.DirectionRight -> (index + 1) % tabs.size
                        else -> return@onPreviewKeyEvent false
                    }
                select(tabs[next])
                focus[next].requestFocus()
                true
            }
        WorkspaceTab(title, tab == page, "Inspect ${tab.label.lowercase()}", keyboard) { select(tab) }
    }
}

@Composable
private fun InspectorFiles(
    state: AgentUiState,
    send: (AgentIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val changes = remember(state.turns, state.reviewCounts) { state.sessionChanges }
    val diffs = remember(state.turns) { state.latestDiffs() }
    var selected by remember { mutableStateOf<String?>(null) }
    val file =
        changes.find { it.path == selected } ?: changes.firstOrNull { it.state == FileChangeState.PENDING }
            ?: changes.firstOrNull()
    if (file == null) {
        InspectorNote("No recorded edits in this session.")
        return
    }
    val diff = diffs[file.path]
    val paths = changes.map { it.path }
    val lines = diff?.takeIf { it.previewAvailable }?.lines.orEmpty()
    LazyColumn(Modifier.fillMaxSize().padding(Spacing.sm.dp)) {
        item {
            IntelliJDropdown(
                file.path,
                paths,
                { selected = it },
                Modifier.fillMaxWidth(),
                itemToString = { relativeCheckoutPath(state.workspacePath, it) ?: it },
                accessibleLabel = "Inspect changed file",
            )
            Row(
                Modifier.fillMaxWidth().padding(vertical = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text("${paths.indexOf(file.path) + 1} of ${paths.size}", fontSize = 12.sp, color = colors.textSecondary)
                if (paths.size > 1) {
                    TaskLink("Next file") { selected = paths[(paths.indexOf(file.path) + 1) % paths.size] }
                }
                TaskLink("Open review") { send(AgentIntent.ReviewPath(file.path)) }
            }
            val source =
                when {
                    diff == null || !diff.previewAvailable -> "Preview unavailable"
                    diff.writeConfirmed -> "IDE recorded a write"
                    else -> "Agent-reported edit"
                }
            Text(source, color = colors.textPrimary, fontSize = 12.sp)
            val delta = sessionDiffCountLabel(file.added ?: 0, file.removed ?: 0)
            val status =
                when (file.state) {
                    FileChangeState.PENDING -> "Pending"
                    FileChangeState.EDITING -> "Editing"
                    FileChangeState.ACCEPTED -> "Kept"
                    FileChangeState.REVIEWED -> "Reviewed"
                    FileChangeState.REJECTED -> "Reverted"
                }
            Text(
                listOfNotNull(status, delta).joinToString("  ·  "),
                color = colors.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = Spacing.xs.dp),
            )
            if (lines.isNotEmpty()) InspectorNote("Latest recorded hunk")
            InlineDivider()
        }
        items(lines) { line ->
            val (background, text) =
                when (line.kind) {
                    DiffLineKind.ADDED -> colors.diffAddedBackground to colors.diffAddedText
                    DiffLineKind.REMOVED -> colors.diffRemovedBackground to colors.diffRemovedText
                    DiffLineKind.CONTEXT -> colors.surface to colors.textSecondary
                }
            SelectionContainer {
                Text(
                    "${line.sign} ${line.text}",
                    Modifier.fillMaxWidth().background(background).padding(Spacing.xs.dp),
                    fontFamily = JetaProgFonts.codeFont,
                    fontSize = 12.sp,
                    color = text,
                )
            }
        }
        if (lines.isEmpty()) item { InspectorNote("Open review to inspect the available evidence.") }
    }
}

@Composable
private fun InspectorChecks(
    checks: List<AgentCheck>,
    send: (AgentIntent) -> Unit,
) {
    if (checks.isEmpty()) {
        InspectorNote("No commands recorded. Command output will appear here.")
        return
    }
    val primary = remember(checks) { summaryCheck(checks) }
    LazyColumn(
        Modifier.fillMaxSize().padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        item {
            InspectorNote("Terminal output  ·  ${checks.size} recorded")
            TaskLink("Open all checks") { send(AgentIntent.RevealChecks(true)) }
        }
        if (primary != null) item { CheckEvidence(primary) }
        items(checks.asReversed().filterNot { it === primary }) { CheckEvidence(it) }
    }
}

@Composable
private fun InspectorUsage(
    state: AgentUiState,
    send: (AgentIntent) -> Unit,
    allCosts: (() -> Unit)?,
) {
    val usage = state.telemetry
    var expanded by remember { mutableStateOf(true) }
    LazyColumn(Modifier.fillMaxSize().padding(vertical = Spacing.sm.dp)) {
        item {
            val agent = state.agentName ?: state.agent?.name ?: state.lastUsage?.agent ?: "Agent"
            val model = state.model?.displayName ?: state.lastUsage?.model
            val details = listOfNotNull(agent, model, connectionStatusWord(state.connection))
            InspectorNote(details.joinToString("  ·  "))
            TaskPanelTelemetrySection(state, expanded, { expanded = !expanded })
            if (expanded && usage.contextUsed == null && usage.usage == null) InspectorNote("Context use not reported")
            if (expanded && (usage.cost == null || usage.contextSize == null || usage.contextUsed == null)) {
                InspectorNote(usage.cost?.let { "Cost · " + formatCost(it) } ?: "Cost not reported")
            }
            InlineDivider()
            Column(Modifier.padding(Spacing.md.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                TaskLink("Inspect prompt context") { send(AgentIntent.ShowContext) }
                if (allCosts != null) TaskLink("Compare session costs", allCosts)
            }
        }
    }
}

@Composable
private fun InspectorNote(text: String) {
    Text(text, Modifier.padding(Spacing.sm.dp), color = LocalIntelliJColors.current.textSecondary, fontSize = 12.sp)
}

@Composable
internal fun WorkspaceStatus(
    state: AgentUiState,
    active: AgentCheckoutSummary,
) {
    val colors = LocalIntelliJColors.current
    val agent = state.agentName ?: state.agent?.name
    val label =
        listOfNotNull(
            active.branch,
            agent,
            formatCompactUsage(state.telemetry),
            state.telemetry.cost?.let(::formatCost),
            connectionStatusWord(state.connection),
        ).joinToString("  ·  ")
    Text(
        label,
        color = colors.textSecondary,
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { contentDescription = "Session status" },
    )
}
