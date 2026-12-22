package su.kidoz.jetaprog.app.ui.toolbar

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.vcs.GitBranch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class BranchSelectorUiTest {
    private val current = GitBranch("feature/DEV-0000/consul", true)
    private val sibling = GitBranch("feature/DEV-0000/fill-form-on-deposit", false)
    private val remote = GitBranch("origin/${current.name}", false, isRemote = true)
    private val branches =
        listOf(
            current,
            sibling,
            GitBranch("develop", false),
            GitBranch("release/next", false),
            remote,
            GitBranch("origin/develop", false, isRemote = true),
        )
    private var checkout: String? = null
    private var tracking: Pair<GitBranch, String>? = null
    private var deleted: String? = null
    private var created: String? = null
    private var overwritten: GitBranch? = null

    private fun ComposeUiTest.open(dark: Boolean = true) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                BranchSelector(
                    branchName = current.name,
                    branches = branches,
                    onCheckoutBranch = { checkout = it },
                    onCheckoutRemote = { branch, name -> tracking = branch to name },
                    onCreateBranch = { created = it },
                    onOverwriteBranch = { overwritten = it },
                    onDeleteBranch = { deleted = it },
                    onRenameBranch = { _, _ -> },
                )
            }
        }
        onNodeWithContentDescription("Branch: ${current.name}").performClick()
    }

    @Test
    fun duplicateNameRequiresExplicitOverwriteEvenAfterEnter() =
        runComposeUiTest {
            open()
            onNodeWithText("New Branch...").performClick()
            onNode(hasSetTextAction()).performTextReplacement(" ${sibling.name} ")
            onNode(hasSetTextAction()).performImeAction()
            assertNull(created)
            assertNull(overwritten)
            onNodeWithText("Commits unique to the branch may be lost.", substring = true).assertIsDisplayed()
            onAllNodes(isRoot())[1].saveUiArtifacts("branch-overwrite-dark")
            onNodeWithText("Overwrite").performClick()
            assertEquals(sibling, overwritten)
            assertNull(created)
            onNodeWithText("Overwrite").assertDoesNotExist()
        }

    @Test
    fun cancelAndCurrentBranchNeverOverwriteAndRemoteNamesAllowLocalCreation() =
        runComposeUiTest {
            open(dark = false)
            onNodeWithText("New Branch...").performClick()
            onNode(hasSetTextAction()).performTextReplacement("develop")
            onNodeWithText("Overwrite").assertIsDisplayed()
            onAllNodes(isRoot())[1].saveUiArtifacts("branch-overwrite-light")
            onNodeWithText("Cancel").performClick()
            onNodeWithText("New Branch...").performClick()
            onNodeWithText("Create").assertIsNotEnabled()
            onNode(hasSetTextAction()).performTextReplacement(current.name)
            onNodeWithText("Overwrite").assertDoesNotExist()
            onNodeWithText("Create").assertIsNotEnabled()
            onNode(hasSetTextAction()).performTextReplacement(" ${remote.name} ")
            onNode(hasSetTextAction()).performImeAction()
            assertEquals(remote.name, created)
            assertNull(overwritten)
        }

    @Test
    fun currentPathOpensAndFolderClicksNeverCheckOutBranches() =
        runComposeUiTest {
            open()
            onNodeWithContentDescription(current.name).assertIsSelected()
            onNodeWithText("Remote").assertIsDisplayed()
            onNodeWithText("origin").assertDoesNotExist()
            onNodeWithText("next").assertDoesNotExist()
            onAllNodes(isRoot())[1].saveUiArtifacts("branch-tree-dark")
            onNodeWithText("feature").performClick()
            onNodeWithText("consul").assertDoesNotExist()
            onNodeWithText("feature").performClick()
            assertNull(checkout)
            onNodeWithText("fill-form-on-deposit").performClick()
            assertEquals(sibling.name, checkout)
        }

    @Test
    fun searchingFullPathsRevealsMatchesAndRestoresCollapsedFolders() =
        runComposeUiTest {
            open()
            onNodeWithText("Local").performClick()
            onNode(hasSetTextAction()).performTextReplacement("FEATURE/dev-0000/FILL")
            onNodeWithText("fill-form-on-deposit").assertIsDisplayed()
            onNodeWithText("consul").assertDoesNotExist()
            onNodeWithContentDescription("Clear branch filter").performClick()
            onNodeWithText("fill-form-on-deposit").assertDoesNotExist()
            onNodeWithText("Local").performClick()
            onNodeWithText("fill-form-on-deposit").performMouseInput { moveTo(center) }
            onNodeWithContentDescription("Delete branch ${sibling.name}").performClick()
            onNodeWithText("Delete").performClick()
            assertEquals(sibling.name, deleted)
            assertNull(checkout)
        }

    @Test
    fun remoteCheckoutRequiresAnUnusedLocalNameAndNeverOffersLocalMutations() =
        runComposeUiTest {
            open(dark = false)
            onNodeWithText("Local").performClick()
            onNodeWithText("Remote").performClick()
            onNodeWithText("origin").performClick()
            onNodeWithText("feature").performClick()
            onNodeWithText("DEV-0000").performClick()
            onAllNodes(isRoot())[1].saveUiArtifacts("branch-tree-light")
            onNodeWithText("consul").performMouseInput { moveTo(center) }
            onNodeWithContentDescription("Delete branch ${remote.name}").assertDoesNotExist()
            onNodeWithContentDescription("Rename branch ${remote.name}").assertDoesNotExist()
            onNodeWithText("consul").performClick()
            onNodeWithText("Check out").assertIsNotEnabled()
            assertNull(tracking)
            onNode(hasSetTextAction()).performTextReplacement("review/consul")
            onNodeWithText("Check out").performClick()
            assertEquals(remote to "review/consul", tracking)
            assertNull(checkout)
        }
}
