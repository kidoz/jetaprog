package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

internal val foldPickerKey = KeyboardShortcut(Key.DirectionDown, alt = true)

@Composable
internal fun FoldPickerTrigger(
    label: String,
    expanded: Boolean,
    backShortcut: KeyboardShortcut?,
    onOpen: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val name = "Choose matching fold"
    val key = foldPickerKey.takeUnless { it == backShortcut }?.toDisplayString(DefaultKeymap.isMac)
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    ToolWindowTooltip(if (key == null) name else "$name ($key)", enabled = !expanded) {
        Row(
            Modifier
                .background(if (hovered || expanded) colors.surfaceHover else Color.Transparent, shape)
                .focusOutline()
                .semantics {
                    contentDescription = name
                    stateDescription = "$label, ${if (expanded) "expanded" else "collapsed"}"
                    liveRegion = LiveRegionMode.Polite
                }.onPreviewKeyEvent {
                    if (it.isAltPressed || it.isCtrlPressed || it.isMetaPressed) return@onPreviewKeyEvent false
                    if (it.key != Key.DirectionDown && it.key != Key.DirectionUp) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyDown) onOpen()
                    true
                }.clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.DropdownList,
                    onClick = onOpen,
                ).padding(Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, maxLines = 1)
            Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(Dimensions.iconMd.dp), tint = colors.textSecondary)
        }
    }
}

@Composable
internal fun DiskFoldPicker(
    groups: DiskFoldNavigation,
    diff: DiskDiff,
    backShortcut: KeyboardShortcut?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    locate: (Int) -> Unit,
) {
    var height by remember { mutableIntStateOf(0) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        MatchingFoldButtons(groups.position, groups.total, backShortcut, expanded, { onExpandedChange(true) }) {
            locate(groups.move(it))
        }
        if (expanded) {
            FoldMenu(groups, diff, height, { onExpandedChange(false) }) { index ->
                onExpandedChange(false)
                locate(groups.choose(index))
            }
        }
    }
}

@Composable
private fun FoldMenu(
    groups: DiskFoldNavigation,
    diff: DiskDiff,
    height: Int,
    dismiss: () -> Unit,
    choose: (Int) -> Unit,
) {
    val current = groups.position?.minus(1)
    var cursor by remember { mutableIntStateOf(current ?: 0) }
    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, height),
        onDismissRequest = dismiss,
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Popup false
            when (event.key) {
                Key.DirectionDown -> cursor = (cursor + 1).mod(groups.total)
                Key.DirectionUp -> cursor = (cursor - 1).mod(groups.total)
                Key.MoveHome -> cursor = 0
                Key.MoveEnd -> cursor = groups.total - 1
                Key.Tab, Key.Escape -> dismiss()
                Key.Spacebar, Key.Enter, Key.NumPadEnter -> choose(cursor)
                else -> return@Popup false
            }
            true
        },
    ) {
        val list = rememberLazyListState(initialFirstVisibleItemIndex = cursor)
        LaunchedEffect(cursor) { list.revealSelection(cursor) }
        Box(
            Modifier
                .width(Dimensions.popupCompletionWidth.dp)
                .popupChrome(Dimensions.cornerRadius.dp)
                .heightIn(max = Dimensions.popupListMaxHeight.dp)
                .padding(vertical = Spacing.xs.dp),
        ) {
            LazyColumn(state = list) {
                items(groups.total) { index ->
                    val fold = groups[index]
                    FoldChoice(index, fold.location(diff), fold.count, current == index, cursor == index) {
                        choose(index)
                    }
                }
            }
            Box(Modifier.matchParentSize()) {
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun FoldChoice(
    index: Int,
    location: String,
    count: Int,
    current: Boolean,
    selected: Boolean,
    choose: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val style = MaterialTheme.typography.bodyMedium
    val height = if ('\n' in location) Dimensions.popupRowHeightCompact * 2 else Dimensions.popupRowHeight
    PopupListRow(
        selected = selected,
        onClick = choose,
        modifier = Modifier.semantics { if (current) stateDescription = "Current fold" },
        height = height.dp,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Box(Modifier.size(Dimensions.iconMd.dp)) {
            if (current) Icon(Icons.Filled.Check, null, tint = colors.textPrimary)
        }
        Text("Fold ${index + 1}", Modifier.weight(1f), style = style, color = colors.textPrimary)
        Text(location, Modifier.weight(2f), style = style, color = colors.textPrimary)
        Text(
            if (count == 1) "1 match" else "$count matches",
            modifier = Modifier.padding(end = Spacing.xs.dp),
            style = style,
            color = if (selected) colors.textPrimary else colors.textSecondary,
        )
    }
}
