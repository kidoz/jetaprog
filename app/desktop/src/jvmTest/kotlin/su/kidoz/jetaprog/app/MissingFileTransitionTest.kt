package su.kidoz.jetaprog.app

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MissingFileTransitionTest {
    @Test
    fun switchSave() = lateResponse("switch", save = true)

    @Test
    fun switchDiscard() = lateResponse("switch", save = false)

    @Test
    fun closeSave() = lateResponse("close", save = true)

    @Test
    fun closeDiscard() = lateResponse("close", save = false)

    @Test
    fun windowSave() = lateResponse("window", save = true)

    @Test
    fun windowDiscard() = lateResponse("window", save = false)

    @Test
    fun quitSave() = lateResponse("quit", save = true)

    @Test
    fun quitDiscard() = lateResponse("quit", save = false)

    private fun lateResponse(
        action: String,
        save: Boolean,
    ) = runBlocking {
        val root = Files.createTempDirectory("missing-transition").toRealPath().toFile()
        val windows = ProjectWindows()
        val window = windows.open.single()
        val app = window.app
        try {
            val first = root.resolve("first").apply { mkdir() }
            val next = root.resolve("next").apply { mkdir() }
            val file = first.resolve("missing.txt").apply { writeText("original") }
            window.initialize()
            window.requestOpen(first.path)
            val session = assertNotNull(app.session.value)
            val editor = session.editorViewModel
            editor.perform(EditorIntent.OpenFile(file.path))
            editor.perform(EditorIntent.UpdateContent("local edit\n"))
            when (action) {
                "switch" -> {
                    window.requestOpen(next.path)
                    window.chooseCurrent()
                }

                "close" -> {
                    app.closeProject()
                }

                "window" -> {
                    app.requestExit { error("Expected a prompt") }
                }

                "quit" -> {
                    windows.requestQuit()
                }
            }
            val pending = assertNotNull(app.pendingProjectTransition.value)
            assertTrue(file.delete())
            editor.perform(EditorIntent.RecheckPath(file.path))
            window.resumeTransition(saveAll = save)
            assertEquals(pending, app.pendingProjectTransition.value)
            assertSame(window, windows.open.single())
            assertSame(session, app.session.value)
            assertEquals(action == "quit", window.quitting)
            assertEquals("local edit\n", editor.state.value.content)
            assertFalse(file.exists())
        } finally {
            app.shutdown()
            root.deleteRecursively()
        }
    }

    @Test
    fun recoverBackgroundDraftBeforeContinuingQuitInAnotherWindow() =
        runBlocking {
            val root = Files.createTempDirectory("recover-quit").toRealPath().toFile()
            val windows = ProjectWindows()
            val first = windows.open.single()
            val one = root.resolve("one").apply { mkdir() }
            val two = root.resolve("two").apply { mkdir() }
            first.openNewWindow(two.path)
            val second = windows.open.last()
            try {
                first.initialize()
                first.requestOpen(one.path)
                second.initialize()
                val editor = assertNotNull(first.app.session.value).editorViewModel
                val other = assertNotNull(second.app.session.value).editorViewModel
                val file = one.resolve("first.txt").apply { writeText("original") }
                editor.perform(EditorIntent.OpenFile(file.path))
                editor.perform(EditorIntent.UpdateContent("edited"))
                val missing = two.resolve("lost.txt").apply { writeText("a test here") }
                val active = two.resolve("focus.txt").apply { writeText("keep focus") }
                val target = two.resolve("saved.txt")
                val uri = DocumentUri.file(missing.path)
                other.perform(EditorIntent.OpenFile(missing.path))
                other.perform(EditorIntent.SetReplacementPreview(uri, 1, ReplacementPreview(2, 6, "draft", 5, 5)))
                other.perform(EditorIntent.OpenFile(active.path))
                val before = other.perform(EditorIntent.MoveToDocumentEnd)
                assertTrue(missing.delete())
                other.perform(EditorIntent.RecheckPath(missing.path))
                windows.requestQuit()
                assertTrue(second.quitting)
                val source = other.transitionFiles(other.state.value).single()
                assertTrue(other.recoverTransitionFile(source, target.path))
                assertEquals("a draft here", target.readText())
                assertEquals(before.activeDocumentUri, other.state.value.activeDocumentUri)
                assertEquals(before.content, other.state.value.content)
                assertEquals(before.cursor, other.state.value.cursor)
                assertFalse(other.state.value.hasUnsavedChanges)
                assertEquals(2, windows.open.size)
                assertTrue(second.quitting)
                second.resumeTransition(saveAll = true, requireClean = true)
                assertSame(first, windows.open.single())
                assertTrue(first.quitting)
                assertEquals("original", file.readText())
                assertFalse(missing.exists())
                first.resumeTransition(saveAll = true)
                assertTrue(windows.open.isEmpty())
                assertEquals("edited\n", file.readText())
            } finally {
                second.app.shutdown()
                first.app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun stalePickerAndDiscardCannotResolveNewEdits() =
        runBlocking {
            val root = Files.createTempDirectory("stale-recovery").toRealPath().toFile()
            val window = ProjectWindows().open.single()
            val app = window.app
            try {
                val file = root.resolve("one.txt").apply { writeText("original") }
                val target = root.resolve("two.txt").apply { writeText("keep") }
                window.initialize()
                window.requestOpen(root.path)
                val editor = assertNotNull(app.session.value).editorViewModel
                editor.perform(EditorIntent.OpenFile(file.path))
                editor.perform(EditorIntent.UpdateContent("edited"))
                app.closeProject()
                assertTrue(file.delete())
                window.resumeTransition(saveAll = false)
                val files = editor.transitionFiles(editor.state.value)
                val source = files.single()
                assertFalse(editor.recoverTransitionFile(source, target.path))
                assertEquals("keep", target.readText())
                editor.perform(EditorIntent.UpdateContent("new edit"))
                val saved = root.resolve("saved.txt")
                assertFalse(editor.recoverTransitionFile(source, saved.path))
                assertFalse(saved.exists())
                window.resumeTransition(saveAll = false, confirmedFiles = files)
                assertEquals(PendingProjectTransition.CloseProject, app.pendingProjectTransition.value)
                val updated = editor.transitionFiles(editor.state.value)
                editor.perform(EditorIntent.OpenFile(target.path))
                editor.perform(EditorIntent.UpdateContent("new edit to second file"))
                window.resumeTransition(saveAll = false, confirmedFiles = updated)
                window.resumeTransition(saveAll = true, requireClean = true)
                assertEquals(PendingProjectTransition.CloseProject, app.pendingProjectTransition.value)
                assertFalse(file.exists())
                assertEquals("keep", target.readText())
                window.resumeTransition(saveAll = false, confirmedFiles = editor.transitionFiles(editor.state.value))
                assertNull(app.session.value)
                assertFalse(file.exists())
                assertEquals("keep", target.readText())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun reviewSelectsMissingFileAndRestorationInvalidatesPicker() =
        runBlocking {
            val root = Files.createTempDirectory("restore-recovery").toRealPath().toFile()
            val window = ProjectWindows().open.single()
            val app = window.app
            try {
                val first = root.resolve("first.txt").apply { writeText("first") }
                val lost = root.resolve("lost.txt").apply { writeText("source") }
                val saved = root.resolve("saved.txt")
                window.initialize()
                window.requestOpen(root.path)
                val editor = assertNotNull(app.session.value).editorViewModel
                editor.perform(EditorIntent.OpenFile(first.path))
                editor.perform(EditorIntent.UpdateContent("edited"))
                editor.perform(EditorIntent.OpenFile(lost.path))
                editor.perform(EditorIntent.UpdateContent("local copy"))
                editor.perform(EditorIntent.SwitchTab(0))
                assertTrue(lost.delete())
                editor.perform(EditorIntent.RecheckPath(lost.path))
                app.closeProject()
                window.reviewTransition()
                assertNull(app.pendingProjectTransition.value)
                assertEquals(DocumentUri.file(lost.path), editor.state.value.activeDocumentUri)
                app.closeProject()
                val source = editor.transitionFiles(editor.state.value).single { it.tab.isMissing }
                lost.writeText("a different version")
                assertFalse(editor.recoverTransitionFile(source, saved.path))
                assertFalse(saved.exists())
                assertEquals("a different version", lost.readText())
                assertEquals("local copy", editor.state.value.content)
                assertEquals("first", first.readText())
                assertEquals(PendingProjectTransition.CloseProject, app.pendingProjectTransition.value)
                window.cancelTransition()
                assertNull(app.pendingProjectTransition.value)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
