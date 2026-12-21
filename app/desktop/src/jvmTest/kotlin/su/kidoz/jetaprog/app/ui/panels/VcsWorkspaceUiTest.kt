package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.app.viewmodel.VcsRoot
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.app.viewmodel.VcsWorkspace
import su.kidoz.jetaprog.app.viewmodel.VcsWorkspaceState
import su.kidoz.jetaprog.vcs.GitConflict
import su.kidoz.jetaprog.vcs.GitIntegration
import su.kidoz.jetaprog.vcs.RebasePlan
import su.kidoz.jetaprog.vcs.RebaseStep
import su.kidoz.jetaprog.vcs.VcsBranch
import su.kidoz.jetaprog.vcs.VcsChange
import su.kidoz.jetaprog.vcs.VcsChangeType
import su.kidoz.jetaprog.vcs.VcsRefKind
import su.kidoz.jetaprog.vcs.VcsRevision
import su.kidoz.jetaprog.vcs.VcsSystem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class VcsWorkspaceUiTest {
    private val first = VcsRevision("1111111", "1111111", "Update index", "Dev", "dev@example.com", "1 hour ago")
    private val second = first.copy(hash = "2222222", shortHash = "2222222", message = "Rebuild graph")
    private val topic = VcsBranch("topic", false, first.hash, kind = VcsRefKind.HEAD)

    @Test
    fun activeFileFindsDeepNestedRootAndSwitchingRestoresIndependentModels() =
        runBlocking {
            val dir = Files.createTempDirectory("vcs-roots").toFile()
            val git = mockk<GitViewModel>(relaxed = true)
            val hg = mockk<VcsReviewModel>(relaxed = true)
            every { git.state } returns MutableStateFlow(VcsState(selectedCommit = first))
            every { hg.state } returns MutableStateFlow(VcsState(system = VcsSystem.MERCURIAL, selectedCommit = second))
            val workspace = VcsWorkspace(dir.path, git) { hg }
            try {
                dir.resolve(".git").mkdir()
                val nested = dir.resolve("a/b/c/d/e")
                nested.resolve(".hg").mkdirs()
                dir.resolve("build/ignored/.git").mkdirs()
                workspace.open(nested.resolve("test.kt").path)
                val snapshot = workspace.state.value
                assertEquals(2, snapshot.roots.size)
                assertSame(hg, snapshot.model)
                workspace.select(VcsRoot(dir.path, VcsSystem.GIT))
                assertEquals(first, workspace.state.value.model.state.value.selectedCommit)
                workspace.select(snapshot.root)
                assertEquals(second, workspace.state.value.model.state.value.selectedCommit)
                workspace.open(nested.resolve("test.kt").path, requestedDiff = "Readme.md")
                assertSame(git, workspace.state.value.model)
                verify(exactly = 2) { git.refresh() }
            } finally {
                workspace.dispose()
                dir.deleteRecursively()
            }
            verify { hg.dispose() }
        }

    @Test
    fun mixedWorkspaceOffersOnlyReviewControlsForMercurial() =
        runComposeUiTest {
            val model = mockk<VcsReviewModel>(relaxed = true)
            val change = VcsChange("theme.kt", VcsChangeType.MODIFIED, false)
            val state = VcsState(system = VcsSystem.MERCURIAL, branch = "default", unstaged = listOf(change))
            every { model.state } returns MutableStateFlow(state)
            val hg = VcsRoot("/work/styles", VcsSystem.MERCURIAL)
            val git = VcsRoot("/work/editor", VcsSystem.GIT)
            var chosen: VcsRoot? = null
            setContent {
                JetaProgTheme {
                    VcsChangesPanel(
                        VcsWorkspaceState(hg, model, listOf(hg, git)),
                        { chosen = it },
                        Modifier.size(300.dp, 420.dp),
                        onShowHistory = null,
                        onPreview = {},
                        onSaveOpenDocuments = { true },
                        onOpenFile = {},
                        onGitignoreUpdated = {},
                    )
                }
            }
            onNodeWithText("Commit").assertDoesNotExist()
            onNodeWithText("theme.kt").performClick()
            verify { model.select(change) }
            onNodeWithContentDescription("Repository root, Mercurial · styles  (/work/styles), collapsed")
                .performClick()
            onNodeWithText("Git · editor  (/work/editor)").performClick()
            assertEquals(git, chosen)
        }

    @Test
    fun hgUsesHistoryAndDiffWithoutGitControls() =
        runComposeUiTest {
            val model = mockk<VcsReviewModel>(relaxed = true)
            val bookmark = VcsBranch("review", false, second.hash, kind = VcsRefKind.BOOKMARK)
            val state =
                MutableStateFlow(
                    VcsState(
                        system = VcsSystem.MERCURIAL,
                        branch = "default",
                        branches = listOf(topic, bookmark),
                        historyBranch = topic,
                        commitLog = listOf(second.copy(parents = listOf(first.hash)), first),
                    ),
                )
            every { model.state } returns state
            setContent {
                JetaProgTheme {
                    if (state.collectAsState().value.selected == null) {
                        VcsHistoryPanel(model, Modifier.size(980.dp, 420.dp))
                    } else {
                        VcsMainArea(model, Modifier.size(980.dp, 420.dp), rootLabel = "Mercurial · demo")
                    }
                }
            }
            onNodeWithText("Branch heads").assertIsDisplayed()
            onNodeWithText("Bookmarks").assertIsDisplayed()
            onNodeWithText("Merge…").assertDoesNotExist()
            onNodeWithText("Rebase…").assertDoesNotExist()
            onRoot().saveUiArtifacts("mercurial-review")
            onNodeWithText("review").performClick()
            verify { model.showHistory(bookmark) }
            runOnIdle {
                state.value =
                    state.value.copy(
                        selected = VcsChange("test.kt", VcsChangeType.MODIFIED, false),
                        diff = "@@ -1 +1 @@\n-old\n+new\n",
                        isDiffLoaded = true,
                    )
            }
            onNodeWithText("Before — Parent").assertIsDisplayed()
            onNodeWithText("Before — Index").assertDoesNotExist()
        }

    @Test
    fun interactivePlanReordersAndChangesActions() =
        runComposeUiTest {
            val plan =
                RebasePlan(
                    "feature",
                    second.hash,
                    VcsBranch("main", false),
                    listOf(RebaseStep(first), RebaseStep(second)),
                )
            var applied: RebasePlan? = null
            setContent {
                JetaProgTheme { RebaseEditor(plan, VcsState(repositoryPath = "/work/demo"), {}, { applied = it }) }
            }
            onNodeWithContentDescription("Move 2222222 up").performClick()
            onNodeWithContentDescription("Action for 1111111, pick, collapsed").performClick()
            onNodeWithText("fixup").performClick()
            onAllNodes(isRoot())[1].saveUiArtifacts("git-rebase-plan")
            onNodeWithText("Start rebase").performClick()
            assertEquals(listOf(second, first), applied?.steps?.map { it.commit })
            assertEquals(
                "FIXUP",
                applied
                    ?.steps
                    ?.last()
                    ?.action
                    ?.name,
            )
        }

    @Test
    fun conflictEditorPreservesContextAndRequiresAllBlocksResolved() =
        runComposeUiTest {
            val file = mockk<GitConflict>()
            every { file.path } returns "example.txt"
            every { file.base } returns "start\nold\nmiddle\nold\nend\n"
            every { file.ours } returns "start\nleft\nmiddle\nleft\nend\n"
            every { file.theirs } returns "start\nright\nmiddle\nright\nend\n"
            val block = "<<<<<<< HEAD\nleft\n||||||| base\nold\n=======\nright\n>>>>>>> topic\n"
            assertEquals(null, firstConflict(block.replace("=======", "") + block))
            assertEquals(null, firstConflict(block.replace(">>>>>>> topic", "") + block))
            every { file.working } returns "start\n${block}middle\n${block}end\n"
            var saved: String? = null
            setContent {
                JetaProgTheme {
                    ConflictEditor(
                        file,
                        VcsState(integration = GitIntegration.MERGE, repositoryPath = "/work/demo"),
                        {},
                        { saved = it },
                    )
                }
            }
            onNodeWithText("Show base").performClick()
            onNodeWithText("Common ancestor").assertIsDisplayed()
            onNodeWithText("Show result").performClick()
            onAllNodes(isRoot())[1].saveUiArtifacts("git-conflict")
            onNodeWithText("Take left").performClick()
            onNodeWithText("Save and stage").assertIsNotEnabled()
            onNodeWithText("Take right").performClick()
            onNodeWithText("Save and stage").performClick()
            assertEquals("start\nleft\nmiddle\nright\nend\n", saved)
            assertTrue(firstConflict(block.replace("\n", "\r\n"))?.right == "right\r\n")
        }
}
