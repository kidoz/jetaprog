package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.ui.agent.AgentQuestion
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.DiffDecision
import su.kidoz.jetaprog.app.ui.agent.Turn

/** A session whose state a test sets by hand, as the attention tracker reads it. */
internal class AttentionTestSession(
    val path: String,
    val label: String,
    state: AgentUiState = AgentUiState(workspacePath = path),
) {
    val state = MutableStateFlow(state)

    fun asTracked(): AgentAttentionSession = AgentAttentionSession(path = path, label = label, state = state)
}

/** The states a session goes through in the tests of the attention tracker and of its link to the shell. */
internal interface AttentionScenarios {
    val approval: Block.Approval
        get() = Block.Approval("permission", "Run tests", "./gradlew test")

    fun waitingForApproval(): AgentUiState = AgentUiState(isStreaming = true, turns = agentTurns(approval))

    fun running(): AgentUiState = AgentUiState(isStreaming = true)

    fun failed(): AgentUiState = AgentUiState(error = "Agent exited")

    fun questioned(): AgentUiState =
        AgentUiState(questions = listOf(AgentQuestion("question", "Which module?", emptyList())))

    /** A turn that just ended, leaving [files] proposed for review. */
    fun finishedWith(
        files: Int,
        title: String? = null,
    ): AgentUiState =
        AgentUiState(
            turns =
                listOfNotNull(title?.let { Turn.User("u1", it, "now") }) +
                    (1..files).map { index ->
                        Turn.Agent(
                            "turn$index",
                            "",
                            listOf(
                                Block.Diff(
                                    "diff$index",
                                    "File$index.kt",
                                    "src",
                                    1,
                                    0,
                                    emptyList(),
                                    DiffDecision.PROPOSED,
                                    "/src/File$index.kt",
                                    null,
                                ),
                            ),
                        )
                    },
        )

    fun agentTurns(vararg blocks: Block): List<Turn> = listOf(Turn.Agent("turn", "", blocks.toList()))
}
