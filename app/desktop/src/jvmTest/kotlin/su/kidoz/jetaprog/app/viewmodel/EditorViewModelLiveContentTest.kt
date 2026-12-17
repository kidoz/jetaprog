package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.NavigationHighlight
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.services.TextDocumentChangeEvent
import su.kidoz.jetaprog.plugins.runtime.services.EditorServiceImpl
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Navigation asks the editor for the text it currently holds, so results line up with
 * unsaved edits rather than with the file on disk.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelLiveContentTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { fileSystem.readText(any(), any()) } returns Result.success("on disk")
        // Keep virtual time from running save actions while checking the unsaved buffer.
        val settings = AllSettings(editor = EditorSettings(autoSave = false))
        every { settingsService.getCurrentSettings() } returns settings
        every { settingsService.settings } returns MutableStateFlow(settings)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun changeEventsAreBuiltOnlyForSubscribedPluginsAndSharedAcrossHandlers() =
        runTest {
            val service = EditorServiceImpl({ _, _ -> error("unused") }, { _, _ -> error("unused") })
            service.notifyDocumentChanged { error("No subscribers") }
            val model =
                EditorViewModel(
                    fileSystem = fileSystem,
                    settingsService = settingsService,
                    pluginEditorService = service,
                )
            try {
                model.perform(EditorIntent.OpenFile("/w/A.kt"))
                val events = mutableListOf<TextDocumentChangeEvent>()
                val first = service.onDidChangeTextDocument { events.add(it) }
                val second = service.onDidChangeTextDocument { events.add(it) }
                val content = "val a = 1\r\nλ"
                model.perform(EditorIntent.UpdateContent(content))
                assertEquals(2, events.size)
                assertSame(events.first(), events.last())
                val event = events.first()
                assertEquals(content, event.document.getText())
                assertEquals(content, event.contentChanges.single().text)
                assertEquals(
                    TextPosition(1, 1),
                    event.contentChanges
                        .single()
                        .range.end,
                )
                first.dispose()
                model.perform(EditorIntent.UpdateContent("changed again"))
                assertEquals(3, events.size)
                second.dispose()
                service.notifyDocumentChanged { error("Disposed subscribers") }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun navigationHighlightsClearOnEditMovementDismissalAndSwitchingFiles() =
        runTest {
            val model = EditorViewModel(fileSystem = fileSystem, settingsService = settingsService)
            val mark = NavigationHighlight(OffsetRange(3, 7), "Test target")
            val jump = EditorIntent.NavigateTo("/w/A.java", TextPosition(0, 3), highlight = mark)
            try {
                val shown = model.perform(jump)
                assertEquals(mark, shown.navigationHighlight)
                assertEquals(null, shown.cursor.anchor)
                assertEquals("on disk", shown.content)
                assertNull(model.perform(EditorIntent.DismissNavigationHighlight).navigationHighlight)
                model.perform(jump)
                assertNull(model.perform(EditorIntent.MoveCursor(TextPosition.Zero)).navigationHighlight)
                model.perform(jump)
                assertNull(model.perform(EditorIntent.OpenFile("/w/B.kt")).navigationHighlight)
                assertNull(model.perform(EditorIntent.OpenFile(jump.path)).navigationHighlight)
                model.perform(jump)
                assertNull(model.perform(EditorIntent.NavigateTo(jump.path, jump.position)).navigationHighlight)
                model.perform(jump)
                assertNull(model.perform(EditorIntent.UpdateContent("new")).navigationHighlight)
                assertNull(model.perform(jump).navigationHighlight)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun navigationInAVirtualDocumentReusesTheTabAndPreservesLocalEdits() =
        runTest {
            val model = EditorViewModel(fileSystem = fileSystem, settingsService = settingsService)
            val intent =
                EditorIntent.OpenVirtualDocument(
                    DocumentUri("agent-proposal://one"),
                    "Proposed Names.java",
                    "class Names {\r\n    record A() {}\r\n    record B() {}\r\n}",
                    LanguageId.JAVA,
                    position = TextPosition(1, 4),
                    highlight = NavigationHighlight(OffsetRange(19, 25), "Records · Requires Java 16+"),
                )
            try {
                val first = model.perform(intent)
                assertEquals(intent.position, first.cursor.position)
                assertEquals(intent.highlight, first.navigationHighlight)
                model.perform(EditorIntent.OpenFile("/w/A.kt"))
                val offset = intent.content.lastIndexOf("record")
                val nextMark = requireNotNull(intent.highlight).copy(range = OffsetRange(offset, offset + 6))
                val second = model.perform(intent.copy(position = TextPosition(2, 4), highlight = nextMark))
                assertEquals(nextMark, second.navigationHighlight)
                assertEquals(2, second.tabs.size)
                assertEquals(intent.uri, second.activeDocumentUri)
                assertEquals(TextPosition(2, 4), second.cursor.position)
                val edited = model.perform(EditorIntent.UpdateContent("local change"))
                model.perform(EditorIntent.Save)
                val reopened = model.perform(intent)
                assertNull(reopened.navigationHighlight)
                assertEquals("local change", reopened.content)
                assertEquals(edited.cursor.position, reopened.cursor.position)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun unsavedEditsAreVisibleForActiveAndBackgroundTabs() =
        runTest {
            val viewModel = EditorViewModel(fileSystem = fileSystem, settingsService = settingsService)

            viewModel.dispatch(EditorIntent.OpenFile("/w/A.kt"))
            viewModel.state.first { it.tabs.size == 1 }
            viewModel.perform(EditorIntent.UpdateContent("edited in A"))
            assertEquals("edited in A", viewModel.openDocumentContent("/w/A.kt"))

            viewModel.dispatch(EditorIntent.OpenFile("/w/B.kt"))
            viewModel.state.first { it.tabs.size == 2 }

            assertEquals("edited in A", viewModel.openDocumentContent("/w/A.kt"))
            assertEquals("on disk", viewModel.openDocumentContent("/w/B.kt"))
            assertNull(viewModel.openDocumentContent("/w/Closed.kt"))
            viewModel.dispose()
        }
}
