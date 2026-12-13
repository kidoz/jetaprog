package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsDialog
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ResponsiveLayoutUiTest {
    @Test
    fun settingsAtMinimumWindowSize() {
        for ((scale, framed) in listOf(1.25f to false, 1.5f to false, 1.75f to false, 2f to false, 2f to true)) {
            val variant = if (framed) "frame" else scale.toString()
            runComposeUiTest {
                val actions = mutableListOf<SettingsIntent>()
                val state =
                    mutableStateOf(
                        SettingsState(
                            isVisible = true,
                            appearance = AppearanceSettings.DEFAULT.copy(uiScale = scale),
                            hasUnsavedChanges = true,
                        ),
                    )
                setContent {
                    val titleHeight = if (framed) Dimensions.titleBarHeight * scale else 0f
                    Box(Modifier.size(640.dp, (420f - titleHeight).dp)) {
                        JetaProgTheme(darkTheme = scale == 1.5f, uiScale = scale) {
                            SettingsDialog(state.value, actions::add)
                        }
                    }
                }
                onRoot().saveUiArtifacts("responsive-settings-$variant")
                runOnIdle { state.value = state.value.copy(selectedSubItem = "Font Family") }
                onRoot().saveUiArtifacts("responsive-font-$variant")
                onNodeWithContentDescription("Font Family", substring = true).assertIsDisplayed()
                onNodeWithContentDescription("Search settings").assertIsFocused()
                onNodeWithContentDescription("Categories").assertIsDisplayed()
                val scope = onNodeWithContentDescription("Settings scope, User, collapsed")
                scope.assertIsDisplayed().performClick()
                onNodeWithText("Workspace").assertIsDisplayed().performKeyInput { pressKey(Key.Escape) }
                onNodeWithText("Apply").assertIsDisplayed().performClick()
                onNodeWithText("OK").assertIsDisplayed()
                onNodeWithText("100%").assertIsDisplayed().performClick()
                onNodeWithContentDescription("Reset to Defaults").assertIsDisplayed()
                runOnIdle {
                    assertEquals(
                        listOf<SettingsIntent>(SettingsIntent.Apply, SettingsIntent.SetUiScale(1f)),
                        actions,
                    )
                }
            }
        }
    }
}
