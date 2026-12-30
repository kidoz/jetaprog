package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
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
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals

/** Review decisions and conflict notices remain usable in both themes. */
@OptIn(ExperimentalTestApi::class)
class AgentReviewCardUiTest {
    @Test
    fun javaWarningAddsEditableFeedbackWithoutSendingIt() =
        runComposeUiTest {
            val warning = "Java 8 · main · full file\n1:1  Records · Java 16+"
            val actions = mutableListOf<AgentIntent>()
            val state = AgentUiState(workspacePath = "/proj", javaReviewWarnings = mapOf("/proj/src/R.java" to warning))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    AgentReviewPanel(state, { actions += it }, emptyList(), emptyList())
                }
            }
            onNodeWithText("src/R.java").assertIsDisplayed()
            onNodeWithText(warning).assertIsDisplayed()
            onNodeWithText("Add to feedback").performClick()
            assertEquals(
                AgentIntent.AddReviewComment(
                    "src/R.java",
                    "",
                    "Use syntax and APIs compatible with this file's build level.\n$warning",
                ),
                actions.single(),
            )
        }

    @Test
    fun javaFixPreviewInDarkTheme() = javaFixPreview(dark = true)

    @Test
    fun javaFixPreviewInLightTheme() = javaFixPreview(dark = false)

    private fun javaFixPreview(dark: Boolean) =
        runComposeUiTest {
            val path = "/proj/src/Names.java"
            val actions = mutableListOf<AgentIntent>()
            val preview =
                JavaFixPreview(
                    path,
                    42,
                    "2:5 · Replace var with int",
                    listOf(JavaFixDiff("    var n = 1;", "    int n = 1;", listOf("2:5 · Replace var with int"))),
                )
            val state =
                AgentUiState(
                    workspacePath = "/proj",
                    javaReviewWarnings =
                        mapOf(path to "Java 8 · main · full file\n2:5  Local variable type inference · Java 10+"),
                    javaFixLocations = mapOf(path to mapOf(18 to "2:5")),
                )
            val current = mutableStateOf(state)
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Box(
                        Modifier
                            .size(Dimensions.agentTranscriptCompactWidth.dp, Dimensions.agentApprovalMinHeight.dp)
                            .background(LocalIntelliJColors.current.background),
                    ) {
                        AgentReviewPanel(
                            current.value,
                            { intent ->
                                actions += intent
                                current.value =
                                    if (intent is AgentIntent.PreviewJavaFix) {
                                        state.copy(
                                            javaFixPreview = preview,
                                        )
                                    } else {
                                        state
                                    }
                            },
                            emptyList(),
                            emptyList(),
                        )
                    }
                }
            }
            onNodeWithText("Apply fix").assertDoesNotExist()
            onNodeWithText("Preview fix at 2:5").assertIsDisplayed().performClick()
            onNodeWithText("-     var n = 1;").assertIsDisplayed()
            onNodeWithText("+     int n = 1;").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-java-fix-${if (dark) "dark" else "light"}")
            onNodeWithText("Cancel").assertIsDisplayed().performClick()
            onNodeWithText("Apply fix").assertDoesNotExist()
            onNodeWithText("Preview fix at 2:5").performClick()
            onNodeWithText("Apply fix").assertIsDisplayed().performClick()
            assertEquals(
                listOf(
                    AgentIntent.PreviewJavaFix(path, 18),
                    AgentIntent.CancelJavaFix(42),
                    AgentIntent.PreviewJavaFix(path, 18),
                    AgentIntent.ApplyJavaFix(42),
                ),
                actions,
            )
        }

    @Test
    fun reviewFindingsInDarkTheme() = reviewFindings(dark = true)

    @Test
    fun reviewFindingsInLightTheme() = reviewFindings(dark = false)

    private fun reviewFindings(dark: Boolean) =
        runComposeUiTest {
            val path = "/proj/src/Names.java"
            val actions = mutableListOf<AgentIntent>()
            val first =
                AgentUiState(
                    workspacePath = "/proj",
                    javaReviewWarnings = mapOf(path to "Java 8 · main · full file\n2:5  Records · Java 16+"),
                    javaReviewPages = mapOf(path to JavaFindingPage(1, 7)),
                    javaReviewFindings =
                        mapOf(
                            path to
                                JavaFindings(
                                    "Java 8 · main · full file",
                                    listOf(JavaFindingLink(18, 2, 5, "Records · Java 16+")),
                                ),
                        ),
                )
            val current = mutableStateOf(first)
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Box(
                        Modifier
                            .size(Dimensions.agentTranscriptCompactWidth.dp, Dimensions.bottomPanelMaxHeight.dp)
                            .background(LocalIntelliJColors.current.background),
                    ) {
                        AgentReviewPanel(current.value, { actions += it }, emptyList(), emptyList())
                    }
                }
            }
            val previous = "Previous Java findings for src/Names.java"
            val next = "Next Java findings for src/Names.java"
            onNodeWithText("Findings 1–5 of 7").assertIsDisplayed()
            onNodeWithContentDescription(previous).assertIsNotEnabled()
            onNodeWithContentDescription(next).performClick()
            assertEquals(AgentIntent.ShowJavaReviewPage(path, 2), actions.single())
            val warning =
                "Java 8 · main · full file\n7:5  Local variable type inference · Java 10+\n" +
                    "8:5  Local variable type inference · Java 10+"
            val second =
                first.copy(
                    javaReviewWarnings = mapOf(path to warning),
                    javaReviewPages = mapOf(path to JavaFindingPage(2, 7)),
                    javaReviewFindings =
                        mapOf(
                            path to
                                JavaFindings(
                                    "Java 8 · main · full file",
                                    listOf(
                                        JavaFindingLink(110, 7, 5, "Local variable type inference · Java 10+"),
                                        JavaFindingLink(130, 8, 5, "Local variable type inference · Java 10+"),
                                    ),
                                ),
                        ),
                    javaFixLocations = mapOf(path to mapOf(110 to "7:5", 130 to "8:5")),
                )
            runOnIdle { current.value = second }
            onNodeWithContentDescription(next).assertIsNotEnabled()
            onNodeWithText("Findings 6–7 of 7").assertIsDisplayed()
            onNodeWithText("8:5").performClick()
            assertEquals(AgentIntent.OpenJavaReviewFinding(path, 130), actions.last())
            onNodeWithText("Preview fixes together").performClick()
            assertEquals(AgentIntent.PreviewJavaFixes(path, setOf(110, 130)), actions.last())
            onNodeWithText("Add to feedback").performClick()
            assertEquals(
                AgentIntent.AddReviewComment(
                    "src/Names.java",
                    "",
                    "Use syntax and APIs compatible with this file's build level.\n$warning",
                ),
                actions.last(),
            )
            onRoot().saveUiArtifacts("agent-review-pages-${if (dark) "dark" else "light"}")
            onNodeWithContentDescription(previous).performClick()
            assertEquals(AgentIntent.ShowJavaReviewPage(path, 1), actions.last())
            runOnIdle { current.value = second.copy(isStreaming = true) }
            onNodeWithContentDescription(previous).assertIsNotEnabled()
            runOnIdle { current.value = first.copy(javaReviewPages = emptyMap()) }
            onNodeWithContentDescription(next).assertDoesNotExist()
        }

    @Test
    fun reviewBatchInDarkTheme() = reviewBatch(dark = true)

    @Test
    fun reviewBatchInLightTheme() = reviewBatch(dark = false)

    private fun reviewBatch(dark: Boolean) =
        runComposeUiTest {
            val path = "/proj/src/Names.java"
            val locations = mapOf(18 to "2:5", 36 to "3:5", 54 to "4:5")
            val warning =
                "Java 8 · main · full file\n" +
                    locations.values.joinToString("\n") { "$it  Local variable type inference · Java 10+" }
            val state =
                AgentUiState(
                    workspacePath = "/proj",
                    javaReviewWarnings = mapOf(path to warning),
                    javaFixLocations = mapOf(path to locations),
                )
            val preview =
                JavaFixPreview(
                    path,
                    12,
                    "2 verified fixes",
                    diffs =
                        listOf(
                            JavaFixDiff("    var n = 1;", "    int n = 1;", listOf("2:5 · Replace var with int")),
                            JavaFixDiff("    var m = 2L;", "    long m = 2L;", listOf("3:5 · Replace var with long")),
                        ),
                    remainingWarning = "4:5  Local variable type inference · Java 10+",
                    selectedOffsets = setOf(18, 36),
                )
            val current = mutableStateOf(state)
            val actions = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Box(
                        Modifier
                            .size(Dimensions.agentTranscriptCompactWidth.dp, Dimensions.bottomPanelMaxHeight.dp)
                            .background(LocalIntelliJColors.current.background),
                    ) {
                        AgentReviewPanel(current.value, { actions += it }, emptyList(), emptyList())
                    }
                }
            }
            onNodeWithText("Preview fixes together").performClick()
            assertEquals(AgentIntent.PreviewJavaFixes(path, locations.keys), actions.single())
            val checking = JavaFixPreview(path, 11, "Checking selected fixes…", selectedOffsets = locations.keys)
            runOnIdle { current.value = state.copy(javaFixPreview = checking) }
            onNodeWithText("Apply 2 fixes").assertDoesNotExist()
            onNodeWithContentDescription("Include fix at 4:5").performClick()
            assertEquals(AgentIntent.PreviewJavaFixes(path, setOf(18, 36)), actions.last())
            runOnIdle { current.value = state.copy(javaFixPreview = preview) }
            onNodeWithText("+     int n = 1;").assertIsDisplayed()
            onNodeWithText("+     long m = 2L;").assertIsDisplayed()
            onNodeWithText("Remaining findings\n${preview.remainingWarning}").assertIsDisplayed()
            onNodeWithText("Apply 2 fixes").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-review-batch-${if (dark) "dark" else "light"}")
            onNodeWithText("Apply 2 fixes").performClick()
            assertEquals(AgentIntent.ApplyJavaFix(preview.id), actions.last())
            onNodeWithText("Cancel").performClick()
            assertEquals(AgentIntent.CancelJavaFix(preview.id), actions.last())
        }

    @Test
    fun reviewSelectsTheRequestedFileAndConfirmsOnlyThePreviewedPaths() =
        runComposeUiTest {
            val first = ReviewFile("/project/One.kt", "One.kt", ".", 1, 0, listOf("two", "one"), null)
            val second = first.copy(key = "/project/Two.kt", fileName = "Two.kt", pendingBlockIds = listOf("three"))
            val files = mutableStateOf(listOf(first, second))
            val actions = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(480.dp, 560.dp).background(LocalIntelliJColors.current.background)) {
                        AgentReviewPanel(
                            AgentUiState(reviewVisible = true, reviewTarget = second.key),
                            { actions += it },
                            files.value,
                            emptyList(),
                        )
                    }
                }
            }

            fun top(name: String) = onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top
            assertEquals(true, top("Two.kt") < top("One.kt"))
            onNodeWithText("Revert 2 files…").performClick()
            onNodeWithText("/project/Two.kt\n/project/One.kt").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-confirm-revert")
            onNodeWithText("Cancel").performClick()
            assertEquals(emptyList(), actions.toList())
            onNodeWithText("Keep 2 files…").performClick()
            onNodeWithText("Confirm keep").performClick()
            val pending = files.value.associate { it.key to it.pendingBlockIds }
            assertEquals(AgentIntent.DecideReviewedFiles(pending, keep = true), actions.single())
            runOnIdle { files.value = listOf(first, second.copy(statusLabel = "Kept", pendingBlockIds = emptyList())) }
            onNodeWithText("Keep 2 files…").assertDoesNotExist()
            assertEquals(true, top("One.kt") < top("Two.kt"))
        }

    @Test
    fun cardGroupsAFileAndKeepsItInDarkTheme() = reviewCard(darkTheme = true)

    @Test
    fun cardGroupsAFileAndKeepsItInLightTheme() = reviewCard(darkTheme = false)

    private fun reviewCard(darkTheme: Boolean) =
        runComposeUiTest {
            val file =
                ReviewFile(
                    key = "/proj/src/Reader.kt",
                    fileName = "Reader.kt",
                    pathLabel = "src",
                    added = 1,
                    removed = 1,
                    pendingBlockIds = listOf("diff"),
                    statusLabel = null,
                    conflict = "Revert blocked: this file has unsaved editor changes.",
                )
            val clicks = mutableListOf<String>()
            setContent {
                JetaProgTheme(darkTheme = darkTheme) {
                    Box(Modifier.size(420.dp, 280.dp)) {
                        ReviewCard(
                            files = listOf(file),
                            onAccept = { clicks += "accept:$it" },
                            onDismiss = { clicks += "dismiss:$it" },
                            onClose = { clicks += "close" },
                            onOpen = { clicks += "open:$it" },
                            onRecheck = { clicks += "check:$it" },
                        )
                    }
                }
            }
            onNodeWithText("Review").assertIsDisplayed()
            onNodeWithText("Reader.kt").assertIsDisplayed()
            onNodeWithText("src").assertIsDisplayed()
            onNodeWithText(sessionDiffCountLabel(1, 1).orEmpty()).assertIsDisplayed()
            onNodeWithText("Open file").assertIsDisplayed().performClick()
            onNodeWithText("Keep file").performClick()
            onNodeWithText("Revert file").assertDoesNotExist()
            onNodeWithText("Check again").performClick()
            onNodeWithText(file.conflict.orEmpty()).assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-review-${if (darkTheme) "dark" else "light"}")
            assertEquals(
                listOf("open:/proj/src/Reader.kt", "accept:/proj/src/Reader.kt", "check:/proj/src/Reader.kt"),
                clicks,
            )
        }

    @Test
    fun checkoutChipSwitchesToTheOtherSession() =
        runComposeUiTest {
            var switches = 0
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(480.dp, 240.dp)) {
                        AgentSurfaceContent(
                            state = AgentUiState(connection = AgentConnection.CONNECTED),
                            dispatch = {},
                            showRail = false,
                            checkoutLabel = "Worktree",
                            onSwitchCheckout = { switches += 1 },
                        )
                    }
                }
            }
            onNodeWithText("Switch to Worktree").assertIsDisplayed().performClick()
            onNodeWithContentDescription("Close review").assertDoesNotExist()
            assertEquals(1, switches)
        }
}
