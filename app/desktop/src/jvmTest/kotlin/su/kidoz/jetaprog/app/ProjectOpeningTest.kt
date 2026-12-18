package su.kidoz.jetaprog.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpeningStage
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectOpeningTest {
    @Test
    fun occupiedMcpPortLeavesTheProjectUsableAndRetryBindsAnAvailablePort() =
        runBlocking {
            val port = McpServerConfig().transports.sse.port
            val listener =
                try {
                    ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))
                } catch (_: BindException) {
                    // Another local service already supplies the conflict.
                    null
                }
            listener.use {
                val root = Files.createTempDirectory("jetaprog-busy-port").toRealPath().toFile()
                val app = JetaProgApplication()
                try {
                    app.openProject(root.path)
                    assertNotNull(app.session.value)
                    assertNull(app.welcomeViewModel.state.value.opening)
                    assertFalse(app.mcpServer.running)
                    assertNull(app.mcpServer.endpoint)
                    assertTrue(
                        app.notificationCenter.notifications.value.any {
                            it.title == "MCP integration unavailable" && it.message?.contains(port.toString()) == true
                        },
                    )
                    app.settingsViewModel.perform(SettingsIntent.RetryMcp)
                    assertTrue(app.mcpServer.running)
                    val bound = java.net.URI(assertNotNull(app.mcpServer.endpoint))
                    assertTrue(bound.port > 0 && bound.port != port)
                    assertTrue(
                        app.settingsViewModel.state.value.mcpEndpoint
                            .contains(bound.toString()),
                    )
                    app.closeProject()
                    assertNull(app.session.value)
                    assertTrue(
                        app.mcpServer.tools
                            .list()
                            .isEmpty(),
                    )
                } finally {
                    app.shutdown()
                    root.deleteRecursively()
                }
            }
        }

    @Test
    fun restoresTheWorkspaceBeforePublishingTheProject() =
        runBlocking {
            val root = Files.createTempDirectory("jetaprog-opening").toRealPath().toFile()
            root.resolve("notes.txt").writeText("Saved text")
            root.resolve(".jetaprog").mkdir()
            root.resolve(".jetaprog/workspace.json").writeText(
                """{"openTabs":[{"filePath":"notes.txt"}],"activeTabIndex":0}""",
            )
            val app = JetaProgApplication()
            val stages = mutableListOf<ProjectOpeningStage>()
            val observer =
                launch(Dispatchers.Unconfined) {
                    app.welcomeViewModel.state.collect { state ->
                        state.opening?.let { stages.add(it.stage) }
                    }
                }
            val firstEditor =
                async(Dispatchers.Unconfined) {
                    val session = app.session.filterNotNull().first()
                    session.editorViewModel.state.value
                }
            try {
                app.openProject(root.path)
                assertNotNull(app.session.value)
                assertEquals("notes.txt", firstEditor.await().activeTab?.name)
                assertTrue(ProjectOpeningStage.LOADING_PLUGINS in stages)
                assertTrue(ProjectOpeningStage.RESTORING_WORKSPACE in stages)
                assertNull(app.welcomeViewModel.state.value.opening)
                app.closeProject()
                assertNull(app.session.value)
                assertEquals(emptyList(), app.mcpServer.tools.list())
            } finally {
                firstEditor.cancel()
                observer.cancelAndJoin()
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
