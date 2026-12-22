package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingLayers
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.DotNetToolSettings
import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import su.kidoz.jetaprog.settings.model.SettingField
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import su.kidoz.jetaprog.settings.model.Theme
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Tests for the settings scope handling: switching scope must drop in-flight
 * edits (they belong to the scope being edited) and load the raw values of the
 * newly selected scope.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class SettingsViewModelScopeTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun switchingScopeDropsPendingEditsAndLoadsRawScopeValues() =
        runTest {
            val service = mockk<SettingsService>()
            coEvery { service.getRawSettings(any()) } returns null
            val workspaceRaw =
                AllSettings.DEFAULT.copy(appearance = AppearanceSettings.DEFAULT.copy(theme = Theme.SYSTEM))
            coEvery { service.getRawSettings(SettingsScope.WORKSPACE) } returns workspaceRaw
            val viewModel = SettingsViewModel(service)

            // Make an edit while in the default USER scope, then switch.
            viewModel.dispatch(SettingsIntent.SetTheme(Theme.LIGHT))
            viewModel.dispatch(SettingsIntent.SetScope(SettingsScope.WORKSPACE))

            val state = viewModel.state.first { it.activeScope == SettingsScope.WORKSPACE && !it.isLoading }
            assertEquals(SettingsScope.WORKSPACE, state.activeScope)
            assertNull(state.pendingChanges)
            assertFalse(state.hasUnsavedChanges)
            // The form now shows the raw values of the WORKSPACE scope.
            assertEquals(Theme.SYSTEM, state.appearance.theme)
        }

    @Test
    fun workspaceCanPinTheDefaultAndResumeInheritingUserFontSize() =
        runTest {
            val service = mockk<SettingsService>()
            coEvery { service.getRawSettings(any()) } returns null
            coEvery { service.getRawSettings(SettingsScope.USER) } returns
                AllSettings.DEFAULT.copy(appearance = AppearanceSettings.DEFAULT.copy(fontSize = 19))
            val viewModel = SettingsViewModel(service)

            fun shownSize() = SettingLayers(viewModel.state.value) {}.shown.appearance.fontSize
            viewModel.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
            viewModel.state.first { !it.isLoading }
            assertEquals(19, shownSize())
            val defaultSize = AppearanceSettings.DEFAULT.fontSize
            viewModel.perform(SettingsIntent.SetFontSize(defaultSize))
            assertEquals(defaultSize, shownSize())
            viewModel.perform(SettingsIntent.Inherit(SettingField.FONT_SIZE))
            assertEquals(19, shownSize())
            viewModel.dispose()
        }

    @Test
    fun autosaveTriggersRespectWorkspaceInheritanceAndCancel() =
        runTest {
            val service = mockk<SettingsService>()
            coEvery { service.getRawSettings(any()) } returns null
            val model = SettingsViewModel(service)

            fun shown() = SettingLayers(model.state.value) {}.shown.editor
            model.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
            model.state.first { !it.isLoading }
            val inherited = shown()
            model.perform(SettingsIntent.SetAutoSaveAfterEdit(false))
            model.perform(SettingsIntent.SetSaveOnFocusLoss(false))
            model.perform(SettingsIntent.SetAutoSaveOnIdle(true))
            model.perform(SettingsIntent.SetAutoSaveIdleSeconds(60))
            assertEquals(
                inherited.copy(
                    autoSaveAfterEdit = false,
                    saveOnFocusLoss = false,
                    autoSaveOnIdle = true,
                    autoSaveIdleSeconds = 60,
                ),
                shown(),
            )
            model.perform(SettingsIntent.Inherit(SettingField.AUTO_SAVE_IDLE_SECONDS))
            assertEquals(15, shown().autoSaveIdleSeconds)
            model.perform(SettingsIntent.Cancel)
            assertEquals(inherited, shown())
            model.dispose()
        }

    @Test
    fun editorFamilyAndLigaturesRespectScopeInheritanceAndCancel() =
        runTest {
            val service = mockk<SettingsService>()
            coEvery { service.getRawSettings(any()) } returns null
            val inherited = AppearanceSettings(fontFamily = "Iosevka", fontLigatures = true)
            coEvery { service.getRawSettings(SettingsScope.USER) } returns
                AllSettings.DEFAULT.copy(appearance = inherited)
            val viewModel = SettingsViewModel(service)

            fun shown() = SettingLayers(viewModel.state.value) {}.shown.appearance
            viewModel.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
            viewModel.state.first { !it.isLoading }
            assertEquals(inherited, shown())
            viewModel.perform(SettingsIntent.SetFontFamily("Fira Code"))
            viewModel.perform(SettingsIntent.SetFontLigatures(false))
            assertEquals("Fira Code", shown().fontFamily)
            assertFalse(shown().fontLigatures)
            viewModel.perform(SettingsIntent.Inherit(SettingField.FONT_LIGATURES))
            assertEquals(inherited.copy(fontFamily = "Fira Code"), shown())
            viewModel.perform(SettingsIntent.Cancel)
            assertEquals(inherited, shown())
            viewModel.dispose()
        }

    @Test
    fun terminalShortcutOpensUserSettingsAndRejectsAnInvalidProfile() =
        runTest {
            val service = mockk<SettingsService>()
            coEvery { service.getRawSettings(any()) } returns null
            coEvery { service.updateSettings(SettingsScope.USER, any()) } returns Result.success(Unit)
            val model = SettingsViewModel(service)
            model.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
            val profile = TerminalProfile("test", "Test", "cmd.exe")
            val settings = TerminalSettings(profile.id, listOf(profile))
            model.perform(SettingsIntent.SetTerminal(settings))
            assertNull(model.state.value.pendingChanges)
            model.perform(SettingsIntent.ShowTerminal)
            val state = model.state.value
            assertEquals(SettingsScope.USER, state.activeScope)
            assertEquals("Terminal", state.selectedSubItem)
            model.perform(SettingsIntent.SetTerminal(settings.withProfile(profile.copy(environment = "missing"))))
            model.perform(SettingsIntent.Apply)
            assertEquals(TerminalSettings(), model.state.value.tools.terminal)
            model.perform(SettingsIntent.SetTerminal(settings))
            model.perform(SettingsIntent.Apply)
            assertEquals(settings, model.state.value.tools.terminal)
            model.dispose()
        }

    @Test
    fun dotNetPathsRespectApplyCancelAndScope() =
        runTest {
            val service = mockk<SettingsService>()
            coEvery { service.getRawSettings(any()) } returns null
            coEvery { service.updateSettings(SettingsScope.USER, any()) } returns Result.success(Unit)
            val model = SettingsViewModel(service)
            model.perform(SettingsIntent.Show)
            val paths = DotNetToolSettings(cli = java.io.File("local tools/dotnet").absolutePath)
            model.perform(SettingsIntent.SetDotNetTools(paths))
            model.perform(SettingsIntent.Apply)
            assertEquals(paths, model.state.value.languages.dotNet)
            model.perform(SettingsIntent.SetDotNetTools(DotNetToolSettings()))
            model.perform(SettingsIntent.Cancel)
            assertEquals(paths, model.state.value.effectiveSettings.languages.dotNet)
            model.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
            model.perform(SettingsIntent.SetDotNetTools(paths))
            assertNull(model.state.value.pendingChanges)
            model.dispose()
        }

    @Test
    fun javaLevelChangesRespectApplyAndCancel() =
        runTest {
            val service = mockk<SettingsService>()
            coEvery { service.getRawSettings(any()) } returns null
            coEvery { service.getRawSettings(SettingsScope.WORKSPACE) } returns AllSettings.DEFAULT
            coEvery { service.updateSettings(SettingsScope.WORKSPACE, any()) } returns Result.success(Unit)
            val viewModel = SettingsViewModel(service)
            viewModel.perform(SettingsIntent.ShowJavaLevels)
            viewModel.state.first { !it.isLoading }
            assertEquals("Java", viewModel.state.value.selectedSubItem)
            val explicit = JavaLevelOverride(17, true)
            viewModel.perform(SettingsIntent.SetJavaLevel("lib", explicit))
            viewModel.perform(SettingsIntent.Apply)
            assertEquals(explicit, viewModel.state.value.languages.javaLevels["lib"])
            viewModel.perform(SettingsIntent.SetJavaLevel("lib", null))
            assertNull(viewModel.state.value.effectiveSettings.languages.javaLevels["lib"])
            viewModel.perform(SettingsIntent.Cancel)
            assertEquals(explicit, viewModel.state.value.effectiveSettings.languages.javaLevels["lib"])
            viewModel.dispose()
        }

    @Test
    fun openingTheDialogLoadsRawUserScopeValues() =
        runTest {
            val service = mockk<SettingsService>()
            coEvery { service.getRawSettings(any()) } returns null
            val userRaw =
                AllSettings.DEFAULT.copy(appearance = AppearanceSettings.DEFAULT.copy(fontSize = 15))
            coEvery { service.getRawSettings(SettingsScope.USER) } returns userRaw
            val viewModel = SettingsViewModel(service)

            viewModel.dispatch(SettingsIntent.Show)

            val state = viewModel.state.first { !it.isLoading }
            assertEquals(15, state.appearance.fontSize)
        }
}
