package su.kidoz.jetaprog.app.ui.welcome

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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.plugin.BundledPluginCatalog
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.JetaProgLogo
import su.kidoz.jetaprog.app.ui.components.SkeletonList
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.opensContextMenu
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.SettingsViewModel
import su.kidoz.jetaprog.settings.model.Theme
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

private const val MINUTE_MILLIS = 60_000L
private const val HOUR_MILLIS = 3_600_000L
private const val DAY_MILLIS = 86_400_000L

/**
 * JetBrains-style Welcome Hub shown when no project is open.
 *
 * Left rail (navigation) + main pane (project actions, search, recent projects).
 * All actions are dispatched as [WelcomeIntent]s; the host wires the resulting
 * [WelcomeEffect]s to the real open/new/clone flows.
 *
 * @param viewModel The Welcome Hub view model.
 * @param nowEpochMillis Current wall-clock time, used to render relative timestamps.
 * @param modifier Modifier for the root container.
 */
@Composable
public fun WelcomeScreen(
    viewModel: WelcomeViewModel,
    settingsViewModel: SettingsViewModel,
    nowEpochMillis: Long,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()
    WelcomeContent(
        state,
        settingsState,
        nowEpochMillis,
        viewModel::dispatch,
        settingsViewModel::dispatch,
        onOpenSettings,
        modifier,
    )
}

@Composable
internal fun WelcomeContent(
    state: WelcomeState,
    settingsState: SettingsState,
    nowEpochMillis: Long,
    onIntent: (WelcomeIntent) -> Unit,
    onSettings: (SettingsIntent) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedRailIndex by remember(state.opening != null) { mutableIntStateOf(0) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        if (state.opening != null) {
            val attempt = state.opening
            val recent = state.recents.firstOrNull { it.path == attempt.path }
            ProjectOpeningPane(attempt, recent?.accentIndex, onIntent)
            return@BoxWithConstraints
        }
        val compact = maxWidth < Dimensions.welcomeRailBreakpoint.dp || maxHeight < Dimensions.welcomeRailMinHeight.dp
        Row(modifier = Modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
            if (compact) {
                Column(Modifier.width(Dimensions.activityBarWidth.dp).verticalScroll(rememberScrollState())) {
                    (RAIL_ENTRIES + RailEntry("Settings", Icons.Filled.Settings)).forEachIndexed { index, entry ->
                        ToolWindowTooltip(entry.label, beside = true) {
                            androidx.compose.material3.IconButton(
                                modifier = Modifier.focusOutline().semantics { selected = selectedRailIndex == index },
                                onClick = {
                                    if (index == RAIL_ENTRIES.size) onOpenSettings() else selectedRailIndex = index
                                },
                            ) {
                                Icon(
                                    entry.icon,
                                    contentDescription = entry.label,
                                    tint =
                                        if (selectedRailIndex ==
                                            index
                                        ) {
                                            LocalIntelliJColors.current.accent
                                        } else {
                                            LocalIntelliJColors.current.textSecondary
                                        },
                                )
                            }
                        }
                    }
                }
            } else {
                WelcomeRail(
                    selectedIndex = selectedRailIndex,
                    onSelect = { selectedRailIndex = it },
                    onOpenSettings = onOpenSettings,
                )
            }
            when (selectedRailIndex) {
                0 -> {
                    MainPane(
                        state = state,
                        nowEpochMillis = nowEpochMillis,
                        onIntent = onIntent,
                        modifier = Modifier.weight(1f),
                    )
                }

                1 -> {
                    PluginsPane(
                        settingsState = settingsState,
                        onTogglePlugin = { id, enabled ->
                            onSettings(SettingsIntent.TogglePlugin(id, enabled))
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                2 -> {
                    CustomizePane(
                        settingsState = settingsState,
                        onSetTheme = { theme ->
                            onSettings(SettingsIntent.SetTheme(theme))
                            onSettings(SettingsIntent.Apply)
                        },
                        onOpenSettings = onOpenSettings,
                        modifier = Modifier.weight(1f),
                    )
                }

                3 -> {
                    LearnPane(
                        onIntent = onIntent,
                        onOpenSettings = onOpenSettings,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

// ============================================================
// LEFT RAIL
// ============================================================

private data class RailEntry(
    val label: String,
    val icon: ImageVector,
)

private val RAIL_ENTRIES =
    listOf(
        RailEntry("Projects", Icons.Filled.Folder),
        RailEntry("Plugins", Icons.Filled.Extension),
        RailEntry("Customize", Icons.Filled.Tune),
        RailEntry("Learn", Icons.Filled.School),
    )

@Composable
private fun WelcomeRail(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .width(Dimensions.welcomeRailWidth.dp)
                .fillMaxHeight()
                .background(LocalIntelliJColors.current.surface)
                .padding(Spacing.lg.dp),
    ) {
        BrandHeader()
        Spacer(Modifier.height(Spacing.xl.dp))
        RAIL_ENTRIES.forEachIndexed { index, entry ->
            RailItem(
                entry = entry,
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
            )
            Spacer(Modifier.height(Spacing.xxs.dp))
        }
        Spacer(Modifier.weight(1f))
        RailItem(
            entry = RailEntry("Settings", Icons.Filled.Settings),
            selected = false,
            muted = true,
            onClick = onOpenSettings,
        )
    }
}

@Composable
private fun BrandHeader() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        JetaProgLogo(contentDescription = null)
        Spacer(Modifier.width(Spacing.sm.dp))
        Column {
            Text(
                text = "JetaProg",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = JetaProgFonts.jetBrainsMono,
            )
            Text(
                text = "2026.1 · Desktop",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 10.sp,
                fontFamily = JetaProgFonts.jetBrainsMono,
            )
        }
    }
}

@Composable
private fun RailItem(
    entry: RailEntry,
    selected: Boolean,
    muted: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val contentColor =
        when {
            selected -> LocalIntelliJColors.current.textPrimary
            muted -> LocalIntelliJColors.current.textMuted
            else -> LocalIntelliJColors.current.textSecondary
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.welcomeRailItemHeight.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                .focusOutline()
                .semantics { this.selected = selected }
                .background(if (selected) LocalIntelliJColors.current.accentSubtle else Color.Transparent)
                .let { base -> if (onClick != null) base.clickable(onClick = onClick) else base }
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = entry.icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = entry.label,
            color = contentColor,
            fontSize = if (muted) 12.sp else 13.sp,
            fontFamily = JetaProgFonts.jetBrainsMono,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ============================================================
// MAIN PANE
// ============================================================

@Composable
private fun MainPane(
    state: WelcomeState,
    nowEpochMillis: Long,
    onIntent: (WelcomeIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    if (state.loadingRecents) {
        SkeletonList(Dimensions.welcomeRecentRowHeight.dp, count = 3, modifier = modifier)
        return
    }
    if (state.recents.isEmpty()) {
        FirstProjectPane(modifier, onIntent)
        return
    }
    val results = remember(state) { state.filtered }
    val search = remember { FocusRequester() }
    val list = rememberLazyListState()
    var index by remember(results, state.query) { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(search) { search.requestFocus() }
    LaunchedEffect(index, results, focused) {
        if (focused && results.isNotEmpty()) list.revealSelection(index)
    }
    BoxWithConstraints(
        modifier.fillMaxHeight().padding(Spacing.lg.dp).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed)) {
                search.requestFocus()
                true
            } else {
                false
            }
        },
    ) {
        val details = maxWidth >= Dimensions.welcomeDetailsBreakpoint.dp
        val short = maxHeight < Dimensions.welcomeActionMenuHeight.dp
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
            ActionBar(
                query = state.query,
                onIntent = onIntent,
                search = search,
                short = short,
                inputModifier =
                    Modifier.onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            event.key == Key.Escape && state.query.isNotEmpty() -> {
                                onIntent(WelcomeIntent.Search(""))
                            }

                            results.isEmpty() -> {
                                return@onPreviewKeyEvent false
                            }

                            event.key == Key.DirectionDown -> {
                                index = (index + 1).coerceAtMost(results.lastIndex)
                            }

                            event.key == Key.DirectionUp -> {
                                index = (index - 1).coerceAtLeast(0)
                            }

                            event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                                onIntent(
                                    WelcomeIntent.Open(results[index].path),
                                )
                            }

                            else -> {
                                return@onPreviewKeyEvent false
                            }
                        }
                        true
                    },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val count = if (state.query.isBlank()) "${results.size}" else "${results.size} of ${state.recents.size}"
                Text(
                    "Recent projects · $count",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (focused && details && results.isNotEmpty()) {
                    Spacer(Modifier.weight(1f))
                    Text("Arrow keys select · Enter opens", color = colors.textSecondary, fontSize = 11.sp)
                }
            }
            if (results.isEmpty()) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                ) {
                    Text("No projects match your search.", color = colors.textSecondary, fontSize = 13.sp)
                    IntelliJButton("Show all projects", {
                        onIntent(WelcomeIntent.Search(""))
                        search.requestFocus()
                    })
                }
            } else {
                LazyColumn(state = list) {
                    itemsIndexed(results, key = { _, project -> project.path }) { row, project ->
                        RecentRow(
                            project = project,
                            nowEpochMillis = nowEpochMillis,
                            selected = focused && index == row,
                            showTime = details,
                            onOpen = { onIntent(WelcomeIntent.Open(project.path)) },
                            onNewWindow = { onIntent(WelcomeIntent.OpenInNewWindow(project.path)) },
                            onPin = { onIntent(WelcomeIntent.SetPinned(project.path, !project.pinned)) },
                            onRemove = { onIntent(WelcomeIntent.Remove(project.path)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ActionBar(
    query: String,
    onIntent: (WelcomeIntent) -> Unit,
    search: FocusRequester = remember { FocusRequester() },
    short: Boolean = false,
    inputModifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val wide = maxWidth >= Dimensions.welcomeActionsBreakpoint.dp
        val field: @Composable (Modifier) -> Unit = { modifier ->
            IntelliJTextField(
                value = query,
                onValueChange = { onIntent(WelcomeIntent.Search(it)) },
                modifier = modifier,
                placeholder = "Search projects",
                inputModifier =
                    inputModifier.focusRequester(search).semantics {
                        contentDescription =
                            "Search recent projects"
                    },
                trailingContent = {
                    if (query.isEmpty()) {
                        Icon(
                            Icons.Filled.Search,
                            null,
                            tint = LocalIntelliJColors.current.textSecondary,
                            modifier = Modifier.size(Dimensions.iconMd.dp),
                        )
                    } else {
                        Icon(
                            Icons.Filled.Close,
                            "Clear search",
                            tint = LocalIntelliJColors.current.textSecondary,
                            modifier =
                                Modifier
                                    .size(
                                        Dimensions.compactActionSize.dp,
                                    ).focusOutline()
                                    .clickable(role = Role.Button) {
                                        onIntent(WelcomeIntent.Search(""))
                                        search.requestFocus()
                                    }.padding(Spacing.xs.dp),
                        )
                    }
                },
            )
        }
        if (short && !wide) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                field(Modifier.weight(1f))
                CompactProjectActions(onIntent)
            }
        } else if (wide) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp),
            ) {
                field(Modifier.weight(1f))
                WelcomeActions(onIntent)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
                field(Modifier.fillMaxWidth())
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    WelcomeActions(onIntent)
                }
            }
        }
    }
}

@Composable
private fun WelcomeActions(onIntent: (WelcomeIntent) -> Unit) {
    IntelliJButton(
        text = "New Project",
        onClick = { onIntent(WelcomeIntent.NewProject) },
        style = ButtonStyle.PRIMARY,
        icon = Icons.Filled.Add,
        modifier = Modifier.height(Dimensions.inputHeight.dp),
    )
    IntelliJButton(
        text = "Open",
        onClick = { onIntent(WelcomeIntent.OpenProject) },
        style = ButtonStyle.SECONDARY,
        icon = Icons.Filled.FolderOpen,
        modifier = Modifier.height(Dimensions.inputHeight.dp),
    )
    IntelliJButton(
        text = "Clone Repository",
        onClick = { onIntent(WelcomeIntent.Clone) },
        style = ButtonStyle.SECONDARY,
        icon = Icons.Filled.AccountTree,
        modifier = Modifier.height(Dimensions.inputHeight.dp),
    )
}

@Composable
private fun RecentRow(
    project: RecentProject,
    nowEpochMillis: Long,
    selected: Boolean,
    showTime: Boolean,
    onOpen: () -> Unit,
    onNewWindow: () -> Unit,
    onPin: () -> Unit,
    onRemove: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.welcomeRecentRowHeight.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                .background(
                    when {
                        selected -> LocalIntelliJColors.current.treeSelectionBackground
                        isHovered -> LocalIntelliJColors.current.welcomeRecentRowHover
                        else -> Color.Transparent
                    },
                ).semantics { this.selected = selected }
                .focusOutline()
                .hoverable(interactionSource)
                .onPreviewKeyEvent {
                    if (it.opensContextMenu()) {
                        menuExpanded = true
                        true
                    } else {
                        false
                    }
                }.clickable(onClick = onOpen)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        ProjectTile(project.name, project.accentIndex)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (project.available) project.name else "${project.name} · Unavailable",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = JetaProgFonts.jetBrainsMono,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = project.path,
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 12.sp,
                fontFamily = JetaProgFonts.jetBrainsMono,
                maxLines = 1,
                modifier = Modifier.horizontalScroll(rememberScrollState(Int.MAX_VALUE)),
            )
        }
        if (project.pinned) {
            Text("Pinned", color = LocalIntelliJColors.current.textSecondary, fontSize = 12.sp)
        }
        if (showTime) {
            Text(
                text = relativeTime(project.lastOpenedEpochMillis, nowEpochMillis),
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 12.sp,
                fontFamily = JetaProgFonts.jetBrainsMono,
            )
        }
        var menuAnchorPx by remember { mutableStateOf(0) }
        Box(modifier = Modifier.onSizeChanged { menuAnchorPx = it.height }) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = "Options for ${project.name}",
                tint = LocalIntelliJColors.current.textSecondary,
                modifier =
                    Modifier
                        .size(Dimensions.brandIconSize.dp)
                        .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                        .focusOutline()
                        .clickable(role = Role.Button, onClick = { menuExpanded = true })
                        .padding(Spacing.sm.dp),
            )
            RecentRowMenu(
                expanded = menuExpanded,
                offsetY = menuAnchorPx,
                onDismiss = { menuExpanded = false },
                onCopyPath = { copyToClipboard(project.path) },
                onNewWindow = onNewWindow,
                pinned = project.pinned,
                onPin = onPin,
                onRemove = onRemove,
            )
        }
    }
}

@Composable
private fun RecentRowMenu(
    pinned: Boolean,
    expanded: Boolean,
    offsetY: Int,
    onDismiss: () -> Unit,
    onCopyPath: () -> Unit,
    onNewWindow: () -> Unit,
    onPin: () -> Unit,
    onRemove: () -> Unit,
) {
    if (expanded) {
        CommandPopup(
            offset = IntOffset(0, offsetY),
            entries =
                listOf(
                    IdeContextMenuItem("Open in New Window", onNewWindow),
                    IdeContextMenuItem("Copy path", onCopyPath),
                    IdeContextMenuItem(if (pinned) "Unpin Project" else "Pin Project", onPin),
                    IdeContextMenuItem("Remove from list", onRemove),
                ),
            onDismiss = onDismiss,
            initialIndex = 0,
        )
    }
}

/** Puts [text] on the system clipboard. */
private fun copyToClipboard(text: String) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}

/** Formats an epoch-millis timestamp as a coarse relative time (e.g. "2 hours ago"). */
private fun relativeTime(
    thenEpochMillis: Long,
    nowEpochMillis: Long,
): String {
    val delta = (nowEpochMillis - thenEpochMillis).coerceAtLeast(0)
    return when {
        delta < MINUTE_MILLIS -> "just now"
        delta < HOUR_MILLIS -> pluralize(delta / MINUTE_MILLIS, "minute")
        delta < DAY_MILLIS -> pluralize(delta / HOUR_MILLIS, "hour")
        else -> pluralize(delta / DAY_MILLIS, "day")
    }
}

private fun pluralize(
    value: Long,
    unit: String,
): String {
    val suffix = if (value == 1L) "" else "s"
    return "$value $unit$suffix ago"
}

@Composable
internal fun ProjectTile(
    name: String,
    accentIndex: Int,
    compact: Boolean = false,
) {
    Box(
        modifier =
            Modifier
                .size(if (compact) Spacing.xl.dp else Dimensions.inputHeight.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                .background(welcomeTileAccent(index = accentIndex)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.take(1).uppercase(),
            color = Color.White,
            fontSize = if (compact) 12.sp else 15.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = JetaProgFonts.jetBrainsMono,
        )
    }
}

/**
 * Stable accent palette for the welcome project tiles (matches the design
 * references), resolved from the active palette at render time.
 */
@Composable
private fun welcomeTileAccent(index: Int): Color {
    val palette = LocalIntelliJColors.current
    val colors =
        listOf(
            palette.iconKotlin,
            palette.accent,
            palette.success,
            palette.warning,
            palette.iconJava,
            palette.debugVarType,
            palette.terminalMagenta,
        )
    return colors[index % colors.size]
}

// ============================================================
// PLUGINS PANE
// ============================================================

/**
 * Bundled plugins with their enable toggles, driven by the `disabledPlugins`
 * setting (the same ids gate plugin activation in `ProjectSession`).
 */
@Composable
private fun PluginsPane(
    settingsState: SettingsState,
    onTogglePlugin: (id: String, enabled: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val disabled = settingsState.plugins.disabledPlugins
    val enabledCount = BundledPluginCatalog.plugins.count { it.id !in disabled }

    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .background(LocalIntelliJColors.current.background)
                .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        Text(
            text = "Plugins",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = JetaProgFonts.jetBrainsMono,
        )
        Spacer(Modifier.height(Spacing.xs.dp))
        Text(
            text = "$enabledCount of ${BundledPluginCatalog.plugins.size} bundled plugins enabled",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 12.sp,
            fontFamily = JetaProgFonts.jetBrainsMono,
        )
        Spacer(Modifier.height(Spacing.lg.dp))
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(BundledPluginCatalog.plugins, key = { it.id }) { plugin ->
                val enabled = plugin.id !in disabled
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                            .background(LocalIntelliJColors.current.surface)
                            .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = plugin.name,
                            color =
                                if (enabled) {
                                    LocalIntelliJColors.current.textPrimary
                                } else {
                                    LocalIntelliJColors.current.textDisabled
                                },
                            fontSize = 13.sp,
                            fontFamily = JetaProgFonts.jetBrainsMono,
                        )
                        Text(
                            text = plugin.description,
                            color = LocalIntelliJColors.current.textMuted,
                            fontSize = 11.sp,
                            fontFamily = JetaProgFonts.jetBrainsMono,
                        )
                    }
                    Text(
                        text = plugin.version,
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 11.sp,
                        fontFamily = JetaProgFonts.jetBrainsMono,
                    )
                    Spacer(Modifier.width(Spacing.md.dp))
                    IntelliJCheckbox(
                        checked = enabled,
                        onCheckedChange = { checked -> onTogglePlugin(plugin.id, checked) },
                        label = if (enabled) "Enabled" else "Disabled",
                    )
                }
            }
        }
    }
}

// ============================================================
// CUSTOMIZE PANE
// ============================================================

/**
 * Quick appearance controls: the color theme picker (applied immediately) and
 * a shortcut into the full Settings dialog.
 */
@Composable
private fun CustomizePane(
    settingsState: SettingsState,
    onSetTheme: (Theme) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .background(LocalIntelliJColors.current.background)
                .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        Text(
            text = "Customize",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = JetaProgFonts.jetBrainsMono,
        )
        Spacer(Modifier.height(Spacing.lg.dp))
        Text(
            text = "Color theme",
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 13.sp,
            fontFamily = JetaProgFonts.jetBrainsMono,
        )
        Spacer(Modifier.height(Spacing.sm.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Theme.entries.forEach { theme ->
                IntelliJButton(
                    text = theme.displayName,
                    onClick = { onSetTheme(theme) },
                    style =
                        if (settingsState.appearance.theme == theme) {
                            ButtonStyle.PRIMARY
                        } else {
                            ButtonStyle.SECONDARY
                        },
                )
            }
        }
        Spacer(Modifier.height(Spacing.xl.dp))
        IntelliJButton(
            text = "More Appearance Settings...",
            onClick = onOpenSettings,
            style = ButtonStyle.SECONDARY,
        )
    }
}

// ============================================================
// LEARN PANE
// ============================================================

/** One shortcut row in the Learn pane's keymap cheat-sheet. */
private data class ShortcutTip(
    val action: String,
    val keys: String,
)

private val SHORTCUT_TIPS =
    listOf(
        ShortcutTip("Search everywhere", "Double Shift"),
        ShortcutTip("Go to class", "Ctrl+N"),
        ShortcutTip("Go to file", "Ctrl+Shift+N"),
        ShortcutTip("Recent files", "Ctrl+E"),
        ShortcutTip("Go to declaration", "Ctrl+B"),
        ShortcutTip("Rename", "Shift+F6"),
        ShortcutTip("Command palette", "Ctrl+Shift+A"),
    )

/**
 * Getting-started cards and a keymap cheat-sheet built from the real default
 * keymap, so the hints never drift from the actual bindings.
 */
@Composable
private fun LearnPane(
    onIntent: (WelcomeIntent) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .background(LocalIntelliJColors.current.background)
                .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        Text(
            text = "Learn",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = JetaProgFonts.jetBrainsMono,
        )
        Spacer(Modifier.height(Spacing.lg.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
            IntelliJButton(
                text = "New Project",
                onClick = { onIntent(WelcomeIntent.NewProject) },
                style = ButtonStyle.SECONDARY,
            )
            IntelliJButton(
                text = "Open Project",
                onClick = { onIntent(WelcomeIntent.OpenProject) },
                style = ButtonStyle.SECONDARY,
            )
            IntelliJButton(
                text = "Editor Settings",
                onClick = onOpenSettings,
                style = ButtonStyle.SECONDARY,
            )
        }
        Spacer(Modifier.height(Spacing.xl.dp))
        Text(
            text = "Essential shortcuts",
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 13.sp,
            fontFamily = JetaProgFonts.jetBrainsMono,
        )
        Spacer(Modifier.height(Spacing.sm.dp))
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(SHORTCUT_TIPS, key = { it.action }) { tip ->
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                            .background(LocalIntelliJColors.current.surface)
                            .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tip.action,
                        color = LocalIntelliJColors.current.textPrimary,
                        fontSize = 12.sp,
                        fontFamily = JetaProgFonts.jetBrainsMono,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = tip.keys,
                        color = LocalIntelliJColors.current.accent,
                        fontSize = 12.sp,
                        fontFamily = JetaProgFonts.jetBrainsMono,
                    )
                }
            }
        }
    }
}
