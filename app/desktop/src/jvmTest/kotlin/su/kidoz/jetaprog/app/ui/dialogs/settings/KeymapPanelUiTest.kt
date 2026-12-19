package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KeymapPanelUiTest {
    @Test
    fun presetAndRebindPreviewInDarkTheme() = checkPanel(dark = true)

    @Test
    fun presetAndRebindPreviewInLightTheme() = checkPanel(dark = false)

    private fun checkPanel(dark: Boolean) =
        runComposeUiTest {
            var pending by mutableStateOf(KeymapSettings.DEFAULT)
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    KeymapPanel(
                        settings = pending,
                        onIntent = {
                            val custom = pending.customShortcuts
                            pending =
                                when (it) {
                                    is SettingsIntent.SetKeymapPreset -> {
                                        pending.copy(preset = it.preset)
                                    }

                                    is SettingsIntent.SetShortcut -> {
                                        pending.copy(
                                            customShortcuts =
                                                custom + (it.action to it.spec),
                                        )
                                    }

                                    is SettingsIntent.ResetShortcut -> {
                                        pending.copy(customShortcuts = custom - it.action)
                                    }

                                    else -> {
                                        error("Unexpected keymap intent")
                                    }
                                }
                        },
                    )
                }
            }
            val theme = if (dark) "dark" else "light"
            onRoot().saveUiArtifacts("keymap-$theme")
            onNode(hasSetTextAction()).performTextReplacement("Go to File")
            onNodeWithText("IntelliJ IDEA").performClick()
            onNodeWithText("VS Code").performClick()
            runOnIdle { assertEquals(KeymapPreset.VS_CODE, pending.preset) }
            val presetKey = if (DefaultKeymap.isMac) "⌘P" else "Ctrl+P"
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).assertIsFocused().performKeyInput {
                pressKey(Key.F5)
            }
            onNodeWithText("Already used by", substring = true).performKeyInput {
                withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.F4) } }
            }
            val custom = KeyboardShortcut(Key.F4, ctrl = true, shift = true)
            runOnIdle { assertEquals(custom.toSpec(), pending.customShortcuts[NavigationActions.GOTO_FILE]) }
            onNodeWithText(custom.toDisplayString(DefaultKeymap.isMac)).assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-$theme-custom")
            onNodeWithText("Reset").performClick()
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Modify").assertIsDisplayed()
            onNodeWithText("Inherit").performClick()
            runOnIdle { assertEquals(KeymapSettings.DEFAULT, pending) }
        }
}
