package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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
import su.kidoz.jetaprog.app.keymap.KeymapFile
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPresetControls
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KeymapMergeUiTest {
    private val base = KeymapSettings.DEFAULT
    private val prefix = KeyboardShortcut(Key.F4)
    private val other = KeyboardShortcut(Key.F6)
    private val chord = prefix.copy(second = KeyboardShortcut(Key.X))
    private val find = EditorActions.FIND
    private val file = NavigationActions.GOTO_FILE
    private var state by mutableStateOf(SettingsState())

    @Composable
    private fun Controls(
        path: Path,
        parent: KeymapSettings = base,
        narrow: Boolean = false,
    ) {
        val settings = state.effectiveSettings.keymap
        val width = if (narrow) Dimensions.settingsTreeBreakpoint else Dimensions.dialogSettingsWidth
        JetaProgTheme(darkTheme = narrow) {
            Column(
                Modifier
                    .width((width - Dimensions.dialogSettingsNavWidth).dp)
                    .background(LocalIntelliJColors.current.background),
            ) {
                KeymapPresetControls(
                    settings = settings,
                    parent = parent,
                    resolved = settings.resolve(parent),
                    canUndo = state.keymapHistory.canUndo,
                    canRedo = state.keymapHistory.canRedo,
                    onIntent = {
                        state =
                            when (it) {
                                is SettingsIntent.CopyKeymapShortcuts -> state.copyKeymapShortcuts(it)
                                SettingsIntent.UndoKeymap -> state.undoKeymap()
                                SettingsIntent.RedoKeymap -> state.redoKeymap()
                                else -> error("Unexpected keymap intent")
                            }
                    },
                    onPreviewReset = { error("Unexpected reset") },
                    onCompare = { error("Unexpected comparison") },
                    chooseFile = { path },
                )
            }
        }
    }

    @Test
    fun mergeJsonSelectionIntoAnotherPresetAsOnePendingEdit() =
        runComposeUiTest {
            val path = Files.createTempFile("merge", ".json")
            try {
                val target = base.withShortcuts(file, listOf(prefix.toSpec(), other.toSpec()))
                val original = base.addProfile("Desk", target.snapshot()).addProfile("Travel", base.snapshot())
                state = SettingsState(keymap = original)
                val keys = listOf(chord.toSpec(), KeyboardShortcut(Key.F7).toSpec())
                val undoKeys = base.resolveBindings().keys(EditorActions.UNDO).map { it.toSpec() }
                val incoming =
                    KeymapSettings(preset = KeymapPreset.VS_CODE)
                        .withShortcuts(find, keys)
                        .unassign(EditorActions.REPLACE)
                        .unassign(RunActions.RUN)
                        .withShortcuts(EditorActions.UNDO, undoKeys)
                KeymapFile("Travel", incoming.snapshot()).write(path, replace = true)
                setContent { Controls(path) }
                onNodeWithText("Import…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Merge into preset…").fetchSemanticsNodes().isNotEmpty()
                }
                onNode(hasSetTextAction()).performTextReplacement("Proposed name")
                onNodeWithText("Merge into preset…").performClick()
                onNodeWithText("From Travel").assertIsDisplayed()
                onNodeWithText("Review merge…").assertIsNotEnabled()
                onNodeWithContentDescription("Select Undo").assertIsNotEnabled()
                onNodeWithContentDescription("Select Go to File").assertDoesNotExist()
                onNodeWithContentDescription("Select Find").performClick()
                onNodeWithContentDescription("Destination preset, Travel, collapsed").performClick()
                onNodeWithText("Desk").performClick()
                onNodeWithText("Review merge…").assertIsNotEnabled()
                onNodeWithContentDescription("Select Replace").performClick()
                onNode(hasSetTextAction()).performTextReplacement("F4, X")
                onNodeWithContentDescription("Select all filtered differences").performClick()
                onNodeWithText("2 selected · 1 hidden").assertIsDisplayed()
                onRoot().saveUiArtifacts("keymap-merge-selection")
                onNodeWithText("Review merge…").performClick()
                onNodeWithText("Travel → Desk").assertIsDisplayed()
                onNodeWithText("After merge").assertIsDisplayed()
                onNodeWithText("Go to File").assertIsDisplayed()
                onNodeWithText("F6").assertIsDisplayed()
                onNodeWithText("1 action will become unassigned.").assertIsDisplayed()
                onRoot().saveUiArtifacts("keymap-merge-review")
                onNodeWithText("Cancel").performKeyInput { pressKey(Key.Escape) }
                onNodeWithText("2 selected · 1 hidden").assertIsDisplayed()
                onNode(hasSetTextAction()).assertTextEquals("F4, X")
                runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
                onNodeWithText("Review merge…").performClick()
                onNodeWithText("Reassign and merge").performClick()
                val updated =
                    target
                        .withShortcuts(file, listOf(other.toSpec()))
                        .withShortcuts(find, keys)
                        .unassign(EditorActions.REPLACE)
                val expected = original.copy(profiles = original.profiles + ("Desk" to updated.snapshot()))
                runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
                onNodeWithText("Merged shortcuts into Desk.").assertIsDisplayed()
                val undo = onNodeWithContentDescription("Undo keymap change")
                undo.performClick()
                undo.assertIsNotEnabled()
                runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
                onNodeWithContentDescription("Redo keymap change").performClick()
                runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
            } finally {
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun mixDecisionsAndOmitAConflictingAlternativeBeforeConfirming() =
        runComposeUiTest {
            val path = Files.createTempFile("choices", ".json")
            try {
                val target = base.withShortcuts(file, listOf(prefix.toSpec()))
                val original = base.addProfile("Desk", target.snapshot())
                state = SettingsState(keymap = original)
                val extra = KeyboardShortcut(Key.F7)
                val incoming =
                    base
                        .withShortcuts(find, listOf(chord.toSpec(), extra.toSpec()))
                        .withShortcuts(file, listOf(other.toSpec()))
                        .unassign(EditorActions.REPLACE)
                KeymapFile("Travel", incoming.snapshot()).write(path, replace = true)
                setContent { Controls(path, narrow = true) }
                onNodeWithText("Import…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Merge into preset…").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Merge into preset…").performClick()
                onNodeWithContentDescription("Select all filtered differences").performClick()
                onNodeWithText("Review merge…").performClick()
                val findMenu = onNodeWithContentDescription("Merge choice for Find, Replace, collapsed")
                findMenu.performClick()
                onNodeWithText("Keep both").performClick()
                onNodeWithContentDescription("Merge choice for Go to File, Replace, collapsed").performClick()
                onNodeWithText("Skip").performClick()
                onNodeWithText("Reassign and merge").assertIsNotEnabled()
                onNodeWithText("Resolve shortcut conflicts", substring = true).assertIsDisplayed()
                onRoot().saveUiArtifacts("keymap-merge-blocked")
                val first = onNodeWithContentDescription("Include F4, X for Find")
                first.performClick()
                onNodeWithContentDescription("Include F7 for Find").assertIsNotEnabled()
                onNodeWithText("Reset choices").performClick()
                findMenu.performClick()
                onNodeWithText("Keep both").performClick()
                onNodeWithContentDescription("Merge choice for Go to File, Replace, collapsed").performClick()
                onNodeWithText("Skip").performClick()
                first.performClick()
                onNodeWithText("Resolve shortcut conflicts", substring = true).assertDoesNotExist()
                onRoot().saveUiArtifacts("keymap-merge-mixed")
                runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
                onNodeWithText("Merge shortcuts").performClick()
                val keys = (target.resolveBindings().keys(find) + extra).map { it.toSpec() }
                val expected = original.withShortcuts(find, keys).unassign(EditorActions.REPLACE)
                runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
                onNodeWithContentDescription("Undo keymap change").performClick()
                runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
                onNodeWithContentDescription("Redo keymap change").performClick()
                runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
            } finally {
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun compareAutomaticPreferencesAndRefineTheProposalBeforeOneUndoableMerge() =
        runComposeUiTest {
            val path = Files.createTempFile("auto-resolve", ".json")
            try {
                val target = base.withShortcuts(file, listOf(prefix.toSpec(), other.toSpec()))
                val original = base.addProfile("Desk", target.snapshot())
                state = SettingsState(keymap = original)
                val extra = KeyboardShortcut(Key.F7)
                val imported = listOf(chord.toSpec(), extra.toSpec())
                val incoming = base.withShortcuts(find, imported).unassign(EditorActions.REPLACE)
                KeymapFile("Travel", incoming.snapshot()).write(path, replace = true)
                setContent { Controls(path, narrow = true) }
                onNodeWithText("Import…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Merge into preset…").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Merge into preset…").performClick()
                onNodeWithContentDescription("Select all filtered differences").performClick()
                onNodeWithText("Review merge…").performClick()
                val manual = onNodeWithContentDescription("Auto-resolve, Manual, collapsed")
                val current = target.resolveBindings().shortcutList(find)
                manual.performClick()
                onNodeWithText("Prefer existing").performClick()
                onNodeWithText("1 changed · 1 skipped").assertIsDisplayed()
                onNodeWithText("$current / F7").assertIsDisplayed()
                onNodeWithText("Go to File").assertDoesNotExist()
                onRoot().saveUiArtifacts("keymap-auto-existing")
                onNodeWithText("Prefer existing").performClick()
                onNodeWithText("Prefer imported").performClick()
                onNodeWithText("2 changed · 0 skipped").assertIsDisplayed()
                onNodeWithText("F4, X / F7 / $current").assertIsDisplayed()
                onNodeWithText("Go to File").assertIsDisplayed()
                onNodeWithText("F6").assertIsDisplayed()
                onRoot().saveUiArtifacts("keymap-auto-imported")
                onNodeWithText("Prefer imported").performClick()
                onNodeWithText("Manual").performClick()
                onNodeWithText("F4, X / F7").assertIsDisplayed()
                manual.performClick()
                onNodeWithText("Prefer imported").performClick()
                onNodeWithContentDescription("Include F7 for Find").performClick()
                manual.assertIsDisplayed()
                onNodeWithText("F4, X / $current").assertIsDisplayed()
                runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
                onNodeWithText("Reassign and merge").performClick()
                val retained = target.resolveBindings().keys(find).map { it.toSpec() }
                val expected =
                    original
                        .withShortcuts(find, listOf(chord.toSpec()) + retained)
                        .withShortcuts(file, listOf(other.toSpec()))
                        .unassign(EditorActions.REPLACE)
                runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
                val undo = onNodeWithContentDescription("Undo keymap change")
                undo.performClick()
                undo.assertIsNotEnabled()
                runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
                onNodeWithContentDescription("Redo keymap change").performClick()
                runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
            } finally {
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun xmlImportReportsSkippedActionsAndProtectsInheritedPreset() =
        runComposeUiTest {
            val path = Files.createTempFile("merge", ".xml")
            try {
                Files.writeString(
                    path,
                    """
                    <keymap version="1" name="Laptop">
                      <action id="Find">
                        <keyboard-shortcut first-keystroke="F4"/>
                        <keyboard-shortcut first-keystroke="F6"/>
                        <keyboard-shortcut first-keystroke="F7"/>
                      </action>
                      <action id="Plugin.Action"/>
                    </keymap>
                    """.trimIndent(),
                )
                val existing = base.withShortcuts(find, listOf(chord.toSpec())).snapshot()
                val parent = base.addProfile("Shared", existing)
                state = SettingsState(keymap = base)
                setContent { Controls(path, parent, narrow = true) }
                onNodeWithText("Import…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Merge into preset…").fetchSemanticsNodes().isNotEmpty()
                }
                onNode(hasSetTextAction()).performTextReplacement("Keep me")
                onNodeWithText("Merge into preset…").performClick()
                onNodeWithText("Local copy of Shared").assertIsDisplayed()
                onNodeWithText("Skipped unsupported actions (1).").assertIsDisplayed()
                onNodeWithText("Back to Import").performClick()
                onNode(hasSetTextAction()).assertTextEquals("Keep me")
                onNodeWithText("Merge into preset…").performClick()
                onNodeWithContentDescription("Select all filtered differences").performClick()
                onRoot().saveUiArtifacts("keymap-merge-narrow")
                onNodeWithText("Review merge…").performClick()
                onNodeWithText("Laptop → Shared copy").assertIsDisplayed()
                onNodeWithContentDescription("Merge choice for Find, Replace, collapsed").performClick()
                onNodeWithText("Skip").performClick()
                onNodeWithText("All actions are skipped.").assertIsDisplayed()
                onNodeWithText("Merge shortcuts").assertIsNotEnabled()
                onNodeWithText("Reset choices").performClick()
                val keep = onNodeWithText("Keep existing shortcuts")
                keep.performClick()
                onNodeWithText("Merge shortcuts").assertIsNotEnabled()
                keep.performClick()
                onNodeWithContentDescription("Include F6 for Find").performClick()
                onNodeWithText("F4 / F7").assertIsDisplayed()
                onNodeWithText("Merge shortcuts").performClick()
                val kept = listOf(prefix.toSpec(), KeyboardShortcut(Key.F7).toSpec())
                val updated = base.withShortcuts(find, kept).snapshot()
                runOnIdle {
                    assertEquals(base.copy(profiles = mapOf("Shared copy" to updated)), state.effectiveSettings.keymap)
                    assertEquals(
                        existing,
                        state.effectiveSettings.keymap
                            .resolve(parent)
                            .snapshot(),
                    )
                }
                onNodeWithContentDescription("Undo keymap change").performClick()
                runOnIdle { assertEquals(base, state.effectiveSettings.keymap) }
            } finally {
                Files.deleteIfExists(path)
            }
        }
}
