package su.kidoz.jetaprog.app.viewmodel

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

@OptIn(ExperimentalCoroutinesApi::class)
class PreviewReloadTest {
    private val source = "import demo.A\nimport demo.B"
    private val draft = ReplacementPreview(source.length, 0, "(x)", 2, 2)
    private val root = Files.createTempDirectory("preview-reload").toRealPath().toFile()
    private val file = root.resolve("Editor.kt").apply { writeText(source) }
    private val uri = DocumentUri.file(file.path)
    private lateinit var editor: EditorViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val settings = mockk<SettingsService>()
        every { settings.getCurrentSettings() } returns AllSettings()
        every { settings.settings } returns MutableStateFlow(AllSettings())
        editor = EditorViewModel(JvmFileSystem(), settings, workspacePath = root.path)
    }

    @AfterTest
    fun tearDown() {
        editor.dispose()
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    private suspend fun begin(dirty: Boolean = false) {
        editor.perform(EditorIntent.OpenFile(file.path))
        if (dirty) editor.perform(EditorIntent.UpdateContent("$source\n// mine"))
        editor.perform(EditorIntent.SetReplacementPreview(uri, editor.state.value.documentVersion, draft))
        file.writeText("external")
    }

    @Test
    fun watcherKeepsActiveDraft() =
        runTest {
            begin()
            val state = editor.perform(EditorIntent.ReloadFile(file.path))
            assertEquals(draft, state.activeTab?.replacementPreview)
            assertEquals(source, state.content)
            assertEquals("external", file.readText())
        }

    @Test
    fun watcherKeepsBackgroundDraftWithoutSwitchingTabs() =
        runTest {
            begin()
            val other = root.resolve("other.txt").apply { writeText("notes") }
            editor.perform(EditorIntent.OpenFile(other.path))
            val state = editor.perform(EditorIntent.ReloadFile(file.path))
            assertEquals("notes", state.content)
            assertEquals(draft, state.tabs.first().replacementPreview)
            assertEquals(source, editor.perform(EditorIntent.SwitchTab(0)).content)
        }

    @Test
    fun oldDiscardCannotRemoveNewDraftOrUnsavedSource() =
        runTest {
            begin(dirty = true)
            val state = editor.perform(EditorIntent.ReloadFile(file.path, discardChanges = true))
            assertEquals(draft, state.activeTab?.replacementPreview)
            assertEquals("$source\n// mine", state.content)
            assertEquals("external", file.readText())
        }

    private fun confirmation(): EditorIntent.ReloadComparedFile {
        val state = editor.state.value
        val tab = assertNotNull(state.activeTab)
        return EditorIntent.ReloadComparedFile(
            uri,
            state.documentVersion,
            tab.replacementPreview,
            assertNotNull(tab.diskChange),
        )
    }

    @Test
    fun confirmedReloadUsesReviewedDiskAndClearsUndo() =
        runTest {
            begin(dirty = true)
            editor.perform(EditorIntent.ReloadFile(file.path))
            val reviewed = confirmation()
            assertEquals("external", reviewed.change.content)
            assertSame(reviewed.change, editor.perform(EditorIntent.ReloadFile(file.path)).activeTab?.diskChange)
            val state = editor.perform(reviewed)
            assertEquals("external", state.content)
            assertFalse(state.hasUnsavedChanges)
            assertNull(state.activeTab?.diskChange)
            assertEquals("external", editor.perform(EditorIntent.Undo).content)
            assertEquals("external", file.readText())
        }

    @Test
    fun secondDiskEditRequiresAnotherReviewEvenBeforeWatcherRuns() =
        runTest {
            begin()
            editor.perform(EditorIntent.ReloadFile(file.path))
            val reviewed = confirmation()
            file.writeText("newer")
            val state = editor.perform(reviewed)
            assertEquals(draft, state.activeTab?.replacementPreview)
            assertEquals("newer", state.activeTab?.diskChange?.content)
            assertEquals(source, editor.perform(reviewed).content)
            assertEquals("newer", editor.perform(confirmation()).content)
        }

    @Test
    fun newerDraftAndSourceRejectStaleConfirmation() =
        runTest {
            begin()
            editor.perform(EditorIntent.ReloadFile(file.path))
            val reviewed = confirmation()
            val newer = draft.copy(insertion = "(y)")
            editor.perform(EditorIntent.SetReplacementPreview(uri, reviewed.expectedVersion, newer))
            assertEquals(newer, editor.perform(reviewed).activeTab?.replacementPreview)
            editor.perform(EditorIntent.SetReplacementPreview(uri, reviewed.expectedVersion, null))
            val beforeEdit = confirmation()
            editor.perform(EditorIntent.UpdateContent("keep this"))
            assertEquals("keep this", editor.perform(beforeEdit).content)
            editor.perform(EditorIntent.Save)
            assertEquals("external", file.readText())
            val copy = root.resolve("copy.kt")
            val state = editor.perform(EditorIntent.SaveAs(copy.path))
            assertEquals("keep this", copy.readText().trimEnd())
            assertNull(state.activeTab?.diskChange)
            assertEquals("external", file.readText())
        }

    @Test
    fun revertingDiskRemovesWarningAndRetainsDraft() =
        runTest {
            begin()
            editor.perform(EditorIntent.ReloadFile(file.path))
            val reviewed = confirmation()
            file.writeText(source)
            val state = editor.perform(EditorIntent.ReloadFile(file.path))
            assertNull(state.activeTab?.diskChange)
            assertEquals(draft, editor.perform(reviewed).activeTab?.replacementPreview)
        }

    @Test
    fun unreadableRevisionLeavesBothDraftAndSourceIntact() =
        runTest {
            begin()
            editor.perform(EditorIntent.ReloadFile(file.path))
            val reviewed = confirmation()
            file.delete()
            val state = editor.perform(reviewed)
            assertEquals(source, state.content)
            assertEquals(draft, state.activeTab?.replacementPreview)
            assertFalse(file.exists())
        }
}
