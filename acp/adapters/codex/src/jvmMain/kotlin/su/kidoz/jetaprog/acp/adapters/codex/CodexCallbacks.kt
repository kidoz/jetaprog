package su.kidoz.jetaprog.acp.adapters.codex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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
import su.kidoz.jetaprog.acp.protocol.ToolKind

private val options =
    listOf(
        PermissionOption("accept", "Allow once", PermissionOptionKind.ALLOW_ONCE),
        PermissionOption("decline", "Reject", PermissionOptionKind.REJECT_ONCE),
    )

internal suspend fun handleCallback(
    method: String,
    fields: JsonObject,
    turn: CodexTurn?,
): JsonObject {
    val current =
        turn?.takeIf {
            !it.cancelling && !it.result.isCompleted && it.id.await() == fields.string("turnId")
        }
    return when (method) {
        "item/commandExecution/requestApproval", "item/fileChange/requestApproval" -> {
            val decision = current?.approve(fields, method.startsWith("item/fileChange")) ?: "cancel"
            buildJsonObject { put("decision", decision) }
        }

        "item/permissions/requestApproval" -> {
            val requested = fields["permissions"] as? JsonObject
            val allowed = requested != null && requested.isNotEmpty() && current?.grant(fields, requested) == true
            buildJsonObject {
                put("scope", "turn")
                put("permissions", if (allowed) requireNotNull(requested) else JsonObject(emptyMap()))
            }
        }

        "mcpServer/elicitation/request" -> {
            val form =
                CreateElicitationRequest(
                    mode = fields.string("mode").orEmpty(),
                    message = fields.string("message").orEmpty(),
                    requestedSchema = fields["requestedSchema"] as? JsonObject,
                )
            val answer = current?.session?.createElicitation(form)
            buildJsonObject {
                put("action", answer?.action ?: "cancel")
                if (answer?.action == "accept") answer.content?.let { put("content", it) }
            }
        }

        "item/tool/requestUserInput" -> {
            buildJsonObject {
                putJsonObject("answers") {
                    if (current != null) {
                        for (question in fields.getValue("questions").jsonArray) {
                            val value = current.ask(question.jsonObject) ?: continue
                            putJsonObject(requireNotNull(question.jsonObject.string("id"))) {
                                put("answers", JsonArray(listOf(JsonPrimitive(value))))
                            }
                        }
                    }
                }
            }
        }

        else -> {
            throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "Unsupported Codex callback")
        }
    }
}

private suspend fun CodexTurn.grant(
    fields: JsonObject,
    requested: JsonObject,
): Boolean {
    val reason = fields.string("reason") ?: "Additional permissions"
    val call =
        PermissionToolCall(
            toolCallId = fields.string("itemId") ?: return false,
            title = "$reason · $requested",
            kind = ToolKind.OTHER,
            rawInput = fields,
        )
    val choices =
        listOf(PermissionOption("accept", "Allow for this turn", PermissionOptionKind.ALLOW_ONCE), options.last())
    val answer = session.requestPermission(call, choices).outcome
    return !cancelling && !result.isCompleted && answer == PermissionOutcome.Selected("accept")
}

private suspend fun CodexTurn.approve(
    fields: JsonObject,
    edit: Boolean,
): String {
    val itemId = requireNotNull(fields.string("itemId"))
    val change = events.edits[itemId]
    val title = if (edit) "Edit files" else fields.string("command") ?: fields.string("reason") ?: "Command"
    val call =
        PermissionToolCall(
            toolCallId = fields.string("approvalId") ?: itemId,
            title = title,
            kind = if (edit) ToolKind.EDIT else ToolKind.EXECUTE,
            rawInput = if (change == null) fields else JsonObject(fields + change),
            locations = change?.locations().orEmpty(),
        )
    val outcome = session.requestPermission(call, options).outcome
    return when {
        cancelling || result.isCompleted || outcome is PermissionOutcome.Cancelled -> "cancel"
        outcome == PermissionOutcome.Selected("accept") -> "accept"
        else -> "decline"
    }
}

private suspend fun CodexTurn.ask(question: JsonObject): String? {
    if (question.string("isSecret") == "true" || cancelling) return null
    val choices = (question["options"] as? JsonArray).orEmpty().mapNotNull { it.jsonObject["label"] }
    val schema =
        buildJsonObject {
            put("type", "object")
            put("required", JsonArray(listOf(JsonPrimitive("answer"))))
            putJsonObject("properties") {
                putJsonObject("answer") {
                    put("type", "string")
                    put("title", question.string("header").orEmpty())
                    if (choices.isNotEmpty() && question.string("isOther") != "true") put("enum", JsonArray(choices))
                }
            }
        }
    val form = CreateElicitationRequest("form", requireNotNull(question.string("question")), schema)
    val answer = session.createElicitation(form)
    return answer.takeIf { it.action == "accept" }?.content?.string("answer")
}
