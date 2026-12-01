package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import su.kidoz.jetaprog.vcs.GitCommit
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class VcsPerspectiveUiTest {
    @Test
    fun alignedDiffAndIndexLabelsInDarkTheme() = checkDiff(dark = true)

    @Test
    fun alignedDiffAndIndexLabelsInLightTheme() = checkDiff(dark = false)

    private fun checkDiff(dark: Boolean) =
        runComposeUiTest {
            val state =
                MutableStateFlow(
                    GitState(
                        selected = GitChange("src/Main.kt", GitChangeType.MODIFIED, staged = false),
                        diff = "@@ -1,3 +1,4 @@\n before\n-old\n+new\n+extra\n after\n",
                    ),
                )
            val vm = mockk<GitViewModel>()
            every { vm.state } returns state
            setContent { JetaProgTheme(darkTheme = dark) { VcsMainArea(vm) } }
            onNodeWithText("Before — Index").assertIsDisplayed()
            onNodeWithText("After — Working tree").assertIsDisplayed()
            onAllNodesWithText("before").assertCountEquals(2)
            onAllNodesWithText("after").assertCountEquals(2)
            val rows = onAllNodesWithText("after").fetchSemanticsNodes()
            assertEquals(rows[0].boundsInRoot.top, rows[1].boundsInRoot.top)
            onRoot().saveUiArtifacts("git-aligned-${if (dark) "dark" else "light"}")
            runOnIdle { state.value = state.value.copy(selected = state.value.selected?.copy(staged = true)) }
            onNodeWithText("Before — HEAD").assertIsDisplayed()
            onNodeWithText("After — Index").assertIsDisplayed()
        }

    @Test
    fun initialDiffLoadShowsLoadingInsteadOfNoChanges() =
        runComposeUiTest {
            val vm = mockk<GitViewModel>()
            every { vm.state } returns
                MutableStateFlow(
                    GitState(
                        selected = GitChange("src/Main.kt", GitChangeType.MODIFIED, staged = false),
                        isDiffLoading = true,
                    ),
                )
            setContent { JetaProgTheme { VcsMainArea(vm) } }

            onNodeWithText("Loading diff…").assertIsDisplayed()
            onNodeWithText("No text changes to display.").assertDoesNotExist()
        }

    @Test
    fun completedEmptyPreviewStaysStableDuringRefresh() =
        runComposeUiTest {
            val vm = mockk<GitViewModel>()
            every { vm.state } returns
                MutableStateFlow(
                    GitState(
                        selected = GitChange("src/Main.kt", GitChangeType.MODIFIED, staged = false),
                        isDiffLoading = true,
                        isDiffLoaded = true,
                    ),
                )
            setContent { JetaProgTheme { VcsMainArea(vm) } }

            onNodeWithText("No text changes to display.").assertIsDisplayed()
            onNodeWithText("Loading diff…").assertDoesNotExist()
        }

    @Test
    fun binaryPreviewExplainsWhyTextIsUnavailable() =
        runComposeUiTest {
            val vm = mockk<GitViewModel>()
            every { vm.state } returns
                MutableStateFlow(
                    GitState(
                        selected = GitChange("image.png", GitChangeType.UNTRACKED, staged = false),
                        diff = "Binary files /dev/null and b/image.png differ\n",
                    ),
                )
            setContent { JetaProgTheme { VcsMainArea(vm) } }
            onNodeWithText("Binary files differ; text preview is unavailable.").assertIsDisplayed()
        }

    @Test
    fun logStripKeepsCommitCountAndExpandControlReachable() =
        runComposeUiTest {
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns
                MutableStateFlow(
                    GitState(
                        commitLog =
                            listOf(
                                GitCommit(
                                    hash = "0123456789abcdef",
                                    shortHash = "0123456",
                                    message = "Harden terminal sessions",
                                    author = "Aleksandr Pavlov",
                                    authorEmail = "ckidoz@gmail.com",
                                    relativeDate = "2 hours ago",
                                    refs = listOf("main", "origin/main"),
                                ),
                            ),
                    ),
                )
            setContent { JetaProgTheme { VcsMainArea(vm) } }

            onNodeWithText("1 commit").assertIsDisplayed()
            onNodeWithContentDescription("Expand log").assertIsDisplayed().performClick()
            onNodeWithContentDescription("Collapse log").assertIsDisplayed()
            onNodeWithText("Branch / Commit").assertIsDisplayed()
            onNodeWithText("main").assertIsDisplayed()
            onNodeWithText("origin/main").assertIsDisplayed()
        }

    @Test
    fun multiHunkDiffShowsHunkSeparatorAndTogglesUnifiedMode() =
        runComposeUiTest {
            val multiHunk =
                "@@ -1,2 +1,3 @@\n line1\n+added1\n line2\n" +
                    "@@ -20,2 +21,3 @@\n line20\n+added20\n line21\n"
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns
                MutableStateFlow(
                    GitState(
                        selected = GitChange(".gitignore", GitChangeType.MODIFIED, staged = false),
                        diff = multiHunk,
                    ),
                )
            var openedPath: String? = null
            setContent {
                JetaProgTheme {
                    VcsMainArea(vm, onOpenFile = { openedPath = it })
                }
            }

            onNodeWithText("⋯ 17 unchanged lines").assertIsDisplayed()
            onNodeWithContentDescription("Open file in editor").performClick()
            assertEquals(".gitignore", openedPath)
            onNodeWithContentDescription("Switch to unified diff").performClick()
            onNodeWithContentDescription("Switch to side-by-side diff").assertIsDisplayed()
            onNodeWithText("Before — Index → After — Working tree").assertIsDisplayed()
        }
}
