package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentAttentionTest {
    private val approval = Block.Approval("permission", "Run tests", "./gradlew test")
    private val diff =
        Block.Diff(
            "diff",
            "File.kt",
            "src",
            1,
            1,
            emptyList(),
            DiffDecision.PROPOSED,
            "/proj/src/File.kt",
            null,
        )

    private fun turns(vararg blocks: Block) = listOf(Turn.Agent("turn", "", blocks.toList()))

    @Test
    fun approvalIsAttentionWhileExecutionRemainsRunning() {
        val state = agentAttention(turns(approval, diff), true, null)
        assertEquals(AgentExecution.RUNNING, state.execution)
        assertEquals(AgentSessionStatus.WAITING_APPROVAL, state.status)
        assertEquals("permission", state.approval?.id)
        assertEquals(1, state.pendingFiles)
    }

    @Test
    fun firstPendingRequestWinsAcrossTurnsAndDuplicateFileEditsCountOnce() {
        val next = approval.copy(id = "next")
        val history =
            turns(approval.copy(id = "done", resolved = true), diff) +
                Turn.Agent("running", "", listOf(approval, next, diff.copy(id = "second")))
        val attention = agentAttention(history, true, null)
        assertEquals(approval, attention.approval)
        assertEquals(1, attention.pendingFiles)
    }

    @Test
    fun settledOrHistoricalApprovalsCannotRequestPermissionAgain() {
        assertNull(agentAttention(turns(approval.copy(resolved = true)), true, null).approval)
        assertNull(agentAttention(turns(approval), false, null).approval)
        assertEquals(AgentSessionStatus.REVIEW_READY, agentAttention(turns(approval, diff), false, null).status)
    }

    @Test
    fun failuresAndInterruptionsRetainTheSeparateReviewRequirement() {
        val failed = agentAttention(turns(diff, diff.copy(id = "again")), false, "failed")
        assertEquals(AgentSessionStatus.FAILED, failed.status)
        assertEquals(1, failed.pendingFiles)
        val interrupted = agentAttention(turns(diff), false, null, interrupted = true)
        assertEquals(AgentSessionStatus.INTERRUPTED, interrupted.status)
        assertEquals(1, interrupted.pendingFiles)
        assertEquals(AgentSessionStatus.RUNNING, agentAttention(turns(diff), true, null).status)
    }

    @Test
    fun messageTextDoesNotInventAQuestionOrVerifiedCompletion() {
        val attention = agentAttention(turns(Block.Text("text", "Done! Shall I deploy?")), false, null)
        assertEquals(AgentSessionStatus.IDLE, attention.status)
        assertNull(attention.approval)
    }

    @Test
    fun aNeedReadsTheLiveRequestBeforeTheQuestionAndTheFailure() {
        val question = AgentQuestion("question", "Which module?", emptyList())

        assertEquals(
            AgentNeed(AgentNeedKind.APPROVAL, "./gradlew test"),
            agentNeed(
                AgentUiState(
                    turns = turns(approval),
                    isStreaming = true,
                    questions = listOf(question),
                    error = "Agent exited",
                ),
            ),
        )
        assertEquals(
            AgentNeed(AgentNeedKind.QUESTION, "Which module?"),
            agentNeed(AgentUiState(questions = listOf(question))),
        )
        assertEquals(AgentNeed(AgentNeedKind.FAILURE, "Agent exited"), agentNeed(AgentUiState(error = "Agent exited")))
        assertEquals(
            AgentNeed(AgentNeedKind.QUESTION, "Which module?"),
            agentNeed(AgentUiState(questions = listOf(question), error = "Agent exited")),
            "the open question comes first, as on the surface",
        )
    }

    @Test
    fun aQuietOrSettledSessionNeedsNothing() {
        assertNull(agentNeed(AgentUiState()))
        assertNull(
            agentNeed(AgentUiState(turns = turns(approval), error = " ")),
            "a settled approval and a blank error",
        )
        assertEquals(
            AgentNeed(AgentNeedKind.APPROVAL, "Run tests"),
            agentNeed(AgentUiState(turns = turns(approval.copy(command = null)), isStreaming = true)),
            "a request without a command is named by its title",
        )
    }

    @Test
    fun aSnapshotKeepsTheReviewWorkAndTheTaskOfASession() {
        val running = AgentUiState(turns = turns(diff), isStreaming = true)
        val finished = AgentUiState(turns = listOf(Turn.User("u1", "Add the parser", "now")) + turns(diff))

        assertTrue(agentAttentionSnapshot(running).streaming)
        assertEquals(1, agentAttentionSnapshot(running).pendingFiles)
        assertEquals(false, agentAttentionSnapshot(finished).streaming)
        assertEquals("Add the parser", agentAttentionSnapshot(finished).title)
    }
}
