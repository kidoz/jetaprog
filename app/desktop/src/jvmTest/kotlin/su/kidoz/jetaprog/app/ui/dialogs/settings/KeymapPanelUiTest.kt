package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.KeymapFile
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPresetControls
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KeymapPanelUiTest {
    @Test
    fun presetAndRebindPreviewInDarkTheme() = checkPanel(dark = true)

    @Test
    fun presetAndRebindPreviewInLightTheme() = checkPanel(dark = false)

    @Test
    fun createDuplicateExportImportAndConfirmRemoval() =
        runComposeUiTest {
            val root = Files.createTempDirectory("keymap-controls")
            val path = root.resolve("layout.json")
            val xml = root.resolve("layout.xml")
            var selection = path
            val key = KeyboardShortcut(Key.F4).toSpec()
            var pending by mutableStateOf(KeymapSettings.DEFAULT.withShortcuts("editor.find", listOf(key)))
            try {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        Column(
                            Modifier
                                .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        ) {
                            KeymapPresetControls(
                                settings = pending,
                                parent = KeymapSettings.DEFAULT,
                                resolved = pending.resolve(KeymapSettings.DEFAULT),
                                onIntent = {
                                    pending =
                                        when (it) {
                                            is SettingsIntent.AddKeymapProfile -> {
                                                pending.addProfile(it.name, it.profile)
                                            }

                                            is SettingsIntent.RemoveKeymapProfile -> {
                                                pending.removeProfile(it.name)
                                            }

                                            else -> {
                                                error("Unexpected keymap intent")
                                            }
                                        }
                                },
                                chooseFile = { if (it?.endsWith(".xml") == true) xml else selection },
                            )
                        }
                    }
                }
                onNodeWithText("Duplicate").performClick()
                onNode(hasSetTextAction()).assertIsFocused().performTextReplacement("Laptop")
                onNodeWithText("Create").performClick()
                runOnIdle { assertEquals(listOf(key), pending.snapshot().shortcuts["editor.find"]) }
                onNodeWithText("Export JSON…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Exported layout.json").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals("Laptop", KeymapFile.read(path).name)
                onNodeWithText("Export XML…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Exported layout.xml").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals("Laptop", KeymapFile.read(xml).name)
                onNodeWithText("New").performClick()
                onNode(hasSetTextAction()).performTextReplacement("laptop")
                onNodeWithText("Create").assertIsNotEnabled()
                onNode(hasSetTextAction()).performTextReplacement("Clean")
                onNodeWithText("Create").performClick()
                runOnIdle { assertEquals(emptyMap(), pending.snapshot().shortcuts) }
                onNodeWithText("Import…").performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Import").fetchSemanticsNodes().isNotEmpty() }
                onRoot().saveUiArtifacts("keymap-import")
                runOnIdle { assertEquals("Clean", pending.activeProfile) }
                onNodeWithText("Import").performClick()
                runOnIdle {
                    assertEquals("Laptop 2", pending.activeProfile)
                    assertEquals(pending.profiles["Laptop"], pending.snapshot())
                }
                onNodeWithText("Delete…").performClick()
                onNodeWithText("Cancel").performClick()
                onNodeWithText("Laptop 2").assertIsDisplayed()
                onNodeWithText("Delete…").performClick()
                onNodeWithText("Delete").performClick()
                runOnIdle { assertEquals(setOf("Laptop", "Clean"), pending.profiles.keys) }
                selection = xml
                val plugin = """<action id="MissingPlugin"/>"""
                Files.writeString(xml, Files.readString(xml).replace("</keymap>", "$plugin</keymap>"))
                onNodeWithText("Import…").performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Import").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Skipped unsupported actions (1).").assertIsDisplayed()
                onRoot().saveUiArtifacts("keymap-import-xml")
                onNodeWithText("Import").performClick()
                runOnIdle {
                    assertEquals("Laptop 2", pending.activeProfile)
                    assertEquals(listOf(key), pending.snapshot().shortcuts["editor.find"])
                }
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    private fun checkPanel(dark: Boolean) =
        runComposeUiTest {
            var pending by mutableStateOf(KeymapSettings.DEFAULT)
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    KeymapPanel(
                        settings = pending,
                        modifier =
                            Modifier
                                .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        onIntent = {
                            pending =
                                when (it) {
                                    is SettingsIntent.SetKeymapPreset -> {
                                        pending.copy(preset = it.preset, activeProfile = null)
                                    }

                                    is SettingsIntent.AddKeymapProfile -> {
                                        pending.addProfile(it.name, it.profile)
                                    }

                                    is SettingsIntent.SelectKeymapProfile -> {
                                        pending.copy(activeProfile = it.name)
                                    }

                                    is SettingsIntent.SetShortcut -> {
                                        pending.withShortcuts(it.action, listOf(it.spec) + it.additional)
                                    }

                                    is SettingsIntent.ResetShortcut -> {
                                        pending.withShortcuts(it.action, emptyList())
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
            onNodeWithText("Add").performClick()
            onNodeWithText("Two steps").performClick()
            val recorder = onNodeWithText("Press the first", substring = true)
            recorder.assertIsFocused().performKeyInput {
                withKeyDown(Key.CtrlLeft) { withKeyDown(Key.AltLeft) { pressKey(Key.F4) } }
            }
            onRoot().saveUiArtifacts("keymap-$theme-recording")
            onNodeWithText("Press the second", substring = true).assertIsFocused().performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.C) }
            }
            val sequence =
                KeyboardShortcut(Key.F4, ctrl = true, alt = true, second = KeyboardShortcut(Key.C, ctrl = true))
            val action = NavigationActions.GOTO_FILE
            runOnIdle { assertEquals(listOf(sequence.toSpec()), pending.additionalShortcuts[action]) }
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText(sequence.toDisplayString(DefaultKeymap.isMac)).assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-$theme-sequence")
            onAllNodesWithText("Remove")[0].performClick()
            runOnIdle {
                assertEquals(sequence.toSpec(), pending.customShortcuts[action])
                assertEquals(emptyMap(), pending.additionalShortcuts)
            }
            onNodeWithText("Reset").performClick()
            onNodeWithText("Inherit").performClick()
            runOnIdle { assertEquals(KeymapSettings.DEFAULT, pending) }

            onNodeWithText("Duplicate").performClick()
            onNodeWithText("Create").performClick()
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.F4) }
            onNodeWithText("IntelliJ IDEA copy").performClick()
            onNodeWithText("VS Code").performClick()
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText("VS Code").performClick()
            onNodeWithText("IntelliJ IDEA copy").performClick()
            onNodeWithText("F4").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-$theme-named")
        }
}
