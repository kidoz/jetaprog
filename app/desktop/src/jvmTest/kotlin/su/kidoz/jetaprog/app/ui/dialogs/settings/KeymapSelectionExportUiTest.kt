package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import su.kidoz.jetaprog.app.keymap.KeymapFile
import su.kidoz.jetaprog.app.keymap.ToolWindowActions
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapComparison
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
class KeymapSelectionExportUiTest {
    private val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
    private val local = ToolWindowActions.AGENT

    @Test
    fun exportFilteredActionsFromEitherSideWithoutEditingSettings() =
        runComposeUiTest {
            val root = Files.createTempDirectory("selected-shortcuts")
            val json = root.resolve("Travel selection.json")
            val xml = root.resolve("VS Code selection.xml")
            val profile =
                base
                    .unassign(EditorActions.FIND)
                    .unassign(local)
                    .unassign(EditorActions.REPLACE)
                    .snapshot()
            val settings = base.addProfile("Travel", profile)
            Files.writeString(json, "original")
            try {
                setContent {
                    JetaProgTheme(darkTheme = false) {
                        Box(
                            Modifier
                                .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        ) {
                            KeymapComparison(
                                settings = settings,
                                parent = KeymapSettings.DEFAULT,
                                canUndo = false,
                                canRedo = false,
                                onIntent = { error("Export must not change settings") },
                                onBack = { error("Unexpected navigation") },
                                onHistoryBlocked = {},
                                chooseFile = { root.resolve(requireNotNull(it)) },
                            )
                        }
                    }
                }
                onNodeWithContentDescription("Select Agent Tool Window").performClick()
                onNode(hasSetTextAction()).performTextReplacement("find")
                onNodeWithContentDescription("Select Find").performClick()
                onNodeWithText("2 selected · 1 hidden").assertIsDisplayed()
                onNodeWithText("Export…").performClick()
                onNodeWithText("Export 2 actions").assertIsDisplayed()
                onNodeWithText("XML skips JetaProg-only actions (1).").assertIsDisplayed()
                onNodeWithText("Skipped").assertIsDisplayed()
                onRoot().saveUiArtifacts("keymap-export-selection")
                val save = onNodeWithText("Export JSON…")
                val prompt = "Replace “Travel selection.json”?"
                save.performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(prompt).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Cancel").performClick()
                assertEquals("original", Files.readString(json))
                save.performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(prompt).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Replace").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Exported Travel selection.json").fetchSemanticsNodes().isNotEmpty()
                }
                val expected = profile.copy(shortcuts = profile.shortcuts - EditorActions.REPLACE)
                assertEquals(expected, KeymapFile.read(json).profile)
                onNodeWithContentDescription("Export from, Left · Travel, collapsed").performClick()
                onNodeWithText("Right · VS Code").performClick()
                onNodeWithText("Export XML…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText(
                        "Exported VS Code selection.xml",
                        substring = true,
                    ).fetchSemanticsNodes().isNotEmpty()
                }
                val find = base.resolveBindings().keys(EditorActions.FIND).map { it.toSpec() }
                assertEquals(mapOf(EditorActions.FIND to find), KeymapFile.read(xml).profile.shortcuts)
                onNodeWithText("Back to Compare").performClick()
                onNodeWithText("2 selected · 1 hidden").assertIsDisplayed()
                onNodeWithContentDescription("Select Agent Tool Window").assertDoesNotExist()
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    @Test
    fun localOnlySelectionDisablesXmlAndCancellingLeavesTheSelectionIntact() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(
                        Modifier
                            .width((Dimensions.settingsTreeBreakpoint - Dimensions.dialogSettingsNavWidth).dp)
                            .background(LocalIntelliJColors.current.background),
                    ) {
                        KeymapComparison(
                            settings = base.addProfile("Local", base.unassign(local).snapshot()),
                            parent = KeymapSettings.DEFAULT,
                            canUndo = false,
                            canRedo = false,
                            onIntent = { error("Export must not change settings") },
                            onBack = { error("Unexpected navigation") },
                            onHistoryBlocked = {},
                            chooseFile = { null },
                        )
                    }
                }
            }
            onNodeWithContentDescription("Select all filtered differences").performClick()
            onNodeWithText("Export…").performClick()
            onNodeWithText("Export 1 action").assertIsDisplayed()
            onNodeWithText("Export XML…").assertIsNotEnabled()
            onNodeWithText("Export JSON…").assertIsEnabled().performClick()
            onRoot().saveUiArtifacts("keymap-export-narrow")
            onNodeWithText("Back to Compare").performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("1 selected").assertIsDisplayed()
        }
}
