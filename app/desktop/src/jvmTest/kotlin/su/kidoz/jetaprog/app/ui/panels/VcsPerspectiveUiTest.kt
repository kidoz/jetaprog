package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.ui.WorkspaceViewportHost
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import su.kidoz.jetaprog.vcs.GitCommit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class VcsPerspectiveUiTest {
    @Test
    fun horizontalWheelMovesAllLinesInOnePaneAndLeavesGuttersFixed() =
        runComposeUiTest {
            val long = "old " + "column ".repeat(30)
            val vm = mockk<GitViewModel>()
            every { vm.state } returns
                MutableStateFlow(
                    GitState(
                        selected = GitChange("query.sql", GitChangeType.MODIFIED, staged = false),
                        diff = "@@ -1,2 +1,2 @@\n-$long\n-short\n+replacement\n+end\n",
                    ),
                )
            setContent { JetaProgTheme(darkTheme = true) { VcsMainArea(vm, Modifier.size(680.dp, 320.dp)) } }

            fun x(text: String) = onNodeWithText(text).getUnclippedBoundsInRoot().left

            fun pan(
                text: String,
                delta: Float,
            ) {
                onNodeWithText(text).performMouseInput {
                    updatePointerTo(center)
                    scroll(delta, ScrollWheel.Horizontal)
                }
                waitForIdle()
            }

            val start = x(long)
            val other = x("replacement")
            val gutters = onAllNodesWithText("1").fetchSemanticsNodes().map { it.boundsInRoot }
            pan("short", 3f)
            assertTrue(x(long) < start)
            assertEquals(x(long), x("short"))
            assertEquals(other, x("replacement"))
            onRoot().saveUiArtifacts("git-horizontal-scroll")
            assertEquals(gutters, onAllNodesWithText("1").fetchSemanticsNodes().map { it.boundsInRoot })
            pan(long, -5f)
            assertEquals(start, x("short"))

            onNodeWithContentDescription("Switch to unified diff").performClick()
            val unifiedStart = x(long)
            pan("replacement", 3f)
            assertTrue(x(long) < unifiedStart)
            assertEquals(x(long), x("replacement"))
        }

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
    fun historyShowsSearchAndCommitsWithoutExpanding() =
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
            setContent { JetaProgTheme { VcsHistoryPanel(vm) } }

            onNodeWithText("1 commit").assertIsDisplayed()
            onNodeWithContentDescription("Message, author, ref or hash").assertIsDisplayed()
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

    @Test
    fun reviewPositionFollowsEachFileAcrossLoadingLayoutAndWorkspaceChanges() =
        runComposeUiTest {
            fun change(
                name: String,
                staged: Boolean = false,
            ) = GitState(
                selected = GitChange("src/$name.kt", GitChangeType.MODIFIED, staged),
                diff =
                    buildString {
                        append("@@ -1,200 +1,200 @@\n")
                        repeat(200) { i ->
                            if (i % 40 == 0) {
                                append("-val timeout = $i\n+val timeout = ${i + 1}\n")
                            } else {
                                append(" // $name line $i\n")
                            }
                        }
                    },
                isDiffLoaded = true,
            )
            val first = change("Settings")
            val state = MutableStateFlow(first)
            val shown = mutableStateOf(true)
            val vm = mockk<GitViewModel>()
            every { vm.state } returns state
            setContent {
                JetaProgTheme(darkTheme = true) {
                    WorkspaceViewportHost(vm) {
                        if (shown.value) VcsMainArea(vm, Modifier.size(680.dp, 320.dp))
                    }
                }
            }
            val list = onNode(hasScrollToIndexAction())
            list.performScrollToIndex(77)

            fun top() = onAllNodesWithText("// Settings line 77")[0].getBoundsInRoot().top
            val start = top()
            runOnIdle { state.value = change("Worker") }
            onNodeWithText("val timeout = 1").assertIsDisplayed()
            list.performScrollToIndex(124)
            runOnIdle { state.value = first.copy(diff = "", isDiffLoading = true, isDiffLoaded = false) }
            onNodeWithText("Loading diff…").assertIsDisplayed()
            runOnIdle { state.value = first }
            assertEquals(start, top())
            onNodeWithContentDescription("Switch to unified diff").performClick()
            onNodeWithText("// Settings line 77").assertIsDisplayed()
            assertEquals(start, top())
            runOnIdle { shown.value = false }
            waitForIdle()
            runOnIdle { shown.value = true }
            onNodeWithContentDescription("Switch to side-by-side diff").assertIsDisplayed()
            assertEquals(start, top())
            runOnIdle { state.value = change("Settings", staged = true) }
            onNodeWithText("val timeout = 1").assertIsDisplayed()
            runOnIdle { state.value = first }
            assertEquals(start, top())
            onNodeWithContentDescription("Next difference").performClick()
            onNodeWithText("val timeout = 81").assertIsDisplayed()
            onNodeWithText("3 of 5").assertIsDisplayed()
            onRoot().saveUiArtifacts("git-review")
            onNodeWithContentDescription("Previous difference").performClick()
            onNodeWithText("val timeout = 41").assertIsDisplayed()
        }

    @Test
    fun largePatchCanBeReplacedAndTheSamePathCanReceiveFreshContent() =
        runComposeUiTest {
            val change = GitChange("data.txt", GitChangeType.MODIFIED, staged = false)
            val large = "@@ -1,60001 +1,60001 @@\n-old\n+new\n" + " context\n".repeat(60000)
            val state = MutableStateFlow(GitState(selected = change, diff = large, isDiffLoaded = true))
            val vm = mockk<GitViewModel>()
            every { vm.state } returns state
            setContent { JetaProgTheme { VcsMainArea(vm) } }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("new").fetchSemanticsNodes().isNotEmpty() }
            runOnIdle { state.value = state.value.copy(diff = large.replace("+new", "+temporary")) }
            runOnIdle { state.value = state.value.copy(diff = "@@ -1 +1 @@\n-old\n+latest\n") }
            onNodeWithText("latest").assertIsDisplayed()
            runOnIdle { state.value = state.value.copy(diff = large.replace("+new", "+refreshed")) }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("refreshed").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("temporary").assertDoesNotExist()
        }
}
