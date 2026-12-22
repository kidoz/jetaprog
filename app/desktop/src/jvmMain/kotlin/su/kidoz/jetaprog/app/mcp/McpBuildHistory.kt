package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.time.Instant

/** Keep only bounded summaries, independent of the lifetime of the Gradle backend. */
internal class McpBuildHistory {
    val operations = McpBuildOperations()

    class Task(
        val created: Instant,
    ) {
        @Volatile var retained: ToolResult? = null

        @Volatile var terminal: JsonObject? = null
    }

    private val tasks = mutableMapOf<String, Task>()

    @Synchronized
    fun startTask(
        id: String,
        now: Instant,
    ): Boolean {
        expire(now)
        if (tasks.size >= 16 || id in tasks) return false
        tasks[id] = Task(now)
        return true
    }

    @Synchronized
    fun task(id: String): Task? {
        expire(Instant.now())
        return tasks[id]
    }

    private fun expire(now: Instant) {
        tasks.entries.removeIf { it.value.created.plusMillis(TASK_LIFETIME) <= now }
    }

    private val runs = linkedMapOf<String, ToolResult>()

    @Synchronized
    fun remember(state: GradleState) {
        val id = state.runId ?: return
        if (id in runs) return
        val terminal =
            if (state.isRunning) {
                state.copy(isRunning = false, runningTask = null, cancelledTask = state.runningTask)
            } else {
                state
            }
        runs[id] = buildStatus(terminal, id)
        task(id)?.retained = runs[id]
        if (runs.size > 16) runs.remove(runs.keys.first())
    }

    @Synchronized
    fun lookup(
        state: GradleState,
        id: String,
    ): ToolResult {
        runs[id]?.let { return it }
        if (state.runId == id) return buildStatus(state, id)
        return ToolResult.Error("Unknown or expired runId. Check the latest build before retrying.")
    }

    @Synchronized
    fun clear() {
        runs.clear()
        tasks.clear()
        operations.clear()
    }
}
