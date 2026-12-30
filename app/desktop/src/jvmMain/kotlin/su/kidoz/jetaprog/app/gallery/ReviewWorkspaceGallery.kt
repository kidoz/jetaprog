package su.kidoz.jetaprog.app.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentSurfaceContent
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherActions
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherState
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.DiffDecision
import su.kidoz.jetaprog.app.ui.agent.ReviewComment
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.app.ui.agent.checkoutSummary
import su.kidoz.jetaprog.app.ui.agent.composeFeedback
import su.kidoz.jetaprog.app.ui.theme.Dimensions

@Composable
internal fun ReviewWorkspaceSpecimen() {
    val path = "/shop/Reader.kt"
    val updated = "fun read(input: String?) {\n    val value = input ?: return\n    parse(value)\n}"
    var sample by remember {
        val edit =
            Block.Diff(
                "edit",
                "Reader.kt",
                "",
                2,
                1,
                emptyList(),
                DiffDecision.PROPOSED,
                path,
                "fun read(input: String?) {\n    parse(input!!)\n}",
                updated,
                writeConfirmed = true,
            )
        mutableStateOf(
            AgentUiState(
                workspacePath = "/shop",
                reviewVisible = true,
                turns = listOf(Turn.Agent("turn", "now", listOf(edit))),
                reviewContents = mapOf(path to updated),
            ),
        )
    }
    Box(Modifier.size(Dimensions.dialogSettingsWidth.dp, Dimensions.dialogSettingsHeight.dp)) {
        AgentSurfaceContent(
            state = sample,
            dispatch = { event ->
                sample =
                    when (event) {
                        is AgentIntent.AddReviewComment -> {
                            val note = ReviewComment("note", event.path, event.lines, event.text, sample.reviewScope)
                            sample.copy(reviewComments = sample.reviewComments + note)
                        }

                        is AgentIntent.RemoveReviewComment -> {
                            sample.copy(reviewComments = emptyList())
                        }

                        AgentIntent.ComposeReviewFeedback -> {
                            sample.composeFeedback()
                        }

                        AgentIntent.HideReview -> {
                            sample.copy(reviewVisible = false)
                        }

                        AgentIntent.ShowReview -> {
                            sample.copy(reviewVisible = true)
                        }

                        is AgentIntent.SetReviewScope -> {
                            sample.copy(reviewScope = event.scope)
                        }

                        else -> {
                            sample
                        }
                    }
            },
            showRail = true,
            workspaceSwitcher = AgentWorkspaceSwitcherState(checkoutSummary(AgentCheckout.MAIN, sample, true, "main")),
            workspaceSwitcherActions = AgentWorkspaceSwitcherActions({}),
        )
    }
}
