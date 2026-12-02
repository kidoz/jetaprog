package su.kidoz.jetaprog.app.agent

import su.kidoz.jetaprog.app.ui.agent.AgentConfigOption
import su.kidoz.jetaprog.app.ui.agent.ModeOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentFullAccessModeTest {
    @Test
    fun resolvesPerAgentNativeFullAccessModes() {
        val claudeModes =
            listOf(
                ModeOption("default", "Default"),
                ModeOption("plan", "Plan"),
                ModeOption("bypassPermissions", "Bypass Permissions"),
            )
        assertEquals("bypassPermissions", findFullAccessModeId(CLAUDE_AGENT_ID, claudeModes))

        val codexModes =
            listOf(
                ModeOption("read-only", "Read-only"),
                ModeOption("auto", "Auto"),
                ModeOption("agent-full-access", "Agent (full access)"),
            )
        assertEquals("agent-full-access", findFullAccessModeId(CODEX_AGENT_ID, codexModes))

        val codexFallback =
            listOf(
                ModeOption("auto", "Auto"),
                ModeOption("full-access", "Full access"),
            )
        assertEquals("full-access", findFullAccessModeId(CODEX_AGENT_ID, codexFallback))

        val zcodeModes =
            listOf(
                ModeOption("build", "Build"),
                ModeOption("yolo", "YOLO"),
            )
        assertEquals("yolo", findFullAccessModeId(ZCODE_AGENT_ID, zcodeModes))

        val grokModes =
            listOf(
                ModeOption("always-ask", "Ask"),
                ModeOption("bypassPermissions", "Bypass"),
            )
        assertEquals("bypassPermissions", findFullAccessModeId(GROK_AGENT_ID, grokModes))

        val kimiModes =
            listOf(
                ModeOption("default", "Default"),
                ModeOption("plan", "Plan"),
                ModeOption("auto", "Auto"),
                ModeOption("yolo", "YOLO"),
            )
        assertEquals("yolo", findFullAccessModeId(KIMI_AGENT_ID, kimiModes))
    }

    @Test
    fun returnsNullWhenAgentAdvertisesNoFullAccessMode() {
        val modes = listOf(ModeOption("ask", "Ask"), ModeOption("plan", "Plan"))
        assertNull(findFullAccessModeId(KIMI_AGENT_ID, modes))
        assertNull(findFullAccessModeId(CLAUDE_AGENT_ID, emptyList()))
    }

    @Test
    fun findsBooleanAutonomousConfigOption() {
        val options =
            listOf(
                AgentConfigOption("compact", "Auto compact", "", emptyList(), booleanValue = false),
                AgentConfigOption("brave_mode", "Brave mode", "", emptyList(), booleanValue = false),
            )
        assertEquals("brave_mode", findFullAccessBooleanConfigId(options))
        assertNull(findFullAccessBooleanConfigId(listOf(options.first())))
        assertNull(findFullAccessBooleanConfigId(null))
    }

    @Test
    fun identifiesKnownFullAccessModeIdsCaseInsensitively() {
        assertTrue(isFullAccessModeId("bypassPermissions"))
        assertTrue(isFullAccessModeId("BYPASSPERMISSIONS"))
        assertTrue(isFullAccessModeId("agent-full-access"))
        assertTrue(isFullAccessModeId("full-access"))
        assertTrue(isFullAccessModeId("yolo"))
        assertFalse(isFullAccessModeId("default"))
        assertFalse(isFullAccessModeId("plan"))
        assertFalse(isFullAccessModeId(null))
    }
}
