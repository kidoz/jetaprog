package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.ForkRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.CREATED_WORKTREE_BRANCH_PREFIX
import su.kidoz.jetaprog.app.ui.components.CloseButton
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentKeptWorktree

/** Size of a session tab's label, the size the editor tabs use. */
private val SESSION_TAB_LABEL_SIZE = 12.sp

/** Widest a session tab's label gets before it ellipsizes. */
private val SESSION_TAB_LABEL_MAX_WIDTH = 160.dp

/** Height of the line under the active tab. */
private val SESSION_TAB_UNDERLINE_HEIGHT = 2.dp

/** That line, with its top ends rounded the way the editor tabs round theirs. */
private val SESSION_TAB_UNDERLINE_SHAPE = RoundedCornerShape(topStart = 1.dp, topEnd = 1.dp)

/** How far the line stays in from the tab's edges: the tab's own padding and a little more. */
private val SESSION_TAB_UNDERLINE_INSET = (Spacing.xxs + Spacing.xs).dp

/**
 * Room the strip keeps on the right for its two buttons, whether or not the chevron is
 * showing, plus the slack a rounded pixel of label width may need.
 */
private val SESSION_TAB_TRAILING_WIDTH = (Dimensions.toolbarIcon * 2 + Spacing.xs * 3 + Spacing.sm).dp

/** Room the strip keeps for the button that lists the worktrees to open again, while there are any. */
private val KEPT_WORKTREES_BUTTON_WIDTH = (Dimensions.toolbarIcon + Spacing.xs).dp

/**
 * The text of a session's tab: `Main`, or a worktree's own name, the part of its branch
 * after the prefix JetaProg adds, so several worktrees stay apart.
 */
internal fun agentSessionTabLabel(session: AgentCheckoutSummary): String {
    if (session.checkout == AgentCheckout.MAIN) return session.label
    session.taskName?.takeIf { it.isNotBlank() }?.let { return it }
    val fromBranch = session.branch?.substringAfterLast(CREATED_WORKTREE_BRANCH_PREFIX)
    val fromPath =
        session.path
            .trimEnd('/', '\\')
            .substringAfterLast('/')
            .substringAfterLast('\\')
    return fromBranch?.takeIf { it.isNotBlank() } ?: fromPath.takeIf { it.isNotBlank() } ?: session.label
}

/** The width a tab takes on the strip for a label [textWidth] wide; [closable] tabs keep room for their button. */
internal fun sessionTabWidth(
    textWidth: Dp,
    closable: Boolean,
): Dp {
    val chrome = (Spacing.xxs + Spacing.md * 2 + Dimensions.iconMd + Spacing.xs).dp
    val closeButton = if (closable) (Dimensions.iconMd + Spacing.xs).dp else 0.dp
    return chrome + closeButton + textWidth
}

/**
 * The tabs that stay on the strip. Tabs fill it from the left; when the active tab sits
 * past what fits there, earlier tabs step aside until the window that ends at the active
 * tab fits, and the window then grows past it while tabs fit. The other tabs go to the
 * dropdown.
 *
 * @param widths Each tab's width, in tab order.
 * @param available Width left for the tabs, once the strip's buttons have their room.
 * @param activeIndex Index of the tab of the active session.
 * @return The indexes on the strip, in tab order.
 */
internal fun visibleSessionTabRange(
    widths: List<Dp>,
    available: Dp,
    activeIndex: Int,
): IntRange {
    val lastIndex = widths.lastIndex
    if (lastIndex < 0) return IntRange.EMPTY
    val active = activeIndex.coerceIn(0, lastIndex)
    val fittedEnd = sessionTabsFittedFrom(widths, start = 0, available = available)
    if (active < fittedEnd) return 0 until fittedEnd

    var start = active
    var used = widths[active]
    while (start > 0 && used + widths[start - 1] <= available) {
        start--
        used += widths[start]
    }
    var end = active + 1
    while (end < widths.size && used + widths[end] <= available) {
        used += widths[end]
        end++
    }
    return start until end
}

/** The exclusive end of the run of tabs that fits in [available] from [start]; one tab always fits. */
private fun sessionTabsFittedFrom(
    widths: List<Dp>,
    start: Int,
    available: Dp,
): Int {
    var used = 0.dp
    var end = start
    while (end < widths.size && (end == start || used + widths[end] <= available)) {
        used += widths[end]
        end++
    }
    return end
}

/** The rows of a session tab's context menu; an action the host does not wire has no row. */
private fun sessionTabMenuItems(
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions,
    session: AgentCheckoutSummary,
    showBring: () -> Unit,
): List<ContextMenuItem> {
    val close = actions.onCloseWorktree
    val cycle = actions.onCycleSession
    val severalOpen = switcher.sessions.size > 1
    val hints = actions.sessionShortcuts
    return listOfNotNull(
        actions.onParallelAgents?.let { open ->
            IdeContextMenuItem("Parallel agents…", onClick = open, enabled = switcher.isGitRepository)
        },
        actions.onQuickCreate?.let { create ->
            IdeContextMenuItem("Quick worktree from HEAD", onClick = create, enabled = switcher.isGitRepository)
        },
        actions.onPullRequest?.let { open ->
            IdeContextMenuItem(
                "GitHub Pull Requests…",
                onClick = { open(session.path) },
                shortcut = hints?.pullRequest,
                enabled = switcher.isGitRepository,
            )
        },
        actions.onActivity?.let { open ->
            IdeContextMenuItem("Agent Activity Center", onClick = open, shortcut = hints?.activity)
        },
        actions.onFindSession?.let { find ->
            IdeContextMenuItem("Find Agent Session", onClick = find, shortcut = hints?.find)
        },
        // A worktree whose turn ended with files, while Main is idle too.
        session.takeIf(switcher::canBring)?.let { finished ->
            IdeContextMenuItem(
                "Bring changes to main (${finished.bringableFiles})",
                // Its session comes into view, where a refusal shows.
                onClick = {
                    selectSession(actions, finished)
                    showBring()
                },
            )
        },
        close
            ?.takeIf { session.checkout == AgentCheckout.WORKTREE }
            ?.let { closeWorktree ->
                IdeContextMenuItem(
                    "Close worktree",
                    onClick = { closeWorktree(session.path) },
                    enabled = !session.isRunning,
                )
            },
        cycle?.let { next ->
            IdeContextMenuItem(
                "Next session",
                onClick = { next(true) },
                enabled = severalOpen,
                shortcut = hints?.next,
                startsGroup = true,
            )
        },
        cycle?.let { previous ->
            IdeContextMenuItem(
                "Previous session",
                onClick = { previous(false) },
                enabled = severalOpen,
                shortcut = hints?.previous,
            )
        },
    )
}

internal fun selectSession(
    actions: AgentWorkspaceSwitcherActions,
    session: AgentCheckoutSummary,
) {
    if (session.checkout == AgentCheckout.MAIN) {
        actions.onSelectCheckout(AgentCheckout.MAIN)
    } else {
        actions.onSelectWorktree(session.path)
    }
}

private fun hiddenSessionsLabel(count: Int): String = "Show $count hidden ${if (count == 1) "session" else "sessions"}"

/** What a worktree to open again still holds, for its row; Git leaves it unsaid when it cannot tell. */
internal fun keptWorktreeDetail(worktree: AgentKeptWorktree): String {
    val files = worktree.filesNotInMain ?: return ""
    return when {
        files == 1 -> "1 file not in Main"
        files > 1 -> "$files files not in Main"
        else -> "Nothing to bring"
    }
}

/** The widths of [labels] as a tab lays them out, each stopping at the widest a label gets. */
@Composable
private fun sessionLabelWidths(labels: List<String>): List<Dp> {
    val textMeasurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = SESSION_TAB_LABEL_SIZE)
    return labels.map { label ->
        val textWidth =
            with(LocalDensity.current) {
                textMeasurer
                    .measure(text = label, style = style, maxLines = 1, softWrap = false)
                    .size
                    .width
                    .toDp()
            }
        textWidth.coerceAtMost(SESSION_TAB_LABEL_MAX_WIDTH)
    }
}

/**
 * The strip of open agent sessions: a tab for Main and one for every linked worktree.
 *
 * A tab carries its session's status dot and closes a worktree that is idle. Sessions that
 * do not fit move into the chevron's dropdown, and the last button starts another worktree
 * session. A right-click on a tab opens its menu, which also offers to bring a worktree's
 * files to main; the card that lists them then opens under the strip. While worktrees wait
 * to be opened again, a button before the last one lists them.
 *
 * @param switcher The open sessions and their live status, and the worktrees to open again.
 * @param actions What selecting, closing, creating, cycling a session and opening a kept worktree does.
 * @param modifier Layout modifiers for the strip.
 */
@Composable
internal fun AgentSessionTabs(
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val sessions = switcher.sessions
    val names = sessions.map(::agentSessionTabLabel)
    val duplicates = names.groupingBy { it }.eachCount()
    val labels =
        sessions.mapIndexed { index, session ->
            val name = names[index]
            val unique =
                if (session.taskName != null &&
                    duplicates.getValue(name) > 1
                ) {
                    "${session.branch} · $name"
                } else {
                    name
                }
            session.pullLabel?.let { "$it · $unique" } ?: unique
        }
    val labelWidths = sessionLabelWidths(labels)
    val widths =
        labelWidths.mapIndexed { index, text ->
            sessionTabWidth(text, closable = sessions[index].checkout == AgentCheckout.WORKTREE)
        }
    val activeIndex = sessions.indexOfFirst { it.active }.coerceAtLeast(0)
    var menuOpen by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableIntStateOf(0) }

    // The worktrees to open again, when there are any and the host opens them.
    val reopenWorktree = actions.onReopenWorktree
    val kept = switcher.kept
    val listsKept = reopenWorktree != null && kept.isNotEmpty()
    var keptMenuOpen by remember { mutableStateOf(false) }
    var keptAnchorHeightPx by remember { mutableIntStateOf(0) }

    // The worktree whose files the card under the strip lists, once its tab's menu asked for it.
    var bringPreviewPath by remember { mutableStateOf<String?>(null) }
    val bringPreview = bringPreviewPath?.let { path -> switcher.allWorktrees.firstOrNull { it.path == path } }
    SideEffect {
        // A closed worktree takes its card along.
        if (bringPreview == null) bringPreviewPath = null
    }

    Column(modifier) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val parallel = actions.onParallelAgents?.takeIf { switcher.isGitRepository }
            val trailing =
                SESSION_TAB_TRAILING_WIDTH +
                    (if (parallel != null) KEPT_WORKTREES_BUTTON_WIDTH else 0.dp) +
                    if (listsKept) {
                        KEPT_WORKTREES_BUTTON_WIDTH
                    } else {
                        0.dp
                    }
            val visible = visibleSessionTabRange(widths, maxWidth - trailing, activeIndex)
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(Dimensions.tabHeight.dp)
                        .background(colors.surface),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                visible.forEach { index ->
                    val session = sessions[index]
                    ContextMenuArea(
                        // Built when the menu opens, so the rows act on the session as it is now.
                        items = {
                            sessionTabMenuItems(
                                switcher,
                                actions,
                                session,
                                showBring = { bringPreviewPath = session.path },
                            )
                        },
                    ) {
                        AgentSessionTab(
                            session = session,
                            label = labels[index],
                            textWidth = labelWidths[index],
                            active = index == activeIndex,
                            onClick = { selectSession(actions, session) },
                            onClose =
                                actions.onCloseWorktree
                                    ?.takeIf { session.checkout == AgentCheckout.WORKTREE && !session.isRunning }
                                    ?.let { close -> { close(session.path) } },
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                val hidden = sessions.indices.filter { it !in visible }
                if (hidden.isNotEmpty()) {
                    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
                        IconActionButton(
                            icon = Icons.Default.KeyboardArrowDown,
                            label = hiddenSessionsLabel(hidden.size),
                            onClick = { menuOpen = true },
                            expanded = menuOpen,
                        )
                        PopupChromeMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            alignment = Alignment.TopEnd,
                            offsetY = anchorHeightPx,
                        ) {
                            hidden.forEach { index ->
                                val session = sessions[index]
                                PopupListRow(
                                    selected = false,
                                    onClick = {
                                        menuOpen = false
                                        selectSession(actions, session)
                                    },
                                ) {
                                    SessionStatusDot(session)
                                    Text(
                                        text = labels[index],
                                        color = colors.textPrimary,
                                        fontSize = SESSION_TAB_LABEL_SIZE,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = session.statusLabel,
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                if (reopenWorktree != null && kept.isNotEmpty()) {
                    Box(modifier = Modifier.onSizeChanged { keptAnchorHeightPx = it.height }) {
                        IconActionButton(
                            icon = Icons.Default.FolderOpen,
                            label = "Open a kept worktree",
                            onClick = { keptMenuOpen = true },
                            expanded = keptMenuOpen,
                        )
                        PopupChromeMenu(
                            expanded = keptMenuOpen,
                            onDismissRequest = { keptMenuOpen = false },
                            alignment = Alignment.TopEnd,
                            offsetY = keptAnchorHeightPx,
                        ) {
                            kept.forEach { worktree ->
                                PopupListRow(
                                    selected = false,
                                    onClick = {
                                        keptMenuOpen = false
                                        reopenWorktree(worktree.tree.path)
                                    },
                                ) {
                                    Text(
                                        text = worktreeName(worktree.tree),
                                        color = colors.textPrimary,
                                        fontSize = SESSION_TAB_LABEL_SIZE,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = keptWorktreeDetail(worktree),
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                if (parallel != null) {
                    ToolWindowTooltip("Parallel agents") {
                        IconActionButton(
                            icon = Icons.Default.ViewColumn,
                            label = "Parallel agents",
                            onClick = parallel,
                            tint = if (actions.parallelActive) colors.accent else colors.textSecondary,
                        )
                    }
                }
                IconActionButton(
                    icon = Icons.Default.ForkRight,
                    label = "New worktree session",
                    onClick = actions.onCreateWorktree,
                    enabled = switcher.isGitRepository,
                )
                Spacer(Modifier.width(Spacing.xs.dp))
            }
        }
        bringPreview?.let { worktree ->
            BringSummaryCard(
                worktreeBranch = worktree.branch,
                mainBranch = switcher.main.branch,
                paths = worktree.bringablePaths,
                onConfirm = {
                    bringPreviewPath = null
                    actions.onBringWorktreeChanges(worktree.path)
                },
                onCancel = { bringPreviewPath = null },
                modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            )
        }
    }
}

/** A session's status dot in a slot of its own, empty while the session is idle. */
@Composable
private fun SessionStatusDot(
    session: AgentCheckoutSummary,
    modifier: Modifier = Modifier,
) {
    val tone = checkoutStatusTone(session)
    Box(modifier.size(Dimensions.iconMd.dp), contentAlignment = Alignment.Center) {
        if (tone != StatusTone.NEUTRAL) StatusDot(tone.color())
    }
}

/** One tab of [AgentSessionTabs], drawn like an editor tab. */
@Composable
private fun AgentSessionTab(
    session: AgentCheckoutSummary,
    label: String,
    textWidth: Dp,
    active: Boolean,
    onClick: () -> Unit,
    onClose: (() -> Unit)?,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val background =
        when {
            active -> colors.tabBackgroundSelected
            isHovered -> colors.tabBackgroundHover
            else -> Color.Transparent
        }
    val closeLabel = "Close ${session.branch ?: label} worktree"
    Box(
        modifier =
            Modifier
                .height(Dimensions.tabHeight.dp)
                .hoverable(interactionSource)
                .padding(horizontal = Spacing.xxs.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier =
                Modifier
                    .agentFocusRing(shape)
                    .clip(shape)
                    .background(background)
                    .semantics {
                        contentDescription = "Switch to $label session"
                        stateDescription = session.statusLabel
                        role = Role.Tab
                        selected = active
                    }.clickable(onClick = onClick)
                    .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            SessionStatusDot(session)
            Text(
                text = label,
                // A session with something not yet seen reads as clearly as the active one.
                color = if (active || isHovered || session.unseen) colors.textPrimary else colors.textSecondary,
                fontSize = SESSION_TAB_LABEL_SIZE,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                modifier = Modifier.width(textWidth),
            )
            if (onClose != null) {
                Box(modifier = Modifier.size(Dimensions.iconMd.dp), contentAlignment = Alignment.Center) {
                    if (active || isHovered) CloseButton(onClick = onClose, label = closeLabel)
                }
            }
        }
        if (active) {
            // Sized to the tab after it is measured, so the line never widens the tab itself.
            Box(
                modifier = Modifier.matchParentSize().padding(horizontal = SESSION_TAB_UNDERLINE_INSET),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(SESSION_TAB_UNDERLINE_HEIGHT)
                            .clip(SESSION_TAB_UNDERLINE_SHAPE)
                            .background(colors.tabUnderline),
                )
            }
        }
    }
}
