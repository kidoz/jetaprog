package su.kidoz.jetaprog.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.Theme
import su.kidoz.jetaprog.settings.storage.SettingsStorage
import su.kidoz.jetaprog.settings.window.WindowStateStore
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Stored settings must be in effect before the first frame is drawn: the theme picks the
 * palette there, so loading them later would flash the default theme first.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JetaProgApplicationSettingsTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun storedSettingsAreInEffectAsSoonAsTheApplicationExists() =
        runTest {
            val storage = InMemorySettingsStorage()
            storage.documents[USER] = AllSettings.DEFAULT.copy(appearance = AppearanceSettings(theme = Theme.LIGHT))
            val storeFile = Files.createTempDirectory("jetaprog-window").resolve("window-state.json").toFile()
            val app =
                JetaProgApplication(
                    settingsStorage = storage,
                    windowStateStore = WindowStateStore(storeFile),
                )

            try {
                // Read without suspending, the way the first frame does.
                assertEquals(Theme.LIGHT, app.currentAppearance.theme)
                assertEquals(Theme.LIGHT, app.appearanceSettings.first().theme)
            } finally {
                app.shutdown()
            }
        }

    private companion object {
        const val USER = "user"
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
