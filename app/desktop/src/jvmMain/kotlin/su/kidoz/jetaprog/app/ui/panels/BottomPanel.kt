package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.HorizontalDragHandle
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.workspaceResize
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import kotlin.math.roundToInt

/** The tool shown in the unified bottom panel. */
public enum class BottomTab {
    TERMINAL,
    BUILD,
    TESTS,
    PROBLEMS,
    DEBUGGER,
    DATABASE,
}

private const val MIN_PANEL_HEIGHT = 120
private const val MAX_PANEL_HEIGHT = 600
private const val DEFAULT_PANEL_HEIGHT = 260

/** Share of the height available to the panel that Query Results takes over when selected. */
private const val DATABASE_TAB_HEIGHT_FRACTION = 0.5f

/**
 * Unified bottom tool window with a shared **Terminal / Build / Problems** tab strip.
 *
 * Replaces the previously stacked panels with a single resizable container whose
 * tab strip switches the foreground tool. The Problems tab shows a live count badge.
 * Query Results is shown at half the available height, because that tab stacks a toolbar,
 * a SQL editor and a summary line above the grid; that lasts until the user drags the panel.
 *
 * @param selectedTab The currently foreground tab.
 * @param problemsCount Total problems (errors + warnings) for the Problems badge.
 * @param failedTestsCount Failed tests shown on the Tests badge.
 * @param onSelectTab Invoked when a tab is clicked.
 * @param onClose Invoked when the panel close button is pressed.
 * @param initialHeight Last height chosen in this workspace in dp, or null for automatic sizing.
 * @param onHeightChange Persists a user resize in dp, or null when reset.
 * @param content Renders the body for the given [BottomTab].
 */
@Composable
public fun BottomPanel(
    selectedTab: BottomTab,
    problemsCount: Int,
    failedTestsCount: Int = 0,
    onSelectTab: (BottomTab) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    initialHeight: Int? = null,
    onHeightChange: (Int?) -> Unit = {},
    content: @Composable (BottomTab) -> Unit,
) {
    var preferredHeight by remember { mutableStateOf(initialHeight?.dp) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // This column also hosts the status bar and the editor row. Keep at least half the
        // remaining workspace for the editor even when restoring a tall tool window.
        val available = (maxHeight - Dimensions.statusBarHeight.dp).coerceAtLeast(0.dp)
        val limit = (available / 2).coerceAtMost(MAX_PANEL_HEIGHT.dp)
        val automatic =
            if (selectedTab == BottomTab.DATABASE && constraints.hasBoundedHeight) {
                maxOf(DEFAULT_PANEL_HEIGHT.dp, maxHeight * DATABASE_TAB_HEIGHT_FRACTION)
            } else {
                DEFAULT_PANEL_HEIGHT.dp
            }
        val minimum = minOf(MIN_PANEL_HEIGHT.dp, limit)
        val height = (preferredHeight ?: automatic).coerceIn(minimum, limit)
        val resize: (Dp) -> Unit = { delta ->
            val shown = (preferredHeight ?: automatic).coerceIn(minimum, limit)
            val next = (shown - delta).coerceIn(minimum, limit)
            preferredHeight = next
            onHeightChange(next.value.roundToInt())
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(height)
                    .background(LocalIntelliJColors.current.background),
        ) {
            // Top resize handle: 1dp visible line centered in the shared wide hit area.
            HorizontalDragHandle(
                onDelta = resize,
                modifier =
                    Modifier.workspaceResize(
                        sidebar = false,
                        onDelta = resize,
                        onReset = {
                            preferredHeight = null
                            onHeightChange(null)
                        },
                    ),
            )

            // Tab strip.
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(Dimensions.tabHeight.dp)
                        .background(LocalIntelliJColors.current.surface),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tabScroll = rememberScrollState()
                Row(Modifier.weight(1f).horizontalScroll(tabScroll)) {
                    BottomTabItem(
                        viewport = tabScroll.viewportSize,
                        icon = Icons.Filled.Terminal,
                        label = "Terminal",
                        selected = selectedTab == BottomTab.TERMINAL,
                        onClick = { onSelectTab(BottomTab.TERMINAL) },
                    )
                    BottomTabItem(
                        viewport = tabScroll.viewportSize,
                        icon = Icons.Filled.Build,
                        label = "Build",
                        selected = selectedTab == BottomTab.BUILD,
                        onClick = { onSelectTab(BottomTab.BUILD) },
                    )
                    BottomTabItem(
                        viewport = tabScroll.viewportSize,
                        icon = Icons.Filled.Science,
                        label = "Tests",
                        selected = selectedTab == BottomTab.TESTS,
                        iconTint =
                            if (failedTestsCount >
                                0
                            ) {
                                LocalIntelliJColors.current.error
                            } else {
                                LocalIntelliJColors.current.textSecondary
                            },
                        badgeCount = failedTestsCount,
                        badgeColor = LocalIntelliJColors.current.error,
                        onClick = { onSelectTab(BottomTab.TESTS) },
                    )
                    BottomTabItem(
                        viewport = tabScroll.viewportSize,
                        icon = Icons.Filled.Warning,
                        label = "Problems",
                        selected = selectedTab == BottomTab.PROBLEMS,
                        iconTint = LocalIntelliJColors.current.warning,
                        badgeCount = problemsCount,
                        onClick = { onSelectTab(BottomTab.PROBLEMS) },
                    )
                    BottomTabItem(
                        viewport = tabScroll.viewportSize,
                        icon = Icons.Filled.BugReport,
                        label = "Debugger",
                        selected = selectedTab == BottomTab.DEBUGGER,
                        onClick = { onSelectTab(BottomTab.DEBUGGER) },
                    )
                    BottomTabItem(
                        viewport = tabScroll.viewportSize,
                        icon = Icons.Filled.Storage,
                        label = "Query Results",
                        selected = selectedTab == BottomTab.DATABASE,
                        onClick = { onSelectTab(BottomTab.DATABASE) },
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(Dimensions.tabHeight.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close panel",
                        tint = LocalIntelliJColors.current.textMuted,
                        modifier = Modifier.size(Dimensions.iconMd.dp),
                    )
                }
            }

            // Content for the selected tab.
            Box(modifier = Modifier.fillMaxSize()) {
                content(selectedTab)
            }
        }
    }
}

@Composable
private fun BottomTabItem(
    viewport: Int,
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    iconTint: Color = LocalIntelliJColors.current.textSecondary,
    badgeCount: Int = 0,
    badgeColor: Color = LocalIntelliJColors.current.warning,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val reveal = remember { BringIntoViewRequester() }
    LaunchedEffect(selected, viewport) {
        if (selected && viewport > 0) reveal.bringIntoView()
    }
    Box(
        modifier =
            Modifier
                .bringIntoViewRequester(reveal)
                .focusOutline()
                .fillMaxHeightTabStrip()
                .width(IntrinsicSize.Max)
                .background(
                    if (isHovered &&
                        !selected
                    ) {
                        LocalIntelliJColors.current.tabBackgroundHover
                    } else {
                        Color.Transparent
                    },
                ).hoverable(interactionSource)
                .selectable(
                    selected = selected,
                    role = Role.Tab,
                    onClick = onClick,
                ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp - 1.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) LocalIntelliJColors.current.textPrimary else iconTint,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                color =
                    if (selected) {
                        LocalIntelliJColors.current.textPrimary
                    } else {
                        LocalIntelliJColors.current.textSecondary
                    },
                fontSize = 12.sp,
            )
            if (badgeCount > 0) {
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(badgeColor)
                            .padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badgeCount.toString(),
                        color = LocalIntelliJColors.current.background,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        if (selected) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = Spacing.sm.dp)
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(LocalIntelliJColors.current.accent),
            )
        }
    }
}

/** A tab cell matching the shared tab strip height. */
private fun Modifier.fillMaxHeightTabStrip(): Modifier = this.height(Dimensions.tabHeight.dp)

/**
 * Problems tab content for all diagnostics retained in the current workspace.
 */
@Composable
public fun ProblemsContent(
    diagnostics: List<WorkspaceDiagnostic>,
    onOpenDiagnostic: (WorkspaceDiagnostic) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (diagnostics.isEmpty()) {
        Box(modifier = modifier.fillMaxSize().padding(Spacing.md.dp)) {
            Text(text = "No problems found.", color = LocalIntelliJColors.current.textMuted, fontSize = 13.sp)
        }
        return
    }
    LazyColumn(modifier = modifier.fillMaxSize().padding(vertical = Spacing.xs.dp)) {
        items(diagnostics) { workspaceDiagnostic ->
            val diagnostic = workspaceDiagnostic.diagnostic
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDiagnostic(workspaceDiagnostic) }
                        .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                val isError = diagnostic.severity == DiagnosticSeverity.ERROR
                Icon(
                    imageVector = if (isError) Icons.Filled.Error else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (isError) LocalIntelliJColors.current.error else LocalIntelliJColors.current.warning,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
                Text(
                    text =
                        workspaceDiagnostic.uri.value
                            .filePath()
                            .substringAfterLast('/'),
                    color = LocalIntelliJColors.current.textSecondary,
                    fontSize = 12.sp,
                )
                Text(
                    text = "${diagnostic.range.start.line + 1}:${diagnostic.range.start.column + 1}",
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 12.sp,
                )
                Text(
                    text = diagnostic.message,
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                diagnostic.source?.let { source ->
                    Text(text = source, color = LocalIntelliJColors.current.textMuted, fontSize = 12.sp)
                }
            }
        }
    }
}
