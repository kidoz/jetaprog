package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuRepresentation
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * One actionable row of an IDE context menu.
 *
 * It is a Compose [ContextMenuItem], so `ContextMenuArea` and
 * `ContextMenuDataProvider` can list it, and it carries what the IDE chrome adds:
 * a shortcut hint, a destructive look and the group separators.
 *
 * @param label The text shown for the row.
 * @param onClick Invoked once the menu has closed.
 * @param enabled Whether the row can be chosen. A disabled row is drawn dimmed and
 * reacts neither to the pointer nor to the keyboard.
 * @param shortcut The action's shortcut as the menus print it, or null when it has none.
 * @param isDestructive Renders the label in the error color, for destructive actions.
 * @param startsGroup Draws a separator above this row: it opens a new group.
 */
public class IdeContextMenuItem(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    public val shortcut: String? = null,
    public val isDestructive: Boolean = false,
    public val startsGroup: Boolean = false,
) : ContextMenuItem(label, enabled, onClick)

/**
 * The IDE's context-menu chrome. The theme provides it through
 * `LocalContextMenuRepresentation`, so every `ContextMenuArea` in the app, the text
 * fields' own Cut/Copy/Paste menus included, opens an [IdeContextMenu] instead of
 * the platform-styled one.
 */
public object IdeContextMenuRepresentation : ContextMenuRepresentation {
    @Composable
    override fun Representation(
        state: ContextMenuState,
        items: () -> List<ContextMenuItem>,
    ) {
        val status = state.status
        if (status !is ContextMenuState.Status.Open) return

        val entries = items()
        if (entries.isEmpty()) {
            // Nothing to choose from: close rather than show an empty box.
            LaunchedEffect(Unit) { state.status = ContextMenuState.Status.Closed }
            return
        }
        IdeContextMenu(
            offset = status.rect.center.round(),
            entries = entries,
            onDismiss = { state.status = ContextMenuState.Status.Closed },
        )
    }
}

/**
 * A context menu: a popup on the floating-layer chrome ([popupChrome]) that lists
 * [entries] at the pointer.
 *
 * It closes on Escape, on a click outside and after an entry is chosen. The up and
 * down arrows move the highlight, skipping disabled entries and wrapping at the
 * ends, and Enter chooses the highlighted one.
 *
 * Surfaces whose menu Compose provides (`ContextMenuArea`, text fields, selection
 * containers) never call this: the theme's [IdeContextMenuRepresentation] does.
 * Call it directly only where the surface detects the right-click itself and keeps
 * the open state in its own hands.
 *
 * @param offset Where to open the menu, in the pixels of the layout it is composed in.
 * @param entries The rows, in top-to-bottom order.
 * @param onDismiss Invoked when the menu should close without a choice.
 */
@Composable
public fun IdeContextMenu(
    offset: IntOffset,
    entries: List<ContextMenuItem>,
    onDismiss: () -> Unit,
) {
    CommandPopup(offset, entries, onDismiss)
}

/** The Menu key or Shift+Enter opens actions without conflicting with Run on Shift+F10. */
internal fun KeyEvent.opensContextMenu(): Boolean =
    type == KeyEventType.KeyDown && !isAltPressed && !isCtrlPressed && !isMetaPressed &&
        (key == Key.Menu || (isShiftPressed && (key == Key.Enter || key == Key.NumPadEnter)))

/** Keyboard cursor and committed choice are separate so browsing a list never changes a setting. */
@Composable
internal fun CommandPopup(
    offset: IntOffset,
    entries: List<ContextMenuItem>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier.width(IntrinsicSize.Max),
    initialIndex: Int = NO_SELECTION,
    checkedIndex: Int? = null,
    submenus: Map<Int, MenuContent> = emptyMap(),
    alignment: Alignment = Alignment.TopStart,
) {
    val palette = LocalIntelliJColors.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var selectedIndex by remember(entries.map { it.label to it.enabled }) { mutableIntStateOf(initialIndex) }
    var keyboard by remember { mutableStateOf(initialIndex != NO_SELECTION) }

    var expanded by remember(entries.map { it.enabled }) { mutableIntStateOf(NO_SELECTION) }
    var anchorY by remember { mutableIntStateOf(0) }
    val child = submenus[expanded]

    fun back() {
        expanded = NO_SELECTION
        keyboard = true
    }

    fun activate(index: Int) {
        val entry = entries.getOrNull(index) ?: return
        if (!entry.enabled) return
        if (index in submenus) {
            selectedIndex = index
            expanded = index
        } else {
            currentOnDismiss()
            entry.onClick()
        }
    }

    fun select(index: Int): Boolean {
        keyboard = true
        selectedIndex = index
        return true
    }

    Popup(
        alignment = alignment,
        offset = offset,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            when {
                event.type != KeyEventType.KeyDown -> {
                    false
                }

                child != null -> {
                    // The focused submenu owns navigation until the user returns to this level.
                    false
                }

                event.key == Key.DirectionRight && selectedIndex in submenus -> {
                    activate(selectedIndex)
                    true
                }

                event.key == Key.DirectionDown -> {
                    select(entries.indexOfEnabled(selectedIndex, step = 1))
                }

                event.key == Key.DirectionUp -> {
                    select(entries.indexOfEnabled(selectedIndex, step = -1))
                }

                event.key == Key.MoveHome -> {
                    select(entries.indexOfEnabled(NO_SELECTION, step = 1))
                }

                event.key == Key.MoveEnd -> {
                    select(entries.indexOfEnabled(NO_SELECTION, step = -1))
                }

                event.key == Key.Escape || event.key == Key.Tab -> {
                    currentOnDismiss()
                    true
                }

                event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.Spacebar -> {
                    activate(selectedIndex)
                    true
                }

                else -> {
                    false
                }
            }
        },
    ) {
        Box {
            if (child != null) {
                // Transparent space around the two panels behaves like the rest of the backdrop.
                Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { currentOnDismiss() } })
            }
            Row {
                Column(
                    modifier =
                        modifier
                            .popupChrome(Dimensions.cornerRadius.dp)
                            .heightIn(max = Dimensions.popupListMaxHeight.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = Spacing.xs.dp),
                ) {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0 && entry is IdeContextMenuItem && entry.startsGroup) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = Spacing.xs.dp),
                                thickness = Dimensions.splitterThickness.dp,
                                color = palette.divider,
                            )
                        }
                        ContextMenuRow(
                            entry = entry,
                            highlighted = index == selectedIndex,
                            keyboard = keyboard && child == null,
                            submenu = index in submenus,
                            expanded = expanded == index,
                            onAnchor = { anchorY = it },
                            onHover = {
                                if (expanded != NO_SELECTION && expanded != index) delay(SUBMENU_DELAY_MS)
                                keyboard = false
                                selectedIndex = index
                                if (index in submenus) {
                                    if (expanded != index) delay(SUBMENU_DELAY_MS)
                                    // Keyboard navigation can move on while the pointer is stationary.
                                    if (selectedIndex == index && !keyboard) expanded = index
                                } else {
                                    expanded = NO_SELECTION
                                }
                            },
                            checked = checkedIndex?.let { it == index },
                            onClick = { activate(index) },
                        )
                    }
                }
                if (child != null) {
                    val top = with(LocalDensity.current) { anchorY.toDp() }
                    // Keep the parent still when a tall child opens in a short desktop window.
                    val windowHeight = LocalWindowInfo.current.containerSize.height
                    val height = with(LocalDensity.current) { windowHeight.toDp() }
                    val chrome = (Dimensions.titleBarHeight + Dimensions.menuBarHeight).dp
                    val available = (height - chrome).coerceAtLeast(top + Dimensions.buttonHeight.dp)
                    Box(Modifier.heightIn(max = available).padding(top = top)) { child(::back, currentOnDismiss) }
                }
            }
        }
    }
}

private const val SUBMENU_DELAY_MS = 180L

@Composable
private fun ContextMenuRow(
    entry: ContextMenuItem,
    highlighted: Boolean,
    keyboard: Boolean,
    checked: Boolean?,
    submenu: Boolean,
    expanded: Boolean,
    onAnchor: (Int) -> Unit,
    onHover: suspend () -> Unit,
    onClick: () -> Unit,
) {
    val palette = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    // The pointer moves the highlight too, so the arrows continue from the row under it.
    LaunchedEffect(isHovered) {
        if (isHovered && entry.enabled) onHover()
    }
    val ideEntry = entry as? IdeContextMenuItem
    val focus = remember { FocusRequester() }
    LaunchedEffect(keyboard, highlighted) {
        if (keyboard && highlighted && entry.enabled) focus.requestFocus()
    }
    val background =
        when {
            !highlighted || !entry.enabled -> Color.Transparent
            keyboard || expanded -> palette.treeSelectionBackground
            else -> palette.menuItemHover
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.popupRowHeight.dp)
                .then(
                    if (submenu) {
                        Modifier.onGloballyPositioned {
                            onAnchor(
                                it
                                    .positionInParent()
                                    .y
                                    .toInt()
                                    .coerceAtLeast(0),
                            )
                        }
                    } else {
                        Modifier
                    },
                ).background(background)
                .focusRequester(focus)
                // Published for assistive technology and UI tests.
                .semantics { selected = checked ?: (highlighted && entry.enabled) }
                .hoverable(interactionSource, enabled = entry.enabled)
                .clickable(enabled = entry.enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.lg.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        if (checked != null) {
            Box(Modifier.size(Dimensions.iconMd.dp)) {
                if (checked) Icon(Icons.Default.Check, null, tint = palette.textPrimary)
            }
        }
        Text(
            text = entry.label,
            color =
                when {
                    !entry.enabled -> palette.textDisabled
                    ideEntry?.isDestructive == true -> palette.error
                    else -> palette.textPrimary
                },
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (submenu) {
            Icon(
                Icons.Default.ChevronRight,
                if (expanded) "Submenu expanded" else "Submenu collapsed",
                modifier = Modifier.size(Dimensions.iconMd.dp),
                tint = if (entry.enabled) palette.textPrimary else palette.textDisabled,
            )
        }
        ideEntry?.shortcut?.let { shortcut ->
            Text(
                text = shortcut,
                color = if (entry.enabled) palette.textMuted else palette.textDisabled,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
    }
}

/**
 * The index of the next enabled entry [step] places away from [from], wrapping at
 * the ends. With nothing highlighted, stepping down starts at the first entry and
 * stepping up at the last.
 */
private fun List<ContextMenuItem>.indexOfEnabled(
    from: Int,
    step: Int,
): Int {
    if (none { it.enabled }) return NO_SELECTION
    var index =
        when {
            from == NO_SELECTION && step > 0 -> 0
            from == NO_SELECTION -> lastIndex
            else -> (from + step).mod(size)
        }
    while (!this[index].enabled) index = (index + step).mod(size)
    return index
}

/** No row is highlighted. */
private const val NO_SELECTION = -1
