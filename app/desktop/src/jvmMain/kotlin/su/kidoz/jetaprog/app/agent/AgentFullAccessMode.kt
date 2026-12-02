package su.kidoz.jetaprog.app.agent

import su.kidoz.jetaprog.app.ui.agent.AgentConfigOption
import su.kidoz.jetaprog.app.ui.agent.ModeOption

/** Shown when Full Access is active on an agent that does not expose a native full-access mode. */
internal const val FULL_ACCESS_IDE_ONLY_NOTICE: String =
    "Full access is active for IDE approvals. This agent does not expose a native full-access mode."

private val CLAUDE_FULL_ACCESS_MODES: List<String> = listOf("bypassPermissions")
private val CODEX_FULL_ACCESS_MODES: List<String> = listOf("agent-full-access", "full-access")
private val GROK_FULL_ACCESS_MODES: List<String> = listOf("bypassPermissions", "yolo", "full-access")
private val KIMI_FULL_ACCESS_MODES: List<String> = listOf("yolo", "full-access")
private val ZCODE_FULL_ACCESS_MODES: List<String> = listOf("yolo", "full-access", "bypassPermissions")
private val GENERIC_FULL_ACCESS_MODES: List<String> =
    listOf("bypassPermissions", "agent-full-access", "full-access", "yolo")
private val KNOWN_FULL_ACCESS_MODES: Set<String> =
    (
        CLAUDE_FULL_ACCESS_MODES +
            CODEX_FULL_ACCESS_MODES +
            GROK_FULL_ACCESS_MODES +
            KIMI_FULL_ACCESS_MODES +
            ZCODE_FULL_ACCESS_MODES +
            GENERIC_FULL_ACCESS_MODES
    ).map { it.lowercase() }.toSet()

private val FULL_ACCESS_BOOLEAN_CONFIG_IDS: List<String> =
    listOf("brave_mode", "yolo", "full_access", "bypass_permissions")

/**
 * Resolves the advertised ACP session mode id corresponding to native full-access execution
 * for [agentId], or null when [availableModes] contains no known full-access mode.
 */
internal fun findFullAccessModeId(
    agentId: String,
    availableModes: List<ModeOption>,
): String? {
    if (availableModes.isEmpty()) return null
    val candidates =
        when (agentId) {
            CLAUDE_AGENT_ID -> CLAUDE_FULL_ACCESS_MODES + GENERIC_FULL_ACCESS_MODES
            CODEX_AGENT_ID -> CODEX_FULL_ACCESS_MODES + GENERIC_FULL_ACCESS_MODES
            GROK_AGENT_ID -> GROK_FULL_ACCESS_MODES + GENERIC_FULL_ACCESS_MODES
            KIMI_AGENT_ID -> KIMI_FULL_ACCESS_MODES + GENERIC_FULL_ACCESS_MODES
            ZCODE_AGENT_ID -> ZCODE_FULL_ACCESS_MODES + GENERIC_FULL_ACCESS_MODES
            else -> GENERIC_FULL_ACCESS_MODES
        }
    return candidates.firstNotNullOfOrNull { candidate ->
        availableModes.firstOrNull { mode -> mode.id.equals(candidate, ignoreCase = true) }?.id
    }
}

/**
 * Resolves an advertised boolean ACP config option that toggles autonomous/full-access execution,
 * or null when none is advertised.
 */
internal fun findFullAccessBooleanConfigId(options: List<AgentConfigOption>?): String? {
    val booleans = options?.filter { it.booleanValue != null }.orEmpty()
    if (booleans.isEmpty()) return null
    return FULL_ACCESS_BOOLEAN_CONFIG_IDS.firstNotNullOfOrNull { candidate ->
        booleans.firstOrNull { option -> option.id.equals(candidate, ignoreCase = true) }?.id
    }
}

/** Whether [modeId] is a known agent-native full-access / YOLO mode identifier. */
internal fun isFullAccessModeId(modeId: String?): Boolean {
    if (modeId == null) return false
    return modeId.lowercase() in KNOWN_FULL_ACCESS_MODES
}
