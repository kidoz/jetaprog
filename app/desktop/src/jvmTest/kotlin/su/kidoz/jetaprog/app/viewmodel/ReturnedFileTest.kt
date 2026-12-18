package su.kidoz.jetaprog.app.viewmodel

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.ui.editor.recoveryRequest
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReturnedFileTest {
    private val root = Files.createTempDirectory("returned-file").toRealPath().toFile()
    private val keep = root.resolve("Keep.kt").apply { writeText("keep") }
    private val lost = root.resolve("Lost.kt").apply { writeText("source") }
    private lateinit var editor: EditorViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val settings = mockk<SettingsService>()
        val manual = AllSettings(editor = EditorSettings(autoSave = false))
        every { settings.getCurrentSettings() } returns manual
        every { settings.settings } returns MutableStateFlow(manual)
        editor = EditorViewModel(JvmFileSystem(), settings, workspacePath = root.path)
    }

    @AfterTest
    fun tearDown() {
        editor.dispose()
        Dispatchers.resetMain()
        root.deleteRecursively()
    }

    private suspend fun loseFile() {
        editor.perform(EditorIntent.OpenFile(keep.path))
        editor.perform(EditorIntent.OpenFile(lost.path))
        editor.perform(EditorIntent.UpdateContent("local edit  "))
        check(lost.delete())
        editor.perform(EditorIntent.RecheckPath(lost.path))
    }

    private suspend fun restore() {
        lost.writeText("external")
        editor.perform(EditorIntent.RecheckPath(lost.path))
        assertEquals(
            "external",
            editor.state.value.activeTab
                ?.diskChange
                ?.content,
        )
    }

    @Test
    fun staleSingleDiscard() = lateDiscard(EditorIntent.CloseTab(1))

    @Test
    fun staleOthersDiscard() = lateDiscard(EditorIntent.CloseOtherTabs(0))

    @Test
    fun staleAllDiscard() = lateDiscard(EditorIntent.CloseAllTabs())

    private fun lateDiscard(intent: EditorIntent) =
        runBlocking<Unit> {
            loseFile()
            editor.perform(intent)
            val request = assertNotNull(editor.tabRecovery.value)
            val reviewed = editor.closeFiles(request, editor.state.value)
            lost.writeText("external")
            editor.respondToTabRecovery(request, reviewed, save = false)
            assertEquals(2, editor.state.value.tabs.size)
            assertEquals("local edit  ", editor.state.value.content)
            assertEquals(
                "external",
                editor.state.value.activeTab
                    ?.diskChange
                    ?.content,
            )
            assertNotNull(editor.tabRecovery.value)
        }

    @Test
    fun staleProjectDiscard() =
        runBlocking<Unit> {
            loseFile()
            val reviewed = editor.transitionFiles(editor.state.value)
            lost.writeText("external")
            assertFalse(editor.canResolveTransition(discard = reviewed))
            assertEquals(
                "external",
                editor.state.value.activeTab
                    ?.diskChange
                    ?.content,
            )
        }

    @Test
    fun ordinaryProjectSaveBlockedByReturnedFile() =
        runBlocking<Unit> {
            loseFile()
            restore()
            assertFalse(editor.canResolveTransition())
        }

    @Test
    fun staleEditorPickerBeforeWatcher() =
        runBlocking<Unit> {
            loseFile()
            val source = editor.transitionFiles(editor.state.value).single()
            lost.writeText("external")
            val copy = root.resolve("copy.kt")
            editor.perform(EditorIntent.SaveAs(copy.path, source))
            assertFalse(copy.exists())
            assertEquals(
                "external",
                editor.state.value.activeTab
                    ?.diskChange
                    ?.content,
            )
        }

    @Test
    fun comparedDraftSavesExactCopyWithoutOverwritingEitherPath() =
        runBlocking {
            loseFile()
            val draft = ReplacementPreview(5, 0, "my", 2, 2)
            editor.perform(EditorIntent.SetReplacementPreview(DocumentUri.file(lost.path), 2, draft))
            restore()
            editor.perform(EditorIntent.CloseOtherTabs(0))
            val request = assertNotNull(editor.tabRecovery.value)
            val source = editor.closeFiles(request, editor.state.value).single()
            assertEquals("my edit  ", editor.comparisonText(source))
            assertFalse(editor.recoverTransitionFile(source, lost.path, request))
            val copy = root.resolve("copy.kt").apply { writeText("taken") }
            assertFalse(editor.recoverTransitionFile(source, copy.path, request))
            assertEquals("taken", copy.readText())
            assertTrue(copy.delete())
            assertTrue(editor.recoverTransitionFile(source, copy.path, request))
            assertEquals("my edit  ", copy.readText())
            assertEquals("external", lost.readText())
            assertEquals(setOf(DocumentUri.file(copy.path)), assertNotNull(editor.tabRecovery.value).targets)
            assertFalse(editor.state.value.hasUnsavedChanges)
            assertEquals("local edit  ", editor.perform(EditorIntent.Undo).content)
        }

    @Test
    fun backgroundReloadRejectsSecondRevisionAndDoesNotMoveCaret() =
        runBlocking {
            loseFile()
            restore()
            val before = editor.perform(EditorIntent.SwitchTab(0))
            editor.perform(EditorIntent.CloseTab(1))
            val request = assertNotNull(editor.tabRecovery.value)
            val source = editor.closeFiles(request, editor.state.value).single()
            lost.writeText("another revision")
            editor.reloadTransitionFile(source, request)
            assertEquals("local edit  ", editor.openDocumentContent(lost.path))
            val latest = editor.closeFiles(request, editor.state.value).single()
            assertEquals("another revision", latest.tab.diskChange?.content)
            editor.reloadTransitionFile(latest, request)
            assertEquals("another revision", editor.openDocumentContent(lost.path))
            assertEquals(before.activeDocumentUri, editor.state.value.activeDocumentUri)
            assertEquals(before.cursor, editor.state.value.cursor)
            assertEquals(2, editor.state.value.tabs.size)
            assertFalse(editor.state.value.hasUnsavedChanges)
            editor.respondToTabRecovery(request, emptyList(), save = true)
            assertEquals(
                "Keep.kt",
                editor.state.value.tabs
                    .single()
                    .name,
            )
        }

    @Test
    fun staleCopyAndReloadCannotConsumeUpdatedEditsOrCancelledRequests() =
        runBlocking {
            loseFile()
            restore()
            editor.perform(EditorIntent.CloseAllTabs())
            val request = assertNotNull(editor.tabRecovery.value)
            val source = editor.closeFiles(request, editor.state.value).single()
            editor.perform(EditorIntent.UpdateContent("new local version"))
            val copy = root.resolve("copy.kt")
            assertFalse(editor.recoverTransitionFile(source, copy.path, request))
            editor.reloadTransitionFile(source, request)
            val latest = editor.closeFiles(request, editor.state.value).single()
            editor.cancelTabRecovery(request)
            editor.reloadTransitionFile(latest, request)
            assertFalse(editor.recoverTransitionFile(latest, copy.path, request))
            assertFalse(copy.exists())
            assertEquals("new local version", editor.state.value.content)
            assertEquals("external", lost.readText())
        }

    @Test
    fun secondChangeDuringCopyAndAnotherDeletionRequireFreshDecisions() =
        runBlocking {
            loseFile()
            restore()
            val source = editor.transitionFiles(editor.state.value).single()
            val copy = root.resolve("copy.kt")
            lost.writeText("second change")
            assertFalse(editor.recoverTransitionFile(source, copy.path))
            assertFalse(copy.exists())
            val latest = editor.transitionFiles(editor.state.value).single()
            assertEquals("second change", latest.tab.diskChange?.content)
            assertTrue(lost.delete())
            editor.reloadTransitionFile(latest)
            assertTrue(assertNotNull(editor.state.value.activeTab).isMissing)
            assertEquals("local edit  ", editor.state.value.content)
            assertFalse(lost.exists())
        }

    @Test
    fun conflictBlocksExplicitBulkDiscardAndActiveSaveAsKeepsBothVersions() =
        runBlocking {
            loseFile()
            restore()
            val files = editor.transitionFiles(editor.state.value)
            assertFalse(editor.canResolveTransition(discard = files))
            val recovery = assertNotNull(recoveryRequest(editor.state.value)?.recovery)
            val copy = root.resolve("copy.kt")
            editor.perform(EditorIntent.SaveAs(copy.path, recovery))
            assertEquals("local edit  ", copy.readText())
            assertEquals("external", lost.readText())
            assertTrue(editor.canResolveTransition(requireClean = true))
        }
}
