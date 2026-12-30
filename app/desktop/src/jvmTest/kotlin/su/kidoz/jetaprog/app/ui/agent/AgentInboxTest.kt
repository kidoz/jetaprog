package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentInboxTest {
    private val base = AgentCheckoutSummary(AgentCheckout.MAIN, "Main", "main", "/main")

    @Test
    fun priorityIsStableAndEachCheckoutGetsOnePrimaryAction() {
        val ask = base.copy(path = "/ask", waitingForInput = true, failedCheck = true, pendingFiles = 2)
        val approval = base.copy(path = "/approval", status = AgentSessionStatus.WAITING_APPROVAL)
        val failure = base.copy(path = "/error", status = AgentSessionStatus.FAILED)
        val checks = base.copy(path = "/checks", failedCheck = true, pendingFiles = 2)
        val ci = base.copy(path = "/ci", ciFailed = true, pendingFiles = 1, pullLabel = "#42 · CI failed")
        val review = base.copy(path = "/review", pendingFiles = 2, finished = true)
        val done = base.copy(path = "/done", unseen = true, finished = true)
        val rows = listOf(done, review, failure, checks, ask, ci, approval).inboxItems()
        assertEquals(listOf(ask, approval, failure, checks, ci, review, done), rows.map { it.summary })
        assertEquals(
            listOf("Answer", "View request", "View failure", "View checks", "View CI", "Review 2 files", "View result"),
            rows.map { it.inboxAction() },
        )
        assertTrue(rows[4].matchesInbox("main #42 FAILED"))
        assertFalse(rows[4].matchesInbox("main #43"))
    }

    @Test
    fun idleRunningSeenAndHistoricalFailuresStayOut() {
        val old = base.copy(historicalFailure = true, status = AgentSessionStatus.FAILED, unseen = true)
        val done = base.copy(finished = true)
        val running = base.copy(isRunning = true, status = AgentSessionStatus.RUNNING)
        assertTrue(listOf(base, old, done, running).inboxItems().isEmpty())
    }
}
