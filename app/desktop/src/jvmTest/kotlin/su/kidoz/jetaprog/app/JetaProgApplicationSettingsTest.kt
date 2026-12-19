package su.kidoz.jetaprog.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.mcp.registerIdeTools
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.welcome.WelcomeIntent
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.McpServerConfig
import su.kidoz.jetaprog.settings.model.Theme
import su.kidoz.jetaprog.settings.model.ToolsSettings
import su.kidoz.jetaprog.settings.storage.SettingsStorage
import su.kidoz.jetaprog.settings.window.WindowStateStore
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    fun missingProjectReturnsToWelcomeWithoutCreatingTheFolder() =
        runTest {
            val root = Files.createTempDirectory("jetaprog-missing").toFile()
            val path = root.resolve("missing")
            val app =
                JetaProgApplication(
                    settingsStorage = InMemorySettingsStorage(),
                    windowStateStore = WindowStateStore(root.resolve("window-state.json")),
                )
            try {
                app.openProject(path.absolutePath)
                val attempt = assertNotNull(app.welcomeViewModel.state.value.opening)
                assertEquals(path.absolutePath, attempt.path)
                assertNotNull(attempt.failure)
                assertNull(app.session.value)
                assertFalse(path.exists())
                app.welcomeViewModel.perform(WelcomeIntent.OpeningChanged(null))
                assertNull(app.welcomeViewModel.state.value.opening)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun closingAProjectReleasesItsHandlersEvenIfTheServerNeverStarted() =
        runTest {
            val app = JetaProgApplication(settingsStorage = InMemorySettingsStorage())
            try {
                val server = app.mcpServer
                registerIdeTools(server, app.fileSystem, currentSession = { null })
                assertTrue(server.tools.list().isNotEmpty())
                assertTrue(server.resources.list().isNotEmpty())
                assertTrue(server.prompts.list().isNotEmpty())

                app.closeProject()

                assertTrue(server.tools.list().isEmpty())
                assertTrue(server.resources.list().isEmpty())
                assertTrue(server.prompts.list().isEmpty())
            } finally {
                app.shutdown()
            }
        }

    @Test
    fun savedMcpPolicyAndApprovalsFollowTheOpenCheckout() =
        runBlocking {
            val root = Files.createTempDirectory("mcp-scopes").toRealPath().toFile()
            val storage = InMemorySettingsStorage()
            val server = McpServerConfig(name = "local", command = "helper", args = listOf("two words"))
            val tools = ToolsSettings(mcpServers = mapOf("local" to server), disabledMcpEntries = setOf("debug"))
            storage.documents[USER] = AllSettings.DEFAULT.copy(tools = tools)
            storage.documents["workspace:${root.path}"] =
                AllSettings.DEFAULT.copy(tools = ToolsSettings(compactMcp = true))
            val app = JetaProgApplication(settingsStorage = storage, mcpPort = 0)
            try {
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val vm = app.settingsViewModel
                vm.perform(SettingsIntent.Show)
                assertEquals("Needs approval", vm.state.value.mcpStatus["local"])
                assertTrue(session.mcpConnections.resolve(false).isEmpty())
                vm.perform(SettingsIntent.TrustMcp("local", server, true))
                assertEquals(
                    "local",
                    session.mcpConnections
                        .resolve(false)
                        .single()
                        .name,
                )
                assertNull(app.mcpServer.tools.get("inspect"))
                vm.perform(SettingsIntent.CompactMcp(true))
                vm.perform(SettingsIntent.Apply)
                assertNotNull(app.mcpServer.tools.get("inspect"))
                assertTrue(requireNotNull(storage.documents[USER]).tools.compactMcp)
                vm.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
                vm.perform(SettingsIntent.RestrictMcp(setOf("write_file", "jetaprog://editor/active")))
                vm.perform(SettingsIntent.Apply)
                assertNull(app.mcpServer.tools.get("debug"))
                assertNull(app.mcpServer.tools.get("write_file"))
                assertNull(app.mcpServer.resources.get("jetaprog://editor/active"))
                assertNotNull(app.mcpServer.tools.get("read_file"))
                app.closeProject()
                app.openProject(root.path)
                val reopened = assertNotNull(app.session.value)
                assertTrue(reopened.mcpConnections.resolve(false).isEmpty())
                assertNotNull(app.mcpServer.tools.get("inspect"))
                assertNull(app.mcpServer.tools.get("write_file"))
            } finally {
                app.shutdown()
                root.deleteRecursively()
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
