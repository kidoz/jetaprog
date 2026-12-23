package su.kidoz.jetaprog.acp.adapters.codex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.acp.adapters.common.sessionControls
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.adapters.common.validateChoice
import su.kidoz.jetaprog.acp.protocol.ModelInfo
import su.kidoz.jetaprog.acp.protocol.SessionMode
import su.kidoz.jetaprog.acp.protocol.SessionModeState
import su.kidoz.jetaprog.acp.protocol.SessionModelState

private val modes =
    listOf(
        SessionMode("read-only", "Read only", "Request approval before writes or network access"),
        SessionMode("agent", "Workspace", "Allow writes in this checkout, request access outside it"),
        SessionMode("agent-full-access", "Full Access", "Allow unrestricted commands, file writes and network access"),
    )

internal class CodexModel(
    val info: ModelInfo,
    data: JsonObject? = null,
) {
    val efforts =
        (data?.get("supportedReasoningEfforts") as? JsonArray)
            .orEmpty()
            .mapNotNull { it.jsonObject.string("reasoningEffort") }
            .associateWith { it.replaceFirstChar(Char::uppercase) }
    val defaultEffort = data?.string("defaultReasoningEffort")?.takeIf { it in efforts } ?: efforts.keys.firstOrNull()
}

internal data class CodexSettings(
    val available: Map<String, CodexModel>,
    val model: String,
    val mode: String = "read-only",
    val effort: String? = null,
) {
    val models = SessionModelState(available.values.map { it.info }, model)
    val permissions = SessionModeState(mode, modes)
    private val current = available.getValue(model)
    private val selected = effort?.takeIf { it in current.efforts } ?: current.defaultEffort
    val options = sessionControls(models, permissions, current.efforts, selected)

    fun changed(
        key: String,
        value: String,
    ): CodexSettings {
        options.validateChoice(key, value)
        return when (key) {
            "mode" -> copy(mode = value)
            "model" -> copy(model = value, effort = selected?.takeIf { it in available.getValue(value).efforts })
            else -> copy(effort = value)
        }
    }

    /** Send the policy on every turn so a prior session cannot leave elevated access enabled. */
    fun applyTo(params: JsonObjectBuilder) {
        params.put("model", model)
        selected?.let { params.put("effort", it) }
        params.put("approvalPolicy", if (mode == "agent-full-access") "never" else "on-request")
        params.put("approvalsReviewer", "user")
        params.putJsonObject("sandboxPolicy") {
            when (mode) {
                "agent-full-access" -> {
                    put("type", "dangerFullAccess")
                }

                "agent" -> {
                    put("type", "workspaceWrite")
                    put("networkAccess", false)
                    put("excludeTmpdirEnvVar", true)
                    put("excludeSlashTmp", true)
                }

                else -> {
                    put("type", "readOnly")
                }
            }
        }
    }
}
