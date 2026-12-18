package su.kidoz.jetaprog.app

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.plugin.createSolution
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SessionFeaturesTest {
    @Test
    fun solutionOpeningStatusAndStoppingLeaveUnusedFeaturesCold() =
        withProject({ createSolution(it) }) { session, _ ->
            session.configurationViewModel.perform(ConfigurationIntent.Stop)
            assertFalse(session.currentBuild().isRunning)
            assertFalse(session.currentDebug().hasSession)
            assertTrue(
                session.pluginReports
                    .first()
                    .loadedFeatures
                    .isEmpty(),
            )
            assertTrue(session.searchIndexedSymbols("", 10).isEmpty())
            assertNull(session.debugger.current.value)
            assertNull(session.buildPanel.current.value)
            assertNull(session.gradleSync.current.value)
            assertNull(session.tests.current.value)
            assertNull(session.packages.current.value)
            assertFalse(session.workspaceIndex.started)
            assertFalse(session.kotlinIndex.started)
            assertSame(session.testExplorer, session.tests.current.value)
            assertNull(session.packages.current.value)
            assertSame(session.nuGet, session.packages.current.value)
        }

    @Test
    fun firstSearchIncludesPreviouslyUnopenedFilesAndLocalStructureSkipsWorkspaceScan() =
        withProject({ root ->
            root.resolve("Widget.kt").writeText("class WidgetFactory")
            root.resolve("Widget.java").writeText("public class WidgetService {}")
            root
        }) { session, root ->
            assertFalse(session.workspaceIndex.started)
            assertFalse(session.kotlinIndex.started)
            val structure = session.navigationService.getFileStructure(root.resolve("Widget.java").path)
            assertTrue(structure.any { it.target.name == "WidgetService" })
            assertFalse(session.workspaceIndex.started)
            val results =
                kotlinx.coroutines.coroutineScope {
                    List(2) { async { session.searchIndexedSymbols("Widget", 20) } }.awaitAll()
                }
            for (matches in results) {
                assertEquals(setOf("WidgetService", "WidgetFactory"), matches.map { it.name }.toSet())
            }
            assertTrue(session.workspaceIndex.started)
            assertTrue(session.kotlinIndex.started)
            assertEquals(listOf("Workspace index", "Kotlin index"), session.loadedFeatures())
        }

    @Test
    fun buildMetadataDoesNotRequireTaskDiscoveryOrImport() =
        withProject({ root ->
            root.resolve("settings.gradle").writeText("rootProject.name = 'sample'")
            root
        }) { session, root ->
            assertEquals(root.path, session.currentBuild().project?.rootPath)
            assertNull(session.buildPanel.current.value)
            assertNull(session.gradleSync.current.value)
            session.requestGradle()
            withTimeout(5000) { session.gradleSync.current.first { it != null } }
            assertSame(session.gradleViewModel, session.buildPanel.current.value)
            assertSame(session.gradleImportCoordinator, session.gradleSync.current.value)
        }

    @Test
    fun savedBreakpointsAreReadyBeforeTheFirstToggle() =
        withProject({ root ->
            root.resolve(".jetaprog").mkdir()
            root.resolve(".jetaprog/debug-prefs.json").writeText(
                """{"breakpoints":[{"file":"main.py","line":2}]}""",
            )
            root
        }) { session, _ ->
            val debugger = assertNotNull(session.debugger.current.value)
            val state = debugger.perform(DebugIntent.ToggleBreakpoint("main.py", 3))
            assertEquals(setOf(2, 3), state.breakpoints.map { it.line }.toSet())
        }

    private fun withProject(
        prepare: (File) -> File,
        verify: suspend (ProjectSession, File) -> Unit,
    ) = runBlocking {
        val root = Files.createTempDirectory("session-features").toRealPath().toFile()
        val app = JetaProgApplication(mcpPort = 0)
        try {
            app.openProject(prepare(root).path)
            verify(assertNotNull(app.session.value), root)
        } finally {
            app.shutdown()
            root.deleteRecursively()
        }
    }
}
