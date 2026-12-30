package su.kidoz.jetaprog.app

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.ui.welcome.WelcomeIntent
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.settings.recent.RecentProjectsService
import java.net.URI
import java.nio.file.FileSystemException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProjectWindowsTest {
    @Test
    fun explicitStartupOpensOneProjectAndIgnoresUnrelatedArguments() =
        runBlocking {
            val root = Files.createTempDirectory("project with spaces").toRealPath().toFile()
            val flag = "--open-project"
            val path = startupProject(arrayOf(flag, root.resolve(".").path))
            val windows = ProjectWindows(path)
            val window = windows.open.single()
            try {
                assertNull(startupProject(emptyArray()))
                assertNull(startupProject(arrayOf("--mcp-stdio", root.path)))
                assertNull(startupProject(arrayOf(root.path)))
                assertFailsWith<IllegalArgumentException> { startupProject(arrayOf(flag)) }
                assertFailsWith<IllegalArgumentException> { startupProject(arrayOf(flag, "")) }
                assertFailsWith<IllegalArgumentException> {
                    startupProject(
                        arrayOf(flag, root.resolve("missing").path),
                    )
                }
                window.initialize()
                assertEquals(
                    root.path,
                    window.app.session.value
                        ?.projectPath,
                )
                assertTrue(window.app.mcpServer.running)
                assertTrue(
                    window.app.mcpServer.tools
                        .list()
                        .none { it.name.startsWith("db_") },
                )
            } finally {
                window.app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun blankWindowCanFocusAnotherProjectWithoutRemainingOnTheOpeningScreen() =
        runBlocking {
            val root = Files.createTempDirectory("window-test").toRealPath().toFile()
            val windows = ProjectWindows()
            val original = windows.open.single()
            try {
                original.initialize()
                val project = root.resolve("project").apply { mkdir() }
                original.requestOpen(project.path)
                original.openNewWindow()
                val welcome = windows.open.last()
                welcome.initialize()
                assertNull(welcome.app.session.value)
                var focused = false
                original.focus = { focused = true }
                val path =
                    try {
                        Files.createSymbolicLink(root.resolve("alias").toPath(), project.toPath()).toString()
                    } catch (_: FileSystemException) {
                        project.resolve(".").path
                    }
                val viewModel = welcome.app.welcomeViewModel
                viewModel.perform(WelcomeIntent.Open(path))
                welcome.requestOpen(path)
                assertTrue(focused)
                assertNull(viewModel.state.value.opening)
                assertNull(welcome.app.session.value)
                assertNull(welcome.choice)
                assertEquals(2, windows.open.size)
            } finally {
                windows.open.forEach { it.app.shutdown() }
                root.deleteRecursively()
            }
        }

    @Test
    fun newWindowPreservesUnsavedEditsAndSharesHistoryWhileCurrentWindowUsesTheSaveGuard() =
        runBlocking {
            val root = Files.createTempDirectory("window-test").toRealPath().toFile()
            val first = root.resolve("first").apply { mkdir() }
            val second = root.resolve("second").apply { mkdir() }
            val notes = first.resolve("notes.txt").apply { writeText("original") }
            val windows = ProjectWindows()
            val original = windows.open.single()
            val welcome = original.app.welcomeViewModel
            try {
                original.initialize()
                original.requestOpen(first.path)
                val session = assertNotNull(original.app.session.value)
                session.editorViewModel.perform(EditorIntent.OpenFile(notes.path))
                session.editorViewModel.perform(EditorIntent.UpdateContent("draft\n"))
                original.requestOpen(second.path)
                assertEquals(second.path, original.choice)
                original.cancelChoice()
                assertNull(original.choice)
                assertSame(session, original.app.session.value)

                original.requestOpen(second.path)
                original.chooseNew()
                val other = windows.open.last()
                assertEquals(2, windows.open.size)
                other.initialize()
                assertEquals(
                    second.path,
                    other.app.session.value
                        ?.projectPath,
                )
                assertSame(session, original.app.session.value)
                assertNull(original.app.pendingProjectTransition.value)
                assertTrue(session.editorViewModel.state.value.hasUnsavedChanges)
                assertEquals("original", notes.readText())
                val endpoint = URI(assertNotNull(other.app.mcpServer.endpoint))
                assertTrue(endpoint.port > 0)
                assertTrue(other.app.mcpServer.endpoint != original.app.mcpServer.endpoint)
                val expected = listOf(second.path, first.path)
                withTimeout(5_000) {
                    welcome.state.first { it.recents.take(2).map { row -> row.path } == expected }
                }
                assertEquals(expected, RecentProjectsService().load().take(2).map { it.path })

                var focused = false
                other.focus = { focused = true }
                original.requestOpen(second.path)
                assertTrue(focused)
                assertNull(original.choice)
                other.app.welcomeViewModel.perform(WelcomeIntent.Remove(second.path))
                withTimeout(5_000) {
                    welcome.state.first { it.recents.none { row -> row.path == second.path } }
                }
                other.close()
                other.app.shutdown()
                assertSame(original, windows.open.single())
                assertSame(session, original.app.session.value)

                original.requestOpen(second.path)
                original.chooseCurrent()
                assertEquals(
                    PendingProjectTransition.OpenProject(second.path),
                    original.app.pendingProjectTransition.value,
                )
                original.resumeTransition(saveAll = true)
                assertEquals("draft\n", notes.readText())
                assertEquals(
                    second.path,
                    original.app.session.value
                        ?.projectPath,
                )
            } finally {
                windows.open.forEach { it.app.shutdown() }
                root.deleteRecursively()
            }
        }
}
