package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.FileActions
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.ui.dialogs.ModalFocusStack
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.welcome.RecentProject

/**
 * File menu dropdown with standard file operations.
 */
@Composable
public fun FileMenu(
    onNewProject: () -> Unit,
    onOpenProject: () -> Unit,
    onOpenFile: () -> Unit,
    onSave: () -> Unit,
    onSaveAs: () -> Unit,
    onCloseProject: () -> Unit,
    onSettings: () -> Unit,
    onNewWindow: () -> Unit,
    recentProjects: List<RecentProject>,
    onOpenRecent: (String) -> Unit,
    modifier: Modifier = Modifier,
    recentActions: RecentProjectActions? = null,
    onRemote: (() -> Unit)? = null,
    onDashboard: (() -> Unit)? = null,
    shortcut: (String) -> String? = { DefaultKeymap.getShortcut(it)?.toDisplayString(DefaultKeymap.isMac) },
) {
    MenuBarItem(
        text = "File",
        modifier = modifier,
        entries =
            listOf(
                MenuEntry("New Project...", onClick = onNewProject),
                MenuEntry("New Window", onClick = onNewWindow),
                MenuEntry("Open Project...", shortcut(FileActions.OPEN_PROJECT), onClick = onOpenProject),
                onDashboard?.let {
                    MenuEntry("Remote Dashboard…", shortcut(FileActions.REMOTE_DASHBOARD), onClick = it)
                },
                onRemote?.let { MenuEntry("Remote Workspaces…", shortcut(FileActions.REMOTE), onClick = it) },
                MenuEntry(
                    "Recent Projects",
                    enabled = recentProjects.isNotEmpty(),
                    submenu = { back, dismiss ->
                        RecentProjectsMenu(recentProjects, onOpenRecent, recentActions, back, dismiss)
                    },
                ),
                null,
                MenuEntry("Open File...", shortcut(FileActions.OPEN_FILE), onClick = onOpenFile),
                null,
                MenuEntry("Save", shortcut(FileActions.SAVE), onClick = onSave),
                MenuEntry("Save As...", shortcut(FileActions.SAVE_AS), onClick = onSaveAs),
                null,
                MenuEntry("Settings...", shortcut(FileActions.SETTINGS), onClick = onSettings),
                null,
                MenuEntry("Close Project", onClick = onCloseProject),
            ),
    )
}

internal typealias MenuContent = @Composable (back: () -> Unit, dismiss: () -> Unit) -> Unit

internal data class MenuEntry(
    val label: String,
    val shortcut: String? = null,
    val enabled: Boolean = true,
    val submenu: MenuContent? = null,
    val checked: Boolean = false,
    val onClick: () -> Unit = {},
)

@Composable
internal fun MenuBarItem(
    text: String,
    entries: List<MenuEntry?>,
    modifier: Modifier = Modifier,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var expanded by remember { mutableStateOf(false) }
    var fromEnd by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }
    val colors = LocalIntelliJColors.current
    val manager = LocalFocusManager.current
    Box(modifier) {
        Text(
            text = text,
            color = colors.textPrimary,
            fontSize = 13.sp,
            modifier =
                Modifier
                    .onSizeChanged { height = it.height }
                    .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                    .background(if (hovered || expanded) colors.buttonBackgroundHover else Color.Transparent)
                    .focusOutline()
                    .hoverable(source)
                    .onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (it.key) {
                            Key.DirectionLeft -> {
                                manager.moveFocus(FocusDirection.Left)
                            }

                            Key.DirectionRight -> {
                                manager.moveFocus(FocusDirection.Right)
                            }

                            Key.DirectionDown, Key.DirectionUp -> {
                                fromEnd = it.key == Key.DirectionUp
                                expanded = true
                                true
                            }

                            else -> {
                                false
                            }
                        }
                    }.clickable(role = Role.Button) {
                        fromEnd = false
                        expanded = !expanded
                    }.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        )
        if (expanded) {
            val commands =
                entries.mapIndexedNotNull { index, entry ->
                    entry?.let {
                        IdeContextMenuItem(
                            it.label,
                            it.onClick,
                            it.enabled,
                            it.shortcut,
                            startsGroup = index > 0 && entries[index - 1] == null,
                        )
                    }
                }
            CommandPopup(
                offset = IntOffset(0, height),
                entries = commands,
                checkedIndex = entries.filterNotNull().indexOfFirst { it.checked }.takeIf { it >= 0 },
                submenus =
                    entries
                        .filterNotNull()
                        .mapIndexedNotNull { index, entry ->
                            entry.submenu?.let { index to it }
                        }.toMap(),
                onDismiss = { expanded = false },
                modifier = Modifier.width(Dimensions.menuWidth.dp),
                initialIndex =
                    if (fromEnd) {
                        commands.indexOfLast {
                            it.enabled
                        }
                    } else {
                        commands.indexOfFirst { it.enabled }
                    },
            )
        }
    }
}

/** Uses unhandled F10 only. Terminal input, modal dialogs and assigned shortcuts take precedence. */
internal class MenuFocus(
    private val keymap: KeymapManager,
    private val modals: ModalFocusStack? = null,
    private val restoreEditor: () -> Unit = {},
) {
    private val workspace = FocusRequester()
    private val first = FocusRequester()
    private var inBar = false
    private var hasOrigin = false
    private var editing = false
    private var fromEditor = false

    val editorModifier = Modifier.onFocusChanged { editing = it.hasFocus }.focusGroup()

    val workspaceModifier =
        Modifier.focusRequester(workspace).focusGroup().onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || modals?.isOpen == true) return@onKeyEvent false
            when {
                event.key == Key.F10 && !event.isShiftPressed && !event.isMetaPressed &&
                    !event.isCtrlPressed && !event.isAltPressed && keymap.findAction(event) == null -> {
                    if (!inBar) {
                        fromEditor = editing
                        hasOrigin = workspace.saveFocusedChild() || fromEditor
                        first.requestFocus()
                    }
                    true
                }

                event.key == Key.Escape && inBar && hasOrigin -> {
                    hasOrigin = false
                    // A scrollable editor can save a non-focusable scroll target as its direct child.
                    if (!workspace.restoreFocusedChild() && fromEditor) restoreEditor()
                    true
                }

                else -> {
                    false
                }
            }
        }

    val stripModifier =
        Modifier
            .onFocusChanged {
                inBar = it.hasFocus
                if (!inBar) hasOrigin = false
            }.focusGroup()
    val fileModifier = Modifier.focusRequester(first)
}
