package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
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
import su.kidoz.jetaprog.app.keymap.RunActions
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
    fun copySingleAlternativeAndReassignConflictsInEitherDirection() =
        runComposeUiTest {
            val action = NavigationActions.GOTO_FILE
            val key = KeyboardShortcut(Key.F5).toSpec()
            val chord = KeyboardShortcut(Key.F4, second = KeyboardShortcut(Key.X)).toSpec()
            val other = KeyboardShortcut(Key.F6).toSpec()
            val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
            val source = base.withShortcuts(action, listOf(key, chord)).snapshot()
            val target = base.withShortcuts(RunActions.DEBUG, listOf(key, other)).snapshot()
            val original = base.addProfile("Desk", target).addProfile("Travel", source)
            var state by mutableStateOf(SettingsState(keymap = original))
            setContent {
                ComparisonPanel(state, narrow = false) { state = it }
            }

            fun pending() = state.effectiveSettings.keymap
            onNodeWithText("Compare…").performClick()
            onNodeWithContentDescription("Right preset, VS Code, collapsed").performClick()
            onNodeWithText("Desk").performClick()
            onNode(hasSetTextAction()).performTextReplacement("go to file")
            val right = onNodeWithContentDescription("Copy Go to File to right preset")
            right.performClick()
            onNodeWithText("Start debugging").assertIsDisplayed()
            onNodeWithText("Reassign and copy").assertIsEnabled()
            onRoot().saveUiArtifacts("keymap-copy-conflict")
            onNodeWithText("Cancel").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertEquals(original, pending()) }
            right.performClick()
            onNodeWithText("All shortcuts").performClick()
            onNodeWithText("F4, X").performClick()
            onNodeWithText("Keep existing shortcuts").performClick()
            onNodeWithText("Start debugging").assertDoesNotExist()
            onNodeWithText("Copy shortcuts").performClick()
            val originalKey =
                base
                    .resolveBindings()
                    .keys(action)
                    .first()
                    .toSpec()
            runOnIdle {
                assertEquals(listOf(originalKey, chord), pending().profiles.getValue("Desk").shortcuts[action])
                assertEquals("Travel", pending().activeProfile)
                assertEquals(source, pending().selectedProfile)
            }
            onNode(hasSetTextAction()).assertTextEquals("go to file")
            val undo = onNodeWithContentDescription("Undo keymap change")
            undo.performClick()
            right.performClick()
            onNodeWithText("Reassign and copy").performClick()
            runOnIdle {
                val changed = pending().profiles.getValue("Desk")
                assertEquals(listOf(key, chord), changed.shortcuts[action])
                assertEquals(listOf(other), changed.shortcuts[RunActions.DEBUG])
                assertEquals(source, pending().selectedProfile)
            }
            undo.performClick()
            runOnIdle { assertEquals(original, pending()) }
            onNodeWithContentDescription("Copy Go to File to left preset").performClick()
            onNodeWithText("Copy shortcuts").performClick()
            runOnIdle {
                assertEquals(listOf(originalKey), pending().snapshot().shortcuts[action])
                assertEquals(target, pending().profiles["Desk"])
            }
            onNodeWithText("Back to Keymap").performClick()
            onNodeWithContentDescription("Keymap preset, Travel, collapsed").assertIsDisplayed()
        }

    @Test
    fun copyingUnassignedCreatesAnIndependentPresetAndLeavesSharedOverridesUntouched() =
        runComposeUiTest {
            val base = KeymapSettings(preset = KeymapPreset.VS_CODE).unassign(EditorActions.REPLACE)
            val disabled = base.unassign(EditorActions.FIND).snapshot()
            val original = base.addProfile("VS Code copy", base.snapshot()).addProfile("Work", disabled)
            var state by mutableStateOf(SettingsState(keymap = original))
            setContent {
                ComparisonPanel(state, narrow = true) { state = it }
            }
            onNodeWithText("Compare…").performClick()
            onNodeWithContentDescription("Copy Find to right preset").performClick()
            onNodeWithText("Work → VS Code copy 2").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-copy-unassigned")
            onNodeWithText("Unassign").performClick()
            onNodeWithContentDescription("Right preset, VS Code copy 2, collapsed").assertIsDisplayed()
            onNodeWithText("These presets have the same shortcuts.").assertIsDisplayed()
            runOnIdle {
                val expected = original.copy(profiles = original.profiles + ("VS Code copy 2" to disabled))
                assertEquals(expected, state.effectiveSettings.keymap)
            }
            val undo = onNodeWithContentDescription("Undo keymap change")
            undo.performClick()
            undo.assertIsNotEnabled()
            onNodeWithContentDescription("Right preset, VS Code, collapsed").assertIsDisplayed()
            runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
            onNodeWithContentDescription("Redo keymap change").performClick()
            onNodeWithContentDescription("Right preset, VS Code copy 2, collapsed").assertIsDisplayed()
        }

    @Test
    fun copyingPrefixShowsEveryAffectedOwnerAndPreventsIncompatibleAlternatives() =
        runComposeUiTest {
            val prefix = KeyboardShortcut(Key.F4)
            val action = NavigationActions.GOTO_FILE
            val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
            val source = base.withShortcuts(action, listOf(prefix.toSpec())).snapshot()

            fun sequence(key: Key) = listOf(prefix.copy(second = KeyboardShortcut(key)).toSpec())
            val target =
                base
                    .withShortcuts(action, sequence(Key.Y))
                    .withShortcuts(EditorActions.FIND, sequence(Key.X))
                    .withShortcuts(RunActions.RUN, sequence(Key.Z))
                    .snapshot()
            val original = base.addProfile("Desk", target).addProfile("Travel", source)
            var state by mutableStateOf(SettingsState(keymap = original))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    KeymapPanel(
                        settings = state.effectiveSettings.keymap,
                        canUndo = state.keymapHistory.canUndo,
                        modifier =
                            Modifier
                                .width((Dimensions.settingsTreeBreakpoint - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        onIntent = { state = state.applyComparisonEdit(it) },
                    )
                }
            }
            onNodeWithText("Compare…").performClick()
            onNodeWithContentDescription("Right preset, VS Code, collapsed").performClick()
            onNodeWithText("Desk").performClick()
            onNodeWithContentDescription("Copy Go to File to right preset").performClick()
            onNodeWithText("F4, X").assertIsDisplayed()
            onNodeWithText("F4, Z").assertIsDisplayed()
            val keep = onNodeWithText("Keep existing shortcuts")
            val confirm = onNodeWithText("Reassign and copy")
            keep.performClick()
            confirm.assertIsNotEnabled()
            keep.performClick()
            onRoot().saveUiArtifacts("keymap-copy-prefix")
            confirm.performClick()
            onNodeWithText("Back to Keymap").assertIsFocused()
            runOnIdle {
                val changed =
                    state.effectiveSettings.keymap.profiles
                        .getValue("Desk")
                assertEquals(listOf(prefix.toSpec()), changed.shortcuts[action])
                assertEquals(emptyList(), changed.shortcuts[EditorActions.FIND])
                assertEquals(emptyList(), changed.shortcuts[RunActions.RUN])
            }
            onNodeWithContentDescription("Undo keymap change").performClick()
            runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
        }

    @Test
    fun copyFilteredSelectionIntoLocalPresetAsOneEdit() =
        runComposeUiTest {
            val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
            val find = KeyboardShortcut(Key.F4).toSpec()
            val file = KeyboardShortcut(Key.F5).toSpec()
            val chord = KeyboardShortcut(Key.F6, second = KeyboardShortcut(Key.X)).toSpec()
            val source =
                base
                    .withShortcuts(EditorActions.FIND, listOf(find))
                    .withShortcuts(NavigationActions.GOTO_FILE, listOf(file, chord))
                    .unassign(EditorActions.REPLACE)
                    .snapshot()
            val original = base.addProfile("Desk", base.snapshot()).addProfile("Travel", source)
            var state by mutableStateOf(SettingsState(keymap = original))
            setContent {
                ComparisonPanel(state, narrow = false) { state = it }
            }
            onNodeWithText("Compare…").performClick()
            onNodeWithContentDescription("Right preset, VS Code, collapsed").performClick()
            onNodeWithText("Desk").performClick()
            onNodeWithContentDescription("Select Find").performClick()
            onNodeWithContentDescription("Select Replace").performClick()
            val search = onNode(hasSetTextAction())
            search.performTextReplacement("go to file")
            val all = onNodeWithContentDescription("Select all filtered differences")
            all.performClick()
            onNodeWithText("3 selected · 2 hidden").assertIsDisplayed()
            all.performClick()
            onNodeWithText("2 selected · 2 hidden").assertIsDisplayed()
            all.performClick()
            onRoot().saveUiArtifacts("keymap-bulk-filter")
            onNodeWithText("Copy right").performClick()
            onNodeWithText("Copy shortcuts for 3 actions").assertIsDisplayed()
            onNodeWithText("2 actions will become unassigned, including 1 outside the selection.").assertIsDisplayed()
            onNodeWithText("Start debugging").assertIsDisplayed()
            onNodeWithText("F5 / F6, X").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-bulk-preview")
            onNodeWithText("Cancel").performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("3 selected · 2 hidden").assertIsDisplayed()
            runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
            onNodeWithText("Copy right").performClick()
            onNodeWithText("Reassign and copy").performClick()
            search.assertTextEquals("go to file")
            onNodeWithText("Copy right").assertDoesNotExist()
            val expected = original.copy(profiles = original.profiles + ("Desk" to source))
            runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
            val undo = onNodeWithContentDescription("Undo keymap change")
            undo.performClick()
            undo.assertIsNotEnabled()
            runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
            onNodeWithContentDescription("Redo keymap change").performClick()
            runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
        }

    @Test
    fun selectAllRespectsTheColumnPairAndMakesOneLocalCopy() =
        runComposeUiTest {
            val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
            val source = base.unassign(EditorActions.FIND).unassign(EditorActions.REPLACE).snapshot()
            val original = base.addProfile("Work", source)
            var state by mutableStateOf(SettingsState(keymap = original))
            setContent {
                ComparisonPanel(state, narrow = true) { state = it }
            }
            onNodeWithText("Compare…").performClick()
            val all = onNodeWithContentDescription("Select all filtered differences")
            val swap = onNodeWithContentDescription("Swap presets")
            all.performClick()
            onNodeWithText("2 selected").assertIsDisplayed()
            onNodeWithText("Clear").performClick()
            onNodeWithText("Copy left").assertDoesNotExist()
            all.performClick()
            swap.performClick()
            onNodeWithText("Copy left").assertDoesNotExist()
            onNodeWithText("Differences only").performClick()
            onNodeWithContentDescription("Select Undo").assertIsNotEnabled()
            all.performClick()
            onNodeWithText("2 selected").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-bulk-narrow")
            onNodeWithText("Copy left").performClick()
            onNodeWithText("Work → VS Code copy").assertIsDisplayed()
            onNodeWithText("Unassign").performClick()
            onNodeWithContentDescription("Left preset, VS Code copy, collapsed").assertIsDisplayed()
            runOnIdle {
                val expected = original.copy(profiles = original.profiles + ("VS Code copy" to source))
                assertEquals(expected, state.effectiveSettings.keymap)
            }
            onNodeWithContentDescription("Undo keymap change").performClick()
            onNodeWithContentDescription("Left preset, VS Code, collapsed").assertIsDisplayed()
            runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
        }

    @Test
    fun resolveBatchInEitherPreferenceAndRefineBeforeCopyingRight() =
        runComposeUiTest {
            val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
            val prefix = KeyboardShortcut(Key.F4)
            val other = KeyboardShortcut(Key.F6).toSpec()
            val chord = prefix.copy(second = KeyboardShortcut(Key.X)).toSpec()
            val find = EditorActions.FIND
            val file = NavigationActions.GOTO_FILE
            val target = base.withShortcuts(file, listOf(prefix.toSpec(), other))
            val shortcuts = listOf(chord, KeyboardShortcut(Key.F7).toSpec())
            val source = base.withShortcuts(find, shortcuts).unassign(EditorActions.REPLACE)
            val original = base.addProfile("Desk", target.snapshot()).addProfile("Travel", source.snapshot())
            var state by mutableStateOf(SettingsState(keymap = original))
            setContent { ComparisonPanel(state, narrow = false) { state = it } }
            onNodeWithText("Compare…").performClick()
            onNodeWithContentDescription("Right preset, VS Code, collapsed").performClick()
            onNodeWithText("Desk").performClick()
            onNodeWithContentDescription("Select Find").performClick()
            onNodeWithContentDescription("Select Replace").performClick()
            onNodeWithText("Copy right").performClick()
            val current = target.resolveBindings().shortcutList(find)
            val manual = onNodeWithContentDescription("Auto-resolve, Manual, collapsed")
            manual.performClick()
            onNodeWithText("Prefer destination").performClick()
            onNodeWithText("1 changed · 1 skipped").assertIsDisplayed()
            onNodeWithText("$current / F7").assertIsDisplayed()
            onNodeWithText("Go to File").assertDoesNotExist()
            onRoot().saveUiArtifacts("keymap-auto-copy-destination")
            onNodeWithText("Prefer destination").performClick()
            onNodeWithText("Prefer source").performClick()
            onNodeWithText("2 changed · 0 skipped").assertIsDisplayed()
            onNodeWithContentDescription("Copy choice for Find, Source first, collapsed").assertIsDisplayed()
            onNodeWithText("F4, X / F7 / $current").assertIsDisplayed()
            onNodeWithText("Go to File").assertIsDisplayed()
            onNodeWithText("F6").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-auto-copy-source")
            onNodeWithContentDescription("Include F7 for Find").performClick()
            manual.assertIsDisplayed()
            onNodeWithText("F4, X / $current").assertIsDisplayed()
            runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
            onNodeWithText("Reassign and copy").performClick()
            val retained = target.resolveBindings().keys(find).map { it.toSpec() }
            val updated =
                target
                    .withShortcuts(find, listOf(chord) + retained)
                    .withShortcuts(file, listOf(other))
                    .unassign(EditorActions.REPLACE)
                    .snapshot()
            val expected = original.copy(profiles = original.profiles + ("Desk" to updated))
            runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
            val undo = onNodeWithContentDescription("Undo keymap change")
            undo.performClick()
            undo.assertIsNotEnabled()
            runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
            onNodeWithContentDescription("Redo keymap change").performClick()
            runOnIdle { assertEquals(expected, state.effectiveSettings.keymap) }
        }

    @Test
    fun automaticCopyLeftRespectsSingleAlternativeAndProtectsBuiltInPreset() =
        runComposeUiTest {
            val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
            val action = NavigationActions.GOTO_FILE
            val key = KeyboardShortcut(Key.F5).toSpec()
            val chord = KeyboardShortcut(Key.F4, second = KeyboardShortcut(Key.X)).toSpec()
            val source = base.withShortcuts(action, listOf(key, chord)).snapshot()
            val original = base.addProfile("Travel", source)
            var state by mutableStateOf(SettingsState(keymap = original))
            setContent { ComparisonPanel(state, narrow = true) { state = it } }
            onNodeWithText("Compare…").performClick()
            onNodeWithContentDescription("Swap presets").performClick()
            val copyLeft = onNodeWithContentDescription("Copy Go to File to left preset")
            copyLeft.performClick()
            val manual = onNodeWithContentDescription("Auto-resolve, Manual, collapsed")
            manual.performClick()
            onNodeWithText("Prefer destination").performClick()
            val current = base.resolveBindings().shortcutList(action)
            onNodeWithText("$current / F4, X").assertIsDisplayed()
            onNodeWithText("Copy shortcuts").performClick()
            val existing = base.resolveBindings().keys(action).map { it.toSpec() }
            runOnIdle {
                val local = base.withShortcuts(action, existing + chord).snapshot()
                val expected = original.copy(profiles = original.profiles + ("VS Code copy" to local))
                assertEquals(expected, state.effectiveSettings.keymap)
            }
            onNodeWithContentDescription("Undo keymap change").performClick()
            runOnIdle { assertEquals(original, state.effectiveSettings.keymap) }
            copyLeft.performClick()
            onNodeWithContentDescription("Copy choice for Go to File, Replace, collapsed").performClick()
            onNodeWithText("Skip").performClick()
            manual.performClick()
            onNodeWithText("Prefer source").performClick()
            onNodeWithText("All actions are skipped.").assertIsDisplayed()
            onNodeWithText("Reset choices").performClick()
            onNodeWithText("All shortcuts").performClick()
            onNode(hasText("F5") and hasAnyAncestor(isPopup())).performClick()
            manual.performClick()
            onNodeWithText("Prefer destination").performClick()
            onNodeWithText("All actions are skipped.").assertIsDisplayed()
            onNodeWithText("Copy shortcuts").assertIsNotEnabled()
            onNodeWithText("Prefer destination").performClick()
            onNodeWithText("Manual").performClick()
            onNodeWithContentDescription("Shortcuts to copy, F5, collapsed").assertIsDisplayed()
            manual.performClick()
            onNodeWithText("Prefer source").performClick()
            onNodeWithText("F5 / $current").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-auto-copy-left")
            onNodeWithText("Reassign and copy").performClick()
            onNodeWithContentDescription("Left preset, VS Code copy, collapsed").assertIsDisplayed()
            runOnIdle {
                val saved = state.effectiveSettings.keymap
                val local = saved.profiles.getValue("VS Code copy")
                assertEquals(original, saved.copy(profiles = saved.profiles - "VS Code copy"))
                assertEquals(listOf(key) + existing, local.shortcuts[action])
                assertEquals(emptyList(), local.resolveBindings().keys(RunActions.DEBUG))
            }
        }

    @Composable
    private fun ComparisonPanel(
        state: SettingsState,
        narrow: Boolean,
        onChange: (SettingsState) -> Unit,
    ) {
        val width = if (narrow) Dimensions.settingsTreeBreakpoint else Dimensions.dialogSettingsWidth
        JetaProgTheme(darkTheme = narrow) {
            KeymapPanel(
                settings = state.effectiveSettings.keymap,
                canUndo = state.keymapHistory.canUndo,
                canRedo = state.keymapHistory.canRedo,
                modifier =
                    Modifier
                        .width((width - Dimensions.dialogSettingsNavWidth).dp)
                        .background(LocalIntelliJColors.current.background),
                onIntent = { onChange(state.applyComparisonEdit(it)) },
            )
        }
    }

    private fun SettingsState.applyComparisonEdit(intent: SettingsIntent): SettingsState =
        when (intent) {
            is SettingsIntent.CopyKeymapShortcuts -> copyKeymapShortcuts(intent)
            SettingsIntent.UndoKeymap -> undoKeymap()
            SettingsIntent.RedoKeymap -> redoKeymap()
            else -> error("Unexpected comparison edit")
        }

    @Test
    fun compareInheritedPresetWithSharedWorkspaceOverrides() =
        runComposeUiTest {
            val base = KeymapSettings(preset = KeymapPreset.INTELLIJ)
            val personal = base.unassign(EditorActions.FIND).snapshot()
            val parent = base.addProfile("Work", personal)
            val workspace = KeymapSettings.DEFAULT.unassign(EditorActions.REPLACE)
            var state by mutableStateOf(SettingsState(keymap = workspace))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    KeymapPanel(
                        settings = state.effectiveSettings.keymap,
                        parent = parent,
                        scope = SettingsScope.WORKSPACE,
                        onIntent = { state = state.applyComparisonEdit(it) },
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
            onNodeWithContentDescription("Copy Replace to left preset").assertDoesNotExist()
            onNode(hasSetTextAction()).performTextReplacement("find")
            onNodeWithContentDescription("Copy Find to left preset").performClick()
            onNodeWithText("IntelliJ IDEA → Work copy").assertIsDisplayed()
            onNodeWithText("Copy shortcuts").performClick()
            onNodeWithContentDescription("Left preset, Work copy, collapsed").assertIsDisplayed()
            runOnIdle {
                val saved = state.effectiveSettings.keymap
                val local = saved.profiles.getValue("Work copy")
                assertEquals(emptyList(), local.shortcuts[EditorActions.REPLACE])
                assertEquals(
                    base.resolveBindings().keys(EditorActions.FIND).map { it.toSpec() },
                    local.shortcuts[EditorActions.FIND],
                )
                assertEquals(workspace, saved.copy(profiles = emptyMap()))
                assertEquals(personal, parent.selectedProfile)
            }
        }
}
