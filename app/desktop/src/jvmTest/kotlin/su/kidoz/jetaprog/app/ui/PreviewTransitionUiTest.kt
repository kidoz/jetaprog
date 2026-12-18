package su.kidoz.jetaprog.app.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.PendingProjectTransition
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PreviewTransitionUiTest {
    private val actions = mutableListOf<String>()

    private fun tab(name: String): EditorTab =
        EditorTab(
            uri = DocumentUri.file("/project/$name"),
            name = name,
            isDirty = true,
            replacementPreview = ReplacementPreview(9, 0, "private draft", 1, 1),
        )

    @Test
    fun openProjectOffersReviewInDarkTheme() =
        runComposeUiTest {
            show(PendingProjectTransition.OpenProject("/next"), "Open project?", "open-dark")
            onNodeWithText("Review draft").performClick()
            runOnIdle { assertEquals(listOf("review"), actions) }
        }

    @Test
    fun closeProjectOffersReviewInLightTheme() =
        runComposeUiTest {
            show(PendingProjectTransition.CloseProject, "Close project?", "close-light", dark = false)
            onNodeWithText("Review draft").performClick()
            runOnIdle { assertEquals(listOf("review"), actions) }
        }

    @Test
    fun closeWindowKeepsCancelFocused() =
        runComposeUiTest {
            show(PendingProjectTransition.Exit, "Close window?", "window-dark", lastWindow = false)
            onNodeWithText("Cancel").performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(listOf("cancel"), actions) }
        }

    @Test
    fun exitShowsTheActiveDraftAndCount() =
        runComposeUiTest {
            show(PendingProjectTransition.Exit, "Exit JetaProg?", "exit-light", dark = false, multiple = true)
            onNodeWithText("2 files", substring = true, useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Cancel").performClick()
            runOnIdle { assertEquals(listOf("cancel"), actions) }
        }

    private fun ComposeUiTest.show(
        transition: PendingProjectTransition,
        title: String,
        capture: String,
        dark: Boolean = true,
        lastWindow: Boolean = true,
        multiple: Boolean = false,
    ) {
        val tabs = if (multiple) listOf(tab("Parser.kt"), tab("Editor.kt")) else listOf(tab("Editor.kt"))
        setContent {
            JetaProgTheme(darkTheme = dark) {
                ProjectTransitionDialog(
                    transition = transition,
                    lastWindow = lastWindow,
                    editor = EditorState(tabs = tabs, activeTabIndex = tabs.lastIndex),
                    onReview = { actions += "review" },
                    onDiscard = { error("Unexpected discard") },
                    onCancel = { actions += "cancel" },
                    onSaveAll = { error("Unexpected save") },
                )
            }
        }
        onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("Editor.kt", substring = true, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("private draft", substring = true, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("Save All").assertDoesNotExist()
        onNodeWithText("Discard").assertDoesNotExist()
        onNodeWithText("Review draft").assertIsDisplayed()
        onNodeWithText("Cancel").assertIsFocused()
        onNode(isRoot() and hasAnyDescendant(hasText(title)), useUnmergedTree = true)
            .saveUiArtifacts("preview-transition-$capture")
    }
}
