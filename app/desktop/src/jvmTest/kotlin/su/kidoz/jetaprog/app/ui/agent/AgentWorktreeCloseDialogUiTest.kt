package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.viewmodel.WorktreeCloseQuestion
import kotlin.test.Test
import kotlin.test.assertEquals

/** The question of closing a worktree that holds changes Main lacks. */
@OptIn(ExperimentalTestApi::class)
class AgentWorktreeCloseDialogUiTest {
    private val tree = AgentWorktree("/project-a1b2c3d4", "jetaprog/a1b2c3d4")
    private val actions = mutableListOf<String>()

    @Test
    fun cancelLeavesTheWorktreeAlone() =
        runComposeUiTest {
            showDialog(files = 3)

            onNodeWithText("Close worktree a1b2c3d4?", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText(
                "3 files have changes that are not in Main. Removing the worktree loses them.",
                useUnmergedTree = true,
            ).assertIsDisplayed()
            onNodeWithText("Remove anyway").assertIsDisplayed()
            onNodeWithText("Keep the folder").assertIsDisplayed()
            onNodeWithText("Cancel").performClick()

            runOnIdle { assertEquals(listOf("cancel"), actions) }
        }

    @Test
    fun keepingTheFolderDispatchesExactlyOnce() =
        runComposeUiTest {
            showDialog(files = 2)

            onNodeWithText("Keep the folder").performClick()

            runOnIdle { assertEquals(listOf("keep"), actions) }
        }

    @Test
    fun removingDispatchesExactlyOnce() =
        runComposeUiTest {
            showDialog(files = 2)

            onNodeWithText("Remove anyway").performClick()

            runOnIdle { assertEquals(listOf("remove"), actions) }
        }

    @Test
    fun oneFileReadsAsOneFile() =
        runComposeUiTest {
            showDialog(files = 1)

            onNodeWithText(
                "1 file has changes that are not in Main. Removing the worktree loses them.",
                useUnmergedTree = true,
            ).assertIsDisplayed()
        }

    @Test
    fun theQuestionIsCapturedInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                showDialog(files = 3, dark = dark)

                onNode(
                    isRoot() and hasAnyDescendant(hasText("Close worktree a1b2c3d4?")),
                    useUnmergedTree = true,
                ).saveUiArtifacts("agent-worktree-close-${if (dark) "dark" else "light"}")
            }
        }
    }

    private fun ComposeUiTest.showDialog(
        files: Int,
        dark: Boolean = true,
    ) {
        actions.clear()
        setContent {
            JetaProgTheme(darkTheme = dark) {
                Box(Modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
                    WorktreeCloseDialog(
                        question = WorktreeCloseQuestion(tree, files),
                        onRemove = { actions += "remove" },
                        onKeep = { actions += "keep" },
                        onCancel = { actions += "cancel" },
                    )
                }
            }
        }
    }
}
