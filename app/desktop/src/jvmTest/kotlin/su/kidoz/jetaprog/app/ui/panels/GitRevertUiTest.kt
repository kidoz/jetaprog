package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.GitChangesViewMode
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GitRevertUiTest {
    private val unstaged = GitChange("src/Main.kt", GitChangeType.MODIFIED, staged = false)
    private val staged = unstaged.copy(staged = true)
    private val untracked = GitChange("new.txt", GitChangeType.UNTRACKED, staged = false)

    @Test
    fun selectedRevertRequiresConfirmationInDarkTheme() = checkSelectedRevert(dark = true)

    @Test
    fun selectedRevertRequiresConfirmationInLightTheme() = checkSelectedRevert(dark = false)

    @Test
    fun longFileNameLeavesRoomForRevertAndStatusInNarrowPanel() =
        runComposeUiTest {
            val change = unstaged.copy(path = "src/LongSessionAnalysisReportWithDetails.kt")
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns MutableStateFlow(GitState(unstaged = listOf(change), selected = change))
            setContent { JetaProgTheme { GitPanel(vm, Modifier.width(Dimensions.toolWindowMinWidth.dp)) } }
            onNodeWithContentDescription(change.path).assertIsDisplayed()
            val action = onNodeWithContentDescription("Revert uncommitted changes in ${change.path}")
            action.assertIsDisplayed()
            val status = onNodeWithText("M", useUnmergedTree = true)
            status.assertIsDisplayed()
            assertTrue(action.getBoundsInRoot().right <= status.getBoundsInRoot().left)
        }

    @Test
    fun deepTreeKeepsFileNameAndActionsVisibleInLargeChangeSet() {
        val folder = "app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/dialogs/settings/controls"
        val target = unstaged.copy(path = "$folder/Main.kt")
        val changes = List(2_000) { unstaged.copy(path = "$folder/File$it.kt") } + target
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val vm = mockk<GitViewModel>(relaxed = true)
                every { vm.state } returns
                    MutableStateFlow(GitState(unstaged = changes, changesViewMode = GitChangesViewMode.DIRECTORY_TREE))
                val width = if (dark) Dimensions.toolWindowMinWidth else Dimensions.toolWindowDefaultWidth
                setContent { JetaProgTheme(darkTheme = dark) { GitPanel(vm, Modifier.width(width.dp)) } }

                val list = onNode(hasScrollToIndexAction())
                val depth = folder.split('/').size
                list.performScrollToIndex(depth + changes.lastIndex)
                onNodeWithText("Main.kt", useUnmergedTree = true).assertIsDisplayed().performMouseInput { click() }
                verify(exactly = 1) { vm.select(target) }
                onNodeWithContentDescription("Stage ${target.path}").assertIsDisplayed()
                onNodeWithContentDescription("Revert uncommitted changes in ${target.path}").assertIsDisplayed()
                onRoot().saveUiArtifacts("git-tree-$width")
                list.performScrollToIndex(0)
                onNodeWithText("controls", useUnmergedTree = true).assertIsDisplayed()
                onRoot().saveUiArtifacts("git-folders-$width")
            }
        }
    }

    private fun checkSelectedRevert(dark: Boolean) =
        runComposeUiTest {
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns
                MutableStateFlow(
                    GitState(staged = listOf(staged), unstaged = listOf(unstaged, untracked), selected = unstaged),
                )
            setContent { JetaProgTheme(darkTheme = dark) { GitPanel(vm, Modifier.width(320.dp)) } }
            onNodeWithText("Staged Changes").assertIsDisplayed()
            onNodeWithText("Unstaged Changes").assertIsDisplayed()
            onNodeWithContentDescription("Revert").assertIsDisplayed()
            onRoot().saveUiArtifacts("git-revert-${if (dark) "dark" else "light"}")
            onNodeWithContentDescription("Revert").performClick()
            onNodeWithText("Revert uncommitted changes?").assertIsDisplayed()
            onNodeWithText("Discard staged and unstaged changes in 1 file(s)?", substring = true).assertIsDisplayed()
            onNodeWithText("src/Main.kt", substring = true).assertIsDisplayed()
            verify(exactly = 0) { vm.discardChanges(any()) }
            onNodeWithText("Cancel").performClick()
            verify(exactly = 0) { vm.discardChanges(any()) }
            onNodeWithContentDescription("Revert").performClick()
            onNodeWithText("Revert changes").performClick()
            verify(exactly = 1) { vm.discardChanges(listOf(unstaged)) }
        }

    @Test
    fun modifierSelectionRevertsOnlySelectedPathsInBothLayouts() {
        for (mode in GitChangesViewMode.entries) {
            runComposeUiTest {
                val excluded = GitChange("other.txt", GitChangeType.MODIFIED, staged = false)
                val vm = mockk<GitViewModel>(relaxed = true)
                every { vm.state } returns
                    MutableStateFlow(
                        GitState(
                            staged = listOf(staged),
                            unstaged = listOf(unstaged, untracked, excluded),
                            changesViewMode = mode,
                        ),
                    )
                setContent { JetaProgTheme { GitPanel(vm) } }
                onNodeWithContentDescription("Revert").assertIsNotEnabled()
                onNodeWithText("new.txt").performClick()
                onRoot().performKeyInput {
                    withKeyDown(Key.CtrlLeft) {
                        onNodeWithText("other.txt").performMouseInput { click() }
                    }
                }
                onNodeWithText("new.txt").assertIsSelected()
                onNodeWithText("other.txt").assertIsSelected()
                onNodeWithContentDescription("Revert").performClick()
                onNodeWithText(
                    "Discard staged and unstaged changes in 2 file(s)?",
                    substring = true,
                ).assertIsDisplayed()
                onNodeWithText("Newly added and untracked files will be deleted.", substring = true).assertIsDisplayed()
                onNodeWithText("Revert changes").performClick()
                verify(exactly = 1) { vm.discardChanges(listOf(excluded, untracked)) }
                verify(exactly = 0) { vm.toggleStage(any()) }
            }
        }
    }

    @Test
    fun selectedRowMenuRevertsTheSelectionAcrossSectionsInBothLayouts() {
        for (mode in GitChangesViewMode.entries) {
            runComposeUiTest {
                val keep = GitChange("keep.txt", GitChangeType.MODIFIED, staged = false)
                val vm = mockk<GitViewModel>(relaxed = true)
                every { vm.state } returns
                    MutableStateFlow(
                        GitState(staged = listOf(staged), unstaged = listOf(keep, untracked), changesViewMode = mode),
                    )
                setContent { JetaProgTheme { GitPanel(vm) } }
                onNodeWithText("Main.kt").performClick()
                onRoot().performKeyInput {
                    withKeyDown(Key.MetaLeft) { onNodeWithText("new.txt").performMouseInput { click() } }
                }
                onNodeWithText("new.txt").performMouseInput { click(button = MouseButton.Secondary) }
                onNodeWithText("Revert 2 selected files…").performClick()
                onNodeWithText("src/Main.kt\nnew.txt", substring = true).assertIsDisplayed()
                onNodeWithText("Cancel").performClick()
                verify(exactly = 0) { vm.discardChanges(any()) }

                onNodeWithText("Main.kt").assertIsSelected().requestFocus()
                onNodeWithText("Main.kt").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
                onNodeWithText("Revert 2 selected files…").performClick()
                onNodeWithText("Revert changes").performClick()
                verify(exactly = 1) { vm.discardChanges(listOf(staged, untracked)) }
                verify(exactly = 0) { vm.toggleStage(any()) }
            }
        }
    }

    @Test
    fun selectedRowIconRevertsDistinctPathsAndUnselectedMenuRemainsLocal() =
        runComposeUiTest {
            val second = unstaged.copy(path = "Second.kt")
            val outside = unstaged.copy(path = "outside.txt")
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns
                MutableStateFlow(GitState(staged = listOf(staged), unstaged = listOf(unstaged, second, outside)))
            setContent { JetaProgTheme { GitPanel(vm) } }
            onAllNodesWithText("Main.kt")[0].performClick()
            onRoot().performKeyInput {
                withKeyDown(Key.ShiftLeft) { onNodeWithText("Second.kt").performMouseInput { click() } }
            }
            onAllNodesWithContentDescription("Revert 2 selected files").assertCountEquals(3)[1].performClick()
            onNodeWithText("Discard staged and unstaged changes in 2 file(s)?", substring = true).assertIsDisplayed()
            onNodeWithText("Revert changes").performClick()
            verify(exactly = 1) { vm.discardChanges(listOf(staged, second)) }

            onNodeWithText("outside.txt").performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Revert…").performClick()
            onNodeWithText("Discard staged and unstaged changes in 1 file(s)?", substring = true).assertIsDisplayed()
            onNodeWithText("Revert changes").performClick()
            verify(exactly = 1) { vm.discardChanges(listOf(outside)) }
        }

    @Test
    fun unversionedSelectionUsesDeleteAndRespectsBusyState() =
        runComposeUiTest {
            val second = untracked.copy(path = "another.txt")
            val state = MutableStateFlow(GitState(unstaged = listOf(untracked, second)))
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns state
            setContent { JetaProgTheme { GitPanel(vm) } }
            onNodeWithText("new.txt").performClick()
            onRoot().performKeyInput {
                withKeyDown(Key.CtrlLeft) { onNodeWithText("another.txt").performMouseInput { click() } }
            }
            runOnIdle { state.value = state.value.copy(isBusy = true) }
            onAllNodesWithContentDescription("Delete 2 selected files")[0].assertIsNotEnabled()
            runOnIdle { state.value = state.value.copy(isBusy = false) }
            onNodeWithText("new.txt").performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Delete 2 selected files…").performClick()
            onNodeWithText("Delete 2 unversioned file(s)?", substring = true).assertIsDisplayed()
            onNodeWithText("Delete").performClick()
            verify(exactly = 1) { vm.discardChanges(listOf(untracked, second)) }
        }

    @Test
    fun shiftClickSelectsRangeAndCommandClickTogglesAFile() =
        runComposeUiTest {
            val middle = GitChange("middle.txt", GitChangeType.MODIFIED, staged = false)
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns MutableStateFlow(GitState(unstaged = listOf(unstaged, middle, untracked)))
            setContent { JetaProgTheme { GitPanel(vm) } }
            onNodeWithText("Main.kt").performClick()
            onRoot().performKeyInput {
                withKeyDown(Key.ShiftLeft) { onNodeWithText("new.txt").performMouseInput { click() } }
                withKeyDown(Key.MetaLeft) { onNodeWithText("middle.txt").performMouseInput { click() } }
            }
            onNodeWithContentDescription("Revert").performClick()
            onNodeWithText("Discard staged and unstaged changes in 2 file(s)?", substring = true).assertIsDisplayed()
            onNodeWithText("Revert changes").performClick()
            verify(exactly = 1) { vm.discardChanges(listOf(unstaged, untracked)) }
        }

    @Test
    fun refreshedFilesDoNotResurrectOldSelections() =
        runComposeUiTest {
            val state = MutableStateFlow(GitState(unstaged = listOf(unstaged, untracked), selected = unstaged))
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns state
            setContent { JetaProgTheme { GitPanel(vm) } }
            onRoot().performKeyInput {
                withKeyDown(Key.CtrlLeft) { onNodeWithText("new.txt").performMouseInput { click() } }
            }
            runOnIdle { state.value = state.value.copy(unstaged = listOf(untracked)) }
            waitForIdle()
            runOnIdle { state.value = state.value.copy(unstaged = listOf(unstaged, untracked)) }
            onNodeWithContentDescription("Revert").performClick()
            onNodeWithText("Delete unversioned file(s)?").assertIsDisplayed()
            onNodeWithText("Delete 1 unversioned file(s)?", substring = true).assertIsDisplayed()
            onNodeWithText("Delete").performClick()
            verify(exactly = 1) { vm.discardChanges(listOf(untracked)) }
        }

    @Test
    fun revertActionsAreDisabledWhileBusyAndWhenClean() =
        runComposeUiTest {
            val state = MutableStateFlow(GitState(unstaged = listOf(unstaged), selected = unstaged, isBusy = true))
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns state
            setContent { JetaProgTheme { GitPanel(vm) } }
            onNodeWithContentDescription("Revert").assertIsNotEnabled()
            runOnIdle { state.value = GitState() }
            onNodeWithContentDescription("Revert").assertIsNotEnabled()
        }

    @Test
    fun partiallyStagedFileSelectsOnlyTheClickedEntry() =
        runComposeUiTest {
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns MutableStateFlow(GitState(staged = listOf(staged), unstaged = listOf(unstaged)))
            setContent { JetaProgTheme { GitPanel(vm) } }

            val rows = onAllNodesWithText("Main.kt").assertCountEquals(2)
            rows[0].performClick()
            rows[0].assertIsSelected()
            rows[1].assertIsNotSelected()
        }

    @Test
    fun hoveringChangeDoesNotResizePathColumn() =
        runComposeUiTest {
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns MutableStateFlow(GitState(unstaged = listOf(unstaged)))
            setContent { JetaProgTheme { GitPanel(vm, Modifier.width(320.dp)) } }

            val originalBounds = onNodeWithText("src").getUnclippedBoundsInRoot()
            onNodeWithText("Main.kt").performMouseInput { moveTo(center) }
            waitForIdle()

            onNodeWithContentDescription("Revert uncommitted changes in src/Main.kt").assertIsDisplayed()
            kotlin.test.assertEquals(originalBounds, onNodeWithText("src").getUnclippedBoundsInRoot())
        }

    @Test
    fun stageCheckboxesExposeStateAndAccessibleActions() =
        runComposeUiTest {
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns MutableStateFlow(GitState(staged = listOf(staged), unstaged = listOf(unstaged)))
            setContent { JetaProgTheme { GitPanel(vm) } }

            onNodeWithContentDescription("Unstage src/Main.kt").assertIsOn()
            onNodeWithContentDescription("Stage src/Main.kt").assertIsOff().performClick()
            verify(exactly = 1) { vm.toggleStage(unstaged) }
        }

    @Test
    fun stagingShowsPendingActionAndRetainsSelectionOnConfirmation() =
        runComposeUiTest {
            val state = MutableStateFlow(GitState(unstaged = listOf(unstaged, untracked), selected = unstaged))
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns state
            setContent { JetaProgTheme(darkTheme = false) { GitPanel(vm, Modifier.size(340.dp, 420.dp)) } }
            onNodeWithContentDescription("Stage src/Main.kt").performClick()
            verify(exactly = 1) { vm.toggleStage(unstaged) }
            runOnIdle { state.value = state.value.copy(isBusy = true, stagingMessage = "Staging Main.kt…") }
            onNodeWithText("Staging Main.kt…").assertIsDisplayed()
            onNodeWithContentDescription("Stage src/Main.kt").assertIsOff().assertIsNotEnabled()
            onRoot().saveUiArtifacts("git-staging")
            runOnIdle {
                state.value =
                    GitState(
                        staged = listOf(staged),
                        unstaged = listOf(untracked),
                        selected = staged,
                    )
            }
            onNodeWithText("1 staged · 2 total").assertIsDisplayed()
            onNodeWithContentDescription("Unstage src/Main.kt").assertIsOn()
            onNodeWithText("Main.kt").assertIsSelected()
        }
}
