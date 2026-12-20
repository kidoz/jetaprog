package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings

/** Preview the complete change, including owners that lose a shortcut or regain a default. */
@Composable
internal fun KeymapCopy(
    source: String,
    sourceKeys: Map<String, List<KeyboardShortcut>>,
    target: KeymapSettings,
    localName: String?,
    onCancel: () -> Unit,
    onConfirm: (SettingsIntent.CopyKeymapShortcuts) -> Unit,
    merging: Boolean = false,
) {
    val verb = if (merging) "Merge" else "Copy"
    val profile = target.snapshot()
    val destination =
        localName ?: (target.profiles.keys + KeymapPreset.entries.map { it.label })
            .availableName("${target.label} copy")
    val before = remember(target) { target.resolveBindings() }
    val single = sourceKeys.keys.singleOrNull()
    val alternatives = sourceKeys[single].orEmpty()
    var selected by remember { mutableStateOf<KeyboardShortcut?>(null) }
    var keep by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(MergeChoices()) }
    var preference by remember { mutableStateOf(MergePreference.MANUAL) }
    val choices =
        remember(before, sourceKeys, manual, preference) {
            manual.autoResolve(before, sourceKeys, preference)
        }
    val automatic = preference != MergePreference.MANUAL
    val incoming =
        remember(sourceKeys, selected, choices.omitted) {
            val shortcut = selected
            if (single != null && shortcut != null) {
                mapOf(single to listOf(shortcut))
            } else {
                choices.included(sourceKeys)
            }
        }
    val plan =
        remember(target, incoming, keep, choices.decisions) {
            target.planShortcutCopy(before, incoming, keep, choices.decisions)
        }
    val unassign = plan.changed && plan.clearing == plan.changeCount
    val cancel = remember { FocusRequester() }
    val colors = LocalIntelliJColors.current
    val gap = Arrangement.spacedBy(Spacing.sm.dp)
    LaunchedEffect(Unit) { cancel.requestFocus() }
    Column(
        modifier =
            Modifier.fillMaxSize().onPreviewKeyEvent {
                val escape = it.type == KeyEventType.KeyDown && it.key == Key.Escape
                if (escape) onCancel()
                escape
            },
        verticalArrangement = gap,
    ) {
        Text(
            if (single == null) {
                "$verb shortcuts for ${sourceKeys.size} actions"
            } else {
                "$verb shortcuts for ${ACTION_DISPLAY_NAMES.getValue(single)}"
            },
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
        )
        Text("$source → $destination", color = colors.textSecondary, fontSize = 12.sp)
        if (localName == null) {
            Text(
                "Creates a local copy of ${target.label}. Shared and inherited shortcuts stay unchanged.",
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
        }
        if (!merging && alternatives.size > 1) {
            IntelliJDropdown(
                selectedItem = selected,
                items = listOf(null) + alternatives,
                onItemSelected = { selected = it },
                itemToString = { it?.toDisplayString(DefaultKeymap.isMac) ?: "All shortcuts" },
                accessibleLabel = "Shortcuts to copy",
            )
        }
        val canKeep = sourceKeys.keys.any { before.keys(it).isNotEmpty() } && sourceKeys.values.any { it.isNotEmpty() }
        if (merging) {
            Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-resolve", color = colors.textPrimary, fontSize = 12.sp)
                IntelliJDropdown(
                    selectedItem = preference,
                    items = MergePreference.entries,
                    onItemSelected = { preference = it },
                    itemToString = { it.label },
                    accessibleLabel = "Auto-resolve",
                    modifier = Modifier.weight(1f),
                )
            }
        }
        val canReset = merging && (automatic || manual != MergeChoices() || keep)
        if (canKeep || canReset) {
            Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
                if (automatic) {
                    val skipped = plan.decisions.values.count { it == MergeDecision.SKIP }
                    Text(
                        "${plan.changeCount} changed · $skipped skipped",
                        Modifier.weight(1f),
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                    )
                } else if (canKeep) {
                    IntelliJCheckbox(keep, { value ->
                        keep = value
                        val skipped = choices.decisions.filterValues { it == MergeDecision.SKIP }
                        manual = choices.copy(decisions = skipped)
                    }, label = "Keep existing shortcuts")
                }
                if (canReset) {
                    IntelliJButton("Reset choices", {
                        manual = MergeChoices()
                        preference = MergePreference.MANUAL
                        keep = false
                    })
                }
            }
        }
        val notice =
            when {
                merging && plan.decisions.values.all { it == MergeDecision.SKIP } -> "All actions are skipped."
                !plan.changed -> "The destination already has all the requested shortcuts."
                merging && !plan.compatible -> plan.conflictNotice()
                !plan.compatible && keep -> "Shortcuts conflict. Clear Keep existing shortcuts or change the selection."
                !plan.compatible -> "These shortcuts conflict. Change the selection and try again."
                unassign && single != null -> "This will remove all shortcuts for this action in the destination."
                unassign && merging -> "This will remove all shortcuts for the actions marked Replace."
                unassign -> "This will remove all shortcuts for the selected actions in the destination."
                plan.reassigning -> "Reassign the conflicting shortcuts shown below?"
                else -> null
            }
        if (notice != null) Text(notice, color = colors.warning, fontSize = 12.sp)
        val total = plan.clearing + plan.otherUnassigned
        if (!unassign && total > 0 && plan.compatible) {
            val count = if (total == 1) "1 action" else "$total actions"
            val warning =
                when (plan.otherUnassigned) {
                    0 -> "$count will become unassigned."
                    total -> "$count outside the selection will become unassigned."
                    else -> "$count will become unassigned, including ${plan.otherUnassigned} outside the selection."
                }
            Text(warning, color = colors.warning, fontSize = 12.sp)
        }
        ShortcutComparisonTable(
            actions = plan.actions,
            left = before::shortcutList,
            right = { if (merging && it in plan.unresolved) "Conflict" else plan.after.shortcutList(it) },
            leftLabel = "Current",
            rightLabel = if (merging) "After merge" else "After copy",
            modifier = Modifier.weight(1f),
            details = { action ->
                if (merging && action in sourceKeys) {
                    MergeActionOptions(
                        action = action,
                        keys = sourceKeys.getValue(action),
                        canKeep = before.keys(action).isNotEmpty(),
                        decision = plan.decisions.getValue(action),
                        choices = choices,
                        onChange = {
                            manual = it
                            if (automatic) {
                                preference = MergePreference.MANUAL
                                keep = false
                            }
                        },
                    )
                }
            },
        )
        Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            Text("Save with Apply or OK", Modifier.weight(1f), color = colors.textSecondary, fontSize = 12.sp)
            IntelliJButton("Cancel", onCancel, Modifier.focusRequester(cancel))
            val label =
                when {
                    unassign -> "Unassign"
                    plan.reassigning -> if (merging) "Reassign and merge" else "Reassign and copy"
                    else -> "$verb shortcuts"
                }
            IntelliJButton(
                label,
                {
                    onConfirm(
                        SettingsIntent.CopyKeymapShortcuts(destination, localName?.let { profile }, plan.updated),
                    )
                },
                enabled = plan.compatible && plan.changed,
                style = if (unassign) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
            )
        }
    }
}

private fun KeymapCopyPlan.conflictNotice(): String {
    val names = unresolved.map(ACTION_DISPLAY_NAMES::getValue)
    return when (names.size) {
        1 -> "Resolve shortcut conflicts for ${names.single()} before merging."
        2 -> "Resolve shortcut conflicts between ${names.first()} and ${names.last()}."
        else -> "Resolve shortcut conflicts on the ${names.size} marked actions before merging."
    }
}
