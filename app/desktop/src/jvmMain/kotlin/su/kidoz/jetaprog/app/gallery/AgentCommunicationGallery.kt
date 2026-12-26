package su.kidoz.jetaprog.app.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_FINDINGS
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentQuestion
import su.kidoz.jetaprog.app.ui.agent.AgentQuestionField
import su.kidoz.jetaprog.app.ui.agent.AgentQuestionSection
import su.kidoz.jetaprog.app.ui.agent.AgentReviewFeedback
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.JavaFindingLink
import su.kidoz.jetaprog.app.ui.agent.JavaFindingPage
import su.kidoz.jetaprog.app.ui.agent.JavaFindingPager
import su.kidoz.jetaprog.app.ui.agent.JavaFindingRows
import su.kidoz.jetaprog.app.ui.agent.JavaFindings
import su.kidoz.jetaprog.app.ui.agent.ReviewComment
import su.kidoz.jetaprog.app.ui.agent.ReviewProgress
import su.kidoz.jetaprog.app.ui.agent.ReviewScope
import su.kidoz.jetaprog.app.ui.agent.ReviewVersion
import su.kidoz.jetaprog.app.ui.agent.RevisionActions
import su.kidoz.jetaprog.app.ui.agent.RevisionPair
import su.kidoz.jetaprog.app.ui.editor.NavigationHintBar
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme

/** Structured questions and batched review feedback using production components. */
@Composable
internal fun AgentCommunicationSpecimen() {
    var question by remember {
        mutableStateOf(
            AgentQuestion(
                "question",
                "How should I approach this refactoring?",
                listOf(
                    AgentQuestionField(
                        "strategy",
                        "Strategy",
                        null,
                        "string",
                        true,
                        mapOf("safe" to "Conservative", "balanced" to "Balanced"),
                    ),
                ),
            ),
        )
    }
    Column(Modifier.width(Dimensions.popupSearchWidth.dp)) {
        AgentQuestionSection(question, "Agent", { intent ->
            if (intent is AgentIntent.AnswerQuestion) {
                question = question.copy(answers = question.answers + (intent.field to intent.values))
            }
        }, Dimensions.popupCompletionMaxHeight.dp)
        ReviewProgress(2, 3)
        RevisionActions(
            "src/Parser.kt",
            listOf(
                RevisionPair(
                    "Before feedback",
                    ReviewVersion("return parse(head)"),
                    ReviewVersion("if (head == null) return Token.EOF\nreturn parse(head)"),
                ),
            ),
            changedSinceReview = true,
        )
        var findings by remember { mutableStateOf(JavaFindingPage(1, 12)) }
        JavaFindingPager(findings, "src/Names.java") { findings = findings.copy(number = it) }
        var showHint by remember { mutableStateOf(true) }
        val line = (findings.number - 1) * MAX_JAVA_FINDINGS + 2
        JavaFindingRows(
            JavaFindings("Java 8 · main · full file", listOf(JavaFindingLink(18, line, 5, "Records · Java 16+"))),
            "src/Names.java",
        ) { showHint = true }
        if (showHint) {
            NavigationHintBar("Records · Requires Java 16+ · Build level Java 8") { showHint = false }
        }
        AgentReviewFeedback(
            AgentUiState(
                reviewComments =
                    listOf(
                        ReviewComment(
                            "review",
                            "src/Reader.kt",
                            "12-18",
                            "Handle end of file here.",
                            ReviewScope.AGENT,
                        ),
                    ),
            ),
            listOf("src/Reader.kt"),
            {},
        )
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentCommunicationDarkPreview() {
    JetaProgTheme { AgentCommunicationSpecimen() }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun AgentCommunicationLightPreview() {
    JetaProgTheme(darkTheme = false) { AgentCommunicationSpecimen() }
}
