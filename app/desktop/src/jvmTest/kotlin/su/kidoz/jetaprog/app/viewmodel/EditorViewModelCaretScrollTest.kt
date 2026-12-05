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
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every caret the text field is asked to follow says how the viewport receives it. Navigation
 * moves the viewport on its own; edits and selections made in the field keep it, as in IntelliJ IDEA.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelCaretScrollTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()
    private val navigationService = mockk<NavigationService>(relaxed = true)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { fileSystem.readText(any(), any()) } returns Result.success((1..20).joinToString("\n") { "line $it" })
        every { settingsService.getCurrentSettings() } returns AllSettings()
        every { settingsService.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun editorViewModel(): EditorViewModel =
        EditorViewModel(
            fileSystem = fileSystem,
            settingsService = settingsService,
            navigationService = navigationService,
        )

    @Test
    fun navigatingToAPositionPlacesItLikeAJump() =
        runTest {
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.NavigateTo("/w/A.kt", TextPosition(5, 2)))
            viewModel.state.first { it.cursor.position == TextPosition(5, 2) && it.caretSyncVersion > 0 }

            assertEquals(CaretScroll.Center, viewModel.state.value.caretSyncScroll)

            // Next and previous method navigate as well, but as a step.
            viewModel.dispatch(EditorIntent.NavigateTo("/w/A.kt", TextPosition(2, 0), scroll = CaretScroll.Backward))
            viewModel.state.first {
                it.cursor.position == TextPosition(2, 0) && it.caretSyncScroll == CaretScroll.Backward
            }

            assertEquals(CaretScroll.Backward, viewModel.state.value.caretSyncScroll)
            viewModel.dispose()
        }

    @Test
    fun revealingALinePlacesItLikeAJump() =
        runTest {
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.OpenFile("/w/A.kt"))
            viewModel.state.first { it.tabs.size == 1 }

            viewModel.dispatch(EditorIntent.ScrollToLine(3))
            viewModel.state.first { it.caretSyncVersion > 0 }

            assertEquals(CaretScroll.Center, viewModel.state.value.caretSyncScroll)
            viewModel.dispose()
        }

    @Test
    fun aSelectionMadeInTheFieldIsOnlyRecorded() =
        runTest {
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.OpenFile("/w/A.kt"))
            viewModel.state.first { it.tabs.size == 1 }

            val range = TextRange(TextPosition(1, 2), TextPosition(3, 4))
            viewModel.dispatch(EditorIntent.SelectionChanged(range, reversed = true))
            viewModel.state.first { it.cursor.position == range.start }

            assertEquals(range.end, viewModel.state.value.cursor.anchor)
            assertEquals(0L, viewModel.state.value.caretSyncVersion, "the field is showing the selection already")
            viewModel.dispose()
        }

    @Test
    fun aProgrammaticSelectionKeepsTheViewportUnlessAskedOtherwise() =
        runTest {
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.OpenFile("/w/A.kt"))
            viewModel.state.first { it.tabs.size == 1 }

            val range = TextRange(TextPosition(1, 2), TextPosition(3, 4))
            viewModel.dispatch(EditorIntent.Select(range))
            viewModel.state.first { it.caretSyncVersion == 1L }
            assertEquals(CaretScroll.Keep, viewModel.state.value.caretSyncScroll)

            viewModel.dispatch(EditorIntent.Select(range, scroll = CaretScroll.Forward))
            viewModel.state.first { it.caretSyncVersion == 2L }
            assertEquals(CaretScroll.Forward, viewModel.state.value.caretSyncScroll)
            viewModel.dispose()
        }

    @Test
    fun anEditKeepsTheViewport() =
        runTest {
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.OpenFile("/w/A.kt"))
            viewModel.state.first { it.tabs.size == 1 }
            viewModel.dispatch(EditorIntent.MoveCursor(TextPosition(4, 0)))

            viewModel.dispatch(EditorIntent.DuplicateLine)
            viewModel.state.first { it.caretSyncVersion > 0 }

            assertEquals(TextPosition(5, 0), viewModel.state.value.cursor.position)
            assertEquals(CaretScroll.Keep, viewModel.state.value.caretSyncScroll)
            viewModel.dispose()
        }
}
