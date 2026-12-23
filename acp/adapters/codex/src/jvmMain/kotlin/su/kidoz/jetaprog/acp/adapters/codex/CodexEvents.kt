package su.kidoz.jetaprog.acp.adapters.codex

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.PlanEntry
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.StopReason
import su.kidoz.jetaprog.acp.protocol.ToolCallLocation
import su.kidoz.jetaprog.acp.protocol.ToolCallStatus
import su.kidoz.jetaprog.acp.protocol.ToolKind
import java.util.concurrent.ConcurrentHashMap

internal class CodexTurn(
    val session: AcpAgentSession,
) {
    val id = CompletableDeferred<String>()
    val result = CompletableDeferred<StopReason>()
    val events = CodexEvents(session)

    @Volatile
    var cancelling = false

    suspend fun receive(
        method: String,
        data: JsonObject,
    ) {
        if (result.isCompleted) return
        val turn = data["turn"] as? JsonObject
        val incoming = turn?.string("id") ?: data.string("turnId") ?: return
        if (id.await() != incoming) return
        try {
            when (method) {
                "turn/plan/updated" -> {
                    events.plan(data)
                }

                "thread/tokenUsage/updated" -> {
                    events.usage(data)
                }

                "item/reasoning/summaryTextDelta" -> {
                    events.summary(data)
                }

                "item/agentMessage/delta" -> {
                    events.delta(data)
                }

                "item/started" -> {
                    events.tool(data.getValue("item").jsonObject, true)
                }

                "item/completed" -> {
                    events.complete(data.getValue("item").jsonObject)
                }

                "turn/completed" -> {
                    when (turn?.string("status")) {
                        "completed" -> {
                            result.complete(StopReason.END_TURN)
                        }

                        "interrupted" -> {
                            result.complete(StopReason.CANCELLED)
                        }

                        else -> {
                            result.completeExceptionally(
                                IllegalStateException("Codex turn failed. Check CLI login and model access."),
                            )
                        }
                    }
                }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            result.completeExceptionally(failure)
        }
    }
}

internal class CodexEvents(
    private val session: AcpAgentSession,
) {
    private val streamed = mutableMapOf<String, StringBuilder>()
    private val started = mutableSetOf<String>()
    val edits = ConcurrentHashMap<String, JsonObject>()

    suspend fun plan(data: JsonObject) {
        val steps = data["plan"] as? JsonArray ?: return
        val entries =
            steps.mapNotNull { value ->
                val step = value as? JsonObject ?: return@mapNotNull null
                val content = step.string("step") ?: return@mapNotNull null
                val status = step.string("status")
                PlanEntry(content, status = if (status == "inProgress") "in_progress" else status)
            }
        session.update(SessionUpdate.Plan(entries))
    }

    suspend fun usage(data: JsonObject) {
        val usage = data["tokenUsage"] as? JsonObject ?: return
        val size = usage.string("modelContextWindow")?.toLongOrNull()?.takeIf { it > 0 } ?: return
        val last = usage["last"] as? JsonObject ?: return
        val used = last.string("totalTokens")?.toLongOrNull()?.takeIf { it >= 0 } ?: return
        session.update(SessionUpdate.UsageUpdate(size, used))
    }

    suspend fun summary(data: JsonObject) {
        val text = data.string("delta")?.takeIf { it.isNotEmpty() } ?: return
        session.update(SessionUpdate.AgentThoughtChunk(ContentBlock.Text(text)))
    }

    suspend fun delta(data: JsonObject) {
        val text = data.string("delta") ?: return
        val id = requireNotNull(data.string("itemId"))
        streamed.getOrPut(id) { StringBuilder() }.append(text)
        session.update(SessionUpdate.AgentMessageChunk(ContentBlock.Text(text), id))
    }

    suspend fun replay(item: JsonObject) {
        if (item.string("type") == "userMessage") {
            for (block in item.getValue("content").jsonArray) {
                val value = block.jsonObject
                val text = value.string("text") ?: value.string("path") ?: "[${value.string("type")}]"
                session.update(SessionUpdate.UserMessageChunk(ContentBlock.Text(text), item.string("id")))
            }
        } else {
            complete(item)
        }
    }

    suspend fun complete(item: JsonObject) {
        if (item.string("type") == "contextCompaction") {
            val id = item.string("id") ?: return
            session.update(SessionUpdate.CompactionUpdate(id, "completed"))
        } else if (item.string("type") == "agentMessage") {
            val id = requireNotNull(item.string("id"))
            val text = item.string("text").orEmpty()
            val sent = streamed.remove(id)?.toString().orEmpty()
            val suffix = if (text.startsWith(sent)) text.drop(sent.length) else ""
            if (suffix.isNotEmpty()) session.update(SessionUpdate.AgentMessageChunk(ContentBlock.Text(suffix), id))
        } else {
            tool(item, false)
        }
    }

    suspend fun tool(
        item: JsonObject,
        opening: Boolean,
    ) {
        val id = item.string("id") ?: return
        val (kind, title) =
            when (item.string("type")) {
                "commandExecution" -> ToolKind.EXECUTE to (item.string("command") ?: "Command")
                "fileChange" -> ToolKind.EDIT to "Edit files"
                "mcpToolCall", "dynamicToolCall" -> ToolKind.OTHER to (item.string("tool") ?: "Tool")
                "webSearch" -> ToolKind.SEARCH to (item.string("query") ?: "Search")
                else -> return
            }
        val locations = item.locations()
        if (opening && kind == ToolKind.EDIT) edits[id] = item
        if (started.add(id)) {
            session.update(
                SessionUpdate.ToolCallStart(
                    id,
                    title,
                    kind,
                    ToolCallStatus.IN_PROGRESS,
                    locations = locations,
                    rawInput = item,
                ),
            )
        }
        if (!opening) {
            edits.remove(id)
            val status =
                when (item.string("status")) {
                    "failed", "declined", "interrupted" -> ToolCallStatus.FAILED
                    else -> ToolCallStatus.COMPLETED
                }
            session.update(SessionUpdate.ToolCallProgress(id, status, locations = locations, rawOutput = item))
        }
    }
}

internal fun JsonObject.locations(): List<ToolCallLocation> =
    (get("changes") as? JsonArray).orEmpty().mapNotNull { it.jsonObject.string("path")?.let(::ToolCallLocation) }
