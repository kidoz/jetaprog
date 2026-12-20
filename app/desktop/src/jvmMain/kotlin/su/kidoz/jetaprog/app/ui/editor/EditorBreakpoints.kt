package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.contextMenuOpenDetector
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.onPointerEvent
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
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.debug.BreakpointMark
import su.kidoz.jetaprog.app.ui.debug.BreakpointMarker
import su.kidoz.jetaprog.app.ui.debug.BreakpointProperties
import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DependentBreakpointMenu
import su.kidoz.jetaprog.app.ui.debug.LogpointEditor
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.ui.debug.description
import su.kidoz.jetaprog.app.ui.debug.mark
import su.kidoz.jetaprog.app.ui.theme.Dimensions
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
    internal val canRunToCursor: Boolean = false,
    internal val cursorLine: Int? = null,
    internal val groups: List<String> = emptyList(),
    internal val projectMarkers: List<BreakpointView> = byLine.values.toList(),
    internal val onOpenLocation: ((SourceLocation) -> Unit)? = null,
    internal val showAll: () -> Unit,
) {
    internal val shortcutLabel = shortcut?.toDisplayString(DefaultKeymap.isMac)

    internal fun runToCursor(line: Int) {
        if (canRunToCursor) dispatch(DebugIntent.RunToCursor(file, line))
    }

    internal fun toggle(line: Int) = dispatch(DebugIntent.ToggleLineBreakpoint(file, line))
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun BreakpointTarget(
    line: Int,
    controls: EditorBreakpoints?,
    enabledMarker: Boolean,
    toggle: (Int) -> Unit,
    menu: ((Int) -> Unit)?,
    tooltipPosition: PopupPositionProvider,
    showNumbers: Boolean,
    number: @Composable () -> Unit,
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
            bp != null && (!bp.isPlain || bp.isTrigger(controls.projectMarkers)) -> "Disable breakpoint"
            else -> "Remove breakpoint"
        }
    val label = "$action on line $line"
    val destination = controls?.cursorLine == line
    val status =
        listOfNotNull(
            "Run to Cursor target".takeIf { destination },
            bp?.description(mark, controls.projectMarkers),
            bp?.group?.let { "Group $it" },
        ).joinToString(" · ").ifEmpty { null }
    val adding = mark == BreakpointMark.PREVIEW && !destination
    val hint =
        if (adding) {
            "Add Breakpoint"
        } else {
            listOfNotNull(status, label, controls?.shortcutLabel).joinToString("  ")
        }
    var altClick by remember(line) { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    ToolWindowTooltip(
        hint,
        positionProvider = if (adding) addTooltipPosition else tooltipPosition,
        tooltipModifier = Modifier.padding(Spacing.xs.dp).popupChrome(Dimensions.cornerRadiusSmall.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .focusProperties { canFocus = false }
                    .semantics {
                        contentDescription = label
                        if (status != null) stateDescription = status
                    }.hoverable(interaction)
                    .then(
                        if (menu == null) Modifier else Modifier.contextMenuOpenDetector(line) { menu(line) },
                    ).onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) {
                        altClick = it.keyboardModifiers.isAltPressed
                    }.clickable {
                        if (altClick && bp != null) {
                            controls.dispatch(DebugIntent.SetBreakpointEnabled(bp.id, !bp.enabled))
                        } else {
                            toggle(line)
                        }
                        altClick = false
                    },
            contentAlignment = if (showNumbers) Alignment.CenterEnd else Alignment.Center,
        ) {
            if (adding && !hovered) {
                number()
                return@Box
            }
            Box(if (showNumbers) Modifier.padding(end = Spacing.sm.dp) else Modifier) {
                if (destination) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(Dimensions.iconLg.dp),
                        tint = LocalIntelliJColors.current.success,
                    )
                } else {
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
}

// Keep the short add hint under the number. Longer status messages start beyond the gutter.
private val addTooltipPosition = BreakpointTooltipPosition(0)

/** Place the tooltip below its line, or above it near the viewport bottom. */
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
        return IntOffset(x.coerceAtLeast(0), y.coerceAtLeast(0))
    }
}

internal enum class MarkerEdit { PROPERTIES, CONDITION, LOGPOINT, HIT_COUNT, DEPENDENTS }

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
    val open = controls.onOpenLocation
    val dependents = bp?.dependents(controls.projectMarkers).orEmpty()
    val trigger = dependents.isNotEmpty()
    if (editing == MarkerEdit.DEPENDENTS) {
        if (open == null || !trigger) {
            LaunchedEffect(Unit) { dismiss() }
        } else {
            DependentBreakpointMenu(dependents, offset, open, dismiss)
        }
        return
    }
    val kind = if (bp?.logMessage != null) "Logpoint" else "Breakpoint"
    if (editing != null) {
        if (editing == MarkerEdit.LOGPOINT) {
            LogpointEditor(bp, line, offset.y, dismiss) {
                controls.dispatch(DebugIntent.SetLogpoint(controls.file, line, it))
                dismiss()
            }
        } else {
            BreakpointProperties(
                file = controls.file,
                line = line,
                current = bp,
                markers = controls.projectMarkers,
                groups = controls.groups,
                top = offset.y,
                dispatch = controls.dispatch,
                dismiss = dismiss,
                editCount = editing == MarkerEdit.HIT_COUNT,
            )
        }
        return
    }
    val runShortcut = editorBindings().label(RunActions.RUN_TO_CURSOR)
    IdeContextMenu(
        offset = offset,
        entries =
            buildList {
                if (controls.canRunToCursor) {
                    add(IdeContextMenuItem("Run to Cursor", { controls.runToCursor(line) }, shortcut = runShortcut))
                }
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
                    add(IdeContextMenuItem("Breakpoint Properties…", { edit(MarkerEdit.PROPERTIES) }))
                    val label =
                        when {
                            bp == null -> "Add Temporary Breakpoint"
                            bp.temporary -> "Make Permanent"
                            else -> "Make Temporary"
                        }
                    val intent = DebugIntent.SetTemporaryBreakpoint(controls.file, line, bp?.temporary != true)
                    if (!trigger) add(IdeContextMenuItem(label, { controls.dispatch(intent) }))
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
                if (!trigger && bp?.dependsOn == null && bp?.condition == null && bp?.temporary != true &&
                    bp?.hitCount == null
                ) {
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
                val parent = bp?.trigger(controls.projectMarkers)
                if (open != null && parent != null) {
                    add(
                        IdeContextMenuItem(
                            "Go to Trigger",
                            { open(parent.location) },
                            shortcut = parent.where,
                            startsGroup = true,
                        ),
                    )
                }
                if (open != null && trigger) {
                    val child = dependents.singleOrNull()
                    add(
                        IdeContextMenuItem(
                            if (child == null) "Go to Dependent Breakpoint…" else "Go to Dependent Breakpoint",
                            { if (child == null) edit(MarkerEdit.DEPENDENTS) else open(child.location) },
                            shortcut = child?.where ?: dependents.size.toString(),
                            startsGroup = parent == null,
                        ),
                    )
                }
                add(IdeContextMenuItem("View Breakpoints…", controls.showAll, startsGroup = true))
            },
        onDismiss = dismiss,
    )
}
