package su.kidoz.jetaprog.app.viewmodel

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.observeProjectFiles
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerEffect
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerIntent
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerViewModel
import su.kidoz.jetaprog.app.ui.editor.recoveryRequest
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MissingFileTest {
    private val source = "import demo.A\nimport demo.B"
    private val draft = ReplacementPreview(source.length, 0, "(x)", 2, 2)
    private val root = Files.createTempDirectory("missing-file").toRealPath().toFile()
    private val folder = root.resolve("src").apply { mkdir() }
    private val file = folder.resolve("Editor.kt").apply { writeText(source) }
    private val uri = DocumentUri.file(file.path)
    private val events = MutableSharedFlow<FileSystemEvent>()
    private val fs =
        object : FileSystem by JvmFileSystem() {
            override fun watch(
                path: String,
                recursive: Boolean,
            ) = events
        }
    private lateinit var editor: EditorViewModel

    @BeforeTest
    fun setUp() {
        val settings = mockk<SettingsService>()
        every { settings.getCurrentSettings() } returns AllSettings()
        every { settings.settings } returns MutableStateFlow(AllSettings())
        editor = EditorViewModel(JvmFileSystem(), settings, workspacePath = root.path)
    }

    @AfterTest
    fun tearDown() {
        editor.dispose()
        root.deleteRecursively()
    }

    @Test
    fun deletedFileRemainsProtectedAfterDraftCancellation() = checkLoss("delete")

    @Test
    fun renamedFileRemainsProtectedAfterDraftCancellation() = checkLoss("rename")

    @Test
    fun movedParentRemainsProtectedAfterDraftCancellation() = checkLoss("move")

    private fun checkLoss(action: String) =
        runBlocking {
            val watcher =
                launch {
                    observeProjectFiles(root.path, fs, editor, {}, 1) {}
                }
            editor.perform(EditorIntent.OpenFile(file.path))
            editor.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            val path = if (action == "move") folder else file
            if (action == "delete") {
                assertTrue(file.delete())
            } else {
                Files.move(path.toPath(), root.resolve("elsewhere").toPath())
            }
            withTimeout(5_000) {
                events.subscriptionCount.first { it > 0 }
                events.emit(FileSystemEvent(FileSystemEventType.DELETED, path.path, false))
                editor.state.first { it.activeTab?.isMissing == true }
            }
            watcher.cancel()
            assertEquals(draft, editor.stateForTransition().activeTab?.replacementPreview)
            val state = editor.perform(EditorIntent.SetReplacementPreview(uri, 1, null))
            assertEquals(source, state.content)
            assertTrue(state.hasUnsavedChanges, "The editor holds the only remaining copy at this path")
        }

    private suspend fun loseFile(withDraft: Boolean = true) {
        editor.perform(EditorIntent.OpenFile(file.path))
        if (withDraft) editor.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
        assertTrue(file.delete())
        val state = editor.perform(EditorIntent.RecheckPath(file.path))
        assertTrue(assertNotNull(state.activeTab).isMissing)
        assertTrue(state.hasUnsavedChanges)
    }

    @Test
    fun recoveryPickerRefusesOverwriteAndSavesTheReviewedDraftWithUndo() =
        runBlocking {
            loseFile()
            val request = assertNotNull(recoveryRequest(editor.state.value))
            val picker = FilePickerViewModel(fs)
            try {
                assertEquals("Editor-recovered.kt", request.suggestedFileName)
                val existing = folder.resolve("moved.kt").apply { writeText("keep") }
                picker.perform(FilePickerIntent.Show(request))
                withTimeout(5_000) { picker.state.first { !it.isLoading && it.currentDirectory == folder.path } }
                for (name in listOf(file.name, existing.name)) {
                    picker.perform(FilePickerIntent.FileNameChanged(name))
                    val rejected = picker.perform(FilePickerIntent.Confirm)
                    assertTrue(rejected.isVisible)
                    assertNull(rejected.overwriteTarget)
                    assertNotNull(rejected.error)
                }
                picker.perform(FilePickerIntent.FileNameChanged(request.suggestedFileName))
                picker.perform(FilePickerIntent.Confirm)
                val picked = assertIs<FilePickerEffect.Picked>(withTimeout(5_000) { picker.effects.first() })
                assertSame(request.recovery, picked.recovery)
                val result = editor.perform(EditorIntent.SaveAs(picked.path, picked.recovery))
                assertEquals("(x)", result.content)
                assertEquals(2, result.cursor.position.column)
                assertEquals("(x)", folder.resolve(request.suggestedFileName).readText())
                assertEquals(DocumentUri.file(picked.path), result.activeDocumentUri)
                assertFalse(result.hasUnsavedChanges)
                assertFalse(assertNotNull(result.activeTab).isMissing)
                assertEquals(source, editor.perform(EditorIntent.Undo).content)
                assertFalse(file.exists())
                assertEquals("keep", existing.readText())
            } finally {
                picker.dispose()
            }
        }

    @Test
    fun targetCreatedAfterPickingLeavesDraftAndBothPathsIntact() =
        runBlocking {
            loseFile()
            val recovery = assertNotNull(recoveryRequest(editor.state.value)).recovery
            val target = folder.resolve("taken.kt").apply { writeText("other") }
            val state = editor.perform(EditorIntent.SaveAs(target.path, recovery))
            assertEquals("other", target.readText())
            assertEquals(draft, state.activeTab?.replacementPreview)
            assertEquals(source, state.content)
            assertNotNull(state.error)
            assertFalse(file.exists())
        }

    @Test
    fun switchedOrUpdatedDraftCannotBeSavedByStalePicker() =
        runBlocking {
            loseFile()
            val target = root.resolve("new.kt")
            val stale = EditorIntent.SaveAs(target.path, assertNotNull(recoveryRequest(editor.state.value)).recovery)
            val notes = root.resolve("notes").apply { writeText("notes") }
            editor.perform(EditorIntent.OpenFile(notes.path))
            assertEquals("notes", editor.perform(stale).content)
            editor.perform(EditorIntent.SwitchTab(0))
            val newer = draft.copy(insertion = "(y)")
            editor.perform(EditorIntent.SetReplacementPreview(uri, 1, newer))
            assertEquals(newer, editor.perform(stale).activeTab?.replacementPreview)
            assertFalse(target.exists())
        }

    @Test
    fun restoredFileUsesComparisonAndInvalidatesRecovery() =
        runBlocking {
            loseFile()
            val old = assertNotNull(recoveryRequest(editor.state.value)).recovery
            file.writeText("replacement")
            val changed = editor.perform(EditorIntent.ReloadFile(file.path))
            assertEquals("replacement", changed.activeTab?.diskChange?.content)
            assertFalse(assertNotNull(changed.activeTab).isMissing)
            val stale = root.resolve("stale.kt")
            editor.perform(EditorIntent.SaveAs(stale.path, old))
            assertFalse(stale.exists())
            file.writeText(source)
            val restored = editor.perform(EditorIntent.RecheckPath(folder.path))
            assertNull(restored.activeTab?.diskChange)
            assertFalse(assertNotNull(restored.activeTab).isDirty)
            assertEquals(draft, restored.activeTab?.replacementPreview)
        }

    @Test
    fun backgroundFolderLossKeepsOtherTabsAndRestorationClearsOnlyMissingState() =
        runBlocking {
            editor.perform(EditorIntent.OpenFile(file.path))
            editor.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            val second = folder.resolve("unsaved.kt").apply { writeText("base") }
            editor.perform(EditorIntent.OpenFile(second.path))
            editor.perform(EditorIntent.UpdateContent("edited"))
            val other =
                root
                    .resolve("src2")
                    .apply { mkdir() }
                    .resolve("other.kt")
                    .apply { writeText("notes") }
            editor.perform(EditorIntent.OpenFile(other.path))
            val moved = root.resolve("moved")
            Files.move(folder.toPath(), moved.toPath())
            val lost = editor.perform(EditorIntent.RecheckPath(folder.path))
            assertEquals("notes", lost.content)
            assertEquals(listOf(true, true, false), lost.tabs.map { it.isMissing })
            Files.move(moved.toPath(), folder.toPath())
            val returned = editor.perform(EditorIntent.RecheckPath(folder.path))
            assertTrue(returned.tabs.none { it.isMissing })
            assertEquals(listOf(false, true, false), returned.tabs.map { it.isDirty })
            assertEquals(draft, returned.tabs.first().replacementPreview)
            assertEquals("edited", editor.perform(EditorIntent.SwitchTab(1)).content)
        }

    @Test
    fun autoSaveBeforeWatcherCannotRecreateMovedFolder() =
        runBlocking {
            editor.perform(EditorIntent.OpenFile(file.path))
            val edited = editor.perform(EditorIntent.UpdateContent("edited"))
            val moved = root.resolve("moved")
            Files.move(folder.toPath(), moved.toPath())
            val lost = editor.perform(EditorIntent.AutoSave(uri, edited.documentVersion))
            assertTrue(assertNotNull(lost.activeTab).isMissing)
            assertFalse(lost.isSaving)
            assertFalse(folder.exists())
            assertEquals(source, moved.resolve(file.name).readText())
            assertEquals("edited", lost.content)
        }

    @Test
    fun ordinarySaveAndUndoNeverRecreateMissingSource() =
        runBlocking {
            loseFile(withDraft = false)
            editor.perform(EditorIntent.UpdateContent("temporary"))
            assertTrue(editor.perform(EditorIntent.Undo).hasUnsavedChanges)
            editor.perform(EditorIntent.Save)
            editor.perform(EditorIntent.SaveAll)
            assertFalse(file.exists())
            val target = root.resolve("saved.kt")
            val result = editor.perform(EditorIntent.SaveAs(target.path))
            assertFalse(result.hasUnsavedChanges)
            assertEquals(source, target.readText())
        }
}
