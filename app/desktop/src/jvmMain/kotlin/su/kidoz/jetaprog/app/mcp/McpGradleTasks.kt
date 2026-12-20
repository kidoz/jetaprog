package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.mcp.server.tools.ToolTasks
import java.time.Instant

internal const val TASK_LIFETIME = 3_600_000L
private const val POLL_INTERVAL = 2_000

/** Only negotiated, approved Gradle starts can create cancellable handles. */
internal class McpGradleTasks(
    private val current: () -> ProjectSession?,
    private val enabled: () -> Boolean,
    private val approveCancellation: suspend (String) -> Boolean,
) : ToolTasks {
    override fun available(): Boolean = enabled()

    @Synchronized
    override fun track(
        tool: String,
        result: ToolResult.Success,
    ): JsonObject? {
        if (tool != "run_gradle_task" || !available()) return null
        val id = (result.structuredContent?.get("runId") as? JsonPrimitive)?.content ?: return null
        val now = Instant.now()
        val session = current() ?: return null
        if (session.currentBuild().runId != id || !session.gradle.history.startTask(id, now)) return null
        return buildJsonObject {
            put("resultType", "task")
            put("taskId", id)
            put("status", "working")
            put("createdAt", now.toString())
            put("lastUpdatedAt", now.toString())
            put("ttlMs", TASK_LIFETIME)
            put("pollIntervalMs", POLL_INTERVAL)
        }
    }

    @Synchronized
    override fun get(id: String): JsonObject? {
        if (!available()) return null
        val session = current() ?: return null
        val run = session.gradle.history.task(id) ?: return null
        run.terminal?.let { return it }
        val state =
            (run.retained ?: session.gradle.history.lookup(session.currentBuild(), id)) as? ToolResult.Success
                ?: return null
        val data = state.structuredContent ?: return null
        val status =
            when (data["status"]) {
                JsonPrimitive("running") -> "working"
                JsonPrimitive("cancelled") -> "cancelled"
                else -> "completed"
            }
        val snapshot =
            buildJsonObject {
                put("taskId", id)
                put("createdAt", run.created.toString())
                put("lastUpdatedAt", if (status == "working") run.created.toString() else Instant.now().toString())
                put("ttlMs", TASK_LIFETIME)
                put("pollIntervalMs", POLL_INTERVAL)
                put("status", status)
                if (status == "completed") {
                    putJsonObject("result") {
                        put("resultType", "complete")
                        put("structuredContent", data)
                        put("isError", false)
                        putJsonArray("content") {
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", data.toString())
                                },
                            )
                        }
                    }
                }
            }
        if (status != "working") run.terminal = snapshot
        return snapshot
    }

    override suspend fun cancel(id: String): Boolean {
        val session = current() ?: return false
        if (get(id)?.get("status") != JsonPrimitive("working")) return false
        if (!approveCancellation("Cancel Gradle run $id")) return false
        if (session !== current() || !available()) return false
        return session.gradle.tools.current.value
            ?.panel
            ?.cancelReviewedTask(id) == true
    }
}
