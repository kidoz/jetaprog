package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.VcsRoot
import su.kidoz.jetaprog.app.viewmodel.VcsWorkspaceState
import su.kidoz.jetaprog.vcs.GitBranch
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import su.kidoz.jetaprog.vcs.GitCommit
import su.kidoz.jetaprog.vcs.GitCommitDetails
import su.kidoz.jetaprog.vcs.GitCommitFile
import su.kidoz.jetaprog.vcs.GitIntegration
import su.kidoz.jetaprog.vcs.VcsSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GitHistoryUiTest {
    private val topic = GitBranch("feature/search", false, "7ab029ee")
    private val commits =
        listOf(
            commit("89ab37ce", "Merge feature/search", "105b239a", "7ab029ee").copy(refs = listOf("main")),
            commit("7ab029ee", "Highlight search results", "2afcac31").copy(refs = listOf(topic.name)),
            commit("2afcac31", "Add regular expressions", "c7135e4d"),
            commit("105b239a", "Update keymap", "c7135e4d"),
            commit("c7135e4d", "Show matching files", "dc0af011"),
            commit("dc0af011", "Index project files"),
        )
    private val state =
        MutableStateFlow(
            GitState(
                branch = "main",
                branches = listOf(GitBranch("main", true), topic),
                remoteBranches = listOf(GitBranch("origin/main", false, "89ab37ce", isRemote = true)),
                commitLog = commits,
            ),
        )
    private val vm = mockk<GitViewModel>(relaxed = true).also { every { it.state } returns state }

    private fun commit(
        hash: String,
        message: String,
        vararg parents: String,
    ) = GitCommit(hash, hash.take(7), message, "Ada Kim", "ada@example.org", "2 hours ago", parents = parents.toList())

    @Test
    fun firstParentLaneForksAndRejoinsWithoutFalseFilteredEdges() {
        val graph = gitGraph(commits)
        assertEquals(listOf(0, 1, 1, 0, 0, 0), graph.map { it.node })
        assertEquals(listOf(0, 1), graph.first().outgoing.map { it.to })
        assertEquals(setOf(0, 1), graph[3].outgoing.map { it.from }.toSet())
        assertEquals(setOf(0), graph[3].outgoing.map { it.to }.toSet())
        assertTrue(graph.last().outgoing.isEmpty())
        val filtered = gitGraph(listOf(commits.first(), commits.last()))
        assertTrue(filtered.first().outgoing.isEmpty())
        assertTrue(filtered.last().incoming.isEmpty())
    }

    @Test
    fun branchAndCommitPatternsMatchNamesAndHashesAndReportInvalidInput() {
        val branches = state.value.branches
        assertEquals(listOf(topic), matchHistory(branches, "^FEATURE/.*", true, GitBranch::fields).items)
        assertEquals(listOf(topic), matchHistory(branches, "7ab0", false, GitBranch::fields).items)
        assertEquals(listOf(commits[1]), matchHistory(commits, "highlight.*results", true, GitCommit::fields).items)
        assertEquals("Invalid regular expression", matchHistory(commits, "[", true, GitCommit::fields).error)
    }

    @Test
    fun darkLogShowsBranchActionsAndCommitDetails() = checkHistory(true)

    @Test
    fun lightLogShowsBranchActionsAndCommitDetails() = checkHistory(false)

    private fun checkHistory(dark: Boolean) =
        runComposeUiTest {
            setContent { JetaProgTheme(darkTheme = dark) { VcsMainArea(vm, Modifier.size(1000.dp, 440.dp)) } }
            onNodeWithText("All branches").assertIsDisplayed()
            onNodeWithText("origin/main").assertIsDisplayed()
            onNodeWithText("89ab37c").assertIsDisplayed()
            onNodeWithText("Merge feature/search").performClick()
            verify { vm.selectCommit(commits.first()) }
            runOnIdle {
                state.value =
                    state.value.copy(
                        selectedCommit = commits.first(),
                        commitDetails =
                            GitCommitDetails(
                                commits.first().hash,
                                "Merge feature/search",
                                listOf(GitCommitFile("SearchPanel.kt", GitChangeType.MODIFIED)),
                            ),
                    )
            }
            onNodeWithText("SearchPanel.kt").assertIsDisplayed()
            onRoot().saveUiArtifacts("git-history-${if (dark) "dark" else "light"}")
            onNodeWithContentDescription("Close commit details").performClick()
            runOnIdle { state.value = state.value.copy(selectedCommit = null, commitDetails = null) }
            onNodeWithText("origin/main").performClick()
            verify { vm.showHistory(state.value.remoteBranches.single()) }
            runOnIdle { state.value = state.value.copy(historyBranch = state.value.remoteBranches.single()) }
            onNodeWithText("Rebase…").performClick()
            onNodeWithText("Replay commits from main onto origin/main?", substring = true).assertIsDisplayed()
            onNodeWithText("Cancel").performClick()
            verify(exactly = 0) { vm.integrate(any(), any(), any(), any()) }
            onNodeWithText("Merge…").performClick()
            onNodeWithText("Merge").performClick()
            verify { vm.integrate(GitIntegration.MERGE, "main", state.value.remoteBranches.single(), any()) }
            onNodeWithContentDescription("Commit regular expression").performClick()
            onNodeWithContentDescription("Message, author, ref or hash").performTextInput("^7ab")
            waitUntil { runCatching { onNodeWithText("1 / 6 commits").assertIsDisplayed() }.isSuccess }
            onNodeWithText("Highlight search results").assertIsDisplayed()
            onNodeWithText("Index project files").assertDoesNotExist()
        }

    @Test
    fun deleteRequiresConfirmationAndOnlyTargetsInactiveLocalBranches() =
        runComposeUiTest {
            state.value = state.value.copy(repositoryPath = "/work/project")
            setContent { JetaProgTheme { VcsMainArea(vm, Modifier.size(1000.dp, 440.dp)) } }
            onNodeWithContentDescription("Delete branch main").assertDoesNotExist()
            onNodeWithContentDescription("Delete branch origin/main").assertDoesNotExist()
            val delete = onNodeWithContentDescription("Delete branch ${topic.name}")
            delete.performClick()
            onNodeWithText("Delete local branch \"${topic.name}\"?", substring = true).assertIsDisplayed()
            onNodeWithText("/work/project", substring = true).assertIsDisplayed()
            onNodeWithText("Cancel").performClick()
            verify(exactly = 0) { vm.deleteBranch(any()) }
            delete.performClick()
            onNodeWithText("Delete").performClick()
            verify(exactly = 1) { vm.deleteBranch(topic.name) }
            verify(exactly = 0) { vm.showHistory(any()) }
            runOnIdle { state.value = state.value.copy(isBusy = true) }
            delete.assertIsNotEnabled()
            runOnIdle { state.value = state.value.copy(isBusy = false, integration = GitIntegration.REBASE) }
            delete.assertIsNotEnabled()
        }

    @Test
    fun searchFindsOlderCommitInSelectedBranchAndOpensInspector() =
        runComposeUiTest {
            state.value = state.value.copy(historyBranch = topic, hasMoreHistory = true)
            val old = commit("deadbeef", "Earlier change")
            coEvery { vm.historyPage(topic, commits.size, any()) } returns Result.success(listOf(old))
            setContent { JetaProgTheme { VcsMainArea(vm, Modifier.size(1000.dp, 440.dp)) } }
            onNodeWithContentDescription("Message, author, ref or hash").performTextInput("DEADBE")
            waitUntil { runCatching { onNodeWithText("1 / 7 commits").assertIsDisplayed() }.isSuccess }
            onNodeWithText("Earlier change").performClick()
            verify { vm.selectCommit(old) }
            runOnIdle { state.value = state.value.copy(selectedCommit = old) }
            onNodeWithContentDescription("Close commit details").assertIsDisplayed()
        }

    @Test
    fun dockedReviewAdaptsToNarrowWindowsInBothThemes() =
        runComposeUiTest {
            val width = mutableStateOf(1000.dp)
            val dark = mutableStateOf(true)
            val workspace = VcsWorkspaceState(VcsRoot("/work/project", VcsSystem.GIT), vm)
            val change = GitChange("SearchPanel.kt", GitChangeType.MODIFIED, false)
            state.value = state.value.copy(unstaged = listOf(change))
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.size(width.value, 440.dp)) {
                        BottomPanel(BottomTab.VCS, 0, onSelectTab = {}, onClose = {}) {
                            VcsBottomPanel(
                                workspace = workspace,
                                requestedDiff = null,
                                onSelectRoot = {},
                                onInitialize = {},
                                onSaveOpenDocuments = { true },
                                onOpenProject = {},
                                onOpenFile = {},
                                onGitignoreUpdated = {},
                                onCopyHash = {},
                            )
                        }
                    }
                }
            }
            onNodeWithText("SearchPanel.kt").assertIsDisplayed()
            onNodeWithContentDescription("Delete branch ${topic.name}").assertIsDisplayed()
            onRoot().saveUiArtifacts("version-control-dark")
            runOnIdle { dark.value = false }
            onNodeWithText("Merge feature/search").assertIsDisplayed()
            onRoot().saveUiArtifacts("version-control-light")
            runOnIdle { width.value = 360.dp }
            onNodeWithText("Branch history").performClick()
            onNodeWithContentDescription("Show branches").performClick()
            onNodeWithContentDescription("Delete branch ${topic.name}").assertIsDisplayed()
            onNodeWithText("Back to changes").performClick()
            onNodeWithText("SearchPanel.kt").performClick()
            verify { vm.select(change) }
            onNodeWithText("Back to changes").assertIsDisplayed()
        }

    @Test
    fun narrowLogCanSwitchBetweenBranchListAndCommitInspector() =
        runComposeUiTest {
            setContent { JetaProgTheme { VcsMainArea(vm, Modifier.size(340.dp, 420.dp)) } }
            onNodeWithContentDescription("Show branches").performClick()
            onNodeWithContentDescription("Branch or hash").performTextInput("7ab0")
            waitUntil { runCatching { onNodeWithText(topic.name).assertIsDisplayed() }.isSuccess }
            onNodeWithText(topic.name).performClick()
            verify { vm.showHistory(topic) }
            runOnIdle { state.value = state.value.copy(historyBranch = topic, commitLog = commits.drop(1)) }
            onNodeWithText("Merge…").assertIsDisplayed()
            onNodeWithContentDescription("Hide branches").performClick()
            onNodeWithText("Highlight search results").performClick()
            runOnIdle { state.value = state.value.copy(selectedCommit = commits[1]) }
            onNodeWithContentDescription("Close commit details").assertIsDisplayed().performClick()
            verify { vm.selectCommit(null) }
        }

    @Test
    fun recoveryRequiresResolutionsAndConfirmsAbort() =
        runComposeUiTest {
            state.value =
                state.value.copy(
                    integration = GitIntegration.REBASE,
                    unstaged = listOf(GitChange("Main.kt", GitChangeType.CONFLICTED, false)),
                )
            setContent { JetaProgTheme { GitPanel(vm) } }
            onNodeWithText("Continue rebase").assertIsNotEnabled()
            onNodeWithText("Abort rebase…").performClick()
            onNodeWithText("Abort rebase").performClick()
            verify { vm.finishIntegration(GitIntegration.REBASE, true) }
        }
}
