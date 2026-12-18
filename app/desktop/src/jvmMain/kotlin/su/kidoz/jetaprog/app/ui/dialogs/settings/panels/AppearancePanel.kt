package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingRow
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingSection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.editorFontNames
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.SettingField
import su.kidoz.jetaprog.settings.model.Theme

/**
 * Panel for appearance settings.
 */
@Composable
public fun AppearancePanel(
    settings: AppearanceSettings,
    onIntent: (SettingsIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
    ) {
        // Theme section
        SettingSection(title = "THEME") {
            SettingRow(
                field = SettingField.THEME,
                label = "Color Theme",
            ) {
                IntelliJDropdown(
                    accessibleLabel = "Color Theme",
                    items = Theme.entries.toList(),
                    selectedItem = settings.theme,
                    onItemSelected = { onIntent(SettingsIntent.SetTheme(it)) },
                    itemToString = { it.displayName },
                    modifier = Modifier.width(150.dp),
                )
            }
        }

        // Font section
        SettingSection(title = "FONT") {
            SettingRow(
                field = SettingField.FONT_FAMILY,
                label = "Font Family",
                description = "Code editor only. The interface uses Inter.",
            ) {
                IntelliJDropdown(
                    accessibleLabel = "Font Family",
                    items = editorFontNames,
                    selectedItem =
                        settings.fontFamily.takeIf { it in editorFontNames } ?: AppearanceSettings.DEFAULT_FONT_FAMILY,
                    onItemSelected = { onIntent(SettingsIntent.SetFontFamily(it)) },
                    itemToString = { it },
                    modifier = Modifier.width(180.dp),
                )
            }

            SettingRow(
                field = SettingField.FONT_SIZE,
                label = "Font Size",
                description = "Editor font size (8–72)",
            ) {
                NumericAppearanceField("Font Size", settings.fontSize.toString()) { draft ->
                    draft.toIntOrNull()?.takeIf { it in 8..72 }?.let {
                        onIntent(SettingsIntent.SetFontSize(it))
                    }
                }
            }

            SettingRow(
                field = SettingField.LINE_HEIGHT,
                label = "Line Height",
                description = "Line height multiplier (1–3)",
            ) {
                NumericAppearanceField("Line Height", settings.lineHeight.toString()) { draft ->
                    draft.toFloatOrNull()?.takeIf { it in 1f..3f }?.let {
                        onIntent(SettingsIntent.SetLineHeight(it))
                    }
                }
            }

            SettingRow(
                field = SettingField.FONT_LIGATURES,
                label = "Font Ligatures",
                description = "Show supported operators as a single symbol.",
            ) {
                IntelliJCheckbox(
                    accessibleLabel = "Font Ligatures",
                    checked = settings.fontLigatures,
                    onCheckedChange = { onIntent(SettingsIntent.SetFontLigatures(it)) },
                )
            }
            Text(
                text = "0O  1lI  !=  ===  ->    val id = list[0] ?: 1L",
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(
                            LocalIntelliJColors.current.editorBackground,
                            RoundedCornerShape(Dimensions.cornerRadius.dp),
                        ).horizontalScroll(rememberScrollState())
                        .padding(Spacing.sm.dp),
                style = editorTextStyle(settings),
                color = LocalIntelliJColors.current.textPrimary,
                maxLines = 1,
            )
        }

        // UI Scale section
        SettingSection(title = "UI") {
            SettingRow(
                field = SettingField.UI_SCALE,
                label = "UI Scale",
                description = "Scale factor for the user interface",
            ) {
                IntelliJDropdown(
                    accessibleLabel = "UI Scale",
                    items = UI_SCALES,
                    selectedItem = settings.uiScale,
                    onItemSelected = { onIntent(SettingsIntent.SetUiScale(it)) },
                    itemToString = { "${(it * 100).toInt()}%" },
                    modifier = Modifier.width(100.dp),
                )
            }

            SettingRow(
                field = SettingField.SHOW_TOOLBAR_LABELS,
                label = "Show Toolbar Labels",
                description = "Display text labels on toolbar buttons",
            ) {
                IntelliJCheckbox(
                    accessibleLabel = "Show Toolbar Labels",
                    checked = settings.showToolbarLabels,
                    onCheckedChange = { onIntent(SettingsIntent.SetShowToolbarLabels(it)) },
                )
            }

            SettingRow(
                field = SettingField.COMPACT_MODE,
                label = "Compact Mode",
                description = "Reduce padding for more compact UI",
            ) {
                IntelliJCheckbox(
                    accessibleLabel = "Compact Mode",
                    checked = settings.compactMode,
                    onCheckedChange = { onIntent(SettingsIntent.SetCompactMode(it)) },
                )
            }
        }
    }
}

private val UI_SCALES = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

/** Allow intermediate values such as an empty field or a trailing decimal point. */
@Composable
private fun NumericAppearanceField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
) {
    var draft by remember { mutableStateOf<String?>(null) }
    IntelliJTextField(
        value = draft ?: value,
        onValueChange = { input ->
            draft = input
            onChange(input)
        },
        inputModifier =
            Modifier.semantics { contentDescription = label }.onFocusChanged {
                if (!it.hasFocus) draft = null
            },
        modifier = Modifier.width(Dimensions.settingsNumericWidth.dp),
    )
}
