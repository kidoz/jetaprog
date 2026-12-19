package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.distinctTabNames
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun BreakpointProperties(
    file: String,
    line: Int,
    current: BreakpointView?,
    markers: List<BreakpointView>,
    groups: List<String>,
    top: Int,
    dispatch: (DebugIntent) -> Unit,
    dismiss: () -> Unit,
    editCount: Boolean = false,
) {
    val initial = remember(file, line) { current }
    if (initial?.id != current?.id || current?.logMessage != null || initial?.temporaryId != current?.temporaryId) {
        // A live stop may consume the temporary breakpoint while this editor has focus.
        LaunchedEffect(Unit) { dismiss() }
        return
    }
    val marker = initial ?: BreakpointView(file, line, enabled = true, verified = false, condition = null)
    var enabled by remember(marker) { mutableStateOf(marker.enabled) }
    var temporary by remember(marker) { mutableStateOf(marker.temporary) }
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
    val required = editCount && marker.hitCount == null
    val valid = !missing && error == null && (!required || count.isNotBlank())
    val csharp = file.endsWith(".cs", ignoreCase = true)
    val focusCount = !csharp || editCount
    val focus = remember { FocusRequester() }

    fun apply() {
        if (!valid) return
        dispatch(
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
            BreakpointGroupField(group, { group = it }, groups, input)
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

internal fun List<BreakpointView>.triggerLabels(): Map<String, String> {
    val locations = distinctTabNames(map { it.id })
    return mapIndexed { index, bp ->
        val location = locations[index]
        bp.id to if (bp.enabled) location else "$location (disabled)"
    }.toMap()
}

@Composable
private fun TriggerField(
    options: List<BreakpointView>,
    selected: String?,
    change: (String?) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val labels = remember(options) { options.triggerLabels() }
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
internal fun LogpointEditor(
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
