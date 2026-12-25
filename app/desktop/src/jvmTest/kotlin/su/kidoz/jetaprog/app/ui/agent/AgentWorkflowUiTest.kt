package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** End-to-end panel interactions with controlled agent events and no live connection. */
@OptIn(ExperimentalTestApi::class)
class AgentWorkflowUiTest {
    private val dock =
        AgentUiState(
            connection = AgentConnection.CONNECTED,
            workspacePath = "/projects/atlas",
            agent = AgentOption("codex", "Codex"),
            docked = true,
        )
    private val request =
        Block.Approval(
            id = "edit",
            title = "Edit Reader.kt",
            command = null,
            filePath = "/projects/atlas/src/Reader.kt",
            kind = PermissionKind.EDIT,
            choices =
                listOf(
                    ApprovalChoice("once", "Allow once", ApprovalChoiceRole.ALLOW_ONCE),
                    ApprovalChoice("reject", "Deny", ApprovalChoiceRole.REJECT),
                    ApprovalChoice("always", "Allow always", ApprovalChoiceRole.ALLOW_ALWAYS),
                ),
        )
    private val check =
        Block.Tool(
            id = "test",
            name = "Run parser tests",
            kind = "execute",
            args = "",
            command = "./gradlew test --tests ReaderTest",
            status = ToolStatus.FAILED,
            result = "ReaderTest > emptyInput FAILED",
            expanded = true,
            exitCode = 1,
            durationMillis = 1400,
            checkRevision = 0,
        )

    private fun conversation(block: Block) =
        dock.copy(
            turns =
                listOf(
                    Turn.User("u", "Fix the parser and run its tests", "10:14"),
                    Turn.Agent("a", "10:15", listOf(block)),
                ),
        )

    private fun ComposeUiTest.show(
        dark: Boolean,
        initial: AgentUiState,
        width: Int = 360,
        height: Int = 620,
        dispatch: (AgentIntent) -> Unit = {},
    ) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                Box(Modifier.size(width.dp, height.dp)) {
                    AgentSurfaceContent(initial, dispatch, showRail = false)
                }
            }
        }
    }

    @Test
    fun fileReview() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                show(dark, conversation(request).copy(isStreaming = true), dispatch = intents::add)
                onNodeWithText("Review request").performClick()
                onNodeWithText("/projects/atlas/src/Reader.kt").assertIsDisplayed()
                onNodeWithText("Change files", substring = true).assertIsDisplayed()
                onNodeWithText("$ /projects", substring = true).assertDoesNotExist()
                onNodeWithText("Allow once").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-file-$dark")
                onNodeWithText("Deny").performClick()
                runOnIdle { assertEquals(listOf<AgentIntent>(AgentIntent.SelectApproval("edit", "reject")), intents) }
            }
        }
    }

    @Test
    fun nonzeroExitIsVisibleEvenWhenTheCallCompleted() =
        runComposeUiTest {
            val completed = check.copy(status = ToolStatus.OK, expanded = false)
            show(true, conversation(completed))
            onNodeWithText("1 failed").assertIsDisplayed()
            onNodeWithText("exit 1").assertIsDisplayed()
            onNodeWithContentDescription("Completed").assertDoesNotExist()
        }

    @Test
    fun failedTool() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                show(dark, conversation(check), width = 294)
                onNodeWithText("$ ./gradlew test --tests ReaderTest").assertIsDisplayed()
                onNodeWithText("exit 1").assertIsDisplayed()
                onNodeWithText("ReaderTest > emptyInput FAILED").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-failure-$dark")
                onNodeWithText("1 failed").performClick()
                onNodeWithText("1 failed").assertIsDisplayed()
                onNodeWithText("ReaderTest > emptyInput FAILED").assertDoesNotExist()
            }
        }
    }

    @Test
    fun starterInsertsAnEditablePromptBeforeSending() =
        runComposeUiTest {
            val state = mutableStateOf(dock)
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(360.dp, 620.dp)) {
                        AgentSurfaceContent(state.value, { action ->
                            intents += action
                            if (action is AgentIntent.SetComposerInput) {
                                state.value = state.value.copy(composerInput = action.text)
                            }
                        }, showRail = false)
                    }
                }
            }
            onRoot().saveUiArtifacts("agent-start")
            val prompt = onNodeWithContentDescription("Agent prompt")
            prompt.performClick().performTextInput("Focus on Reader.kt")
            onNodeWithText("Find and fix a bug").performScrollTo().performClick()
            val draft = "Focus on Reader.kt\nFind and fix a bug"
            prompt.assertIsFocused().assertTextEquals(draft)
            runOnIdle { assertTrue(intents.none { it is AgentIntent.Send || it is AgentIntent.Steer }) }
            onRoot().saveUiArtifacts("agent-draft")
            prompt.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(AgentIntent.Send(draft), intents.last()) }
        }

    @Test
    fun shortChatOffersStartersWithoutClippingTheComposer() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            show(true, dock, width = 250, height = 300, dispatch = intents::add)
            onNodeWithText("Prompt starters").assertIsDisplayed().performClick()
            onNodeWithText("Find and fix a bug").assertIsDisplayed().performClick()
            onNodeWithContentDescription("Agent prompt").assertIsFocused()
            runOnIdle { assertEquals(AgentIntent.SetComposerInput("Find and fix a bug"), intents.single()) }
        }

    @Test
    fun shortDockFocusesHideAndEscapeMakesNoDecision() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            show(
                false,
                conversation(request).copy(isStreaming = true),
                width = 250,
                height = 360,
                dispatch = intents::add,
            )
            onNodeWithText("Review request").performClick()
            val hide = onNodeWithText("Hide request").assertIsFocused()
            onNodeWithText("Allow always").assertDoesNotExist()
            onNodeWithText("Future requests").performScrollTo().performClick()
            onNodeWithText("Allow always").performScrollTo().assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-short-permission")
            hide.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Allow always").assertDoesNotExist()
            onNodeWithText("Review request").assertIsDisplayed()
            runOnIdle { assertTrue(intents.isEmpty()) }
        }

    @Test
    fun connectingPreventsBothSendShortcuts() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            show(
                true,
                dock.copy(connection = AgentConnection.CONNECTING, composerInput = "Review"),
                dispatch = intents::add,
            )
            onNodeWithContentDescription("Send").assertIsNotEnabled()
            onNodeWithContentDescription("Agent prompt").performClick().performKeyInput {
                pressKey(Key.Enter)
                keyDown(Key.MetaLeft)
                pressKey(Key.Enter)
                keyUp(Key.MetaLeft)
            }
            runOnIdle { assertTrue(intents.none { it is AgentIntent.Send || it is AgentIntent.Steer }) }
        }

    @Test
    fun liveToolCanBeCollapsedAndFailureReopensTheGroup() =
        runComposeUiTest {
            val live =
                check.copy(
                    terminalId = "term",
                    terminalRunning = true,
                    expanded = false,
                    status = ToolStatus.RUNNING,
                    exitCode = null,
                    durationMillis = null,
                    result = "Compiling…",
                )
            val state = mutableStateOf(conversation(live).copy(isStreaming = true, composerInput = "Check EOF first"))
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(480.dp, 660.dp)) {
                        AgentSurfaceContent(state.value, intents::add, showRail = false)
                    }
                }
            }
            onNodeWithText("Running 1 tool").assertIsDisplayed()
            onNodeWithText("Compiling…").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-steering")
            onNodeWithText("Steer…").performClick()
            runOnIdle { assertTrue(intents.none { it is AgentIntent.Steer }) }
            onNodeWithText("Stop after tool and send first").performClick()
            runOnIdle { assertEquals(AgentIntent.Steer("Check EOF first"), intents.last()) }
            onNodeWithContentDescription("Run parser tests tool call").performClick()
            onNodeWithText("Compiling…").assertDoesNotExist()
            onNodeWithText("Running 1 tool").performClick()
            runOnIdle { state.value = conversation(check) }
            onNodeWithText("1 failed").assertIsDisplayed()
            onNodeWithText("ReaderTest > emptyInput FAILED").assertIsDisplayed()
        }
}
