package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.ui.WorkspaceViewportHost
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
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
import kotlin.test.assertNull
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

    @Test
    fun stopPreservesTheQueryAndEnterRetriesAnInterruptedRead() =
        runComposeUiTest {
            val fs = stubFileSystem()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            coEvery { fs.readText("/proj/src/a.kt", any()) } coAnswers {
                started.complete(Unit)
                release.await()
                Result.success("old")
            }
            val vm = TextSearchViewModel("/proj", fs)
            try {
                setContent { JetaProgTheme { FindInFilesPanel(vm, { _, _, _ -> }) } }
                val field = onNodeWithContentDescription("Search project text")
                field.performTextInput("old")
                waitUntil("reading") { started.isCompleted }
                onNodeWithContentDescription("Stop search").performClick()
                release.complete(Unit)
                onNodeWithText("Search stopped. Press Enter to retry.").assertIsDisplayed()
                assertEquals("old", vm.state.value.query)
                field.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                waitUntil("retry") { vm.state.value.searched }
                assertEquals(1, vm.state.value.totalMatches)
            } finally {
                release.complete(Unit)
                vm.dispose()
            }
        }

    @Test
    fun keyboardReachesOffscreenResultsAndRetainsFullCoordinates() =
        runComposeUiTest {
            val fs = stubFileSystem()
            val longLine = "x".repeat(4000) + "old last" + "z".repeat(3000)
            coEvery { fs.readText("/proj/src/a.kt", any()) } returns
                Result.success("old example\n".repeat(99) + longLine)
            val vm = TextSearchViewModel("/proj", fs)
            var opened: Triple<String, Int, Int>? = null
            try {
                setContent {
                    JetaProgTheme {
                        FindInFilesPanel(
                            vm,
                            { path, line, col -> opened = Triple(path, line, col) },
                            Modifier.size(300.dp, 350.dp),
                        )
                    }
                }
                val field = onNodeWithContentDescription("Search project text")
                field.performTextInput("old")
                waitUntil("results") { vm.state.value.searched }
                field.performKeyInput { pressKey(Key.DirectionDown) }
                val header = onNodeWithText("a.kt")
                header.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
                onNodeWithText("1  old example").assertIsFocused().performKeyInput { pressKey(Key.MoveEnd) }
                val last = onNodeWithText("old last", substring = true)
                last.assertIsFocused().assertIsDisplayed().performKeyInput { pressKey(Key.Enter) }
                assertEquals(Triple("/proj/src/a.kt", 99, 4000), opened)
                onNodeWithText("z".repeat(200), substring = true).assertDoesNotExist()
                last.performKeyInput { pressKey(Key.DirectionLeft) }
                header.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                field.assertIsFocused()
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun previewShowsExpandedGroupsAndExcludesUnsavedFiles() =
        runComposeUiTest {
            val fs = stubFileSystem()
            coEvery { fs.listDirectory("/proj/src") } returns
                Result.success(
                    listOf(
                        "Account.kt",
                        "Settings.kt",
                        "Profile.kt",
                    ).map { fileEntry(it, "/proj/src/$it", isFile = true) },
                )
            coEvery { fs.readText(any(), any()) } returns Result.success("val userId = 1\nreturn userName")
            val vm = TextSearchViewModel("/proj", fs)
            val dirty = mutableStateOf(setOf("/proj/src/Settings.kt"))
            try {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        FindInFilesPanel(
                            vm,
                            { _, _, _ -> },
                            Modifier.size(340.dp, 480.dp),
                            dirtyOpenPaths = dirty.value,
                        )
                    }
                }
                runOnIdle {
                    vm.toggleRegex()
                    vm.setQuery("user(\\w+)")
                    vm.setReplacement("account$1")
                }
                waitUntil("results") { vm.state.value.searched }
                onNodeWithContentDescription("Toggle replace in files").performClick()
                onNodeWithContentDescription("Replace with").performClick()
                onNode(isRoot() and hasAnyDescendant(hasText("Find in Files"))).saveUiArtifacts("search-results")
                onNodeWithText("Replace All…").performClick()
                waitUntil("preview") { vm.state.value.preview != null }
                onNodeWithText("4 changes in 2 files").assertIsDisplayed()
                onNodeWithText("Skipped · unsaved").assertIsDisplayed()
                onNodeWithText("Cancel").assertIsFocused()
                onNodeWithText("4 changes in 2 files").onParent().saveUiArtifacts("search-preview")
                onNodeWithText("▸ src/Account.kt").performClick()
                waitUntil("second substitution") {
                    onAllNodesWithText("accountName", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithContentDescription("Include match 2 in /proj/src/Account.kt").performClick()
                onNodeWithText("Replace 3 matches").assertIsDisplayed()
                onNodeWithContentDescription("Include src/Profile.kt").performClick()
                onNodeWithText("Replace 1 match").assertIsDisplayed()
                runOnIdle {
                    dirty.value =
                        vm.state.value.results
                            .map { it.filePath }
                            .toSet()
                }
                onNodeWithText("Replace 0 matches").assertIsNotEnabled()
                onNodeWithText("Cancel").performClick()
                assertNull(vm.state.value.preview)
            } finally {
                vm.dispose()
            }
        }
}
