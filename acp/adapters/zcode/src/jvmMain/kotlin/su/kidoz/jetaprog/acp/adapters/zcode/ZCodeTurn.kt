package su.kidoz.jetaprog.acp.adapters.zcode

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.protocol.AcpError
import su.kidoz.jetaprog.acp.protocol.AcpPatch
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.StopReason
import su.kidoz.jetaprog.acp.protocol.ToolCallContent
import su.kidoz.jetaprog.acp.protocol.ToolCallLocation
import su.kidoz.jetaprog.acp.protocol.ToolCallStatus
import su.kidoz.jetaprog.acp.protocol.ToolKind

internal fun toolKind(name: String): ToolKind =
    when (name.lowercase()) {
        "write", "edit", "multiedit" -> ToolKind.EDIT
        "read" -> ToolKind.READ
        "bash", "powershell" -> ToolKind.EXECUTE
        "grep", "glob" -> ToolKind.SEARCH
        "webfetch", "websearch" -> ToolKind.FETCH
        else -> ToolKind.OTHER
    }

internal class ZCodeTurn(
    val session: AcpAgentSession,
) {
    val accepted = CompletableDeferred<Boolean>()
    val started = CompletableDeferred<Unit>()
    val result = CompletableDeferred<StopReason>()

    @Volatile
    var cancelling = false

    @Volatile
    private var turnId: String? = null

    @Volatile
    private var lastSeq = Long.MAX_VALUE
    private var streamed = false
    private var initialTitle: Pair<String, String>? = null
    private val tools = mutableSetOf<String>()
    private val finished = mutableSetOf<String>()
    private val inputs = mutableMapOf<String, JsonObject>()

    // Ignore traffic from before the preflight read, including delayed events from an earlier turn.
    fun prepare(state: JsonObject) {
        check(state.obj("session")?.string("status") != "running") { "ZCode session already running" }
        lastSeq =
            requireNotNull(state.obj("runtime")?.string("eventSeq")?.toLongOrNull()) {
                "Missing ZCode event sequence"
            }
    }

    suspend fun interactive(fields: JsonObject): Boolean {
        // Requests can run before the notification consumer has delivered turn.started.
        if (lastSeq == Long.MAX_VALUE || cancelling || result.isCompleted) return false
        if (withTimeoutOrNull(5_000) { started.await() } == null) return false
        val requested = fields.string("turnId")
        return !cancelling && !result.isCompleted && turnId != null && (requested == null || requested == turnId)
    }

    fun fail(message: String) {
        result.completeExceptionally(AcpRequestException(AcpError.INTERNAL_ERROR, message))
        started.complete(Unit)
    }

    suspend fun receive(event: JsonObject) {
        if (result.isCompleted) return
        val type = event.string("type")
        val id = event.string("turnId") ?: return
        val payload = event.obj("payload") ?: return
        val seq = event.string("seq")?.toLongOrNull() ?: return
        if (seq <= lastSeq || id.isBlank()) return
        if (type == "session.titleUpdated" && turnId == null) {
            initialTitle = payload.string("title")?.let { id to it }
            return
        }
        if (type == "turn.started" && turnId == null) {
            turnId = id
            initialTitle?.takeIf { it.first == id }?.let { title(it.second) }
            started.complete(Unit)
        }
        if (id != turnId) return
        lastSeq = seq
        when (type) {
            "session.titleUpdated" -> {
                payload.string("title")?.let { title(it) }
            }

            "session.updated" -> {
                session.progress(payload)
            }

            "model.streaming" -> {
                if (!cancelling) stream(payload)
            }

            "tool.updated" -> {
                if (!cancelling) tool(payload)
            }

            "streamRecovery.updated" -> {
                if (payload.string("kind") == "tool_error") {
                    val call = payload.string("toolCallId")
                    if (call != null && call in tools && finished.add(call)) {
                        session.update(SessionUpdate.ToolCallProgress(call, ToolCallStatus.FAILED))
                    }
                }
            }

            "turn.completed", "turn.failed", "turn.terminal" -> {
                finish(type, payload)
            }
        }
    }

    private suspend fun title(value: String) {
        if (value.isNotBlank()) session.update(SessionUpdate.SessionInfoUpdate(AcpPatch.Value(value)))
    }

    private suspend fun stream(payload: JsonObject) {
        if (payload.string("kind") == "tool_input_end") {
            val call = payload.string("toolCallId") ?: return
            payload.obj("input")?.let { inputs[call] = it }
        }
        if (payload.string("kind") != "text_delta") return
        val text = payload.string("delta")?.takeIf { it.isNotEmpty() } ?: return
        session.update(SessionUpdate.AgentMessageChunk(ContentBlock.Text(text), payload.string("assistantMessageId")))
        streamed = true
    }

    private suspend fun finish(
        type: String,
        payload: JsonObject,
    ) {
        val outcome = payload.string("resultType") ?: payload.string("status")
        when {
            cancelling || outcome in setOf("cancelled", "aborted", "interrupted") -> {
                result.complete(StopReason.CANCELLED)
            }

            type == "turn.failed" || outcome in setOf("error", "failed") -> {
                val code = payload.obj("error")?.string("code")
                when (code) {
                    "AUTHENTICATION_ERROR" -> {
                        fail(
                            "ZCode authentication failed. Check the selected provider's credentials.",
                        )
                    }

                    "CONFIGURATION_ERROR" -> {
                        fail("Check the selected provider and model in ZCode Model settings.")
                    }

                    else -> {
                        fail("ZCode could not complete the turn. Check the provider configuration.")
                    }
                }
            }

            else -> {
                val response = payload.string("response")
                if (!streamed && !response.isNullOrEmpty()) session.sendMessageChunk(response)
                result.complete(if (outcome == "max_tokens") StopReason.MAX_TOKENS else StopReason.END_TURN)
            }
        }
    }

    private suspend fun tool(payload: JsonObject) {
        val id = payload.string("toolCallId") ?: return
        val name = payload.string("toolName") ?: "Tool"
        val input = payload.obj("input") ?: inputs[id]
        val output = payload.obj("result")
        val failed = output?.string("success") == "false"
        val status =
            when (payload.string("kind")) {
                "scheduled" -> ToolCallStatus.PENDING
                "started", "progress" -> ToolCallStatus.IN_PROGRESS
                "result" -> if (failed) ToolCallStatus.FAILED else ToolCallStatus.COMPLETED
                "error" -> ToolCallStatus.FAILED
                else -> return
            }
        if (id in finished) return
        if (status == ToolCallStatus.FAILED || status == ToolCallStatus.COMPLETED) finished.add(id)
        if (tools.add(id)) {
            val locations = input?.string("file_path")?.let { listOf(ToolCallLocation(it)) }.orEmpty()
            session.update(
                SessionUpdate.ToolCallStart(
                    id,
                    name,
                    toolKind(name),
                    ToolCallStatus.PENDING,
                    locations = locations,
                    rawInput = input,
                ),
            )
        }
        if (status == ToolCallStatus.PENDING) return
        val text = output?.string("content") ?: payload.string("stdoutTail") ?: payload.string("stderrTail")
        val content = text?.let { listOf(ToolCallContent("content", ContentBlock.Text(it))) }
        session.update(
            SessionUpdate.ToolCallProgress(
                id,
                status,
                content = content,
                rawOutput =
                    payload["result"] ?: payload["error"],
            ),
        )
    }
}

private suspend fun AcpAgentSession.progress(payload: JsonObject) {
    val size = payload.string("contextWindow")?.toLongOrNull()
    val used = payload.obj("usage")?.string("totalTokens")?.toLongOrNull()
    if (size != null && used != null && size > 0 && used >= 0) {
        update(SessionUpdate.UsageUpdate(size, used))
    }
    val operation = payload.string("operationId")
    val status = payload.string("status")
    if (operation != null && status != null && "compactReason" in payload) {
        update(SessionUpdate.CompactionUpdate(operation, if (status == "started") "in_progress" else status))
    }
}
