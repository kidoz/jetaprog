package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** Exercise constrained layouts through real pointer and keyboard targets. */
@OptIn(ExperimentalTestApi::class)
class AgentDockUiTest {
    private val dock =
        AgentUiState(
            connection = AgentConnection.CONNECTED,
            workspacePath = "/project",
            agent = AgentOption("codex", "Codex"),
            docked = true,
        )

    @Test
    fun shortDockKeepsPromptAndPrimaryActionsAvailable() =
        runComposeUiTest {
            val draft = (1..10).joinToString("\n") { "Line $it" }
            val state = mutableStateOf(dock.copy(composerInput = draft))
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(200.dp, 236.dp)) {
                        AgentSurfaceContent(state.value, { intents += it }, showRail = false)
                    }
                }
            }
            val field = onNodeWithContentDescription("Agent prompt")
            field.assertIsDisplayed().assertHeightIsAtLeast(20.dp)
            onNodeWithContentDescription("Send").assertIsDisplayed().assertHeightIsAtLeast(32.dp).performClick()
            assertEquals(listOf<AgentIntent>(AgentIntent.Send(draft)), intents.toList())
            field.performClick().performKeyInput { pressKey(Key.Enter) }
            assertEquals(2, intents.filterIsInstance<AgentIntent.Send>().size)
            runOnIdle {
                val request =
                    Block.Approval(
                        "test",
                        "Run tests",
                        "./gradlew test",
                        choices = listOf(ApprovalChoice("once", "Allow once", ApprovalChoiceRole.ALLOW_ONCE)),
                    )
                state.value =
                    state.value.copy(
                        isStreaming = true,
                        turns = listOf(Turn.Agent("agent", "", listOf(request))),
                        queuedPrompts = listOf(QueuedFollowUp("Next", emptyList(), id = "queued")),
                        composerAttachments = listOf(ComposerAttachment("Reader.kt", "/project/Reader.kt")),
                    )
            }
            onRoot().saveUiArtifacts("agent-short-queue")
            field.assertIsDisplayed().assertHeightIsAtLeast(20.dp)
            val queue = onNodeWithContentDescription("Queue message")
            queue.assertIsDisplayed().assertHeightIsAtLeast(32.dp).performClick()
            assertEquals(3, intents.filterIsInstance<AgentIntent.Send>().size)
            onNodeWithText("Review request").assertIsDisplayed()
            onNodeWithText("Stop").assertIsDisplayed().performClick()
            assertEquals(AgentIntent.Stop, intents.last())
        }

    @Test
    fun approvalKeepsBothActionsReachable() {
        for (width in listOf(180, 250, 264, 420)) {
            val longCommand = "./gradlew :app:desktop:jvmTest --tests AgentApprovalTest"
            val command = if (width == 250) "gradle test" else longCommand
            val request =
                Block.Approval(
                    "test",
                    "Run tests",
                    command,
                    choices = listOf(ApprovalChoice("once", "Allow once", ApprovalChoiceRole.ALLOW_ONCE)),
                )
            val state = dock.copy(isStreaming = true, turns = listOf(Turn.Agent("agent", "", listOf(request))))
            val intents = mutableListOf<AgentIntent>()
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = width != 250) {
                        Box(Modifier.size(width.dp, 640.dp)) {
                            AgentSurfaceContent(state, { intents += it }, showRail = false)
                        }
                    }
                }
                val review = onNodeWithText("Review request").assertIsDisplayed().assertWidthIsAtLeast(100.dp)
                val stop = onNodeWithText("Stop").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
                onRoot().saveUiArtifacts("agent-approval-dock-$width")
                review.performClick()
                onNodeWithText("Allow once").performScrollTo().assertIsDisplayed().performClick()
                assertEquals(AgentIntent.SelectApproval("test", "once"), intents.last())
                stop.performClick()
                assertEquals(AgentIntent.Stop, intents.last())
            }
        }
    }

    @Test
    fun permissionDialogAndWarningRemainActionableInShortDock() {
        val state = mutableStateOf(dock)
        val intents = mutableListOf<AgentIntent>()
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(250.dp, 360.dp)) {
                        AgentSurfaceContent(state.value, { intents += it }, showRail = false)
                    }
                }
            }
            onNodeWithContentDescription("More options").performClick()
            onNodeWithContentDescription("Full access").performClick()
            onNodeWithText("Cancel").assertIsDisplayed().assertHeightIsAtLeast(32.dp)
            onRoot().saveUiArtifacts("agent-permission-confirm-dock")
            onNodeWithText("Enable Full access").assertIsDisplayed().assertHeightIsAtLeast(32.dp).performClick()
            assertEquals(AgentIntent.SetFullAccess(true), intents.last())
            runOnIdle { state.value = dock.copy(fullAccess = true) }
            onNodeWithText("Full access").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-permission-active-dock")
            runOnIdle { state.value = state.value.copy(mode = ModeOption("plan", "Plan")) }
            onNodeWithText("Full access (Plan)").assertIsDisplayed().performClick()
            assertEquals(AgentIntent.SetFullAccess(false), intents.last())
        }
    }

    @Test
    fun commandsScrollWithKeyboardAndKeepComposerVisible() =
        runComposeUiTest {
            val state =
                dock.copy(
                    composerInput = "/",
                    commands = (1..24).map { AgentCommand("test$it", "Command $it") },
                )
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(264.dp, 360.dp)) {
                        AgentSurfaceContent(state, { intents += it }, showRail = false)
                    }
                }
            }
            onNodeWithContentDescription("Send").assertIsDisplayed().assertHeightIsAtLeast(24.dp)
            val prompt = onNodeWithContentDescription("Agent prompt")
            prompt.assertIsDisplayed().assertHeightIsAtLeast(24.dp)
            prompt.performClick().performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("/test24").assertIsDisplayed().assertIsSelected()
            prompt.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("/goal").assertIsDisplayed().assertIsSelected()
            prompt.performKeyInput { repeat(21) { pressKey(Key.DirectionDown) } }
            onNodeWithText("/test18").assertIsDisplayed().assertIsSelected()
            onRoot().saveUiArtifacts("agent-slash-dock")
            prompt.performKeyInput { pressKey(Key.Tab) }
            assertEquals(AgentIntent.SetComposerInput("/test18 "), intents.last())
            prompt.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("/test18").assertDoesNotExist()
            prompt.assertIsFocused()
        }

    @Test
    fun mentionsBrowseFoldersAndAttachWithoutSending() {
        for (dark in listOf(true, false)) {
            val repos = (10..22).map { MentionMatch("Repo $it/", "Repo $it/") }
            val repo = repos.last()
            val nested = MentionMatch("src/", "Repo 22/src/")
            val state = mutableStateOf(dock.copy(composerInput = "Fix @", mentionFiles = repos))
            val intents = mutableListOf<AgentIntent>()
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(264.dp, 480.dp)) {
                            AgentSurfaceContent(
                                state.value,
                                dispatch = { intent ->
                                    intents += intent
                                    if (intent is AgentIntent.SetComposerInput) {
                                        val matches =
                                            when (intent.text) {
                                                "Fix @Repo\\ 22/" -> listOf(repo, nested)
                                                "Fix @Repo\\ 22/src/" -> listOf(MentionMatch(nested.path, nested.path))
                                                else -> repos
                                            }
                                        state.value =
                                            state.value.copy(composerInput = intent.text, mentionFiles = matches)
                                    }
                                },
                                showRail = false,
                            )
                        }
                    }
                }
                val prompt = onNodeWithContentDescription("Agent prompt")
                prompt.performClick().performKeyInput { pressKey(Key.DirectionUp) }
                onNodeWithText("Repo 22/").assertIsDisplayed().assertIsSelected()
                prompt.performKeyInput { pressKey(Key.Tab) }
                assertEquals(AgentIntent.SetComposerInput("Fix @Repo\\ 22/"), intents.last())
                onNodeWithText("Attach this folder").assertIsDisplayed().assertIsSelected()
                onRoot().saveUiArtifacts("agent-folder-mention-${if (dark) "dark" else "light"}")
                onNodeWithText("src/").performClick()
                assertEquals(AgentIntent.SetComposerInput("Fix @Repo\\ 22/src/"), intents.last())
                onNodeWithText("Parent folder").performClick()
                assertEquals(AgentIntent.SetComposerInput("Fix @Repo\\ 22/"), intents.last())
                prompt.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                assertEquals(AgentIntent.AttachMention(repo.path, repo.path), intents.last())
                assertEquals(4, intents.size)
            }
        }
    }

    @Test
    fun starterFocusesDraftAndUnavailableEditorActionsDoNotInterceptFileSelection() =
        runComposeUiTest {
            val state = mutableStateOf(dock)
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(264.dp, 640.dp)) {
                        AgentSurfaceContent(state.value, { intents += it }, showRail = false)
                    }
                }
            }
            onNodeWithText(FILE_TEST_PROMPT).performScrollTo().performClick()
            assertEquals(AgentIntent.PrepareFileTests, intents.last())
            val prompt = onNodeWithContentDescription("Agent prompt").assertIsFocused()
            runOnIdle {
                state.value =
                    dock.copy(
                        composerInput = "@Reader",
                        mentionFiles = listOf(MentionMatch("Reader.kt", "src/Reader.kt")),
                    )
            }
            onNodeWithText("Current file").assertDoesNotExist()
            onNodeWithText("Current selection").assertDoesNotExist()
            prompt.performKeyInput { pressKey(Key.Tab) }
            assertEquals(AgentIntent.AttachMention("src/Reader.kt", "Reader.kt"), intents.last())
        }
}
