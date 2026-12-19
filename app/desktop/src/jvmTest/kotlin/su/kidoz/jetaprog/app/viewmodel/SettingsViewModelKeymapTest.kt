package su.kidoz.jetaprog.app.viewmodel

import androidx.compose.ui.input.key.Key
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
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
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
            viewModel.dispatch(SettingsIntent.Cancel)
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
