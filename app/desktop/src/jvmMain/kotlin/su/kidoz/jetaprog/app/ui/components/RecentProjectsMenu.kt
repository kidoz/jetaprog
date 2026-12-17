package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.welcome.ProjectTile
import su.kidoz.jetaprog.app.ui.welcome.RecentProject
import java.io.File

/** Window-specific actions shared by the File submenu and its management dialog. */
public class RecentProjectActions(
    internal val refresh: () -> Unit,
    internal val newWindow: (String) -> Unit,
    internal val reveal: (String) -> Unit,
    internal val pin: (String, Boolean) -> Unit,
    internal val remove: (String) -> Unit,
    internal val manage: () -> Unit,
)

@Composable
internal fun RecentProjectsMenu(
    projects: List<RecentProject>,
    open: (String) -> Unit,
    actions: RecentProjectActions?,
    back: () -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    LaunchedEffect(Unit) { actions?.refresh?.invoke() }
    val count = projects.size + if (actions == null) 0 else 1
    val paths = projects.map { it.path }
    var cursor by remember(paths) { mutableIntStateOf(0) }
    var context by remember(paths) { mutableStateOf<IntOffset?>(null) }
    val current = projects.getOrNull(cursor)

    fun choose(project: RecentProject?) {
        when {
            project == null -> {
                dismiss()
                actions?.manage?.invoke()
            }

            project.available -> {
                dismiss()
                open(project.path)
            }

            actions != null -> {
                context = IntOffset.Zero
            }
        }
    }

    Column(
        Modifier
            .width(Dimensions.popupCompletionWidth.dp)
            .heightIn(max = Dimensions.popupSearchHeight.dp)
            .popupChrome(Dimensions.cornerRadius.dp)
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    it.opensContextMenu() && current != null && actions != null -> context = IntOffset.Zero
                    it.key == Key.DirectionLeft || it.key == Key.Escape -> back()
                    it.key == Key.Tab -> dismiss()
                    it.key == Key.DirectionDown -> cursor = (cursor + 1).mod(count)
                    it.key == Key.DirectionUp -> cursor = (cursor - 1).mod(count)
                    it.key == Key.MoveHome -> cursor = 0
                    it.key == Key.MoveEnd -> cursor = count - 1
                    it.key == Key.Enter || it.key == Key.NumPadEnter || it.key == Key.Spacebar -> choose(current)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }.padding(vertical = Spacing.xs.dp),
    ) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            projects.forEachIndexed { index, project ->
                key(project.path) {
                    if (index > 0 && projects[index - 1].pinned && !project.pinned) {
                        HorizontalDivider(color = colors.border)
                    }
                    val selected = cursor == index
                    Box {
                        ProjectLabel(
                            project,
                            Modifier
                                .menuSelection(selected) { if (context == null) cursor = index }
                                .pointerInput(actions != null, index, paths) {
                                    if (actions == null) return@pointerInput
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            if (event.type == PointerEventType.Press &&
                                                event.buttons.isSecondaryPressed
                                            ) {
                                                val point = event.changes.first().position
                                                cursor = index
                                                context = IntOffset(point.x.toInt(), point.y.toInt())
                                            }
                                        }
                                    }
                                }.clickable(role = Role.Button) {
                                    cursor = index
                                    choose(project)
                                }.padding(horizontal = Spacing.md.dp),
                            highlighted = selected,
                        )
                        if (selected && actions != null) {
                            context?.let {
                                RecentContext(project, actions, it, { context = null }, dismiss)
                            }
                        }
                    }
                }
            }
        }
        if (actions != null) {
            HorizontalDivider(color = colors.border)
            Box(
                Modifier
                    .menuSelection(cursor == projects.size) { if (context == null) cursor = projects.size }
                    .height(Dimensions.buttonHeight.dp)
                    .clickable(role = Role.Button) { choose(null) }
                    .padding(horizontal = Spacing.md.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("Manage Recent Projects…", color = colors.textPrimary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Modifier.menuSelection(
    active: Boolean,
    highlight: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(hovered) { if (hovered) highlight() }
    LaunchedEffect(active) { if (active) focus.requestFocus() }
    return fillMaxWidth()
        .background(if (active) LocalIntelliJColors.current.treeSelectionBackground else Color.Transparent)
        .semantics { selected = active }
        .focusRequester(focus)
        .hoverable(source)
}

@Composable
private fun RecentContext(
    project: RecentProject,
    actions: RecentProjectActions,
    offset: IntOffset,
    close: () -> Unit,
    dismiss: () -> Unit,
) {
    fun action(block: () -> Unit): () -> Unit =
        {
            dismiss()
            block()
        }
    CommandPopup(
        offset = offset,
        entries =
            listOf(
                IdeContextMenuItem("Open in New Window", action { actions.newWindow(project.path) }, project.available),
                IdeContextMenuItem(
                    if (DefaultKeymap.isMac) "Show in Finder" else "Show in File Manager",
                    action { actions.reveal(project.path) },
                    project.available,
                ),
                IdeContextMenuItem(
                    if (project.pinned) "Unpin Project" else "Pin Project",
                    action { actions.pin(project.path, !project.pinned) },
                    startsGroup = true,
                ),
                IdeContextMenuItem("Remove from Recent Projects", action { actions.remove(project.path) }),
            ),
        onDismiss = close,
        initialIndex = if (project.available) 0 else 2,
    )
}

internal fun recentParent(
    path: String,
    home: String = System.getProperty("user.home"),
): String {
    val parent = File(path).parent ?: return path
    return when {
        parent == home -> "~"
        parent.startsWith(home + File.separator) -> "~" + parent.removePrefix(home)
        else -> parent
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProjectLabel(
    project: RecentProject,
    modifier: Modifier,
    highlighted: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    TooltipArea(
        tooltip = {
            Text(
                project.path,
                color = colors.textPrimary,
                fontSize = 12.sp,
                modifier = Modifier.popupChrome().padding(Spacing.sm.dp),
            )
        },
        modifier = modifier.semantics { contentDescription = project.path },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = (Spacing.xl * 2).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            ProjectTile(project.name, project.accentIndex, compact = true)
            Column(Modifier.weight(1f)) {
                Text(
                    project.name,
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                Text(
                    recentParent(project.path),
                    color = if (highlighted) colors.textPrimary else colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                )
            }
            if (!project.available) Text("Unavailable", color = colors.textPrimary, fontSize = 11.sp)
            if (project.pinned) {
                Icon(Icons.Default.PushPin, "Pinned", Modifier.size(Dimensions.iconSm.dp), tint = colors.textPrimary)
            }
        }
    }
}
