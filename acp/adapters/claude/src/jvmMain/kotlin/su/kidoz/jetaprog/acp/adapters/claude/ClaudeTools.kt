package su.kidoz.jetaprog.acp.adapters.claude

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.protocol.CreateElicitationRequest
import su.kidoz.jetaprog.acp.protocol.MAX_ACP_FRAME_CHARS
import su.kidoz.jetaprog.acp.protocol.PermissionOption
import su.kidoz.jetaprog.acp.protocol.PermissionOptionKind
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.PermissionToolCall
import su.kidoz.jetaprog.acp.protocol.PlanEntry
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.ToolCallContent
import su.kidoz.jetaprog.acp.protocol.ToolCallLocation
import su.kidoz.jetaprog.acp.protocol.ToolCallStatus
import su.kidoz.jetaprog.acp.protocol.ToolKind

private val options =
    listOf(
        PermissionOption("accept", "Allow once", PermissionOptionKind.ALLOW_ONCE),
        PermissionOption("decline", "Reject", PermissionOptionKind.REJECT_ONCE),
    )

private fun planEntry(value: JsonElement): PlanEntry? {
    val todo = value as? JsonObject ?: return null
    return PlanEntry(todo.string("content") ?: return null, todo.string("priority"), todo.string("status"))
}

private fun toolKind(name: String): ToolKind =
    when (name) {
        "Bash", "PowerShell" -> ToolKind.EXECUTE
        "Edit", "Write", "NotebookEdit", "MultiEdit" -> ToolKind.EDIT
        "Read" -> ToolKind.READ
        "Grep", "Glob", "WebSearch" -> ToolKind.SEARCH
        "WebFetch" -> ToolKind.FETCH
        else -> ToolKind.OTHER
    }

// Leave space for both file versions, JSON escaping and the rest of the ACP notification.
private const val MAX_REVIEW_CHARS = MAX_ACP_FRAME_CHARS / 16

private fun JsonObject.applyEdit(original: String): String? {
    val old = string("oldString")?.takeIf { it.isNotEmpty() } ?: return null
    val new = string("newString") ?: return null
    if (old !in original) return null
    if (this["replaceAll"] != JsonPrimitive(true)) return original.replaceFirst(old, new)
    if (new.length > old.length) {
        var size = original.length.toLong()
        var index = original.indexOf(old)
        while (index >= 0) {
            size += new.length - old.length
            if (size > MAX_REVIEW_CHARS) return null
            index = original.indexOf(old, index + old.length)
        }
    }
    return original.replace(old, new)
}

internal fun JsonObject.editDiff(tool: String?): ToolCallContent? {
    val path = string("filePath")?.takeIf { it.isNotBlank() } ?: return null
    val original = string("originalFile")
    if (original != null && original.length > MAX_REVIEW_CHARS) return null
    val updated =
        when (tool) {
            "Write" -> string("content")
            "Edit" -> original?.let { applyEdit(it) }
            else -> null
        } ?: return null
    if (updated.length > MAX_REVIEW_CHARS) return null
    return ToolCallContent("diff", path = path, oldText = original, newText = updated)
}

internal class ClaudeTools(
    private val session: AcpAgentSession,
) {
    private val started = mutableMapOf<String, String>()

    suspend fun startBlock(block: JsonObject) {
        start(
            requireNotNull(block.string("id")),
            requireNotNull(block.string("name")),
            block.getValue("input").jsonObject,
        )
    }

    private suspend fun start(
        id: String,
        name: String,
        input: JsonObject,
    ): PermissionToolCall {
        val path = input.string("file_path") ?: input.string("path")
        val locations = path?.let { listOf(ToolCallLocation(it)) }.orEmpty()
        val title = listOfNotNull(name, input.string("command") ?: path).joinToString(" ")
        val kind = toolKind(name)
        if (started.putIfAbsent(id, name) == null) {
            if (name == "TodoWrite") {
                val todos = input["todos"] as? JsonArray
                if (todos != null) session.update(SessionUpdate.Plan(todos.mapNotNull(::planEntry)))
            }
            session.update(
                SessionUpdate.ToolCallStart(
                    id,
                    title,
                    kind,
                    ToolCallStatus.IN_PROGRESS,
                    locations = locations,
                    rawInput = input,
                ),
            )
        }
        // Arbitrary MCP fields named "content" or "command" must not acquire an IDE auto-approval policy.
        val raw = if (kind == ToolKind.OTHER) buildJsonObject { put("arguments", input) } else input
        return PermissionToolCall(id, title, kind, raw, locations)
    }

    suspend fun finish(
        block: JsonObject,
        result: JsonObject? = null,
    ) {
        val id = block.string("tool_use_id") ?: return
        val status = if (block["is_error"] == JsonPrimitive(true)) ToolCallStatus.FAILED else ToolCallStatus.COMPLETED
        // Only live tool results can propose reviews. History replay must not reopen old decisions.
        val diff = if (status == ToolCallStatus.COMPLETED) result?.editDiff(started[id]) else null
        val content = diff?.let { listOf(it) }
        session.update(SessionUpdate.ToolCallProgress(id, status, content = content, rawOutput = block["content"]))
    }

    suspend fun respond(message: JsonObject): String {
        val request = message.getValue("request").jsonObject
        val answer =
            when (request.string("subtype")) {
                "can_use_tool" -> authorize(request)
                "elicitation" -> elicit(request)
                else -> null
            }
        return buildJsonObject {
            put("type", "control_response")
            putJsonObject("response") {
                put("request_id", requireNotNull(message.string("request_id")))
                put("subtype", if (answer != null) "success" else "error")
                if (answer != null) put("response", answer) else put("error", "Unsupported control request")
            }
        }.toString()
    }

    private suspend fun elicit(request: JsonObject): JsonObject {
        val reply =
            session.createElicitation(
                CreateElicitationRequest(
                    request.string("mode") ?: "form",
                    request.string("message").orEmpty(),
                    request["requested_schema"] as? JsonObject,
                ),
            )
        return buildJsonObject {
            put("action", reply.action)
            if (reply.action == "accept") reply.content?.let { put("content", it) }
        }
    }

    private suspend fun authorize(request: JsonObject): JsonObject {
        val name = requireNotNull(request.string("tool_name"))
        val id = requireNotNull(request.string("tool_use_id"))
        val input = request.getValue("input").jsonObject
        val tool = start(id, name, input)
        val approved =
            when {
                name == "AskUserQuestion" -> ask(input)
                request["requires_user_interaction"] == JsonPrimitive(true) -> null
                session.requestPermission(tool, options).outcome == PermissionOutcome.Selected("accept") -> input
                else -> null
            }
        return buildJsonObject {
            put("behavior", if (approved == null) "deny" else "allow")
            put("toolUseID", id)
            if (approved !=
                null
            ) {
                put("updatedInput", approved)
            } else {
                put("message", "The client declined this tool call.")
            }
        }
    }

    private suspend fun ask(input: JsonObject): JsonObject? {
        val answers = mutableMapOf<String, JsonElement>()
        for (entry in input.getValue("questions").jsonArray) {
            val question = entry.jsonObject
            val text = requireNotNull(question.string("question"))
            val choices = (question["options"] as? JsonArray).orEmpty().mapNotNull { it.jsonObject.string("label") }
            val schema =
                buildJsonObject {
                    put("type", "object")
                    put("required", JsonArray(listOf(JsonPrimitive("answer"))))
                    putJsonObject("properties") {
                        putJsonObject("answer") {
                            put("type", "string")
                            put("title", question.string("header") ?: text)
                            put("description", choices.joinToString(", "))
                        }
                    }
                }
            val result = session.createElicitation(CreateElicitationRequest("form", text, schema))
            if (result.action != "accept") return null
            answers[text] = result.content?.get("answer") ?: return null
        }
        return JsonObject(input + ("answers" to JsonObject(answers)))
    }
}
