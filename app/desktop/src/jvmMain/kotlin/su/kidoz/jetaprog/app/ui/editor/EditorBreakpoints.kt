package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.contextMenuOpenDetector
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.debug.BreakpointMark
import su.kidoz.jetaprog.app.ui.debug.BreakpointMarker
import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.description
import su.kidoz.jetaprog.app.ui.debug.hitCountError
import su.kidoz.jetaprog.app.ui.debug.mark
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** File-scoped controls shared by the editor's gutter and keyboard commands. */
public class EditorBreakpoints(
    internal val file: String,
    internal val byLine: Map<Int, BreakpointView>,
    internal val live: Boolean,
    internal val muted: Boolean,
    internal val shortcut: KeyboardShortcut?,
    internal val dispatch: (DebugIntent) -> Unit,
    internal val showAll: () -> Unit,
) {
    internal val shortcutLabel = shortcut?.toDisplayString(DefaultKeymap.isMac)

    internal fun toggle(line: Int) = dispatch(DebugIntent.ToggleLineBreakpoint(file, line))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BreakpointTarget(
    line: Int,
    controls: EditorBreakpoints?,
    enabledMarker: Boolean,
    toggle: (Int) -> Unit,
    menu: ((Int) -> Unit)?,
    tooltipPosition: PopupPositionProvider,
) {
    val bp = controls?.byLine?.get(line)
    val mark =
        when {
            bp != null -> bp.mark(controls.live, controls.muted)
            enabledMarker -> BreakpointMark.ENABLED
            else -> BreakpointMark.PREVIEW
        }
    val action =
        when {
            mark == BreakpointMark.PREVIEW -> "Set breakpoint"
            bp?.logMessage != null -> if (bp.enabled) "Disable logpoint" else "Enable logpoint"
            bp?.temporary == true -> if (bp.enabled) "Disable temporary breakpoint" else "Enable temporary breakpoint"
            bp?.hitCount != null -> if (bp.enabled) "Disable hit count breakpoint" else "Enable hit count breakpoint"
            mark == BreakpointMark.DISABLED -> "Enable breakpoint"
            bp?.condition != null -> "Disable conditional breakpoint"
            else -> "Remove breakpoint"
        }
    val label = "$action on line $line"
    val status = bp?.description(mark)
    val hint = listOfNotNull(status, label, controls?.shortcutLabel).joinToString("  ")
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    ToolWindowTooltip(hint, positionProvider = tooltipPosition) {
        Box(
            modifier =
                Modifier
                    .width(Spacing.xl.dp)
                    .fillMaxHeight()
                    .focusProperties { canFocus = false }
                    .semantics {
                        contentDescription = label
                        if (status != null) stateDescription = status
                    }.hoverable(interaction)
                    .then(
                        if (menu == null) Modifier else Modifier.contextMenuOpenDetector(line) { menu(line) },
                    ).clickable { toggle(line) },
            contentAlignment = Alignment.Center,
        ) {
            if (hovered || mark != BreakpointMark.PREVIEW) {
                BreakpointMarker(
                    mark,
                    bp?.condition != null,
                    logpoint = bp?.logMessage != null,
                    temporary = bp?.temporary == true,
                    counted = bp?.hitCount != null,
                )
            }
        }
    }
}

/** Keep the hovered line and adjacent gutter controls clear, including near the viewport bottom. */
internal class BreakpointTooltipPosition(
    private val gutterWidth: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = minOf(anchorBounds.left + gutterWidth, windowSize.width - popupContentSize.width)
        val y =
            if (anchorBounds.bottom + popupContentSize.height <= windowSize.height) {
                anchorBounds.bottom
            } else {
                anchorBounds.top - popupContentSize.height
            }
        return IntOffset(x.coerceAtLeast(anchorBounds.right), y.coerceAtLeast(0))
    }
}

internal enum class MarkerEdit { CONDITION, LOGPOINT, HIT_COUNT }

@Composable
internal fun BreakpointMenu(
    controls: EditorBreakpoints,
    line: Int,
    offset: IntOffset,
    editing: MarkerEdit?,
    edit: (MarkerEdit) -> Unit,
    dismiss: () -> Unit,
) {
    val bp = controls.byLine[line]
    val kind = if (bp?.logMessage != null) "Logpoint" else "Breakpoint"
    if (editing != null) {
        MarkerEditor(bp, line, offset.y, editing, dismiss) {
            val file = controls.file
            val intent =
                when (editing) {
                    MarkerEdit.HIT_COUNT -> DebugIntent.SetBreakpointHitCount(file, line, it.trim().toIntOrNull())
                    MarkerEdit.LOGPOINT -> DebugIntent.SetLogpoint(file, line, it)
                    MarkerEdit.CONDITION -> DebugIntent.SetBreakpointCondition(file, line, it)
                }
            controls.dispatch(intent)
            dismiss()
        }
        return
    }
    IdeContextMenu(
        offset = offset,
        entries =
            buildList {
                if (bp == null) {
                    add(
                        IdeContextMenuItem(
                            "Set Breakpoint",
                            { controls.toggle(line) },
                            shortcut = controls.shortcutLabel,
                        ),
                    )
                } else {
                    val action = if (bp.enabled) "Disable" else "Enable"
                    add(
                        IdeContextMenuItem("$action $kind", {
                            controls.dispatch(DebugIntent.SetBreakpointEnabled(bp.id, !bp.enabled))
                        }),
                    )
                }
                if (bp?.logMessage == null) {
                    val label =
                        when {
                            bp == null -> "Add Temporary Breakpoint"
                            bp.temporary -> "Make Permanent"
                            else -> "Make Temporary"
                        }
                    val intent = DebugIntent.SetTemporaryBreakpoint(controls.file, line, bp?.temporary != true)
                    add(IdeContextMenuItem(label, { controls.dispatch(intent) }))
                    val countLabel =
                        when {
                            bp == null -> "Add Hit Count Breakpoint…"
                            bp.hitCount == null -> "Set Hit Count…"
                            else -> "Edit Hit Count…"
                        }
                    add(IdeContextMenuItem(countLabel, { edit(MarkerEdit.HIT_COUNT) }))
                }
                if (controls.file.endsWith(".cs", true) && bp?.logMessage == null) {
                    val label = if (bp == null) "Add Conditional Breakpoint…" else "Edit Condition…"
                    add(IdeContextMenuItem(label, { edit(MarkerEdit.CONDITION) }))
                }
                if (bp?.condition == null && bp?.temporary != true && bp?.hitCount == null) {
                    val label =
                        when {
                            bp == null -> "Add Logpoint…"
                            bp.logMessage != null -> "Edit Logpoint…"
                            else -> "Convert to Logpoint…"
                        }
                    add(IdeContextMenuItem(label, { edit(MarkerEdit.LOGPOINT) }))
                }
                if (bp != null) {
                    add(
                        IdeContextMenuItem(
                            "Remove $kind",
                            { controls.dispatch(DebugIntent.RemoveBreakpoint(bp.id)) },
                            isDestructive = true,
                        ),
                    )
                }
                add(IdeContextMenuItem("View Breakpoints…", controls.showAll, startsGroup = true))
            },
        onDismiss = dismiss,
    )
}

@Composable
private fun MarkerEditor(
    bp: BreakpointView?,
    line: Int,
    top: Int,
    editing: MarkerEdit,
    dismiss: () -> Unit,
    save: (String) -> Unit,
) {
    val initial =
        when (editing) {
            MarkerEdit.LOGPOINT -> bp?.logMessage
            MarkerEdit.CONDITION -> bp?.condition
            MarkerEdit.HIT_COUNT -> bp?.hitCount?.toString()
        }
    var draft by remember(line, editing) { mutableStateOf(initial.orEmpty()) }
    val error = if (editing == MarkerEdit.HIT_COUNT) draft.hitCountError() else null
    val valid =
        when (editing) {
            MarkerEdit.LOGPOINT -> draft.isNotBlank()
            MarkerEdit.CONDITION -> true
            MarkerEdit.HIT_COUNT -> error == null && (draft.isNotBlank() || bp?.hitCount != null)
        }
    val focus = remember { FocusRequester() }
    PopupChromeMenu(true, dismiss, offsetY = top) {
        val colors = LocalIntelliJColors.current
        IntelliJTextField(
            draft,
            { draft = it },
            label =
                when (editing) {
                    MarkerEdit.LOGPOINT -> "Log message on line $line"
                    MarkerEdit.CONDITION -> "C# condition on line $line"
                    MarkerEdit.HIT_COUNT -> "Hit count on line $line"
                },
            placeholder =
                when (editing) {
                    MarkerEdit.LOGPOINT -> "User {user.id}, count {count}"
                    MarkerEdit.CONDITION -> "Stop on every hit"
                    MarkerEdit.HIT_COUNT -> "e.g. 3"
                },
            error = error,
            modifier = Modifier.padding(Spacing.sm.dp),
            inputModifier =
                Modifier.focusRequester(focus).onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (it.key) {
                        Key.Enter, Key.NumPadEnter -> if (valid) save(draft)
                        Key.Escape -> dismiss()
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
        )
        val hint =
            when {
                editing == MarkerEdit.CONDITION -> null
                editing == MarkerEdit.LOGPOINT -> "Print to Debug Console without pausing. Use {name} for values."
                bp?.hitCount == null -> "Enter 3 to pause on the third visit."
                else -> "Clear to remove the hit count."
            }
        if (hint != null) {
            Text(
                hint,
                Modifier.padding(horizontal = Spacing.sm.dp),
                color = colors.textSecondary,
            )
        }
        bp?.message?.let { Text(it, Modifier.padding(horizontal = Spacing.sm.dp), color = colors.textSecondary) }
        Row(
            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
        ) {
            IntelliJButton("Cancel", dismiss)
            IntelliJButton("Apply", { save(draft) }, style = ButtonStyle.PRIMARY, enabled = valid)
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
