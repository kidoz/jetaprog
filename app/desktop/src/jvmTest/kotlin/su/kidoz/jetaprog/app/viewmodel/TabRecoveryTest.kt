package su.kidoz.jetaprog.app.viewmodel

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorEffect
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TabRecoveryTest {
    private val root = Files.createTempDirectory("tab-recovery").toRealPath().toFile()
    private val keep = root.resolve("Keep.kt").apply { writeText("keep") }
    private val lost = root.resolve("Lost.kt").apply { writeText("source") }
    private val next = root.resolve("Next.kt").apply { writeText("next") }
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

    private suspend fun openPair() {
        editor.perform(EditorIntent.OpenFile(keep.path))
        editor.perform(EditorIntent.UpdateContent("keep editing"))
        editor.perform(EditorIntent.OpenFile(lost.path))
        editor.perform(EditorIntent.UpdateContent("local edit"))
    }

    private suspend fun prompt(action: EditorIntent): EditorEffect.ShowConfirmation {
        editor.perform(action)
        return withTimeout(5000) { editor.effects.first { it is EditorEffect.ShowConfirmation } }
            as EditorEffect.ShowConfirmation
    }

    @Test
    fun lateSingleDiscard() = lateDiscard(EditorIntent.CloseTab(1))

    @Test
    fun lateOthersDiscard() = lateDiscard(EditorIntent.CloseOtherTabs(0))

    @Test
    fun lateAllDiscard() = lateDiscard(EditorIntent.CloseAllTabs())

    private fun lateDiscard(action: EditorIntent) =
        runBlocking {
            openPair()
            val old = prompt(action)
            assertTrue(lost.delete())
            editor.perform(EditorIntent.RecheckPath(lost.path))
            old.onConfirm()
            val state = editor.stateForTransition()
            assertEquals(2, state.tabs.size)
            assertEquals("local edit", state.content)
            assertTrue(assertNotNull(state.activeTab).isMissing)
            assertFalse(lost.exists())
        }

    @Test
    fun closeOthersNeverSavesKeptTab() =
        runBlocking {
            openPair()
            assertNotNull(prompt(EditorIntent.CloseOtherTabs(0)).onSave).invoke()
            val state = editor.stateForTransition()
            assertEquals("keep", keep.readText())
            assertEquals("local edit\n", lost.readText())
            assertEquals("keep editing", state.content)
            assertEquals(1, state.tabs.size)
        }

    @Test
    fun closeAllDoesNotDiscardLaterTabs() =
        runBlocking {
            openPair()
            val old = prompt(EditorIntent.CloseAllTabs())
            editor.perform(EditorIntent.OpenFile(next.path))
            editor.perform(EditorIntent.UpdateContent("unsaved new file"))
            old.onConfirm()
            val state = editor.stateForTransition()
            assertEquals(3, state.tabs.size)
            assertEquals("unsaved new file", state.content)
        }

    @Test
    fun recoverBackgroundDraftAndCloseOnlyItsNewTab() =
        runBlocking {
            editor.perform(EditorIntent.OpenFile(lost.path))
            val uri = DocumentUri.file(lost.path)
            val draft = ReplacementPreview(0, 3, "new", 3, 3)
            editor.perform(EditorIntent.SetReplacementPreview(uri, 1, draft))
            editor.perform(EditorIntent.OpenFile(keep.path))
            val active = editor.perform(EditorIntent.MoveToDocumentEnd)
            assertTrue(lost.delete())
            editor.perform(EditorIntent.CloseTab(0))
            val request = assertNotNull(editor.tabRecovery.value)
            val source = editor.closeFiles(request, editor.state.value).single()
            assertFalse(editor.recoverTransitionFile(source, next.path, request))
            assertEquals("next", next.readText())
            val saved = root.resolve("Saved.kt")
            assertTrue(editor.recoverTransitionFile(source, saved.path, request))
            assertEquals("newrce", saved.readText())
            val ready = assertNotNull(editor.tabRecovery.value)
            assertEquals(setOf(DocumentUri.file(saved.path)), ready.targets)
            assertEquals(2, editor.state.value.tabs.size)
            assertEquals(active.cursor, editor.state.value.cursor)
            assertEquals(active.activeDocumentUri, editor.state.value.activeDocumentUri)
            editor.respondToTabRecovery(ready, emptyList(), save = true)
            assertEquals(
                "Keep.kt",
                editor.state.value.tabs
                    .single()
                    .name,
            )
            assertFalse(lost.exists())
        }

    @Test
    fun closeOthersSavesOnlyRemainingTargetsAfterRecovery() =
        runBlocking {
            openPair()
            editor.perform(EditorIntent.OpenFile(next.path))
            editor.perform(EditorIntent.UpdateContent("new contents"))
            assertTrue(lost.delete())
            editor.perform(EditorIntent.CloseOtherTabs(0))
            val request = assertNotNull(editor.tabRecovery.value)
            val files = editor.closeFiles(request, editor.state.value)
            assertEquals(listOf("Lost.kt", "Next.kt"), files.map { it.tab.name })
            val saved = root.resolve("copy.kt")
            assertTrue(editor.recoverTransitionFile(files.first(), saved.path, request))
            val remaining = assertNotNull(editor.tabRecovery.value)
            editor.respondToTabRecovery(remaining, editor.closeFiles(remaining, editor.state.value), save = true)
            assertEquals("keep editing", editor.state.value.content)
            assertTrue(
                editor.state.value.tabs
                    .single()
                    .isDirty,
            )
            assertEquals("keep", keep.readText())
            assertEquals("local edit", saved.readText())
            assertEquals("new contents\n", next.readText())
        }

    @Test
    fun closeAllCancelAndReviewLeavePreviouslyRecoveredCopyOpen() =
        runBlocking {
            openPair()
            assertTrue(keep.delete())
            assertTrue(lost.delete())
            editor.perform(EditorIntent.CloseAllTabs())
            val request = assertNotNull(editor.tabRecovery.value)
            val files = editor.closeFiles(request, editor.state.value)
            val saved = root.resolve("copy.kt")
            assertTrue(editor.recoverTransitionFile(files.last(), saved.path, request))
            val remaining = assertNotNull(editor.tabRecovery.value)
            editor.cancelTabRecovery(remaining)
            assertNull(editor.tabRecovery.value)
            assertFalse(editor.recoverTransitionFile(files.first(), root.resolve("other.kt").path, remaining))
            editor.perform(EditorIntent.CloseAllTabs())
            editor.reviewTabRecovery(assertNotNull(editor.tabRecovery.value))
            assertEquals("keep editing", editor.state.value.content)
            assertEquals(2, editor.state.value.tabs.size)
            assertEquals("local edit", saved.readText())
            assertNull(editor.tabRecovery.value)
        }

    @Test
    fun discardChecksRevisionsAndRejectsAnExpandedGroup() =
        runBlocking {
            openPair()
            assertTrue(lost.delete())
            editor.perform(EditorIntent.CloseAllTabs())
            val request = assertNotNull(editor.tabRecovery.value)
            val files = editor.closeFiles(request, editor.state.value)
            editor.perform(EditorIntent.UpdateContent("updated"))
            editor.respondToTabRecovery(request, files, save = false)
            assertEquals("updated", editor.state.value.content)
            val reviewed = editor.closeFiles(request, editor.state.value)
            editor.perform(EditorIntent.OpenFile(next.path))
            editor.respondToTabRecovery(request, reviewed, save = false)
            assertEquals(3, editor.state.value.tabs.size)
            assertNull(editor.tabRecovery.value)
            editor.perform(EditorIntent.CloseAllTabs())
            val latest = assertNotNull(editor.tabRecovery.value)
            editor.respondToTabRecovery(latest, editor.closeFiles(latest, editor.state.value), save = false)
            assertTrue(
                editor.state.value.tabs
                    .isEmpty(),
            )
            assertEquals("keep", keep.readText())
            assertFalse(lost.exists())
        }

    @Test
    fun saveResponseChecksMissingPathsBeforeWritingAnyTab() =
        runBlocking {
            openPair()
            val old = prompt(EditorIntent.CloseAllTabs())
            assertTrue(lost.delete())
            assertNotNull(old.onSave).invoke()
            editor.stateForTransition()
            assertNotNull(editor.tabRecovery.value)
            assertEquals("keep", keep.readText())
            assertFalse(lost.exists())
            assertEquals(2, editor.state.value.tabs.size)
        }
}
