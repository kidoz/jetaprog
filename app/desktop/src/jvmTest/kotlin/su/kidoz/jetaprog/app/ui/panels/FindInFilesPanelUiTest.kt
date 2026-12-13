package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.ui.WorkspaceViewportHost
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.app.viewmodel.TextSearchViewModel
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Rendered interaction tests for the Find-in-Files panel's replace mode:
 * the toggle reveals the replacement field and Replace All action, and the
 * confirmation request reaches the view model.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class FindInFilesPanelUiTest {
    private val scheduler = TestCoroutineScheduler()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun replaceModeShowsReplaceFieldAndReplaceAllAction() =
        runComposeUiTest {
            val viewModel = TextSearchViewModel("/proj", stubFileSystem())
            setContent {
                JetaProgTheme(darkTheme = true) {
                    FindInFilesPanel(viewModel = viewModel, onOpenMatch = { _, _, _ -> })
                }
            }

            onNodeWithText("Replace All…").assertDoesNotExist()
            runOnIdle { viewModel.setQuery("old") }
            waitUntil("search results") { viewModel.state.value.searched }

            onNodeWithContentDescription("Toggle replace in files", useUnmergedTree = true).performClick()

            onNodeWithText("Replace with").assertIsDisplayed()
            onNodeWithText("Replace All…").assertIsDisplayed()
            runOnIdle { viewModel.dispose() }
        }

    @Test
    fun replaceAllActionOpensConfirmationAndCancelClosesIt() =
        runComposeUiTest {
            val viewModel = TextSearchViewModel("/proj", stubFileSystem())
            setContent {
                JetaProgTheme(darkTheme = true) {
                    FindInFilesPanel(viewModel = viewModel, onOpenMatch = { _, _, _ -> })
                }
            }
            runOnIdle {
                viewModel.setQuery("old")
                viewModel.setReplacement("new")
            }
            waitUntil("search results") { viewModel.state.value.searched }

            onNodeWithContentDescription("Toggle replace in files", useUnmergedTree = true).performClick()
            onNodeWithText("Replace All…").performClick()
            runOnIdle { assertTrue(viewModel.state.value.awaitingReplaceConfirmation) }

            runOnIdle { viewModel.cancelReplaceAll() }
            runOnIdle { assertFalse(viewModel.state.value.awaitingReplaceConfirmation) }
            runOnIdle { viewModel.dispose() }
        }

    @Test
    fun searchFocusAndGroupedResultsPreserveNavigationCoordinates() =
        runComposeUiTest {
            val vm = TextSearchViewModel("/proj", stubFileSystem())
            var opened: Triple<String, Int, Int>? = null
            setContent {
                JetaProgTheme {
                    FindInFilesPanel(vm, { path, line, column -> opened = Triple(path, line, column) })
                }
            }
            val field = onNodeWithContentDescription("Search project text")
            field.assertIsFocused().performTextInput("old")
            waitUntil("search results") { vm.state.value.searched }
            onNodeWithText("src").assertIsDisplayed()
            field.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("a.kt").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("val old", substring = true).assertDoesNotExist()
            onNodeWithText("a.kt").performClick()
            onNodeWithText("val old", substring = true).performClick()
            assertEquals(Triple("/proj/src/a.kt", 0, 4), opened)
            onNodeWithContentDescription("Clear search").performClick()
            field.assertIsFocused()
            runOnIdle {
                assertTrue(
                    vm.state.value.results
                        .isEmpty(),
                )
                vm.dispose()
            }
        }

    @Test
    fun searchAndTerminalRestoreFocusAndPositionAcrossPanelChanges() =
        runComposeUiTest {
            val files = stubFileSystem()
            coEvery { files.readText("/proj/src/a.kt", any()) } returns
                Result.success((1..160).joinToString("\n") { "old result $it." })
            val vm = TextSearchViewModel("/proj", files)
            val term = TerminalTab(1, "Shell", ".", errorMessages = List(160) { "error $it." })
            val search = mutableStateOf(true)
            try {
                setContent {
                    JetaProgTheme {
                        WorkspaceViewportHost(vm) {
                            if (search.value) {
                                FindInFilesPanel(vm, { _, _, _ -> })
                            } else {
                                TerminalPanel(TerminalState(listOf(term), 0), {}, embedded = true)
                            }
                        }
                    }
                }
                val field = onNodeWithContentDescription("Search project text")
                field.assertIsFocused().performTextInput("old")
                waitUntil("search results") { vm.state.value.searched }
                onNodeWithContentDescription("Toggle replace in files", useUnmergedTree = true).performClick()
                val list = onNode(hasScrollToIndexAction())
                list.performScrollToIndex(60)
                val result = onNodeWithText("old result 61.", substring = true)
                val top = result.assertIsDisplayed().getBoundsInRoot().top
                runOnIdle { search.value = false }
                val input = onNodeWithContentDescription("Terminal input")
                input.assertIsFocused()
                onNodeWithText("error 159.", substring = true).assertIsDisplayed()
                list.performScrollToIndex(40)
                val error = onNodeWithText("error 41.", substring = true)
                val errorTop = error.assertIsDisplayed().getBoundsInRoot().top
                runOnIdle { search.value = true }
                field.assertIsFocused()
                onNodeWithText("Replace with").assertIsDisplayed()
                assertEquals(top, result.assertIsDisplayed().getBoundsInRoot().top)
                runOnIdle { search.value = false }
                input.assertIsFocused()
                assertEquals(errorTop, error.assertIsDisplayed().getBoundsInRoot().top)
                runOnIdle { search.value = true }
                list.performScrollToIndex(0)
                onNodeWithText("a.kt").performClick()
                result.assertDoesNotExist()
                runOnIdle { search.value = false }
                input.assertIsFocused()
                runOnIdle { search.value = true }
                onNodeWithText("a.kt").assertIsDisplayed()
                onNodeWithText("old result 1.", substring = true).assertDoesNotExist()
                onNodeWithText("a.kt").performClick()
                onNodeWithText("old result 1.", substring = true).assertIsDisplayed()
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun invalidExpressionHasDistinctFeedbackAndEscapeClearsIt() =
        runComposeUiTest {
            val vm = TextSearchViewModel("/proj", stubFileSystem())
            setContent { JetaProgTheme { FindInFilesPanel(vm, { _, _, _ -> }) } }
            onNodeWithContentDescription("Regular expression").performClick()
            val field = onNodeWithContentDescription("Search project text")
            field.performClick().performTextInput("[")
            onNodeWithText("Invalid regular expression").assertIsDisplayed()
            onNodeWithText("No matches found").assertDoesNotExist()
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Invalid regular expression").assertDoesNotExist()
            runOnIdle { vm.dispose() }
        }

    private fun stubFileSystem(): FileSystem {
        val fileSystem = mockk<FileSystem>()
        coEvery { fileSystem.listDirectory("/proj") } returns
            Result.success(listOf(fileEntry("src", "/proj/src", isDirectory = true)))
        coEvery { fileSystem.listDirectory("/proj/src") } returns
            Result.success(
                listOf(
                    fileEntry("a.kt", "/proj/src/a.kt", isFile = true),
                    fileEntry("b.kt", "/proj/src/b.kt", isFile = true),
                ),
            )
        coEvery { fileSystem.readText(any(), any()) } answers {
            when (arg<String>(0)) {
                "/proj/src/a.kt" -> Result.success("val old = 1\n")
                else -> Result.success("no match\n")
            }
        }
        coEvery { fileSystem.writeText(any(), any(), any()) } returns Result.success(Unit)
        return fileSystem
    }

    private fun fileEntry(
        name: String,
        path: String,
        isDirectory: Boolean = false,
        isFile: Boolean = false,
    ): FileEntry =
        FileEntry(
            name = name,
            path = path,
            isDirectory = isDirectory,
            isFile = isFile,
            isSymbolicLink = false,
            size = 10L,
            lastModified = 0L,
            isHidden = false,
        )
}
