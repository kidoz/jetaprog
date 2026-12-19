package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.contextMenuOpenDetector
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.debug.BreakpointGroupField
import su.kidoz.jetaprog.app.ui.debug.BreakpointMark
import su.kidoz.jetaprog.app.ui.debug.BreakpointMarker
import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DependentBreakpointMenu
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.ui.debug.description
import su.kidoz.jetaprog.app.ui.debug.hitCountError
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
            if (destination) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(Dimensions.iconLg.dp),
                    tint = LocalIntelliJColors.current.success,
                )
            } else if (hovered || mark != BreakpointMark.PREVIEW) {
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
            BreakpointProperties(controls, line, offset.y, editing, dismiss)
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

@Composable
private fun BreakpointProperties(
    controls: EditorBreakpoints,
    line: Int,
    top: Int,
    editing: MarkerEdit,
    dismiss: () -> Unit,
) {
    val file = controls.file
    val current = controls.byLine[line]
    val initial = remember(file, line) { current }
    if (initial?.id != current?.id || current?.logMessage != null || initial?.temporaryId != current?.temporaryId) {
        // A live stop may consume the temporary breakpoint while this editor has focus.
        LaunchedEffect(Unit) { dismiss() }
        return
    }
    val marker = initial ?: BreakpointView(file, line, enabled = true, verified = false, condition = null)
    var enabled by remember(marker) { mutableStateOf(marker.enabled) }
    var temporary by remember(marker) { mutableStateOf(marker.temporary) }
    val markers = controls.projectMarkers
    val options = remember(marker, markers) { marker.triggerOptions(markers) }
    var triggerId by remember(marker) {
        mutableStateOf(marker.dependsOn?.let { marker.trigger(markers)?.id.orEmpty() })
    }
    val waiting = triggerId != null && (triggerId != marker.trigger(markers)?.id || current?.activated != true)
    val missing = triggerId != null && options.none { it.id == triggerId }
    var group by remember(marker) { mutableStateOf(marker.group.orEmpty()) }
    var condition by remember(marker) { mutableStateOf(marker.condition.orEmpty()) }
    var count by remember(marker) { mutableStateOf(marker.hitCount?.toString().orEmpty()) }
    val error = count.hitCountError()
    val required = editing == MarkerEdit.HIT_COUNT && marker.hitCount == null
    val valid = !missing && error == null && (!required || count.isNotBlank())
    val csharp = file.endsWith(".cs", ignoreCase = true)
    val focusCount = !csharp || editing == MarkerEdit.HIT_COUNT
    val focus = remember { FocusRequester() }

    fun apply() {
        if (!valid) return
        controls.dispatch(
            DebugIntent.SetBreakpointProperties(
                file,
                line,
                enabled = enabled,
                temporary = temporary,
                condition = condition.trim().ifEmpty { null },
                hitCount = count.trim().toIntOrNull(),
                create = initial == null,
                group = group.trim().ifEmpty { null },
                triggerId = triggerId,
            ),
        )
        dismiss()
    }

    PopupChromeMenu(
        expanded = true,
        onDismissRequest = dismiss,
        offsetY = top,
        modifier = Modifier.width(Dimensions.popupCompletionWidth.dp),
    ) {
        val colors = LocalIntelliJColors.current
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                BreakpointMarker(
                    mark =
                        when {
                            !enabled -> BreakpointMark.DISABLED
                            waiting -> BreakpointMark.WAITING
                            else -> BreakpointMark.ENABLED
                        },
                    conditional = condition.isNotBlank(),
                    temporary = temporary,
                    counted = count.isNotBlank() && error == null,
                )
                Text(
                    marker.where,
                    modifier = Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IntelliJCheckbox(enabled, { enabled = it }, label = "Enabled")
            }
            HorizontalDivider(color = colors.border)
            val input = Modifier.markerKeys(dismiss, ::apply)
            if (csharp) {
                IntelliJTextField(
                    value = condition,
                    onValueChange = { condition = it },
                    label = "C# condition",
                    placeholder = "No condition",
                    inputModifier =
                        input
                            .semantics { contentDescription = "C# condition on line $line" }
                            .then(if (focusCount) Modifier else Modifier.focusRequester(focus)),
                )
            }
            IntelliJTextField(
                value = count,
                onValueChange = { count = it },
                label = "Hit count",
                placeholder = if (required) "Enter a positive whole number" else "Every matching hit",
                error = error,
                inputModifier =
                    input
                        .semantics { contentDescription = "Hit count on line $line" }
                        .then(if (focusCount) Modifier.focusRequester(focus) else Modifier),
            )
            BreakpointGroupField(group, { group = it }, controls.groups, input)
            if (options.isNotEmpty() || marker.dependsOn != null || missing) {
                TriggerField(options, triggerId) { triggerId = it }
            }
            IntelliJCheckbox(
                checked = temporary,
                enabled = !marker.isTrigger(markers),
                onCheckedChange = { temporary = it },
                label = "Remove after first pause",
            )
            current?.message?.let { Text(it, color = colors.warning, style = MaterialTheme.typography.bodyMedium) }
            HorizontalDivider(color = colors.border)
            MarkerButtons(dismiss, valid, ::apply)
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
private fun TriggerField(
    options: List<BreakpointView>,
    selected: String?,
    change: (String?) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val labels =
        remember(options) {
            val counts = options.groupingBy { it.where }.eachCount()
            options.associate { bp ->
                val location = if (counts[bp.where] == 1) bp.where else bp.id
                bp.id to if (bp.enabled) location else "$location (disabled)"
            }
        }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Text("Activate after", color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        IntelliJDropdown(
            selectedItem = selected,
            items = listOf(null) + labels.keys,
            onItemSelected = change,
            accessibleLabel = "Activate after",
            itemToString = { id -> if (id == null) "Immediately" else labels[id] ?: "Missing trigger" },
            modifier = Modifier.weight(1f),
        )
    }
}

private fun Modifier.markerKeys(
    dismiss: () -> Unit,
    save: () -> Unit,
): Modifier =
    onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (it.key) {
            Key.Enter, Key.NumPadEnter -> save()
            Key.Escape -> dismiss()
            else -> return@onPreviewKeyEvent false
        }
        true
    }

@Composable
private fun MarkerButtons(
    dismiss: () -> Unit,
    valid: Boolean,
    apply: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
    ) {
        IntelliJButton("Cancel", dismiss)
        IntelliJButton("Apply", apply, style = ButtonStyle.PRIMARY, enabled = valid)
    }
}

@Composable
private fun LogpointEditor(
    bp: BreakpointView?,
    line: Int,
    top: Int,
    dismiss: () -> Unit,
    save: (String) -> Unit,
) {
    var draft by remember(line) { mutableStateOf(bp?.logMessage.orEmpty()) }
    val focus = remember { FocusRequester() }
    val valid = draft.isNotBlank()
    val apply = { if (valid) save(draft) }
    PopupChromeMenu(true, dismiss, offsetY = top) {
        val colors = LocalIntelliJColors.current
        Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJTextField(
                draft,
                { draft = it },
                label = "Log message on line $line",
                placeholder = "User {user.id}, count {count}",
                inputModifier = Modifier.focusRequester(focus).markerKeys(dismiss, apply),
            )
            Text("Print to Debug Console without pausing. Use {name} for values.", color = colors.textSecondary)
            bp?.message?.let { Text(it, color = colors.textSecondary) }
            MarkerButtons(dismiss, valid, apply)
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
