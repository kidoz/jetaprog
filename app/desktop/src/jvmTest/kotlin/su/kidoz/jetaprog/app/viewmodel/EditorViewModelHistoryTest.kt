package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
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
import su.kidoz.jetaprog.app.ui.navigation.NavigationEffect
import su.kidoz.jetaprog.app.ui.navigation.NavigationIntent
import su.kidoz.jetaprog.app.ui.navigation.NavigationViewModel
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.index.InMemorySymbolIndex
import su.kidoz.jetaprog.editor.navigation.index.IndexedNavigationService
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every visit to a document enters navigation history, not only jumps: files opened
 * from the project tree or the tab bar used to be invisible to Recent Files and Back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelHistoryTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()
    private val navigationService = mockk<NavigationService>(relaxed = true)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { fileSystem.readText(any(), any()) } returns Result.success("fun main() {}\nfun other() {}\n")
        every { settingsService.getCurrentSettings() } returns AllSettings()
        every { settingsService.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun openingAFileRecordsTheVisit() =
        runTest {
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.OpenFile("/w/A.kt"))
            viewModel.state.first { it.tabs.size == 1 }

            coVerify(timeout = 2_000, exactly = 1) {
                navigationService.recordNavigation("/w/A.kt", TextPosition(0, 0), any())
            }
            viewModel.dispose()
        }

    @Test
    fun aJumpRecordsItsTargetExactlyOnce() =
        runTest {
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.NavigateTo("/w/B.kt", TextPosition(1, 4)))
            viewModel.state.first { it.tabs.size == 1 && it.cursor.position.line == 1 }

            coVerify(timeout = 2_000, exactly = 1) { navigationService.recordNavigation("/w/B.kt", any(), any()) }
            coVerify(exactly = 1) { navigationService.recordNavigation("/w/B.kt", TextPosition(1, 4), any()) }
            viewModel.dispose()
        }

    @Test
    fun switchingTabsRecordsTheTabShown() =
        runTest {
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.OpenFile("/w/A.kt"))
            viewModel.state.first { it.tabs.size == 1 }
            viewModel.dispatch(EditorIntent.OpenFile("/w/B.kt"))
            viewModel.state.first { it.tabs.size == 2 }

            viewModel.dispatch(EditorIntent.SwitchTab(0))
            viewModel.state.first { it.activeTabIndex == 0 }

            coVerify(timeout = 2_000, exactly = 2) { navigationService.recordNavigation("/w/A.kt", any(), any()) }
            viewModel.dispose()
        }

    @Test
    fun restoringTabsEntersOnlyTheVisibleLocationInHistory() =
        runTest {
            coEvery { fileSystem.exists(any()) } returns true
            val model = editorViewModel()
            try {
                val position = TextPosition(1, 3)
                model.perform(EditorIntent.RestoreSession(listOf("/w/A.kt", "/w/B.kt"), 0, position))
                coVerify(exactly = 1) { navigationService.recordNavigation("/w/A.kt", position, any()) }
                coVerify(exactly = 0) { navigationService.recordNavigation("/w/B.kt", any(), any()) }
            } finally {
                model.dispose()
            }
        }

    private fun editorViewModel(navigationService: NavigationService = this.navigationService): EditorViewModel =
        EditorViewModel(
            fileSystem = fileSystem,
            settingsService = settingsService,
            navigationService = navigationService,
        )

    @Test
    fun jumpsRestoreTheExactOriginAndKeepForwardHistoryAcrossTabs() =
        runTest {
            val service = IndexedNavigationService(InMemorySymbolIndex())
            val navigation = NavigationViewModel(service)
            val model = editorViewModel(service)

            suspend fun replay(
                intent: NavigationIntent,
                path: String,
                position: TextPosition,
            ) {
                navigation.processIntent(intent)
                val jump = navigation.effects.first() as NavigationEffect.NavigateTo
                assertTrue(jump.fromHistory)
                assertEquals(path, jump.filePath)
                model.perform(
                    EditorIntent.NavigateTo(
                        jump.filePath,
                        TextPosition(jump.line, jump.column),
                        jump.scroll,
                        jump.fromHistory,
                    ),
                )
                assertEquals(position, model.state.value.cursor.position)
            }
            try {
                val origin = TextPosition(1, 6)
                val target = TextPosition(0, 4)
                model.perform(EditorIntent.OpenFile("/w/A.kt"))
                model.perform(EditorIntent.MoveCursor(origin))
                model.perform(EditorIntent.NavigateTo("/w/B.kt", target))
                model.perform(EditorIntent.NavigateTo("/w/B.kt", origin))
                replay(NavigationIntent.GoBack, "/w/B.kt", target)
                replay(NavigationIntent.GoBack, "/w/A.kt", origin)
                replay(NavigationIntent.GoForward, "/w/B.kt", target)
                replay(NavigationIntent.GoForward, "/w/B.kt", origin)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun missingDestinationDoesNotMoveTheCurrentCaretOrCreateAVisit() =
        runTest {
            val model = editorViewModel()
            try {
                model.perform(EditorIntent.OpenFile("/w/A.kt"))
                coEvery { fileSystem.readText(any(), any()) } returns Result.failure(IllegalStateException("missing"))
                model.perform(EditorIntent.NavigateTo("/w/missing.kt", TextPosition(1, 7)))
                assertEquals(TextPosition(0, 0), model.state.value.cursor.position)
                coVerify(exactly = 0) { navigationService.recordNavigation("/w/missing.kt", any(), any()) }
            } finally {
                model.dispose()
            }
        }
}
