package su.kidoz.jetaprog.settings

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.DotNetToolSettings
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.model.SettingField
import su.kidoz.jetaprog.settings.model.ShortcutSpec
import su.kidoz.jetaprog.settings.model.TerminalOptions
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import su.kidoz.jetaprog.settings.model.TerminalTabTitle
import su.kidoz.jetaprog.settings.model.Theme
import su.kidoz.jetaprog.settings.schema.SettingsSchemaGenerator
import su.kidoz.jetaprog.settings.storage.SettingsStorage
import su.kidoz.jetaprog.settings.validation.SettingsValidationRegistry
import su.kidoz.jetaprog.settings.validation.ValidationSeverity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DefaultSettingsServiceTest {
    @Test
    fun terminalProfilesAreUserOnlyAndSurviveReload() =
        runTest {
            val service = DefaultSettingsService(InMemorySettingsStorage())
            service.initialize(PROJECT)
            val profile = TerminalProfile("test", "Test", "cmd.exe", "/d", "src", "A=b=c")
            val options = TerminalOptions(tabTitle = TerminalTabTitle.RUNNING_PROGRAM, avoidDaemons = true)
            val saved = TerminalSettings(profile.id, listOf(profile), useConPty = false, options = options)
            service.updateTools(SettingsScope.USER) { copy(terminal = saved) }.getOrThrow()
            service
                .updateTools(SettingsScope.WORKSPACE) {
                    copy(terminal = saved.withProfile(profile.copy(executable = "other")))
                }.getOrThrow()
            service.reload().getOrThrow()
            val tools = service.getCurrentSettings().tools
            assertEquals(saved, tools.terminal)
            service.resetToDefaults(SettingsScope.USER, SettingsCategory.TOOLS).getOrThrow()
            assertEquals(TerminalSettings(), service.getCurrentSettings().tools.terminal)
        }

    @Test
    fun performanceValidationUsesTheSchemaLimits() {
        val registry = SettingsValidationRegistry()
        val path = SettingField.INDEX_HEAP.path
        val schema = requireNotNull(SettingsSchemaGenerator.getField(path))
        assertEquals(50.0, schema.minimum)
        assertEquals(95.0, schema.maximum)
        assertEquals(ValidationSeverity.ERROR, registry.validate(path, "49").severity)
        assertEquals(ValidationSeverity.OK, registry.validate(path, "95").severity)
        assertEquals(ValidationSeverity.OK, registry.validate(SettingField.PLUGIN_IDLE.path, "0").severity)
        assertEquals(ValidationSeverity.ERROR, registry.validate(SettingField.AUTOMATIC_UNLOADING.path, "0").severity)
    }

    @Test
    fun performanceOverridesCanPinDefaultsAndInheritUnrelatedTimeouts() =
        runTest {
            val service = DefaultSettingsService(InMemorySettingsStorage())
            service.initialize(PROJECT)
            val user = PerformanceSettings(indexHeapPercent = 65, pluginIdleSeconds = 0)
            service.updateSettings(SettingsScope.USER) { copy(performance = user) }.getOrThrow()
            service
                .updateSettings(SettingsScope.WORKSPACE) {
                    SettingField.INDEX_HEAP.pin(copy(performance = PerformanceSettings(gradleIdleMinutes = 10)))
                }.getOrThrow()
            service.reload().getOrThrow()
            assertEquals(
                user.copy(indexHeapPercent = 80, gradleIdleMinutes = 10),
                service.getCurrentSettings().performance,
            )
            service.resetToDefaults(SettingsScope.WORKSPACE, SettingsCategory.PERFORMANCE).getOrThrow()
            assertEquals(user, service.getCurrentSettings().performance)
        }

    @Test
    fun invalidPerformanceValuesFallBackIndependently() =
        runTest {
            val service = DefaultSettingsService(InMemorySettingsStorage())
            service.initialize(PROJECT)
            service
                .updateSettings(SettingsScope.USER) {
                    copy(
                        performance =
                            PerformanceSettings(
                                pluginIdleSeconds = -1,
                                gradleIdleMinutes = 0,
                                indexHeapPercent = 101,
                            ),
                    )
                }.getOrThrow()
            assertEquals(PerformanceSettings(gradleIdleMinutes = 0), service.getCurrentSettings().performance)
        }

    @Test
    fun onlyUserSettingsCanSelectDotNetExecutables() =
        runTest {
            val service = DefaultSettingsService(InMemorySettingsStorage())
            service.initialize(PROJECT)
            val chosen = DotNetToolSettings("/sdk/dotnet", "/bin/roslyn", "/bin/debugger")
            service.updateLanguages(SettingsScope.USER) { copy(dotNet = chosen) }.getOrThrow()
            service
                .updateLanguages(
                    SettingsScope.WORKSPACE,
                ) { copy(dotNet = chosen.copy(cli = "/project/malicious")) }
                .getOrThrow()
            service.reload().getOrThrow()
            assertEquals(chosen, service.getCurrentSettings().languages.dotNet)
            service.resetToDefaults(SettingsScope.USER, SettingsCategory.LANGUAGES).getOrThrow()
            assertEquals(DotNetToolSettings(), service.getCurrentSettings().languages.dotNet)
        }

    @Test
    fun initializeExposesTheStoredUserSettings() =
        runTest {
            val storage = InMemorySettingsStorage()
            storage.store(SettingsScope.USER, appearance = AppearanceSettings(theme = Theme.LIGHT))
            val service = DefaultSettingsService(storage)

            service.initialize()

            assertEquals(Theme.LIGHT, service.getCurrentSettings().appearance.theme)
            assertEquals(Theme.LIGHT, service.getRawSettings(SettingsScope.USER)?.appearance?.theme)
        }

    @Test
    fun openingAProjectLayersItsSettingsOverTheUsers() =
        runTest {
            val storage = InMemorySettingsStorage()
            storage.store(SettingsScope.USER, appearance = AppearanceSettings(theme = Theme.LIGHT, fontSize = 15))
            storage.store(
                SettingsScope.WORKSPACE,
                projectPath = PROJECT,
                appearance = AppearanceSettings(theme = Theme.SYSTEM),
            )
            val service = DefaultSettingsService(storage)

            service.initialize(PROJECT)

            val appearance = service.getCurrentSettings().appearance
            assertEquals(Theme.SYSTEM, appearance.theme)
            assertEquals(15, appearance.fontSize)
        }

    @Test
    fun workspaceShortcutsOverrideTheUsersOnlyForTheSameAction() =
        runTest {
            val goToDeclaration = ShortcutSpec(keyCode = 71, ctrl = true)
            val run = ShortcutSpec(keyCode = 82, ctrl = true)
            val projectRun = ShortcutSpec(keyCode = 82, shift = true)
            val storage = InMemorySettingsStorage()
            storage.store(
                scope = SettingsScope.USER,
                keymap =
                    KeymapSettings(
                        customShortcuts = mapOf(GOTO_DECLARATION to goToDeclaration, RUN to run),
                        preset = KeymapPreset.VS_CODE,
                    ),
            )
            storage.store(
                scope = SettingsScope.WORKSPACE,
                projectPath = PROJECT,
                keymap = KeymapSettings(customShortcuts = mapOf(RUN to projectRun)),
            )
            val service = DefaultSettingsService(storage)

            service.initialize(PROJECT)

            assertEquals(KeymapPreset.VS_CODE, service.getCurrentSettings().keymap.preset)
            assertEquals(
                mapOf(GOTO_DECLARATION to goToDeclaration, RUN to projectRun),
                service.getCurrentSettings().keymap.customShortcuts,
            )
        }

    @Test
    fun workspaceUnassignmentSurvivesReloadAndResetRestoresInheritedKeys() =
        runTest {
            val keys = listOf(ShortcutSpec(82, ctrl = true), ShortcutSpec(82, alt = true))
            val profile = KeymapProfile(KeymapPreset.INTELLIJ, mapOf(RUN to keys))
            val user = KeymapSettings.DEFAULT.addProfile("Work", profile)
            val service = DefaultSettingsService(InMemorySettingsStorage())
            service.initialize(PROJECT)
            service.updateSettings(SettingsScope.USER) { copy(keymap = user) }.getOrThrow()
            service.updateSettings(SettingsScope.WORKSPACE) { copy(keymap = keymap.unassign(RUN)) }.getOrThrow()
            service.reload().getOrThrow()
            assertEquals(
                emptyList(),
                service
                    .getCurrentSettings()
                    .keymap
                    .snapshot()
                    .shortcuts[RUN],
            )
            assertEquals(user, service.getRawSettings(SettingsScope.USER)?.keymap)

            service
                .updateSettings(SettingsScope.WORKSPACE) {
                    copy(keymap = keymap.withShortcuts(RUN, emptyList()))
                }.getOrThrow()
            service.reload().getOrThrow()
            assertEquals(profile, service.getCurrentSettings().keymap.snapshot())
        }

    @Test
    fun resetAllWorkspaceOverridesRestoresInheritedProfileAndPreservesLocalPresets() =
        runTest {
            val keys = listOf(ShortcutSpec(82, ctrl = true), ShortcutSpec(82, alt = true))
            val profile = KeymapProfile(KeymapPreset.INTELLIJ, mapOf(RUN to keys))
            val user = KeymapSettings.DEFAULT.addProfile("Work", profile)
            val local = KeymapSettings(profiles = mapOf("Local" to profile))
            val workspace = local.unassign(RUN).withShortcuts(GOTO_DECLARATION, keys)
            val service = DefaultSettingsService(InMemorySettingsStorage())
            service.initialize(PROJECT)
            service.updateSettings(SettingsScope.USER) { copy(keymap = user) }.getOrThrow()
            service.updateSettings(SettingsScope.WORKSPACE) { copy(keymap = workspace) }.getOrThrow()
            service.updateSettings(SettingsScope.WORKSPACE) { copy(keymap = keymap.resetAllShortcuts()) }.getOrThrow()
            service.reload().getOrThrow()
            assertEquals(local, service.getRawSettings(SettingsScope.WORKSPACE)?.keymap)
            assertEquals(user, service.getRawSettings(SettingsScope.USER)?.keymap)
            assertEquals(profile, service.getCurrentSettings().keymap.selectedProfile)
        }

    @Test
    fun renamingPreservesPresetOrderAndWorkspaceBindingsAfterReload() =
        runTest {
            val first = ShortcutSpec(82, ctrl = true)
            val chord = first.copy(second = ShortcutSpec(69))
            val profile =
                KeymapProfile(
                    KeymapPreset.VS_CODE,
                    mapOf(
                        RUN to listOf(first, chord),
                        GOTO_DECLARATION to emptyList(),
                    ),
                )
            val user = KeymapSettings.DEFAULT.addProfile("Home", profile)
            val local =
                KeymapSettings(
                    profiles = mapOf("Work" to profile, "Other" to KeymapProfile(KeymapPreset.CLASSIC)),
                    activeProfile = "Work",
                    disabledActions = setOf(RUN),
                )
            for (invalid in listOf(" ", "Other", " oTHER ", "VS code", "IntelliJ IDEA", "JetaProg Classic", "a\tb")) {
                assertEquals(local, local.renameProfile("Work", invalid))
            }
            assertEquals(local, local.renameProfile("Missing", "Fresh"))
            assertEquals("Work", local.renameProfile("Other", "Spare").activeProfile)
            val service = DefaultSettingsService(InMemorySettingsStorage())
            service.initialize(PROJECT)
            service.updateSettings(SettingsScope.USER) { copy(keymap = user) }.getOrThrow()
            service.updateSettings(SettingsScope.WORKSPACE) { copy(keymap = local) }.getOrThrow()
            service
                .updateSettings(SettingsScope.WORKSPACE) {
                    copy(keymap = keymap.renameProfile("Work", "  WORK  "))
                }.getOrThrow()
            service.reload().getOrThrow()
            val saved = requireNotNull(service.getRawSettings(SettingsScope.WORKSPACE)).keymap
            assertEquals(listOf("WORK", "Other"), saved.profiles.keys.toList())
            assertEquals(local.disabledActions, saved.disabledActions)
            assertEquals("WORK", service.getCurrentSettings().keymap.activeProfile)
            assertEquals(profile, service.getCurrentSettings().keymap.selectedProfile)
            assertEquals(user, service.getRawSettings(SettingsScope.USER)?.keymap)
        }

    @Test
    fun leavingTheProjectDropsTheWorkspaceLayer() =
        runTest {
            val storage = InMemorySettingsStorage()
            storage.store(SettingsScope.USER, appearance = AppearanceSettings(theme = Theme.LIGHT))
            storage.store(
                SettingsScope.WORKSPACE,
                projectPath = PROJECT,
                appearance = AppearanceSettings(theme = Theme.SYSTEM),
            )
            val service = DefaultSettingsService(storage)
            service.initialize(PROJECT)

            service.initialize()

            assertNull(service.getRawSettings(SettingsScope.WORKSPACE))
            assertEquals(Theme.LIGHT, service.getCurrentSettings().appearance.theme)
        }

    @Test
    fun ideDefaultsAndExplicitWorkspaceValuesSurviveReload() =
        runTest {
            val storage = InMemorySettingsStorage()
            val service = DefaultSettingsService(storage)
            service.initialize(PROJECT)
            service.updateAppearance(SettingsScope.IDE) { copy(fontSize = 19) }.getOrThrow()
            service.reload().getOrThrow()
            assertEquals(19, service.getCurrentSettings().appearance.fontSize)
            assertEquals(19, service.getRawSettings(SettingsScope.IDE)?.appearance?.fontSize)
            service.updateAppearance(SettingsScope.USER) { copy(fontSize = 18) }.getOrThrow()
            service.updateAppearance(SettingsScope.WORKSPACE) { copy(fontSize = 16) }.getOrThrow()
            service.updateAppearance(SettingsScope.WORKSPACE) { copy(fontSize = 14) }.getOrThrow()
            service.reload().getOrThrow()
            assertEquals(14, service.getCurrentSettings().appearance.fontSize)
            service.resetToDefaults(SettingsScope.WORKSPACE, SettingsCategory.APPEARANCE).getOrThrow()
            assertEquals(18, service.getCurrentSettings().appearance.fontSize)
        }

    private companion object {
        const val PROJECT = "/work/project"
        const val GOTO_DECLARATION = "navigation.gotoDeclaration"
        const val RUN = "execution.run"
    }
}

/** Keeps one settings document per scope (and per project) in memory. */
private class InMemorySettingsStorage : SettingsStorage {
    val documents = mutableMapOf<String, AllSettings>()

    override suspend fun load(
        scope: SettingsScope,
        projectPath: String?,
    ): Result<AllSettings?> = Result.success(documents[key(scope, projectPath)])

    override suspend fun save(
        scope: SettingsScope,
        settings: AllSettings,
        projectPath: String?,
    ): Result<Unit> {
        documents[key(scope, projectPath)] = settings
        return Result.success(Unit)
    }

    override suspend fun exists(
        scope: SettingsScope,
        projectPath: String?,
    ): Boolean = key(scope, projectPath) in documents

    override suspend fun delete(
        scope: SettingsScope,
        projectPath: String?,
    ): Result<Unit> {
        documents.remove(key(scope, projectPath))
        return Result.success(Unit)
    }

    override fun getPath(
        scope: SettingsScope,
        projectPath: String?,
    ): String = key(scope, projectPath)

    /** Stores [appearance] and [keymap] on top of the defaults under [scope]. */
    fun store(
        scope: SettingsScope,
        projectPath: String? = null,
        appearance: AppearanceSettings = AppearanceSettings.DEFAULT,
        keymap: KeymapSettings = KeymapSettings.DEFAULT,
    ) {
        documents[key(scope, projectPath)] = AllSettings.DEFAULT.copy(appearance = appearance, keymap = keymap)
    }

    private fun key(
        scope: SettingsScope,
        projectPath: String?,
    ): String =
        when (scope) {
            SettingsScope.IDE -> "ide"
            SettingsScope.USER -> "user"
            SettingsScope.WORKSPACE -> "workspace:${requireNotNull(projectPath)}"
        }
}
