package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class AgentReadingUiTest {
    private val request =
        Block.Approval(
            id = "build",
            title = "Run parser tests",
            command = "./gradlew test --tests ReaderTest",
            kind = PermissionKind.RUN,
            choices =
                listOf(
                    ApprovalChoice("once", "Allow once", ApprovalChoiceRole.ALLOW_ONCE),
                    ApprovalChoice("deny", "Deny", ApprovalChoiceRole.REJECT),
                    ApprovalChoice("always", "Allow always", ApprovalChoiceRole.ALLOW_ALWAYS),
                ),
        )
    private val question = Turn.User("question", "Check how the parser handles an empty file.", "09:10")
    private val model =
        AgentUiState(
            workspacePath = "/projects/atlas",
            connection = AgentConnection.CONNECTED,
            isStreaming = true,
            agentName = "Assistant",
            composerInput = "Also check blank lines",
            turns =
                listOf(
                    question,
                    Turn.Agent(
                        "reply",
                        "09:11",
                        listOf(
                            Block.Text("answer", "I added an empty input case to ReaderTest."),
                            request,
                        ),
                    ),
                ),
        )

    @Test
    fun reviewShortcutRequiresAnExplicitChoiceAndPreservesTheDraft() =
        runComposeUiTest {
            val actions = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    AgentSurfaceContent(model, actions::add, false, Modifier.size(520.dp, 740.dp).testTag("agent"))
                }
            }
            val prompt = onNodeWithContentDescription("Agent prompt")
            waitUntilExactlyOneExists(hasText("I added an empty input case to ReaderTest."))
            prompt.requestFocus().performKeyInput { pressKey(Key.F6) }
            val hide = onNodeWithText("Hide request").assertIsFocused()
            onNodeWithTag("agent").saveUiArtifacts("agent-permission-focus")
            hide.performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("Allow once").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Allow once").assertDoesNotExist()
            prompt.assertIsFocused().assertTextEquals("Also check blank lines")
            assertTrue(actions.none { it is AgentIntent.SelectApproval })
            prompt.performKeyInput { pressKey(Key.F6) }
            hide.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("Allow once").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("Deny").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            assertEquals(
                listOf(AgentIntent.SelectApproval("build", "deny")),
                actions.filterIsInstance<AgentIntent.SelectApproval>(),
            )
        }

    @Test
    fun readingKeysPauseAndResumeFollowingAsMarkdownGrows() =
        runComposeUiTest {
            fun state(count: Int): AgentUiState {
                val intro = "### Parser checks\n\nEmpty files return an empty list. I’m checking the other cases."
                val text = intro + "\n\n" + (1..count).joinToString("\n\n") { "Test group $it passed" }
                val turn = Turn.Agent("response", "09:12", listOf(Block.Text("stream", text, streaming = true)))
                return model.copy(turns = listOf(question, turn))
            }
            val state = mutableStateOf(state(28))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    AgentSurfaceContent(state.value, {}, false, Modifier.size(520.dp, 640.dp).testTag("chat"))
                }
            }
            val transcript = onNodeWithContentDescription("Conversation")
            waitUntilExactlyOneExists(hasText("Test group 28 passed"))
            onNodeWithText("Test group 28 passed").assertIsDisplayed()
            transcript.requestFocus().performKeyInput { pressKey(Key.PageUp) }
            transcript.assert(hasStateDescription("Scroll paused"))
            transcript.performKeyInput { pressKey(Key.MoveHome) }
            onNodeWithText(question.text).assertIsDisplayed()
            state.value = state(38)
            waitUntilExactlyOneExists(hasText("Test group 38 passed"))
            onNodeWithText(question.text).assertIsDisplayed()
            onNodeWithContentDescription("Jump to latest").assertIsDisplayed()
            onNodeWithTag("chat").saveUiArtifacts("agent-paused-chat")
            transcript.performKeyInput { pressKey(Key.PageDown) }
            transcript.assert(hasStateDescription("Scroll paused"))
            transcript.performKeyInput { pressKey(Key.MoveEnd) }
            transcript.assert(hasStateDescription("Following output"))
            waitUntilExactlyOneExists(hasText("Test group 38 passed"))
            onNodeWithText("Test group 38 passed").assertIsDisplayed()
            state.value = state(52)
            waitUntilExactlyOneExists(hasText("Test group 52 passed"))
            onNodeWithText("Test group 52 passed").assertIsDisplayed()
        }
}
