package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingRow
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingSection
import su.kidoz.jetaprog.app.ui.dialogs.settings.performanceValue
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.model.SettingField

@Composable
internal fun PerformancePanel(
    settings: PerformanceSettings,
    onIntent: (SettingsIntent) -> Unit,
) {
    val enabled = settings.automaticUnloading

    fun change(
        field: SettingField,
        value: PerformanceSettings,
    ) {
        onIntent(SettingsIntent.SetPerformance(field, value))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val field = SettingField.AUTOMATIC_UNLOADING
        val label = PerformanceSettings.labels.getValue(field)
        SettingRow(
            label = label,
            field = field,
            description = "Release unused features after the delays below. Active work continues.",
        ) {
            IntelliJCheckbox(
                accessibleLabel = label,
                checked = enabled,
                onCheckedChange = { change(field, settings.copy(automaticUnloading = it)) },
            )
        }
        SettingSection("IDLE TIMEOUTS") {
            PolicyChoice(SettingField.PLUGIN_IDLE, settings.pluginIdleSeconds, enabled) {
                change(SettingField.PLUGIN_IDLE, settings.copy(pluginIdleSeconds = it))
            }
            PolicyChoice(SettingField.NUGET_IDLE, settings.nuGetIdleMinutes, enabled) {
                change(SettingField.NUGET_IDLE, settings.copy(nuGetIdleMinutes = it))
            }
            PolicyChoice(SettingField.TEST_EXPLORER_IDLE, settings.testExplorerIdleMinutes, enabled) {
                change(SettingField.TEST_EXPLORER_IDLE, settings.copy(testExplorerIdleMinutes = it))
            }
            PolicyChoice(SettingField.GRADLE_IDLE, settings.gradleIdleMinutes, enabled) {
                change(SettingField.GRADLE_IDLE, settings.copy(gradleIdleMinutes = it))
            }
            PolicyChoice(SettingField.DEBUGGER_IDLE, settings.debuggerIdleMinutes, enabled) {
                change(SettingField.DEBUGGER_IDLE, settings.copy(debuggerIdleMinutes = it))
            }
        }
        SettingSection("SYMBOL INDEXES") {
            PolicyChoice(
                SettingField.INDEX_IDLE,
                settings.indexIdleMinutes,
                enabled,
                "Release idle indexes under memory pressure. Search rebuilds them.",
            ) {
                change(SettingField.INDEX_IDLE, settings.copy(indexIdleMinutes = it))
            }
            PolicyChoice(
                SettingField.INDEX_HEAP,
                settings.indexHeapPercent,
                enabled && settings.indexIdleMinutes > 0,
                "JVM heap usage must reach this level twice, ten seconds apart.",
            ) {
                change(SettingField.INDEX_HEAP, settings.copy(indexHeapPercent = it))
            }
        }
    }
}

@Composable
private fun PolicyChoice(
    field: SettingField,
    value: Int,
    enabled: Boolean,
    description: String? = null,
    onChange: (Int) -> Unit,
) {
    val label = PerformanceSettings.labels.getValue(field)
    val choices =
        when (field) {
            SettingField.INDEX_HEAP -> (PerformanceSettings.HEAP_PERCENT step 5).toList()
            SettingField.PLUGIN_IDLE -> listOf(10, 30, 60, 120, 300, 600, 0)
            else -> listOf(1, 2, 5, 10, 15, 30, 60, 0)
        }
    SettingRow(label = label, field = field, description = description) {
        IntelliJDropdown(
            accessibleLabel = label,
            items = if (value in choices) choices else choices + value,
            selectedItem = value,
            onItemSelected = onChange,
            enabled = enabled,
            itemToString = { field.performanceValue(it) },
            modifier = Modifier.width(Dimensions.settingsScopeWidth.dp),
        )
    }
}
