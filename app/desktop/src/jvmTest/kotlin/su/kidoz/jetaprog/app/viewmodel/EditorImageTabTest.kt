package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.SvgViewMode
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EditorImageTabTest {
    private val source = "/project/source.txt"
    private val image = "/project/photo 1.JpEg"
    private val disk = mockk<FileSystem>()
    private lateinit var editor: EditorViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        val settings = mockk<SettingsService>()
        every { settings.getCurrentSettings() } returns AllSettings()
        every { settings.settings } returns MutableStateFlow(AllSettings())
        coEvery { disk.exists(any()) } returns true
        coEvery { disk.readText(source, any()) } returns Result.success("old\n")
        coEvery { disk.writeText(source, any(), any()) } returns Result.success(Unit)
        editor = EditorViewModel(disk, settings)
    }

    @AfterTest
    fun tearDown() {
        editor.dispose()
        Dispatchers.resetMain()
    }

    @Test
    fun readOnlyImageDoesNotConsumeEditsOrLoseThePreviousBuffer() =
        runTest {
            editor.perform(EditorIntent.OpenFile(source))
            editor.perform(EditorIntent.UpdateContent("changed\n"))
            val caret = TextPosition(0, 3)
            editor.perform(EditorIntent.MoveCursor(caret))
            editor.perform(EditorIntent.OpenFile(image))
            val tab = editor.perform(EditorIntent.OpenFile(image))
            assertEquals(2, tab.tabs.size)
            assertEquals(0, tab.activeTab?.imageRevision)
            assertNull(tab.activeDocumentUri)
            assertNull(editor.openDocumentContent(image))
            editor.perform(EditorIntent.Paste("paste"))
            editor.perform(EditorIntent.UpdateContent("edit"))
            editor.perform(EditorIntent.Undo)
            editor.perform(EditorIntent.Save)
            editor.perform(EditorIntent.SaveAs("/project/copy.txt"))
            assertEquals(tab, editor.state.value)
            coVerify(exactly = 0) { disk.writeText(any(), any(), any()) }
            val text = editor.perform(EditorIntent.SwitchTab(0))
            assertEquals(caret, text.cursor.position)
            assertEquals("changed\n", text.content)
            assertTrue(text.hasUnsavedChanges)
            editor.perform(EditorIntent.SwitchTab(1))
            val saved = editor.perform(EditorIntent.SaveAll)
            assertEquals(DocumentUri.file(image), saved.activeTab?.uri)
            assertFalse(saved.hasUnsavedChanges)
            coVerify(exactly = 1) { disk.writeText(source, "changed\n", any()) }
            coVerify(exactly = 0) { disk.writeText(image, any(), any()) }
            editor.perform(EditorIntent.CloseTab(1))
            assertEquals("old\n", editor.perform(EditorIntent.Undo).content)
        }

    @Test
    fun restoreAndInvalidateImagesWithoutReadingTextOrMarkingThemDirty() =
        runTest {
            val paths = listOf(source, image, "/project/file.ico", image)
            val restored = editor.perform(EditorIntent.RestoreSession(paths, 1))
            assertEquals(3, restored.tabs.size)
            assertEquals(DocumentUri.file(image), restored.activeTab?.uri)
            assertNull(restored.activeDocumentUri)
            editor.perform(EditorIntent.ReloadFile(image))
            val rechecked = editor.perform(EditorIntent.RecheckPath(image))
            assertEquals(2, rechecked.activeTab?.imageRevision)
            assertFalse(rechecked.hasUnsavedChanges)
            editor.perform(EditorIntent.NavigateTo(source, TextPosition.Zero))
            val updated = editor.perform(EditorIntent.ReloadFile(image))
            assertEquals("old\n", updated.content)
            assertEquals(3, updated.tabs[1].imageRevision)
            val kept = editor.perform(EditorIntent.CloseOtherTabs(1))
            assertEquals(DocumentUri.file(image), kept.tabs.single().uri)
            assertNull(kept.activeDocumentUri)
            assertTrue(editor.perform(EditorIntent.CloseAllTabs()).tabs.isEmpty())
            coVerify(exactly = 1) { disk.readText(any(), any()) }
        }

    @Test
    fun svgUsesOneEditableXmlBufferAcrossViews() =
        runTest {
            val path = "/project/logo.SvG"
            val uri = DocumentUri.file(path)
            val original = "<svg/>\n"
            val edited = "<svg><circle/></svg>\n"
            coEvery { disk.readText(path, any()) } returns Result.success(original)
            coEvery { disk.writeText(path, any(), any()) } returns Result.success(Unit)
            val opened = editor.perform(EditorIntent.OpenFile(path))
            assertEquals(SvgViewMode.IMAGE, opened.activeTab?.svgMode)
            assertEquals(LanguageId.XML, opened.languageId)
            assertEquals(uri, opened.activeDocumentUri)
            assertNull(opened.activeTab?.imageRevision)
            editor.perform(EditorIntent.SetSvgViewMode(uri, SvgViewMode.CODE))
            editor.perform(EditorIntent.UpdateContent(edited))
            val selection = TextRange(TextPosition(0, 1), TextPosition(0, 4))
            val code = editor.perform(EditorIntent.SelectionChanged(selection))
            val preview = editor.perform(EditorIntent.SetSvgViewMode(uri, SvgViewMode.IMAGE))
            assertEquals(code.cursor, preview.cursor)
            assertTrue(preview.hasUnsavedChanges)
            editor.perform(EditorIntent.Paste("paste"))
            editor.perform(EditorIntent.DeleteLine)
            editor.perform(EditorIntent.Undo)
            assertEquals(preview, editor.state.value)
            coVerify(exactly = 0) { disk.writeText(any(), any(), any()) }
            coVerify(exactly = 1) { disk.readText(path, any()) }
            assertFalse(editor.perform(EditorIntent.Save).hasUnsavedChanges)
            coVerify(exactly = 1) { disk.writeText(path, edited, any()) }
            val back = editor.perform(EditorIntent.SetSvgViewMode(uri, SvgViewMode.CODE))
            assertEquals(code.cursor, back.cursor)
            assertEquals(original, editor.perform(EditorIntent.Undo).content)
        }

    @Test
    fun svgModeFollowsEachOpenTabAndRevealsNavigationTargets() =
        runTest {
            val path = "/project/logo.svg"
            val other = "/project/drawing.svg"
            val uri = DocumentUri.file(path)
            coEvery { disk.readText(any(), any()) } returns Result.success("<svg/>\n")
            val restored = editor.perform(EditorIntent.RestoreSession(listOf(path, other, source), 0))
            assertEquals(listOf(SvgViewMode.IMAGE, SvgViewMode.IMAGE, null), restored.tabs.map { it.svgMode })
            val target = TextPosition(0, 3)
            val jump = editor.perform(EditorIntent.NavigateTo(path, target))
            assertEquals(SvgViewMode.CODE, jump.activeTab?.svgMode)
            assertEquals(target, jump.cursor.position)
            editor.perform(EditorIntent.SwitchTab(1))
            val stale = editor.perform(EditorIntent.SetSvgViewMode(uri, SvgViewMode.CODE))
            assertEquals(SvgViewMode.IMAGE, stale.activeTab?.svgMode)
            assertEquals(SvgViewMode.CODE, editor.perform(EditorIntent.OpenFile(path)).activeTab?.svgMode)
            editor.perform(EditorIntent.CloseTab(0))
            val reopened = editor.perform(EditorIntent.OpenFile(path))
            assertEquals(SvgViewMode.IMAGE, reopened.activeTab?.svgMode)
            coEvery { disk.readText(path, any()) } returns Result.success("<svg width='12'/>\n")
            val refreshed = editor.perform(EditorIntent.ReloadFile(path))
            assertEquals("<svg width='12'/>\n", refreshed.content)
            assertEquals(SvgViewMode.IMAGE, refreshed.activeTab?.svgMode)
            coEvery { disk.writeText(any(), any(), any()) } returns Result.success(Unit)
            assertNull(editor.perform(EditorIntent.SaveAs("/project/logo.xml")).activeTab?.svgMode)
            assertEquals(SvgViewMode.IMAGE, editor.perform(EditorIntent.SaveAs(path)).activeTab?.svgMode)
            val virtual =
                EditorIntent.OpenVirtualDocument(
                    DocumentUri("review://draft.svg"),
                    "draft.svg",
                    "",
                    LanguageId.XML,
                )
            assertNull(editor.perform(virtual).activeTab?.svgMode)
        }
}
