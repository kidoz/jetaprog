package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentUsageTest {
    private val open =
        UsageRow(
            "/p",
            "chat",
            "Fix parser",
            "Agent A",
            AgentUsageReport(123, "Agent A", "Alpha", 800L, 1000L, 0.1, "USD"),
            "feature/parsing",
            true,
        )

    @Test
    fun liveSnapshotsReplaceAutosavesAndKeepDifferentWorktreesAndUnitsDistinct() {
        val saved = open.copy(report = open.report?.copy(amount = 12.5), open = false)
        val worktree = saved.copy(path = "/p/features", report = saved.report?.copy(amount = 0.2, unit = "usd"))
        val credits = saved.copy(id = "other", report = saved.report?.copy(amount = 42.0, unit = "credits"))
        val oldChat = AgentSessionRecord().savedUsage("/p")
        val rows = usageRows(listOf(open), listOf(saved, worktree, credits, oldChat))
        assertEquals(4, rows.size)
        assertEquals(open, rows.first())
        assertEquals(mapOf("USD" to BigDecimal("0.3"), "credits" to BigDecimal("42.0")), rows.costTotals())
        assertNull(oldChat.report)
        assertNull(oldChat.cost)
        assertTrue(open.matches("parsing alpha"))
        assertTrue(open.matches("Agent A fix"))
        assertFalse(open.matches("missing"))
    }

    @Test
    fun highContextUsesTheActualRatioAndHandlesAbsentOrInvalidCapacity() {
        assertTrue(open.highContext)
        assertFalse(open.copy(report = open.report?.copy(used = 799)).highContext)
        assertNull(open.copy(report = open.report?.copy(size = 0)).fraction)
        assertNull(open.copy(report = open.report?.copy(used = -1)).fraction)
        assertEquals(1.2, open.copy(report = open.report?.copy(used = 1200)).fraction)
    }

    @Test
    fun capturePreservesZeroCostAndRejectsBadMeasurements() {
        fun capture(
            amount: Double,
            unit: String = "USD",
        ) = AgentUiState(
            agent = AgentOption("agent", "Test agent"),
            model = ModelOption("m", "Original model", "Model"),
            availableModels = listOf(ModelOption("m", "Original model", "Model")),
            telemetry = AgentSessionTelemetry(contextUsed = 0, contextSize = 100, cost = AgentCost(amount, unit)),
        ).recordUsage(10).copy(model = null).lastUsage
        val zero = checkNotNull(capture(0.0))
        assertEquals("Original model", zero.model)
        assertEquals(0.0, zero.amount)
        assertEquals("0.000 USD", displayAmount("USD", BigDecimal.ZERO))
        assertEquals("<0.001 USD", displayAmount("USD", BigDecimal("0.0001")))
        assertNull(capture(Double.NaN)?.amount)
        assertNull(capture(-1.0)?.amount)
        assertNull(capture(2.0, " ")?.amount)
        assertNull(AgentUiState().recordUsage(42).lastUsage)
    }
}
