package su.kidoz.jetaprog.app.ui.dialogs.settings.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.dialogs.settings.performanceValue
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.model.SettingField

/**
 * A row for displaying a setting with label, description, and control.
 */
@Composable
public fun SettingRow(
    label: String,
    description: String? = null,
    modifier: Modifier = Modifier,
    field: SettingField? = null,
    control: @Composable () -> Unit,
) {
    BoxWithConstraints(
        modifier =
            modifier
                .revealSetting(label)
                .fillMaxWidth(),
    ) {
        val stacked = description != null && maxWidth < Dimensions.settingsRowBreakpoint.dp
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(vertical = if (stacked) Spacing.xs.dp else Spacing.sm.dp),
            maxItemsInEachRow = if (stacked) 1 else 2,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = Spacing.md.dp)) {
                Text(
                    text = label,
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 13.sp,
                )
                description?.let {
                    Text(
                        text = it,
                        color = LocalIntelliJColors.current.textSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = Spacing.xxs.dp),
                    )
                }
                if (field != null) LocalSettingLayers.current?.Source(field, label)
            }
            control()
        }
    }
}

/**
 * A section header for grouping settings.
 */
@Composable
public fun SettingSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.revealSetting(title).padding(bottom = Spacing.lg.dp)) {
        Text(
            text = title,
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 12.sp,
            modifier = Modifier.padding(bottom = Spacing.sm.dp),
        )
        content()
    }
}

internal val LocalSettingTarget = compositionLocalOf<String?> { null }

@Composable
private fun Modifier.revealSetting(name: String): Modifier {
    if (!name.equals(LocalSettingTarget.current, ignoreCase = true)) return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(name) { requester.bringIntoView() }
    return bringIntoViewRequester(requester).background(LocalIntelliJColors.current.treeSelectionInactive)
}

internal val LocalSettingLayers = compositionLocalOf<SettingLayers?> { null }

internal class SettingLayers(
    state: SettingsState,
    private val onIntent: (SettingsIntent) -> Unit,
) {
    private val raw = state.effectiveSettings
    private val lower = state.otherLayers.filterKeys { it < state.activeScope }.toSortedMap()
    private val higher = state.otherLayers.filterKeys { it > state.activeScope }.toSortedMap()
    private val parent = lower.values.fold(AllSettings.DEFAULT) { base, layer -> SettingField.resolve(layer, base) }
    val parentKeymap = lower.values.fold(AllSettings.DEFAULT.keymap) { base, layer -> layer.keymap.resolve(base) }
    val shown = SettingField.resolve(raw, parent)

    @Composable
    fun Source(
        field: SettingField,
        label: String,
    ) {
        fun display(settings: AllSettings): String {
            val value = field.read(settings)
            return if (field in PerformanceSettings.labels) field.performanceValue(value) else value.toString()
        }
        val override = higher.entries.lastOrNull { field.overrides(it.value) }
        val origin = lower.entries.lastOrNull { field.overrides(it.value) }?.key
        val colors = LocalIntelliJColors.current
        if (!field.overrides(raw) && override == null && origin == null) return
        val focus = LocalFocusManager.current
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
            if (field.overrides(raw)) {
                Text(
                    "Inherit",
                    color = colors.textLink,
                    fontSize = 12.sp,
                    modifier =
                        Modifier
                            .focusOutline()
                            .semantics { contentDescription = "Inherit $label" }
                            .clickable {
                                focus.clearFocus()
                                onIntent(SettingsIntent.Inherit(field))
                            }.padding(vertical = Spacing.xs.dp, horizontal = Spacing.xs.dp),
                )
            }
            if (override != null) {
                Text(
                    "Overridden by ${override.key.displayName} · ${display(override.value)}",
                    color = colors.warning,
                    fontSize = 12.sp,
                )
            } else if (!field.overrides(raw) && origin != null) {
                Text(
                    "Using ${display(shown)} from ${origin.displayName}",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
            }
        }
    }

    private val SettingsScope.displayName: String
        get() = if (this == SettingsScope.IDE) "IDE" else name.lowercase().replaceFirstChar { it.uppercase() }
}
