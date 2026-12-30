package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.project.projectGitignoreMatcher
import su.kidoz.jetaprog.app.ui.panels.fileStatusDescription
import su.kidoz.jetaprog.app.ui.panels.statusColor
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.vcs.GitChangeType
import kotlin.math.roundToInt

/**
 * Modern flat-styled editor tabs with IntelliJ-inspired design.
 *
 * Features:
 * - 32dp height for better click targets
 * - Active tab: rounded background with accent underline
 * - Better close button visibility on hover
 * - Smoother visual transitions
 * - A right-click on a tab opens its context menu: Close, Close Others, Close All and
 *   Copy Path. An action the host does not wire has no row.
 *
 * @param onTabMove Moves a document to the slot occupied by another document.
 * @param onTabNavigate Selects a tab while keeping arrow-key focus in the tab strip.
 * @param onTabClose Closes the tab at the given index.
 * @param onTabCloseOthers Closes every tab but the one at the given index. Unsaved tabs
 * go through the editor's unsaved-changes prompt.
 * @param onTabCloseAll Closes every tab, unsaved ones through the same prompt.
 * @param onTabCopyPath Copies the absolute path of the tab's file.
 * @param gitStatuses Optional repository-relative path to Git change type map for tab name coloring.
 * @param projectRoot Project root for Git status and ignore rules.
 * @param gitignoreVersion Increment when ignore rules change to refresh open tabs.
 */
@Composable
@Suppress("LongParameterList")
public fun IntelliJEditorTabs(
    tabs: List<EditorTab>,
    activeTabIndex: Int,
    onTabClick: (Int) -> Unit,
    onTabClose: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onTabCloseOthers: ((Int) -> Unit)? = null,
    onTabCloseAll: (() -> Unit)? = null,
    onTabCopyPath: ((String) -> Unit)? = null,
    gitStatuses: Map<String, GitChangeType> = emptyMap(),
    projectRoot: String? = null,
    gitignoreVersion: Int = 0,
    onTabNavigate: (Int) -> Unit = onTabClick,
    onTabMove: ((DocumentUri, DocumentUri) -> Unit)? = null,
) {
    val drag = remember { TabDrag<DocumentUri>() }
    val normalizedRoot = remember(projectRoot) { projectRoot?.trimEnd('/', '\\')?.replace('\\', '/') }
    val paths = remember(tabs) { tabs.map { it.filePath } }
    val labels = remember(tabs) { distinctTabNames(tabs.mapIndexed { index, tab -> paths[index] ?: tab.name }) }
    val ignoredPaths by produceState(emptySet<String>(), projectRoot, paths, gitignoreVersion) {
        value =
            if (projectRoot == null) {
                emptySet()
            } else {
                withContext(Dispatchers.IO) {
                    val matcher = projectGitignoreMatcher(projectRoot)
                    paths.filterNotNull().filterTo(mutableSetOf()) { matcher.isIgnored(it, isDirectory = false) }
                }
            }
    }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val labelLimit by remember(scroll, density) {
        derivedStateOf {
            val viewport = scroll.viewportSize
            if (viewport > 0) {
                val available = with(density) { viewport.toDp() } - Dimensions.tabContentInsets.dp
                available.coerceIn(Dimensions.iconLg.dp, Dimensions.menuWidth.dp)
            } else {
                Dimensions.menuWidth.dp
            }
        }
    }
    val focusTargets = remember(tabs.size) { List(tabs.size) { FocusRequester() } }
    val compact = LocalAppearance.current.compactMode
    val tabHeight = if (compact) Dimensions.popupRowHeight.dp else Dimensions.tabHeight.dp
    Row(
        modifier.fillMaxWidth().height(tabHeight).background(LocalIntelliJColors.current.surface),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, tab ->
                val tabGitStatus =
                    if (gitStatuses.isEmpty() || normalizedRoot == null) {
                        null
                    } else {
                        paths[index]
                            ?.replace('\\', '/')
                            ?.takeIf { it.startsWith("$normalizedRoot/") }
                            ?.removePrefix("$normalizedRoot/")
                            ?.let { gitStatuses[it] }
                    }
                val context = remember(tab.uri) { ContextMenuState() }
                val anchor = with(LocalDensity.current) { Offset(Spacing.lg.dp.toPx(), tabHeight.toPx()) }
                Box(
                    Modifier
                        .revealSelectedTab(scroll, index == activeTabIndex, tab.uri)
                        .tabDrop(drag, tab.uri)
                        .tabDrag(drag, tab.uri, onTabMove),
                ) {
                    ContextMenuArea(
                        state = context,
                        // Built when the menu opens, so the rows act on the tab as it is now.
                        items = {
                            tabContextMenuItems(
                                path = tab.filePath,
                                onClose = { onTabClose(index) },
                                onCloseOthers = onTabCloseOthers?.let { action -> { action(index) } },
                                onCloseAll = onTabCloseAll,
                                onCopyPath = onTabCopyPath,
                            )
                        },
                    ) {
                        IntelliJTab(
                            tab = tab,
                            label = labels[index],
                            labelLimit = labelLimit,
                            modifier =
                                Modifier.focusRequester(focusTargets[index]).onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown || event.isAltPressed ||
                                        event.isCtrlPressed || event.isMetaPressed
                                    ) {
                                        return@onPreviewKeyEvent false
                                    }
                                    if (event.opensContextMenu()) {
                                        context.status = ContextMenuState.Status.Open(Rect(anchor, 0f))
                                        return@onPreviewKeyEvent true
                                    }
                                    val target =
                                        when (event.key) {
                                            Key.DirectionLeft -> index - 1
                                            Key.DirectionRight -> index + 1
                                            Key.MoveHome -> 0
                                            Key.MoveEnd -> tabs.lastIndex
                                            else -> return@onPreviewKeyEvent false
                                        }
                                    if (target in tabs.indices && target != index) {
                                        focusTargets[target].requestFocus()
                                        onTabNavigate(target)
                                    }
                                    true
                                },
                            isActive = index == activeTabIndex,
                            gitStatus = tabGitStatus,
                            isIgnored = paths[index] in ignoredPaths,
                            onClick = { onTabClick(index) },
                            onClose = { onTabClose(index) },
                        )
                    }
                }
            }
        }
        if (tabs.size > 1) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    "Open files",
                    modifier =
                        Modifier
                            .size(tabHeight)
                            .focusOutline()
                            .clickable(role = Role.Button) { expanded = true }
                            .padding(Spacing.xs.dp),
                    tint = LocalIntelliJColors.current.textPrimary,
                )
                PopupChromeMenu(
                    expanded,
                    {
                        expanded = false
                    },
                    alignment = Alignment.TopEnd,
                    offsetY = with(LocalDensity.current) { tabHeight.roundToPx() },
                ) {
                    labels.forEachIndexed { index, label ->
                        PopupListRow(index == activeTabIndex, onClick = {
                            expanded = false
                            onTabClick(index)
                        }) {
                            Text(
                                label,
                                color = LocalIntelliJColors.current.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Show only enough trailing path segments to resolve collisions. */
internal fun distinctTabNames(paths: List<String>): List<String> {
    val parts = paths.map { it.replace('\\', '/').split('/') }
    val groups = parts.groupBy { it.last() }
    return parts.map { path ->
        val peers = groups.getValue(path.last())
        val length = (1..path.size).firstOrNull { n -> peers.count { it.takeLast(n) == path.takeLast(n) } == 1 }
        path.takeLast(length ?: path.size).joinToString("/")
    }
}

/**
 * The rows of a tab's context menu; an action without a handler has none.
 *
 * @param path The tab's absolute file path, or null for a document that was never
 * saved, whose Copy Path is then shown disabled.
 */
internal fun tabContextMenuItems(
    path: String?,
    onClose: () -> Unit,
    onCloseOthers: (() -> Unit)?,
    onCloseAll: (() -> Unit)?,
    onCopyPath: ((String) -> Unit)?,
): List<ContextMenuItem> =
    listOfNotNull(
        IdeContextMenuItem("Close", onClose),
        onCloseOthers?.let { IdeContextMenuItem("Close Others", it) },
        onCloseAll?.let { IdeContextMenuItem("Close All", it) },
        onCopyPath?.let { copy ->
            if (path == null) {
                IdeContextMenuItem("Copy Path", onClick = {}, enabled = false)
            } else {
                IdeContextMenuItem("Copy Path", onClick = { copy(path) })
            }
        },
    )

/** The absolute path of the tab's file, or null for a document without one. */
private val EditorTab.filePath: String?
    get() = uri.value.takeIf { it.startsWith(FILE_URI_PREFIX) }?.filePath()

/**
 * Attach to a direct child of the scrolling row. Reveal the selection when its bounds
 * or viewport change, without restarting an animation on each resize or fighting
 * deliberate scrolling while the selected tab stays the same.
 */
@Composable
internal fun Modifier.revealSelectedTab(
    scroll: ScrollState,
    selected: Boolean,
    selectionKey: Any? = null,
): Modifier {
    if (!selected) return this
    var bounds by remember(scroll) { mutableStateOf<IntRange?>(null) }
    // A replacement file can occupy the same slot with identical bounds.
    LaunchedEffect(scroll, selectionKey) {
        snapshotFlow { scroll.viewportSize to bounds }.collectLatest { (width, range) ->
            if (range == null || width <= 0) return@collectLatest
            val left = range.first
            val right = range.last + 1
            val target =
                when {
                    left < scroll.value || right - left > width -> left
                    right > scroll.value + width -> right - width
                    else -> return@collectLatest
                }
            scroll.scrollTo(target)
        }
    }
    return onPlaced {
        val left = it.positionInParent().x.roundToInt()
        bounds = left until left + it.size.width
    }
}

private const val FILE_URI_PREFIX = "file://"

@Composable
private fun IntelliJTab(
    tab: EditorTab,
    label: String,
    labelLimit: Dp,
    modifier: Modifier,
    isActive: Boolean,
    gitStatus: GitChangeType?,
    isIgnored: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    val compact = LocalAppearance.current.compactMode
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val backgroundColor =
        when {
            isActive -> palette.tabBackgroundSelected
            isHovered -> palette.tabBackgroundHover
            else -> Color.Transparent
        }

    val textColor =
        when {
            isIgnored -> palette.treeForegroundIgnored
            gitStatus != null -> gitStatus.statusColor()
            else -> palette.textPrimary
        }

    Box(
        modifier =
            modifier
                .fillMaxHeight()
                .semantics {
                    selected = isActive
                    val status =
                        if (tab.replacementPreview !=
                            null
                        ) {
                            "Replacement preview"
                        } else {
                            fileStatusDescription(gitStatus, isIgnored)
                        }
                    if (status != null) {
                        stateDescription = if (tab.isDirty) "$status, unsaved changes" else status
                    } else if (tab.isDirty) {
                        stateDescription = "Unsaved changes"
                    }
                }.drawWithContent {
                    drawContent()
                    if (isActive) {
                        val rule = Dimensions.activeRule.dp.toPx()
                        drawRect(palette.tabUnderline, Offset(0f, size.height - rule), Size(size.width, rule))
                    }
                }.focusOutline()
                .hoverable(interactionSource)
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = Spacing.xxs.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Tab content with rounded background
        Row(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                    .background(backgroundColor)
                    .fillMaxHeight()
                    .padding(horizontal = if (compact) Spacing.sm.dp else Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) Spacing.xs.dp else Spacing.sm.dp),
        ) {
            if (tab.replacementPreview != null) {
                Icon(
                    imageVector = Icons.Default.Visibility,
                    contentDescription = null,
                    tint = palette.info,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            } else {
                FileIcon(fileName = tab.name, isIgnored = isIgnored)
            }

            // File name
            Text(
                text = label,
                modifier = Modifier.widthIn(max = labelLimit),
                color = textColor,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Dirty indicator or close button
            Box(
                modifier = Modifier.size(Dimensions.compactActionSize.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    tab.isDirty && !isHovered -> {
                        // Dirty indicator (dot)
                        Box(
                            modifier =
                                Modifier
                                    .size(Spacing.sm.dp)
                                    .clip(CircleShape)
                                    .background(LocalIntelliJColors.current.accent),
                        )
                    }

                    isHovered || isActive -> {
                        // Close button
                        CloseButton(onClick = onClose, label = "Close $label")
                    }
                }
            }
        }
    }
}

/** A tab's compact close button, red on hover; [label] names what it closes for assistive technology. */
@Composable
internal fun CloseButton(
    onClick: () -> Unit,
    label: String = "Close",
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(
        modifier =
            Modifier
                .size(Dimensions.compactActionSize.dp)
                .clip(CircleShape)
                .background(
                    if (isHovered) LocalIntelliJColors.current.error.copy(alpha = 0.15f) else Color.Transparent,
                ).focusOutline()
                .hoverable(interactionSource)
                .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = label,
            tint = if (isHovered) LocalIntelliJColors.current.error else LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(Dimensions.iconXs.dp),
        )
    }
}
