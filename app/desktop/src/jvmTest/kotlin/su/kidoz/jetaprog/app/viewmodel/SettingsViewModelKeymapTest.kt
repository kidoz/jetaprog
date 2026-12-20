package su.kidoz.jetaprog.app.viewmodel

import androidx.compose.ui.input.key.Key
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.keymap.CommandActions
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests the Keymap settings intents: adding a custom shortcut creates a
 * pending change, resetting drops it, and loading seeds the keymap section.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelKeymapTest {
    private val settingsService = mockk<SettingsService>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { settingsService.getCurrentSettings() } returns AllSettings()
        every { settingsService.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModelWith(loaded: AllSettings = AllSettings()): SettingsViewModel {
        every { settingsService.getCurrentSettings() } returns loaded
        return SettingsViewModel(settingsService)
    }

    @Test
    fun setShortcutCreatesPendingKeymapChange() =
        runTest {
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings()))
            val spec = KeyboardShortcut(Key.K, ctrl = true, shift = true).toSpec()

            viewModel.dispatch(SettingsIntent.SetShortcut(CommandActions.COMMAND_PALETTE, spec))

            val state = viewModel.state.value
            assertTrue(state.hasUnsavedChanges)
            assertEquals(
                spec,
                state.pendingChanges
                    ?.keymap
                    ?.customShortcuts
                    ?.get(CommandActions.COMMAND_PALETTE),
            )
            assertEquals(
                spec,
                state.effectiveSettings.keymap.customShortcuts[CommandActions.COMMAND_PALETTE],
            )
            viewModel.dispose()
        }

    @Test
    fun resetShortcutDropsTheOverrideAndKeepsOthers() =
        runTest {
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings()))
            val first = KeyboardShortcut(Key.P, ctrl = true).toSpec()
            val second = KeyboardShortcut(Key.R, alt = true).toSpec()
            val action = CommandActions.COMMAND_PALETTE
            val alternative = first.copy(second = second)
            viewModel.dispatch(SettingsIntent.SetShortcut(action, first, listOf(alternative)))
            assertEquals(
                listOf(alternative),
                viewModel.state.value.effectiveSettings.keymap.additionalShortcuts[action],
            )
            viewModel.dispatch(SettingsIntent.SetShortcut("navigation.rename", second))

            viewModel.dispatch(SettingsIntent.ResetShortcut(CommandActions.COMMAND_PALETTE))

            val restored = viewModel.state.value.effectiveSettings.keymap
            assertFalse(restored.customShortcuts.containsKey(action))
            assertTrue(restored.additionalShortcuts.isEmpty())
            assertEquals(second, restored.customShortcuts["navigation.rename"])
            viewModel.dispose()
        }

    @Test
    fun switchingPresetsKeepsOverridesPendingUntilApply() =
        runTest {
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings()))
            val spec = KeyboardShortcut(Key.F4).toSpec()
            viewModel.dispatch(SettingsIntent.SetShortcut(CommandActions.COMMAND_PALETTE, spec))
            viewModel.dispatch(SettingsIntent.SetKeymapPreset(KeymapPreset.VS_CODE))
            val state = viewModel.state.value
            assertTrue(state.hasUnsavedChanges)
            assertEquals(null, state.keymap.preset)
            assertEquals(KeymapPreset.VS_CODE, state.effectiveSettings.keymap.preset)
            assertEquals(spec, state.effectiveSettings.keymap.customShortcuts[CommandActions.COMMAND_PALETTE])
            viewModel.dispatch(SettingsIntent.Cancel)
            assertEquals(null, viewModel.state.value.effectiveSettings.keymap.preset)
            viewModel.dispose()
        }

    @Test
    fun editingACopyDoesNotChangeTheOriginalOrBuiltInsAndCancelRevertsAll() =
        runTest {
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings()))
            val action = CommandActions.COMMAND_PALETTE
            val builtIn = KeyboardShortcut(Key.F4).toSpec()
            val custom = KeyboardShortcut(Key.F6).toSpec()
            val profile = KeymapProfile(KeymapPreset.VS_CODE, mapOf(action to listOf(custom)))

            fun pending() = viewModel.state.value.effectiveSettings.keymap

            viewModel.dispatch(SettingsIntent.SetShortcut(action, builtIn))
            viewModel.dispatch(SettingsIntent.AddKeymapProfile("Work", profile))
            viewModel.dispatch(SettingsIntent.AddKeymapProfile("Work copy", pending().snapshot()))
            viewModel.dispatch(SettingsIntent.ResetShortcut(action))
            assertTrue(pending().snapshot().shortcuts.isEmpty())
            viewModel.dispatch(SettingsIntent.SelectKeymapProfile("Work"))
            assertEquals(profile, pending().snapshot())
            viewModel.dispatch(SettingsIntent.RemoveKeymapProfile("Work copy"))
            assertEquals(setOf("Work"), pending().profiles.keys)
            viewModel.dispatch(SettingsIntent.SetKeymapPreset(KeymapPreset.CLASSIC))
            assertEquals(listOf(builtIn), pending().snapshot().shortcuts[action])
            assertTrue(
                viewModel.state.value.keymap.profiles
                    .isEmpty(),
            )
            viewModel.dispatch(SettingsIntent.Cancel)
            assertTrue(pending().profiles.isEmpty())
            viewModel.dispose()
        }

    @Test
    fun reassignmentIsOnePendingEditAndCancelRestoresBothActions() =
        runTest {
            val viewModel = viewModelWith()
            val key = KeyboardShortcut(Key.F4)
            val original = AllSettings.DEFAULT.keymap.withShortcuts(EditorActions.FIND, listOf(key.toSpec()))
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings(keymap = original)))
            val target = CommandActions.COMMAND_PALETTE
            viewModel.dispatch(
                SettingsIntent.SetShortcut(target, key.toSpec(), displaced = mapOf(EditorActions.FIND to emptyList())),
            )
            val state = viewModel.state.value
            assertEquals(original, state.keymap)
            assertTrue(state.hasUnsavedChanges)
            val changed = state.effectiveSettings.keymap.resolveBindings()
            assertEquals(target, changed.owner(key))
            assertTrue(changed.keys(EditorActions.FIND).isEmpty())
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertEquals(original, viewModel.state.value.effectiveSettings.keymap)
            assertFalse(viewModel.state.value.hasUnsavedChanges)
            assertEquals(null, viewModel.state.value.pendingChanges)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertEquals(state.effectiveSettings, viewModel.state.value.effectiveSettings)
            viewModel.dispatch(SettingsIntent.Cancel)
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertEquals(original, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispose()
        }

    @Test
    fun unassignSuppressesDefaultsUntilRebindingOrResetAndCancelRestoresCustomKeys() =
        runTest {
            val viewModel = viewModelWith()
            val action = EditorActions.FIND
            val key = KeyboardShortcut(Key.F4)
            val defaults = AllSettings.DEFAULT.keymap
            val original = defaults.withShortcuts(action, listOf(key.toSpec()))
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings(keymap = original)))

            fun pending() = viewModel.state.value.effectiveSettings.keymap

            viewModel.dispatch(SettingsIntent.UnassignShortcut(action))
            assertTrue(viewModel.state.value.hasUnsavedChanges)
            assertEquals(original, viewModel.state.value.keymap)
            assertEquals(setOf(action), pending().disabledActions)
            assertTrue(pending().resolveBindings().keys(action).isEmpty())
            viewModel.dispatch(SettingsIntent.SetShortcut(action, key.toSpec()))
            assertEquals(original, pending())
            viewModel.dispatch(SettingsIntent.UnassignShortcut(action))
            viewModel.dispatch(SettingsIntent.ResetShortcut(action))
            assertEquals(defaults, pending())
            viewModel.dispatch(SettingsIntent.UnassignShortcut(action))
            viewModel.dispatch(SettingsIntent.Cancel)
            assertEquals(original, pending())
            viewModel.dispose()
        }

    @Test
    fun resetAllOnlyChangesTheSelectedLayoutUntilApplied() =
        runTest {
            val viewModel = viewModelWith()
            val key = KeyboardShortcut(Key.F4).toSpec()
            val shared = AllSettings.DEFAULT.keymap.withShortcuts(EditorActions.FIND, listOf(key))
            val profile = KeymapProfile(KeymapPreset.VS_CODE, mapOf(EditorActions.REPLACE to emptyList()))
            val original = shared.addProfile("Travel", profile).addProfile("Work", profile)
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings(keymap = original)))
            viewModel.dispatch(SettingsIntent.ResetAllShortcuts)
            val state = viewModel.state.value
            val pending = state.effectiveSettings.keymap
            assertTrue(state.hasUnsavedChanges)
            assertEquals(original, state.keymap)
            assertEquals("Work", pending.activeProfile)
            assertEquals(KeymapProfile(KeymapPreset.VS_CODE), pending.selectedProfile)
            assertEquals(profile, pending.profiles["Travel"])
            assertEquals(shared.customShortcuts, pending.customShortcuts)
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertEquals(original, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertEquals(pending, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispatch(SettingsIntent.Cancel)
            assertEquals(original, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispose()
        }

    @Test
    fun historyPreservesOtherPanelsAndOnlyNewEditsDiscardRedo() =
        runTest {
            val viewModel = viewModelWith()
            val profile = KeymapProfile(KeymapPreset.CLASSIC)
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings()))
            viewModel.dispatch(SettingsIntent.AddKeymapProfile("Work", profile))
            val added = viewModel.state.value.effectiveSettings.keymap
            viewModel.dispatch(SettingsIntent.RemoveKeymapProfile("Work"))
            viewModel.dispatch(SettingsIntent.SelectCategory(SettingsCategory.APPEARANCE))
            viewModel.dispatch(SettingsIntent.SetFontSize(19))
            viewModel.dispatch(SettingsIntent.SelectCategory(SettingsCategory.KEYMAP))

            fun settings() = viewModel.state.value.effectiveSettings

            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertEquals(added, settings().keymap)
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertEquals(AllSettings.DEFAULT.keymap, settings().keymap)
            assertTrue(viewModel.state.value.hasUnsavedChanges)
            assertEquals(19, settings().appearance.fontSize)
            viewModel.dispatch(SettingsIntent.ResetAllShortcuts)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertEquals(added, settings().keymap)
            viewModel.dispatch(SettingsIntent.UnassignShortcut(EditorActions.FIND))
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertEquals(added.unassign(EditorActions.FIND), settings().keymap)
            assertEquals(19, settings().appearance.fontSize)
            viewModel.dispose()
        }

    @Test
    fun failedSaveKeepsHistoryAndSuccessfulApplyAndScopeSwitchClearIt() =
        runTest {
            coEvery { settingsService.updateSettings(any(), any()) } returns
                Result.failure<Unit>(IllegalStateException("Save failed")) andThen Result.success(Unit)
            coEvery { settingsService.getRawSettings(any()) } returns AllSettings.DEFAULT
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings()))
            viewModel.dispatch(SettingsIntent.SetKeymapPreset(KeymapPreset.VS_CODE))
            viewModel.dispatch(SettingsIntent.Apply)
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertFalse(viewModel.state.value.hasUnsavedChanges)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            viewModel.dispatch(SettingsIntent.UnassignShortcut(EditorActions.FIND))
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            viewModel.dispatch(SettingsIntent.Apply)
            assertEquals(KeymapPreset.VS_CODE, viewModel.state.value.keymap.preset)
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertFalse(viewModel.state.value.hasUnsavedChanges)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertFalse(viewModel.state.value.hasUnsavedChanges)

            viewModel.dispatch(SettingsIntent.SetKeymapPreset(KeymapPreset.CLASSIC))
            viewModel.dispatch(SettingsIntent.UnassignShortcut(EditorActions.FIND))
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            viewModel.dispatch(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertFalse(viewModel.state.value.hasUnsavedChanges)
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertEquals(AllSettings.DEFAULT.keymap, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispose()
        }

    @Test
    fun changingTheBaseIsOneUndoableEditAndResetUsesTheNewLayout() =
        runTest {
            coEvery { settingsService.updateSettings(any(), any()) } returns Result.success(Unit)
            val action = EditorActions.FIND
            val key = KeyboardShortcut(Key.F5)
            val profile = KeymapProfile(KeymapPreset.INTELLIJ, mapOf(action to listOf(key.toSpec())))
            val original = AllSettings.DEFAULT.keymap.addProfile("Work", profile)
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings(keymap = original)))

            fun pending() = viewModel.state.value.effectiveSettings.keymap

            viewModel.dispatch(SettingsIntent.SetKeymapProfileBase("Work", KeymapPreset.INTELLIJ))
            assertFalse(viewModel.state.value.keymapHistory.canUndo)
            viewModel.dispatch(SettingsIntent.SetKeymapProfileBase("Work", KeymapPreset.VS_CODE))
            assertEquals(original, viewModel.state.value.keymap)
            assertEquals(profile.copy(base = KeymapPreset.VS_CODE), pending().selectedProfile)
            assertEquals(action, pending().resolveBindings().owner(key))
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertEquals(original, pending())
            assertFalse(viewModel.state.value.hasUnsavedChanges)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            viewModel.dispatch(SettingsIntent.Apply)
            val saved = viewModel.state.value.keymap
            assertEquals(KeymapPreset.VS_CODE, saved.selectedProfile?.base)
            viewModel.dispatch(SettingsIntent.ResetShortcut(action))
            val defaults = KeymapSettings(preset = KeymapPreset.VS_CODE).resolveBindings()
            assertEquals(defaults.owner(key), pending().resolveBindings().owner(key))
            assertEquals(defaults.keys(action), pending().resolveBindings().keys(action))
            viewModel.dispatch(SettingsIntent.SetKeymapProfileBase("Work", KeymapPreset.CLASSIC))
            viewModel.dispatch(SettingsIntent.Cancel)
            assertEquals(profile.copy(base = KeymapPreset.VS_CODE), pending().selectedProfile)
            viewModel.dispose()
        }

    @Test
    fun renameIsOnePendingChangeAndCannotOverwriteAnInheritedPreset() =
        runTest {
            val profile = KeymapProfile(KeymapPreset.VS_CODE, mapOf(EditorActions.FIND to emptyList()))
            val parent = AllSettings.DEFAULT.keymap.addProfile("Laptop", profile)
            val original = AllSettings.DEFAULT.keymap.addProfile("Work", profile)
            coEvery { settingsService.getRawSettings(any()) } returns AllSettings.DEFAULT
            coEvery { settingsService.getRawSettings(SettingsScope.USER) } returns AllSettings(keymap = parent)
            coEvery { settingsService.getRawSettings(SettingsScope.WORKSPACE) } returns AllSettings(keymap = original)
            coEvery { settingsService.updateSettings(SettingsScope.WORKSPACE, any()) } returns Result.success(Unit)
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
            viewModel.dispatch(SettingsIntent.RenameKeymapProfile("Work", " laptop "))
            viewModel.dispatch(SettingsIntent.RenameKeymapProfile("Laptop", "Other"))
            assertFalse(viewModel.state.value.hasUnsavedChanges)
            assertFalse(viewModel.state.value.keymapHistory.canUndo)
            viewModel.dispatch(SettingsIntent.RenameKeymapProfile("Work", "Office"))
            val renamed = original.renameProfile("Work", "Office")
            assertEquals(original, viewModel.state.value.keymap)
            assertEquals(
                renamed,
                viewModel.state.value.pendingChanges
                    ?.keymap,
            )
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertFalse(viewModel.state.value.hasUnsavedChanges)
            assertEquals(original, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertEquals(renamed, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispatch(SettingsIntent.Apply)
            assertEquals(renamed, viewModel.state.value.keymap)
            viewModel.dispatch(SettingsIntent.RenameKeymapProfile("Office", "Travel"))
            viewModel.dispatch(SettingsIntent.Cancel)
            assertEquals(renamed, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispose()
        }

    @Test
    fun comparisonEditsStayPendingAndRejectOutdatedPreviews() =
        runTest {
            val profile = KeymapProfile(KeymapPreset.CLASSIC)
            val changed = profile.copy(shortcuts = mapOf(EditorActions.FIND to emptyList()))
            val original =
                AllSettings.DEFAULT.keymap
                    .addProfile("Desk", profile)
                    .addProfile("Work", profile)
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings(keymap = original)))
            viewModel.dispatch(SettingsIntent.CopyKeymapShortcuts("Desk", profile, changed))
            viewModel.dispatch(SettingsIntent.CopyKeymapShortcuts("Desk", profile, profile))
            viewModel.dispatch(SettingsIntent.CopyKeymapShortcuts("Desk", null, profile))
            val edited = original.copy(profiles = original.profiles + ("Desk" to changed))
            assertEquals(edited, viewModel.state.value.effectiveSettings.keymap)
            assertEquals(original, viewModel.state.value.keymap)
            viewModel.dispatch(SettingsIntent.UndoKeymap)
            assertFalse(viewModel.state.value.hasUnsavedChanges)
            viewModel.dispatch(SettingsIntent.RedoKeymap)
            assertEquals(edited, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispatch(SettingsIntent.Cancel)
            assertEquals(original, viewModel.state.value.effectiveSettings.keymap)
            viewModel.dispose()
        }

    @Test
    fun onlyTheLastHundredChangesCanBeUndone() =
        runTest {
            val viewModel = viewModelWith()
            viewModel.dispatch(SettingsIntent.LoadSettings(AllSettings()))
            viewModel.dispatch(SettingsIntent.SetKeymapPreset(KeymapPreset.CLASSIC))
            repeat(50) {
                viewModel.dispatch(SettingsIntent.SetKeymapPreset(KeymapPreset.VS_CODE))
                viewModel.dispatch(SettingsIntent.SetKeymapPreset(KeymapPreset.INTELLIJ))
            }
            repeat(100) { viewModel.dispatch(SettingsIntent.UndoKeymap) }
            assertFalse(viewModel.state.value.keymapHistory.canUndo)
            assertEquals(KeymapPreset.CLASSIC, viewModel.state.value.effectiveSettings.keymap.preset)
            repeat(100) { viewModel.dispatch(SettingsIntent.RedoKeymap) }
            assertFalse(viewModel.state.value.keymapHistory.canRedo)
            assertEquals(KeymapPreset.INTELLIJ, viewModel.state.value.effectiveSettings.keymap.preset)
            viewModel.dispose()
        }

    @Test
    fun loadingSettingsSeedsKeymapState() =
        runTest {
            val viewModel = SettingsViewModel(settingsService)
            val persisted =
                AllSettings(
                    keymap =
                        su.kidoz.jetaprog.settings.model.KeymapSettings(
                            customShortcuts =
                                mapOf("navigation.rename" to KeyboardShortcut(Key.F2, shift = true).toSpec()),
                        ),
                )

            viewModel.dispatch(SettingsIntent.LoadSettings(persisted))

            val state: SettingsState = viewModel.state.value
            assertEquals(
                persisted.keymap,
                state.keymap,
            )
            assertFalse(state.hasUnsavedChanges)
            viewModel.dispose()
        }
}
