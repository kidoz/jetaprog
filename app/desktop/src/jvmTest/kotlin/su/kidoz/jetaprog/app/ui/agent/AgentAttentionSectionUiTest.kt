package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AgentAttentionSectionUiTest {
    private val approval =
        Block.Approval(
            "permission-2",
            "Run project tests",
            "./gradlew test",
            choices = listOf(ApprovalChoice("allow-once", "Allow once", ApprovalChoiceRole.ALLOW_ONCE)),
        )

    @Test
    fun darkApprovalOpensFromKeyboardAndRoutesExactChoice() = approval(dark = true)

    @Test
    fun lightApprovalOpensFromKeyboardAndRoutesExactChoice() = approval(dark = false)

    private fun approval(dark: Boolean) =
        runComposeUiTest {
            val attention = mutableStateOf(AgentAttention(AgentExecution.RUNNING, approval, 0, null))
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Box(Modifier.size(420.dp, 320.dp)) {
                        AgentAttentionSection(attention.value, { intents += it })
                    }
                }
            }
            onNodeWithText("Waiting for approval").assertIsDisplayed()
            onNodeWithText("Review request").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            onNodeWithText("Review request").performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Run project tests").assertIsDisplayed()
            onNodeWithText("Allow once").assertIsDisplayed().performClick()
            assertEquals(listOf<AgentIntent>(AgentIntent.SelectApproval("permission-2", "allow-once")), intents)
            onRoot().saveUiArtifacts("agent-attention-${if (dark) "dark" else "light"}")
            runOnIdle { attention.value = attention.value.copy(approval = null) }
            onNodeWithText("Waiting for approval").assertDoesNotExist()
            onNodeWithText("Allow once").assertDoesNotExist()
        }

    @Test
    fun darkJavaApprovalOffersTheCorrectedWrite() = javaApproval(dark = true)

    @Test
    fun lightJavaApprovalOffersTheCorrectedWrite() = javaApproval(dark = false)

    private fun javaApproval(dark: Boolean) =
        runComposeUiTest {
            val path = "/proj/Names.java"
            val card =
                Block.Approval(
                    "write",
                    "Write Names.java",
                    command = null,
                    filePath = path,
                    kind = PermissionKind.EDIT,
                    choices =
                        listOf(
                            ApprovalChoice("allow", "Allow once", ApprovalChoiceRole.ALLOW_ONCE),
                            ApprovalChoice("reject", "Deny", ApprovalChoiceRole.REJECT),
                        ),
                    javaWarning = "Java 8 · main · full file\n2:5  Local variable type inference · Java 10+",
                    javaFixLocations = mapOf(18 to "2:5"),
                    canWriteJavaFix = true,
                )
            val preview =
                JavaFixPreview(
                    path,
                    9,
                    "2:5 · Replace var with int",
                    listOf(JavaFixDiff("    var n = 1;", "    int n = 1;", listOf("2:5 · Replace var with int"))),
                )
            val current = mutableStateOf(card)
            val actions = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Box(
                        Modifier
                            .size(Dimensions.agentTranscriptCompactWidth.dp, Dimensions.bottomPanelMaxHeight.dp)
                            .background(LocalIntelliJColors.current.background),
                    ) {
                        AgentAttentionSection(
                            AgentAttention(AgentExecution.RUNNING, current.value, 0, null),
                            { actions += it },
                            detailMaxHeight = Dimensions.agentApprovalMinHeight.dp,
                            requestExpanded = true,
                        )
                    }
                }
            }
            onNodeWithText("Write with fix").assertDoesNotExist()
            onNodeWithText("Preview fix at 2:5").performClick()
            assertEquals(AgentIntent.PreviewApprovalFix("write", 18), actions.single())
            runOnIdle { current.value = card.copy(javaFixPreview = preview) }
            onNodeWithText("+     int n = 1;").assertIsDisplayed()
            onNodeWithText("Write original").assertIsDisplayed()
            onNodeWithText("Deny").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-java-approval-${if (dark) "dark" else "light"}")
            onNodeWithText("Write with fix").performClick()
            assertEquals(AgentIntent.WriteWithJavaFix("write", 9), actions.last())
            val multiple =
                card.copy(
                    javaFixLocations = mapOf(18 to "2:5", 36 to "3:5"),
                    javaWarning = "${card.javaWarning}\n3:5  Local variable type inference · Java 10+",
                )
            runOnIdle { current.value = multiple }
            onNodeWithText("Preview fixes together").performClick()
            assertEquals(AgentIntent.PreviewApprovalFixes("write", setOf(18, 36)), actions.last())
            val batch =
                preview.copy(
                    id = 10,
                    title = "2 verified fixes",
                    selectedOffsets = setOf(18, 36),
                    diffs =
                        preview.diffs +
                            JavaFixDiff("    var m = 2L;", "    long m = 2L;", listOf("3:5 · Replace var with long")),
                )
            runOnIdle { current.value = multiple.copy(javaFixPreview = batch) }
            onNodeWithText("+     int n = 1;").assertIsDisplayed()
            onNodeWithText("+     long m = 2L;").assertIsDisplayed()
            onNodeWithText("Write with 2 fixes").assertIsDisplayed().performClick()
            assertEquals(AgentIntent.WriteWithJavaFix("write", 10), actions.last())
            onRoot().saveUiArtifacts("agent-java-batch-${if (dark) "dark" else "light"}")
            onNodeWithContentDescription("Include fix at 3:5").performClick()
            assertEquals(AgentIntent.PreviewApprovalFixes("write", setOf(18)), actions.last())
            runOnIdle { current.value = multiple.copy(javaFixPreview = batch, canWriteJavaFix = false) }
            onNodeWithText("Write with 2 fixes").assertDoesNotExist()
            runOnIdle { current.value = card.copy(javaFixPreview = preview, canWriteJavaFix = false) }
            onNodeWithText("Write with fix").assertDoesNotExist()
            onNodeWithText("Allow once").assertIsDisplayed()
            onNodeWithText("Preview only.", substring = true).assertIsDisplayed()
            onNodeWithText("Close preview").performClick()
            assertEquals(AgentIntent.CancelApprovalFix("write", 9), actions.last())
        }

    @Test
    fun darkApprovalPagesWithoutInitialFixes() = approvalPages(dark = true)

    @Test
    fun lightApprovalPagesWithoutInitialFixes() = approvalPages(dark = false)

    private fun approvalPages(dark: Boolean) =
        runComposeUiTest {
            val path = "src/Names.java"
            val first =
                Block.Approval(
                    "write",
                    "Write Names.java",
                    command = null,
                    filePath = path,
                    kind = PermissionKind.EDIT,
                    choices =
                        listOf(
                            ApprovalChoice("allow", "Allow once", ApprovalChoiceRole.ALLOW_ONCE),
                            ApprovalChoice("reject", "Deny", ApprovalChoiceRole.REJECT),
                        ),
                    javaFindingPage = JavaFindingPage(1, 6),
                    javaFindings =
                        JavaFindings(
                            "Java 8 · main · full file",
                            (2..6).map { JavaFindingLink(it * 20, it, 5, "Records · Java 16+") },
                        ),
                    javaWarning =
                        "Java 8 · main · full file\n" + (2..6).joinToString("\n") { "$it:5  Records · Java 16+" },
                    canWriteJavaFix = true,
                )
            val current = mutableStateOf(first)
            val actions = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Box(
                        Modifier
                            .size(Dimensions.agentTranscriptCompactWidth.dp, Dimensions.bottomPanelMaxHeight.dp)
                            .background(LocalIntelliJColors.current.background),
                    ) {
                        AgentAttentionSection(
                            AgentAttention(AgentExecution.RUNNING, current.value, 0, null),
                            { actions += it },
                            detailMaxHeight = Dimensions.agentApprovalMinHeight.dp,
                            requestExpanded = true,
                        )
                    }
                }
            }
            val previous = "Previous Java findings for $path"
            val next = "Next Java findings for $path"
            onNodeWithContentDescription(previous).assertIsNotEnabled()
            onNodeWithText("Findings 1–5 of 6").assertIsDisplayed()
            onNodeWithContentDescription("Open proposed $path at line 2, column 5. Records · Java 16+").performClick()
            assertEquals(AgentIntent.OpenJavaApprovalFinding("write", 40), actions.single())
            onNodeWithText("Deny").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-approval-pages-${if (dark) "dark" else "light"}")
            onNodeWithContentDescription(next).performClick()
            assertEquals(AgentIntent.ShowJavaApprovalPage("write", 2), actions.last())
            runOnIdle {
                current.value =
                    first.copy(
                        javaFindingPage = JavaFindingPage(2, 6),
                        javaFindings =
                            JavaFindings(
                                "Java 8 · main · full file",
                                listOf(JavaFindingLink(110, 7, 5, "Local variable type inference · Java 10+")),
                            ),
                        javaWarning = "Java 8 · main · full file\n7:5  Local variable type inference · Java 10+",
                        javaFixLocations = mapOf(110 to "7:5"),
                    )
            }
            onNodeWithText("Finding 6 of 6").assertIsDisplayed()
            onNodeWithContentDescription(next).assertIsNotEnabled()
            onNodeWithText("Preview fix at 7:5").performClick()
            assertEquals(AgentIntent.PreviewApprovalFix("write", 110), actions.last())
            onNodeWithContentDescription(previous).performClick()
            assertEquals(AgentIntent.ShowJavaApprovalPage("write", 1), actions.last())
        }

    @Test
    fun failedAndInterruptedSessionsKeepReviewReachable() =
        runComposeUiTest {
            val attention = mutableStateOf(AgentAttention(AgentExecution.FAILED, null, 2, "Agent process exited."))
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(380.dp, 240.dp)) { AgentAttentionSection(attention.value, { intents += it }) }
                }
            }
            onNodeWithText("Failed").assertIsDisplayed()
            onNodeWithText("Agent process exited.").assertIsDisplayed()
            onNodeWithText("Review changes (2)").performClick()
            assertEquals(listOf<AgentIntent>(AgentIntent.ShowReview), intents)
            runOnIdle { attention.value = attention.value.copy(execution = AgentExecution.INTERRUPTED, failure = null) }
            onNodeWithText("Interrupted").assertIsDisplayed()
            onNodeWithText("Review changes (2)").assertIsDisplayed()
        }

    @Test
    fun dockedApprovalIsReachableInALongTranscriptDark() = docked(dark = true)

    @Test
    fun dockedApprovalIsReachableInALongTranscriptLight() = docked(dark = false)

    private fun docked(dark: Boolean) =
        runComposeUiTest {
            val turns =
                (1..25).map { Turn.Agent("turn-$it", "", listOf(Block.Text("text-$it", "Earlier agent output $it"))) } +
                    Turn.Agent("pending", "", listOf(approval))
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Box(Modifier.size(480.dp, 720.dp)) {
                        AgentSurfaceContent(
                            AgentUiState(
                                connection = AgentConnection.CONNECTED,
                                isStreaming = true,
                                presence = Presence("Running", null, System.currentTimeMillis()),
                                turns = turns,
                            ),
                            dispatch = {},
                            showRail = false,
                        )
                    }
                }
            }
            onNodeWithText("Review request").assertIsDisplayed().performClick()
            onAllNodesWithText("Allow once").assertCountEquals(1)[0].assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-attention-docked-${if (dark) "dark" else "light"}")
        }
}
