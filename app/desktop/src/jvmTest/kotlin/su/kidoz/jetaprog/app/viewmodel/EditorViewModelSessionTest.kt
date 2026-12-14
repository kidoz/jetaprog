package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorEffect
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelSessionTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { fileSystem.readText(any(), any()) } returns Result.success("fun main() {}")
        every { settingsService.getCurrentSettings() } returns AllSettings()
        every { settingsService.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun restoreSessionReopensSurvivingTabsWithActiveCursor() =
        runTest {
            coEvery { fileSystem.exists(any()) } returns true
            coEvery { fileSystem.exists("/project/src/Missing.kt") } returns false
            val viewModel = EditorViewModel(fileSystem, settingsService)

            val cursor = TextPosition(0, 5)
            viewModel.dispatch(
                EditorIntent.RestoreSession(
                    filePaths =
                        listOf(
                            "/project/src/A.kt",
                            "/project/src/Missing.kt",
                            "/project/src/B.kt",
                        ),
                    activeTabIndex = 2,
                    cursor = cursor,
                ),
            )
            val state =
                viewModel.state.first {
                    it.tabs.size == 2 && it.cursor.position == cursor
                }

            assertEquals(listOf("A.kt", "B.kt"), state.tabs.map { it.name })
            assertEquals(1, state.activeTabIndex)
            assertEquals("file:///project/src/B.kt", state.activeDocumentUri?.value)
            viewModel.dispose()
        }

    @Test
    fun restoresEveryTabsCursorByPathAndClampsShortenedFiles() =
        runTest {
            coEvery { fileSystem.exists(any()) } returns true
            coEvery { fileSystem.exists("/project/Missing.kt") } returns false
            val original = EditorViewModel(fileSystem, settingsService)
            val restored = EditorViewModel(fileSystem, settingsService)
            try {
                original.perform(EditorIntent.OpenFile("/project/A.kt"))
                original.perform(EditorIntent.MoveCursor(TextPosition(0, 5)))
                original.perform(EditorIntent.OpenFile("/project/B.kt"))
                original.perform(EditorIntent.MoveCursor(TextPosition(0, 10)))
                val cursors =
                    original.state.value.tabs.associate { tab ->
                        tab.uri.value.removePrefix("file://") to requireNotNull(original.openDocumentCursor(tab.uri))
                    }
                coEvery { fileSystem.readText("/project/B.kt", any()) } returns Result.success("short")
                restored.perform(
                    EditorIntent.RestoreSession(
                        filePaths = listOf("/project/A.kt", "/project/Missing.kt", "/project/B.kt"),
                        activeTabIndex = 0,
                        cursors = cursors,
                    ),
                )
                assertEquals(TextPosition(0, 5), restored.state.value.cursor.position)
                assertEquals(TextPosition(0, 5), restored.openDocumentCursor(DocumentUri.file("/project/B.kt")))
                restored.perform(EditorIntent.SwitchTab(1))
                assertEquals(TextPosition(0, 5), restored.state.value.cursor.position)
                assertEquals(
                    "B.kt",
                    restored.state.value.activeTab
                        ?.name,
                )
            } finally {
                original.dispose()
                restored.dispose()
            }
        }

    @Test
    fun restoreShowsOnlyTheSavedFileDespiteAnUnreadableEarlierTab() =
        runTest {
            coEvery { fileSystem.exists(any()) } returns true
            coEvery { fileSystem.readText("/p/broken.kt", any()) } returns Result.failure(IOException("gone"))
            val model = EditorViewModel(fileSystem, settingsService)
            val shown = mutableListOf<String?>()
            val observer =
                backgroundScope.launch(Dispatchers.Unconfined) {
                    model.state
                        .map { it.activeTab?.name }
                        .distinctUntilChanged()
                        .toList(shown)
                }
            try {
                val state =
                    model.perform(
                        EditorIntent.RestoreSession(
                            filePaths = listOf("/p/broken.kt", "/p/a.kt", "/p/b.kt", "/p/c.kt", "/p/c.kt"),
                            activeTabIndex = 2,
                            cursor = TextPosition(0, 3),
                        ),
                    )
                assertEquals(listOf(null, "b.kt"), shown)
                assertEquals(listOf("a.kt", "b.kt", "c.kt"), state.tabs.map { it.name })
                assertEquals(1, state.activeTabIndex)
                assertEquals(TextPosition(0, 3), state.cursor.position)
                assertTrue(state.tokens.isNotEmpty())
                assertTrue(
                    model.effects
                        .take(4)
                        .toList()
                        .any { it is EditorEffect.ShowError },
                )
            } finally {
                observer.cancel()
                model.dispose()
            }
        }

    @Test
    fun restoreCompletesBeforeTheShellCollectsALargeWorkspaceOfOpenEvents() =
        runTest {
            coEvery { fileSystem.exists(any()) } returns true
            val model = EditorViewModel(fileSystem, settingsService)
            val paths = List(80) { "/p/$it.kt" }
            try {
                val state = model.perform(EditorIntent.RestoreSession(paths, activeTabIndex = 17))
                assertEquals("17.kt", state.activeTab?.name)
                val events = model.effects.take(paths.size).toList()
                assertEquals(paths, events.filterIsInstance<EditorEffect.FileOpened>().map { it.path })
            } finally {
                model.dispose()
            }
        }

    @Test
    fun switchingTabsRetainsDirtyContentInMemory() =
        runTest {
            coEvery { fileSystem.readText("/project/A.kt", any()) } returns Result.success("original A")
            coEvery { fileSystem.readText("/project/B.kt", any()) } returns Result.success("original B")
            // The tab must stay dirty with the text as typed; auto-save would append its
            // final newline to the buffer while the test's clock runs ahead.
            val noAutoSave = AllSettings().let { it.copy(editor = it.editor.copy(autoSave = false)) }
            every { settingsService.getCurrentSettings() } returns noAutoSave
            every { settingsService.settings } returns MutableStateFlow(noAutoSave)
            val viewModel = EditorViewModel(fileSystem, settingsService)

            viewModel.dispatch(EditorIntent.OpenFile("/project/A.kt"))
            viewModel.state.first { it.activeTab?.name == "A.kt" }
            viewModel.dispatch(EditorIntent.UpdateContent("edited A"))
            viewModel.state.first { it.content == "edited A" }
            viewModel.dispatch(EditorIntent.OpenFile("/project/B.kt"))
            viewModel.state.first { it.activeTab?.name == "B.kt" }
            viewModel.dispatch(EditorIntent.SwitchTab(0))
            val restored = viewModel.state.first { it.activeTab?.name == "A.kt" }

            assertEquals("edited A", restored.content)
            assertTrue(restored.activeTab?.isDirty == true)
            viewModel.dispose()
        }

    @Test
    fun closingTheLastDocumentDropsHighlightingEvenWhenSemanticResultsArriveLate() =
        runTest {
            // Let the token collector resume only after the document has closed.
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val viewModel = EditorViewModel(fileSystem, settingsService)
            try {
                for (close in listOf(EditorIntent.CloseTab(0), EditorIntent.CloseAllTabs())) {
                    val opened = viewModel.perform(EditorIntent.OpenFile("/project/A.kt"))
                    assertTrue(opened.tokens.isNotEmpty())
                    viewModel.perform(close)
                    viewModel.perform(EditorIntent.ApplySemanticTokens(listOf(0, 4, 4, 0, 0), listOf("function")))
                    advanceUntilIdle()
                    val state = viewModel.state.value
                    assertTrue(state.tabs.isEmpty())
                    assertTrue(state.tokens.isEmpty())
                }
            } finally {
                viewModel.dispose()
            }
        }

    @Test
    fun dirtyTabRequiresConfirmationBeforeClosing() =
        runTest {
            val viewModel = EditorViewModel(fileSystem, settingsService)
            viewModel.dispatch(EditorIntent.OpenFile("/project/A.kt"))
            viewModel.state.first { it.activeTab != null }
            viewModel.dispatch(EditorIntent.UpdateContent("edited"))
            viewModel.state.first { it.activeTab?.isDirty == true }
            val confirmation = async { viewModel.effects.first { it is EditorEffect.ShowConfirmation } }

            viewModel.dispatch(EditorIntent.CloseTab(0))
            val effect = confirmation.await() as EditorEffect.ShowConfirmation

            assertEquals(1, viewModel.state.value.tabs.size)
            effect.onConfirm()
            advanceUntilIdle()
            assertTrue(
                viewModel.state.value.tabs
                    .isEmpty(),
            )
            viewModel.dispose()
        }
}
