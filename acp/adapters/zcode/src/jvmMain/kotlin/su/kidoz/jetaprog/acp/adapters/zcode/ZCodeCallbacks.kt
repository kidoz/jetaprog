package su.kidoz.jetaprog.acp.adapters.zcode

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.protocol.AcpError
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.CreateElicitationRequest
import su.kidoz.jetaprog.acp.protocol.PermissionOption
import su.kidoz.jetaprog.acp.protocol.PermissionOptionKind
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.PermissionToolCall

private val choices =
    listOf(
        PermissionOption("allow", "Allow once", PermissionOptionKind.ALLOW_ONCE),
        PermissionOption("deny", "Reject", PermissionOptionKind.REJECT_ONCE),
    )

internal suspend fun zcodeCallback(
    method: String,
    fields: JsonObject,
    turn: ZCodeTurn?,
): JsonObject =
    when (method) {
        "session/requestRuntimePreferences" -> {
            buildJsonObject {
                put("nativeSearchEnhancementsEnabled", false)
                put("memoryEnabled", false)
                put("askUserQuestionAutoResolutionEnabled", false)
            }
        }

        "interaction/requestProviderRuntimeHeaders" -> {
            buildJsonObject {
                put("headersApplied", false)
                put("errorMessage", "Select a CLI-compatible provider in ZCode Desktop.")
            }
        }

        "interaction/requestOfficialMcpAuthHeaders" -> {
            // Account headers belong to ZCode Desktop's authenticated host, never to the IDE.
            buildJsonObject {
                put("ok", false)
                put("reason", "official_auth_unavailable")
            }
        }

        "session/readReplyLanguage" -> {
            buildJsonObject { put("language", "auto") }
        }

        "interaction/requestPermission" -> {
            val allowed = turn != null && turn.interactive(fields) && turn.approve(fields)
            buildJsonObject { put("decision", if (allowed) "allow" else "deny") }
        }

        "interaction/requestUserInput" -> {
            val answer = turn?.takeIf { it.interactive(fields) }?.ask(fields)
            buildJsonObject {
                if (answer != null && turn.interactive(fields)) {
                    put("action", "accept")
                    put("content", answer)
                } else {
                    put("action", "cancel")
                }
            }
        }

        else -> {
            throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "Unsupported ZCode callback")
        }
    }

private suspend fun ZCodeTurn.approve(fields: JsonObject): Boolean {
    val id = fields.string("toolCallId") ?: return false
    val tool = fields.string("toolName") ?: return false
    val input = fields.obj("input") ?: return false
    val options = fields["options"] as? JsonArray ?: return false
    if (options.none { (it as? JsonObject)?.string("kind") == "allow_once" }) return false
    val detail = input.string("command") ?: input.string("file_path") ?: fields.string("reason") ?: tool
    val call = PermissionToolCall(id, "$tool · $detail", toolKind(tool), input)
    val answer = withTimeoutOrNull(300_000) { session.requestPermission(call, choices).outcome }
    return interactive(fields) && answer == PermissionOutcome.Selected("allow")
}

private suspend fun ZCodeTurn.ask(fields: JsonObject): JsonObject? {
    val questions = (fields["questions"] ?: fields.obj("input")?.get("questions")) as? JsonArray ?: return null
    if (questions.isEmpty()) return null
    val properties =
        buildJsonObject {
            for ((index, item) in questions.withIndex()) {
                val question = item as? JsonObject ?: return null
                val labels =
                    (question["options"] as? JsonArray)
                        ?.filterIsInstance<JsonObject>()
                        ?.mapNotNull { it.string("label") ?: it.string("value") }
                        .orEmpty()
                val title = question.string("question") ?: return null
                putJsonObject("answer_$index") {
                    put("title", title)
                    if (question.string("multiSelect") == "true" && labels.isNotEmpty()) {
                        put("type", "array")
                        putJsonObject("items") {
                            put("type", "string")
                            put("enum", JsonArray(labels.map(::JsonPrimitive)))
                        }
                    } else {
                        put("type", "string")
                        if (labels.isNotEmpty()) put("enum", JsonArray(labels.map(::JsonPrimitive)))
                    }
                }
            }
        }
    val schema =
        buildJsonObject {
            put("type", "object")
            put("properties", properties)
            put("required", JsonArray(properties.keys.map(::JsonPrimitive)))
        }
    val request =
        CreateElicitationRequest(
            "form",
            fields.string("prompt") ?: "ZCode needs your input",
            schema,
            toolCallId = fields.string("toolCallId"),
            requestId = fields["requestId"],
        )
    val answer = withTimeoutOrNull(300_000) { session.createElicitation(request) }
    return answer?.takeIf { it.action == "accept" }?.content
}
