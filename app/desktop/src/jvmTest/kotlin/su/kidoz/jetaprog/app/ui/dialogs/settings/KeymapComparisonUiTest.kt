package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KeymapComparisonUiTest {
    @Test
    fun compareNamedPresetsAndReturnToPendingEdits() = checkComparison(dark = false)

    @Test
    fun compareNamedPresetsInNarrowPanel() = checkComparison(dark = true)

    private fun checkComparison(dark: Boolean) =
        runComposeUiTest {
            val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
            val action = NavigationActions.GOTO_FILE
            val chord = KeyboardShortcut(Key.F4, second = KeyboardShortcut(Key.X))
            val keys = listOf(KeyboardShortcut(Key.F5).toSpec(), chord.toSpec())
            val custom = base.withShortcuts(action, keys).unassign(EditorActions.FIND).snapshot()
            val settings = base.addProfile("Copy", custom).addProfile("Travel", custom)
            val width = if (dark) Dimensions.settingsTreeBreakpoint else Dimensions.dialogSettingsWidth
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    KeymapPanel(
                        settings = settings,
                        canUndo = true,
                        onIntent = { error("Comparison must not change pending settings") },
                        modifier =
                            Modifier
                                .width((width - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                    )
                }
            }

            val query = onNode(hasSetTextAction())
            query.performTextReplacement("Go to File")
            val compare = onNodeWithText("Compare…")
            compare.assertIsDisplayed().performClick()
            query.assertIsFocused()
            onNodeWithContentDescription("Left preset, Travel, collapsed").assertIsDisplayed()
            onNodeWithContentDescription("Right preset, VS Code, collapsed").assertIsDisplayed()
            onNodeWithText("3 actions differ").assertIsDisplayed()
            onNodeWithText("Find").assertIsDisplayed()
            onNodeWithText("Start debugging").assertIsDisplayed()
            onNodeWithText("F5 / F4, X").assertIsDisplayed()
            onNodeWithText(base.resolveBindings().shortcutList(action)).assertIsDisplayed()
            val theme = if (dark) "dark" else "light"
            onRoot().saveUiArtifacts("keymap-compare-$theme")

            query.performTextReplacement("F4, X")
            onNodeWithText("Go to File").assertIsDisplayed()
            onNodeWithText("Find").assertDoesNotExist()
            onNodeWithContentDescription("Swap presets").performClick()
            onNodeWithContentDescription("Left preset, VS Code, collapsed").assertIsDisplayed()
            onNodeWithText("Go to File").assertIsDisplayed()
            query.performTextReplacement("undo")
            onNodeWithText("No matching actions").assertIsDisplayed()
            onNodeWithText("Differences only").performClick()
            onNodeWithText("Undo").assertIsDisplayed()
            onNodeWithText("Differences only").performClick()
            query.performTextReplacement("")
            onNodeWithContentDescription("Left preset, VS Code, collapsed").performClick()
            onNodeWithText("Copy").performClick()
            onNodeWithText("These presets have the same shortcuts.").assertIsDisplayed()
            onNodeWithContentDescription("Right preset, Travel, collapsed").performClick()
            onNodeWithText("IntelliJ IDEA").performClick()
            onNodeWithContentDescription("Right preset, IntelliJ IDEA, collapsed").assertIsDisplayed()
            onNodeWithText("Back to Keymap").performClick()
            onNodeWithContentDescription("Keymap preset, Travel, collapsed").assertIsDisplayed()
            onNodeWithContentDescription("Undo keymap change").assertIsEnabled()
            query.assertTextEquals("Go to File")
            compare.performClick()
            query.performKeyInput { pressKey(Key.Escape) }
            query.assertTextEquals("Go to File")
            compare.assertIsDisplayed()
        }

    @Test
    fun compareInheritedPresetWithSharedWorkspaceOverrides() =
        runComposeUiTest {
            val base = KeymapSettings(preset = KeymapPreset.INTELLIJ)
            val personal = base.unassign(EditorActions.FIND).snapshot()
            val parent = base.addProfile("Work", personal)
            val workspace = KeymapSettings.DEFAULT.unassign(EditorActions.REPLACE)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    KeymapPanel(
                        settings = workspace,
                        parent = parent,
                        scope = SettingsScope.WORKSPACE,
                        onIntent = { error("Comparison must not change the workspace") },
                    )
                }
            }
            onNodeWithText("Compare…").performClick()
            onNodeWithContentDescription("Left preset, Inherited · Work, collapsed").assertIsDisplayed()
            onNodeWithContentDescription("Right preset, IntelliJ IDEA, collapsed").assertIsDisplayed()
            onNodeWithText("1 action differs").assertIsDisplayed()
            onNodeWithText("Find").assertIsDisplayed()
            onNodeWithText("Replace").assertDoesNotExist()
            onNodeWithText("Differences only").performClick()
            onNode(hasSetTextAction()).performTextReplacement("Replace")
            assertEquals(2, onAllNodesWithText("Unassigned").fetchSemanticsNodes().size)
        }
}
