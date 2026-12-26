package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ReviewRevisionUiTest {
    private val reader = "/project/src/Reader.kt"
    private val latest = "fun read() {\n    val next = input.peek() ?: return\n    consume(next)\n}"

    private fun edit(name: String) =
        Block.Diff(
            name,
            name,
            "src",
            1,
            1,
            emptyList(),
            DiffDecision.PROPOSED,
            "/project/src/$name",
            oldText = "fun read() {\n    consume(input.peek())\n}",
            newText = latest,
            writeConfirmed = true,
        )

    @Test
    fun filtersNavigatePendingFilesAndCompareWithoutMakingADecision() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(1024, 810) {
                val intents = mutableListOf<AgentIntent>()
                val state =
                    AgentUiState(
                        reviewVisible = true,
                        turns = listOf(Turn.Agent("a", "now", listOf(edit("Reader.kt"), edit("Parser.kt")))),
                        reviewRevisions =
                            mapOf(
                                reader to
                                    ReviewRevision(
                                        true,
                                        ReviewVersion(
                                            "fun readOld() {\n    val next = input.peek() ?: return\n    skip()\n}",
                                        ),
                                        ReviewVersion(
                                            "fun read() {\n    val next = input.peek()!!\n    consume(next)\n}",
                                        ),
                                    ),
                                "/project/src/Token.kt" to ReviewRevision(false),
                            ),
                        reviewContents = mapOf(reader to latest, "/project/src/Parser.kt" to latest),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Column(
                            Modifier
                                .width(Dimensions.popupSearchWidth.dp)
                                .fillMaxHeight()
                                .background(LocalIntelliJColors.current.background)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            AgentReviewPanel(state, intents::add, state.reviewRows(), emptyList())
                        }
                    }
                }
                onNodeWithText("1 of 3 reviewed").assertIsDisplayed()
                onNodeWithText("Since review 2").performClick()
                onNodeWithText("Token.kt").assertDoesNotExist()
                onNodeWithContentDescription("Next unreviewed file").performClick()
                onNodeWithText("Parser.kt").assertExists()
                onNodeWithText("Reader.kt").assertDoesNotExist()
                onNodeWithContentDescription("Previous unreviewed file").performClick()
                onNodeWithText("Reader.kt").assertExists()
                onNodeWithText("After feedback 1").performClick()
                onNodeWithText("Changed after feedback").performScrollTo().assertIsDisplayed()
                onRoot().saveUiArtifacts("review-progress-$dark")
                onNodeWithText("Compare revisions").performScrollTo().performClick()
                waitUntil(
                    timeoutMillis = 10000,
                ) { onAllNodesWithText("Latest revision").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Latest revision").assertIsDisplayed()
                onNode(isPopup()).saveUiArtifacts("review-comparison-$dark")
                onNodeWithText("Last review").performClick()
                waitUntil(timeoutMillis = 10000) {
                    onAllNodesWithText("fun readOld()", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithContentDescription("Next difference").performClick()
                onNodeWithContentDescription("Close comparison").performClick()
                onNodeWithText("All files 3").performScrollTo().performClick()
                onNodeWithText("Token.kt").assertExists()
                assertTrue(intents.isEmpty())
            }
        }
    }
}
