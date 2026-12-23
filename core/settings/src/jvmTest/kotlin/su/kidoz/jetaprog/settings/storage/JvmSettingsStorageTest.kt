package su.kidoz.jetaprog.settings.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.settings.DefaultSettingsService
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings
import su.kidoz.jetaprog.settings.model.LanguagesSettings
import su.kidoz.jetaprog.settings.model.SettingField
import su.kidoz.jetaprog.settings.model.ShortcutSpec
import su.kidoz.jetaprog.settings.model.Theme
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmSettingsStorageTest {
    @Test
    fun interruptedSaveKeepsTheLastCompleteFile() =
        runTest {
            withIdeHome { home ->
                val file = home.resolve("settings.json").apply { writeText("original") }
                assertFailsWith<java.io.IOException> {
                    writeSettingsAtomically(file.toPath()) {
                        Files.writeString(it, "partial")
                        throw java.io.IOException("Simulated write failure")
                    }
                }
                assertEquals("original", file.readText())
                assertEquals(setOf(file), home.listFiles().orEmpty().toSet())
            }
        }

    @Test
    fun parallelUpdatesKeepAllOneHundredChangesAcrossWindows() =
        runTest {
            withIdeHome {
                val windows = List(2) { DefaultSettingsService(JvmSettingsStorage()).also { it.initialize() } }
                val names = List(100) { "item-$it" }
                coroutineScope {
                    names.forEachIndexed { index, name ->
                        launch(Dispatchers.Default) {
                            windows[index % windows.size]
                                .updatePlugins(SettingsScope.USER) {
                                    copy(disabledPlugins = disabledPlugins + name)
                                }.getOrThrow()
                        }
                    }
                }
                val saved = requireNotNull(JvmSettingsStorage().load(SettingsScope.USER).getOrThrow())
                assertEquals(names.toSet(), saved.plugins.disabledPlugins)
            }
        }

    @Test
    fun onlyUsersCanTrustPluginSources() =
        runTest {
            withIdeHome { home ->
                val project = home.resolve("project").apply { mkdir() }
                val storage = JvmSettingsStorage()
                assertTrue(File(storage.getPath(SettingsScope.USER)).startsWith(home))
                val service = DefaultSettingsService(storage)
                service.initialize(project.path)
                service
                    .updateSettings(SettingsScope.USER) {
                        copy(plugins = plugins.copy(trustedSources = setOf("user")))
                    }.getOrThrow()
                service
                    .updateSettings(SettingsScope.WORKSPACE) {
                        copy(plugins = plugins.copy(trustedSources = setOf("workspace")))
                    }.getOrThrow()
                assertEquals(setOf("user"), service.getCurrentSettings().plugins.trustedSources)
            }
        }

    @Test
    fun malformedSettingsSurviveUntilExplicitReset() =
        runTest {
            withIdeHome {
                val storage = JvmSettingsStorage()
                val scope = SettingsScope.IDE
                val file = File(storage.getPath(scope))
                file.parentFile.mkdirs()
                file.writeText("{broken")
                val service = DefaultSettingsService(storage)
                service.initialize()
                assertTrue(service.updateEditor(scope) { copy(tabSize = 8) }.isFailure)
                assertEquals("{broken", file.readText())
                service.resetToDefaults(scope, null).getOrThrow()
                assertFalse(file.exists())
                assertEquals(
                    "{broken",
                    file.parentFile
                        .listFiles()!!
                        .single { it.name.startsWith("settings.json.broken-") }
                        .readText(),
                )
                service.updateEditor(scope) { copy(tabSize = 8) }.getOrThrow()
            }
        }

    @Test
    fun windowsUpdateTheLatestVersionOfSharedSettings() =
        runTest {
            withIdeHome {
                val storage = JvmSettingsStorage()
                val scope = SettingsScope.IDE
                val windows = List(2) { DefaultSettingsService(JvmSettingsStorage()).also { it.initialize() } }
                windows.first().updateEditor(scope) { copy(tabSize = 8) }.getOrThrow()
                windows.last().updateEditor(scope) { copy(wordWrap = true) }.getOrThrow()
                val saved = requireNotNull(storage.load(scope).getOrThrow())
                assertTrue(saved.editor.wordWrap)
                assertEquals(8, saved.editor.tabSize)
            }
        }

    @Test
    fun settingsRoundTripThroughTheirJsonFiles() =
        runTest {
            withIdeHome { home ->
                val project = Files.createTempDirectory("jetaprog-project").toFile()
                val storage = JvmSettingsStorage()
                val settings =
                    AllSettings.DEFAULT.copy(
                        appearance =
                            AppearanceSettings(
                                theme = Theme.LIGHT,
                                fontFamily = "Iosevka",
                                fontLigatures = true,
                            ),
                        languages = LanguagesSettings(javaLevels = mapOf("api" to JavaLevelOverride(17, true))),
                        keymap =
                            KeymapSettings(
                                preset = KeymapPreset.VS_CODE,
                                activeProfile = "Laptop",
                                disabledActions = setOf("editor.find"),
                                profiles =
                                    mapOf(
                                        "Laptop" to KeymapProfile(KeymapPreset.INTELLIJ),
                                        "External" to KeymapProfile(KeymapPreset.CLASSIC),
                                    ),
                                additionalShortcuts =
                                    mapOf(
                                        "execution.run" to
                                            listOf(
                                                ShortcutSpec(75, ctrl = true, second = ShortcutSpec(82, ctrl = true)),
                                            ),
                                    ),
                                customShortcuts =
                                    mapOf(
                                        "execution.run" to ShortcutSpec(keyCode = 82, shift = true),
                                    ),
                            ),
                    )

                assertTrue(storage.save(SettingsScope.IDE, settings).isSuccess)
                assertEquals(settings, storage.load(SettingsScope.IDE).getOrThrow())
                assertTrue(File(home, "config/settings.json").isFile)

                assertTrue(storage.save(SettingsScope.WORKSPACE, settings, project.absolutePath).isSuccess)
                assertEquals(settings, storage.load(SettingsScope.WORKSPACE, project.absolutePath).getOrThrow())
                assertTrue(File(project, ".jetaprog/settings.json").isFile)
            }
        }

    @Test
    fun changingTheWorkspaceProfileBasePersistsOnlyTheNewLayout() =
        runTest {
            withIdeHome { home ->
                val project = home.resolve("project").apply { mkdir() }
                val storage = JvmSettingsStorage()
                val primary = ShortcutSpec(82, ctrl = true)
                val chord = ShortcutSpec(75, ctrl = true, second = primary)
                val keys = mapOf("execution.run" to listOf(primary, chord), "editor.find" to emptyList())
                val profile = KeymapProfile(KeymapPreset.INTELLIJ, keys)
                val local =
                    KeymapSettings(preset = KeymapPreset.CLASSIC, disabledActions = setOf("editor.replace"))
                        .addProfile("Travel", profile)
                        .addProfile("Work", profile)
                val workspace = local.changeProfileBase("Work", KeymapPreset.VS_CODE)
                storage.save(SettingsScope.WORKSPACE, AllSettings(keymap = workspace), project.path).getOrThrow()
                val loaded = JvmSettingsStorage().load(SettingsScope.WORKSPACE, project.path).getOrThrow()
                val saved = requireNotNull(loaded).keymap
                val changed = profile.copy(base = KeymapPreset.VS_CODE)
                assertEquals(local.copy(profiles = mapOf("Travel" to profile, "Work" to changed)), saved)
                assertEquals(local, local.changeProfileBase("Travel", KeymapPreset.VS_CODE))
                assertEquals(local, local.changeProfileBase("Missing", KeymapPreset.VS_CODE))
                assertEquals(local, saved.changeProfileBase("Work", KeymapPreset.INTELLIJ))
            }
        }

    @Test
    fun ideUserAndExplicitWorkspaceSizeSurviveRestartAndInherit() =
        runTest {
            withIdeHome { home ->
                val project = home.resolve("project").apply { mkdir() }

                suspend fun restart() =
                    DefaultSettingsService(JvmSettingsStorage()).also { it.initialize(project.path) }
                val service = restart()
                service.updateAppearance(SettingsScope.IDE) { copy(fontSize = 19) }.getOrThrow()
                assertEquals(19, restart().getCurrentSettings().appearance.fontSize)
                service.updateAppearance(SettingsScope.USER) { copy(fontSize = 18) }.getOrThrow()
                service.updateAppearance(SettingsScope.WORKSPACE) { copy(fontSize = 16) }.getOrThrow()
                service.updateAppearance(SettingsScope.WORKSPACE) { copy(fontSize = 14) }.getOrThrow()
                val reopened = restart()
                assertEquals(14, reopened.getCurrentSettings().appearance.fontSize)
                assertTrue(project.resolve(".jetaprog/settings.json").readText().contains("appearance.fontSize"))
                reopened
                    .updateSettings(
                        SettingsScope.WORKSPACE,
                    ) { SettingField.FONT_SIZE.inherit(this) }
                    .getOrThrow()
                assertEquals(18, restart().getCurrentSettings().appearance.fontSize)
            }
        }

    @Test
    fun aScopeWithoutAFileLoadsNothing() =
        runTest {
            withIdeHome {
                val storage = JvmSettingsStorage()

                assertFalse(storage.exists(SettingsScope.IDE))
                assertNull(storage.load(SettingsScope.IDE).getOrThrow())
            }
        }

    /** Isolate both IDE defaults and user settings, which use distinct home properties. */
    private suspend fun withIdeHome(block: suspend (home: File) -> Unit) {
        val home = Files.createTempDirectory("jetaprog-home").toFile()
        val previous = System.getProperty(HOME_PROPERTY)
        val previousUser = System.setProperty("user.home", home.absolutePath)
        System.setProperty(HOME_PROPERTY, home.absolutePath)
        try {
            block(home)
        } finally {
            System.setProperty("user.home", previousUser)
            if (previous == null) {
                System.clearProperty(HOME_PROPERTY)
            } else {
                System.setProperty(HOME_PROPERTY, previous)
            }
        }
    }

    private companion object {
        const val HOME_PROPERTY = "jetaprog.home"
    }
}
