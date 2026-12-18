package su.kidoz.jetaprog.app

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

class PreviewTransitionTest {
    private val source = "import demo.A\nimport demo.B"
    private val draft = ReplacementPreview(source.length, 0, "(x)", 2, 2)

    @Test
    fun openDiscard() = checkTransition(PendingProjectTransition.OpenProject("next"), save = false)

    @Test
    fun openSave() = checkTransition(PendingProjectTransition.OpenProject("next"), save = true)

    @Test
    fun closeDiscard() = checkTransition(PendingProjectTransition.CloseProject, save = false)

    @Test
    fun closeSave() = checkTransition(PendingProjectTransition.CloseProject, save = true)

    @Test
    fun exitDiscard() = checkTransition(PendingProjectTransition.Exit, save = false)

    @Test
    fun exitSave() = checkTransition(PendingProjectTransition.Exit, save = true)

    // A queued response from the ordinary unsaved-files dialog must never override a pending preview.
    private fun checkTransition(
        transition: PendingProjectTransition,
        save: Boolean,
    ) = runBlocking {
        val root = Files.createTempDirectory("preview-transition").toRealPath().toFile()
        val windows = ProjectWindows()
        val window = windows.open.single()
        val app = window.app
        try {
            val first = root.resolve("first").apply { mkdir() }
            val next = root.resolve("next").apply { mkdir() }
            val file = first.resolve("Draft.kt").apply { writeText(source) }
            val notes = first.resolve("notes.txt").apply { writeText("original") }
            window.initialize()
            window.requestOpen(first.path)
            val session = assertNotNull(app.session.value)
            val editor = session.editorViewModel
            val uri = DocumentUri.file(file.path)
            editor.perform(EditorIntent.OpenFile(file.path))
            editor.perform(EditorIntent.OpenFile(notes.path))
            editor.perform(EditorIntent.UpdateContent("keep this edit\n"))
            when (transition) {
                is PendingProjectTransition.OpenProject -> {
                    window.requestOpen(next.path)
                    window.chooseCurrent()
                }

                PendingProjectTransition.CloseProject -> {
                    app.closeProject()
                }

                PendingProjectTransition.Exit -> {
                    app.requestExit { error("Exit must wait") }
                }
            }
            withTimeout(5_000) { app.pendingProjectTransition.first { it != null } }
            editor.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            window.resumeTransition(saveAll = save)
            assertSame(window, windows.open.singleOrNull())
            assertSame(session, app.session.value)
            assertNull(app.pendingProjectTransition.value)
            assertEquals("original", notes.readText())
            assertEquals(source, file.readText())
            val state = editor.state.value
            assertEquals(uri, state.activeDocumentUri)
            assertEquals(draft, state.activeTab?.replacementPreview)
            assertEquals("keep this edit\n", editor.openDocumentContent(notes.path))
        } finally {
            app.shutdown()
            root.deleteRecursively()
        }
    }

    @Test
    fun reviewSelectsTheDraftWithoutReplayingTheSwitch() =
        runBlocking {
            val root = Files.createTempDirectory("preview-switch").toRealPath().toFile()
            val windows = ProjectWindows()
            val window = windows.open.single()
            val app = window.app
            try {
                val project = root.resolve("first").apply { mkdir() }
                val next = root.resolve("second").apply { mkdir() }
                val file = project.resolve("Draft.kt").apply { writeText(source) }
                val other = project.resolve("Other.kt").apply { writeText(source) }
                window.initialize()
                window.requestOpen(project.path)
                val session = assertNotNull(app.session.value)
                val editor = session.editorViewModel
                val uri = DocumentUri.file(file.path)
                editor.perform(EditorIntent.OpenFile(file.path))
                editor.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
                editor.perform(EditorIntent.OpenFile(other.path))
                window.requestOpen(next.path)
                window.chooseCurrent()
                window.cancelTransition()
                assertEquals(DocumentUri.file(other.path), editor.state.value.activeDocumentUri)
                window.requestOpen(next.path)
                window.chooseCurrent()
                window.reviewTransition()
                assertSame(session, app.session.value)
                assertNull(app.pendingProjectTransition.value)
                assertEquals(uri, editor.state.value.activeDocumentUri)
                editor.perform(EditorIntent.SetReplacementPreview(uri, 1, null))
                assertSame(session, app.session.value)
                assertEquals(source, file.readText())
                window.requestOpen(next.path)
                window.chooseCurrent()
                assertEquals(next.path, app.session.value?.projectPath)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun repeatedQuitPreservesTheExistingPromptAndAResolvedReviewNeverDiscardsEdits() =
        runBlocking {
            val root = Files.createTempDirectory("preview-repeat").toRealPath().toFile()
            val windows = ProjectWindows()
            val window = windows.open.single()
            val app = window.app
            try {
                window.initialize()
                window.requestOpen(root.path)
                val editor = assertNotNull(app.session.value).editorViewModel
                val file = root.resolve("Draft.kt").apply { writeText(source) }
                val uri = DocumentUri.file(file.path)
                editor.perform(EditorIntent.OpenFile(file.path))
                editor.perform(EditorIntent.UpdateContent("$source\n// changed"))
                editor.perform(EditorIntent.SetReplacementPreview(uri, 2, draft))
                app.closeProject()
                windows.requestQuit()
                assertEquals(PendingProjectTransition.CloseProject, app.pendingProjectTransition.value)
                editor.perform(EditorIntent.SetReplacementPreview(uri, 2, null))
                window.reviewTransition()
                assertNull(app.pendingProjectTransition.value)
                assertEquals("$source\n// changed", editor.state.value.content)
                assertEquals(source, file.readText())
                assertSame(window, windows.open.single())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun quitReviewsPreviewsAcrossWindowsBeforeSavingOrClosingAnything() =
        runBlocking {
            val root = Files.createTempDirectory("preview-quit").toRealPath().toFile()
            val windows = ProjectWindows()
            val first = windows.open.single()
            val firstRoot = root.resolve("first").apply { mkdir() }
            val secondRoot = root.resolve("second").apply { mkdir() }
            val file = firstRoot.resolve("draft.kt").apply { writeText(source) }
            val other = secondRoot.resolve("other.kt").apply { writeText(source) }
            val active = secondRoot.resolve("active.kt").apply { writeText(source) }
            first.openNewWindow(secondRoot.path)
            val second = windows.open.last()
            try {
                first.initialize()
                first.requestOpen(firstRoot.path)
                second.initialize()
                val editor = assertNotNull(first.app.session.value).editorViewModel
                val target = assertNotNull(second.app.session.value).editorViewModel
                editor.perform(EditorIntent.OpenFile(file.path))
                editor.perform(EditorIntent.UpdateContent("edited\n"))
                val otherUri = DocumentUri.file(other.path)
                val activeUri = DocumentUri.file(active.path)
                target.perform(EditorIntent.OpenFile(other.path))
                target.perform(EditorIntent.SetReplacementPreview(otherUri, 1, draft))
                target.perform(EditorIntent.OpenFile(active.path))
                target.perform(EditorIntent.SetReplacementPreview(activeUri, 1, draft))
                var focused = false
                second.focus = { focused = true }
                windows.requestQuit()
                assertTrue(focused)
                assertTrue(second.quitting)
                assertNull(first.app.pendingProjectTransition.value)
                assertEquals(PendingProjectTransition.Exit, second.app.pendingProjectTransition.value)
                second.cancelTransition()
                assertFalse(second.quitting)
                assertEquals(2, windows.open.size)
                windows.requestQuit()
                second.reviewTransition()
                assertEquals(activeUri, target.state.value.activeDocumentUri)
                target.perform(EditorIntent.SetReplacementPreview(activeUri, 1, null))
                windows.requestQuit()
                second.reviewTransition()
                assertEquals(otherUri, target.state.value.activeDocumentUri)
                assertEquals(2, windows.open.size)
                assertEquals(source, file.readText())
                target.perform(EditorIntent.SetReplacementPreview(otherUri, 1, null))
                windows.requestQuit()
                assertEquals(PendingProjectTransition.Exit, first.app.pendingProjectTransition.value)
                first.resumeTransition(saveAll = true)
                assertEquals("edited\n", file.readText())
                assertEquals(source, active.readText())
                assertEquals(source, other.readText())
                assertTrue(windows.open.isEmpty())
            } finally {
                first.app.shutdown()
                second.app.shutdown()
                root.deleteRecursively()
            }
        }
}
