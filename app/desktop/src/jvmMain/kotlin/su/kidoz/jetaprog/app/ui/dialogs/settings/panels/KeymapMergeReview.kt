package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Choices are local to the preview. Each source shortcut belongs to only one action. */
internal data class MergeChoices(
    val decisions: Map<String, MergeDecision> = emptyMap(),
    val omitted: Set<KeyboardShortcut> = emptySet(),
) {
    fun included(source: Map<String, List<KeyboardShortcut>>): Map<String, List<KeyboardShortcut>> =
        if (omitted.isEmpty()) source else source.mapValues { (_, keys) -> keys.filterNot { it in omitted } }
}

/** Per-action choices stay available even when omitting a shortcut removes the associated conflict. */
@Composable
internal fun MergeActionOptions(
    action: String,
    merging: Boolean,
    singleCopy: Boolean,
    keys: List<KeyboardShortcut>,
    canKeep: Boolean,
    decision: MergeDecision,
    choices: MergeChoices,
    onChange: (MergeChoices) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val label = ACTION_DISPLAY_NAMES.getValue(action)
    val modes =
        if (canKeep && keys.isNotEmpty()) MergeDecision.entries else listOf(MergeDecision.REPLACE, MergeDecision.SKIP)
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp).padding(bottom = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        IntelliJDropdown(
            selectedItem = decision,
            items = modes,
            onItemSelected = { onChange(choices.copy(decisions = choices.decisions + (action to it))) },
            itemToString = { if (!merging && it == MergeDecision.FILE_FIRST) "Source first" else it.label },
            accessibleLabel = if (merging) "Merge choice for $label" else "Copy choice for $label",
            modifier = Modifier.width(Dimensions.settingsScopeWidth.dp),
        )
        val align = Modifier.align(Alignment.CenterVertically)
        val included = keys.count { it !in choices.omitted }
        if (keys.size > 1 && singleCopy && (included == 1 || included == keys.size)) {
            IntelliJDropdown(
                selectedItem = keys.singleOrNull { it !in choices.omitted },
                items = listOf(null) + keys,
                onItemSelected = { selected ->
                    val omitted = if (selected == null) emptySet() else (keys - selected).toSet()
                    onChange(choices.copy(omitted = omitted))
                },
                itemToString = { it?.toDisplayString(DefaultKeymap.isMac) ?: "All shortcuts" },
                accessibleLabel = "Shortcuts to copy",
                enabled = decision != MergeDecision.SKIP,
            )
        } else if (keys.size > 1) {
            for (key in keys) {
                val text = key.toDisplayString(DefaultKeymap.isMac)
                val checked = key !in choices.omitted
                IntelliJCheckbox(
                    checked = checked,
                    onCheckedChange = {
                        val omitted = if (it) choices.omitted - key else choices.omitted + key
                        onChange(choices.copy(omitted = omitted))
                    },
                    label = text,
                    accessibleLabel = "Include $text for $label",
                    enabled = decision != MergeDecision.SKIP && (!checked || included > 1),
                    modifier = align,
                )
            }
        } else {
            val binding = keys.firstOrNull()?.toDisplayString(DefaultKeymap.isMac) ?: "Unassigned"
            val origin = if (merging) "From file" else "From source"
            Text("$origin · $binding", align, color = colors.textSecondary, fontSize = 12.sp)
        }
    }
    HorizontalDivider(thickness = Dimensions.dividerThickness.dp, color = colors.border)
}
