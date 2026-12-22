package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.build.gradle.GradleTaskPath
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry
import java.time.Instant

private const val MAX_OPERATIONS = 128
private val operationPattern = Regex("[A-Za-z0-9._-]{1,128}")

/** One reservation per client ID, shared across reconnects within a project. */
internal class McpBuildOperations(
    private val clock: () -> Instant = Instant::now,
) {
    private val entries = mutableMapOf<String, Operation>()

    private class Operation(
        val task: String,
    ) {
        @Volatile var runId: String? = null

        @Volatile var failure: ToolResult.Error? = null

        @Volatile var expires: Instant? = null

        fun unavailable(): ToolResult.Error =
            failure ?: ToolResult.Error("Start pending. Wait for approval and check this operationId again.")
    }

    @Synchronized
    private fun find(id: String): Operation? {
        val now = clock()
        entries.entries.removeIf { it.value.expires?.isAfter(now) == false }
        return entries[id]
    }

    @Synchronized
    fun clear() = entries.clear()

    fun lookup(
        id: String,
        status: (String) -> ToolResult,
    ): ToolResult {
        val operation =
            find(id)
                ?: return ToolResult.Error(
                    "Unknown or expired operationId. Check the IDE before starting another build.",
                )
        return operation.runId?.let(status) ?: operation.unavailable()
    }

    suspend fun start(
        id: String,
        task: String,
        replay: (String) -> ToolResult,
        dispatch: suspend (onStarted: (String) -> Unit) -> ToolResult,
    ): ToolResult {
        if (!operationPattern.matches(id)) {
            return ToolResult.Error("Use 1–128 ASCII letters, digits, dots, underscores or hyphens for operationId.")
        }
        if (task.length > 1024) return ToolResult.Error("Task paths with operationId are limited to 1024 characters.")
        val operation = Operation(task)
        val existing =
            synchronized(this) {
                find(id) ?: run {
                    if (entries.size >= MAX_OPERATIONS) {
                        return ToolResult.Error("Operation history full. Wait for an entry to expire.")
                    }
                    entries[id] = operation
                    null
                }
            }
        if (existing != null) {
            if (existing.task != task) return ToolResult.Error("This operationId belongs to a different Gradle task.")
            return existing.runId?.let(replay) ?: existing.unavailable()
        }
        try {
            val result = dispatch { operation.runId = it }
            if (result is ToolResult.Error) operation.failure = result
            return result
        } finally {
            if (operation.runId == null && operation.failure == null) {
                operation.failure = ToolResult.Error("Start interrupted. Check the IDE before starting another build.")
            }
            operation.expires = clock().plusMillis(TASK_LIFETIME)
        }
    }
}

internal suspend fun ToolsRegistry.startBuild(
    args: JsonObject,
    current: () -> ProjectSession?,
    approve: suspend (String) -> Boolean,
    notify: (String) -> Unit,
): ToolResult {
    val task = args.sourceString("task") ?: return ToolResult.Error("Missing task.")
    if (!GradleTaskPath.isValid(task)) return ToolResult.Error("Not a Gradle task path: $task")
    val session = current() ?: return ToolResult.Error("No project is open.")
    val key = args.sourceString("operationId")
    if ("operationId" in args && key == null) return ToolResult.Error("Expected a string operationId.")

    fun allowed() = current() === session && get("run_gradle_task") != null

    fun receipt(id: String): ToolResult {
        if (!allowed()) return ToolResult.Error("Project or permission changed.")
        return structured(
            buildJsonObject {
                put("runId", id)
                put("task", task)
                if (key != null) put("operationId", key)
                statusCall(id)?.let { put("nextCall", it) }
            },
        )
    }

    suspend fun dispatch(onStarted: ((String) -> Unit)?): ToolResult {
        if (session.currentBuild().isRunning) return ToolResult.Error("A Gradle task is already running")
        val description = "Run Gradle task $task"
        if (!approve(description)) return ToolResult.Error("The user denied: $description")
        currentCoroutineContext().ensureActive()
        if (!allowed()) return ToolResult.Error("Project or permission changed.")
        val id =
            session.gradleViewModel.startReviewedTask(task, onStarted)
                ?: return ToolResult.Error("Gradle is unavailable or busy.")
        notify("Agent started $description")
        return receipt(id)
    }

    if (key == null) return dispatch(null)
    return session.gradle.history.operations
        .start(key, task, ::receipt, ::dispatch)
}

private fun ToolsRegistry.statusCall(id: String): JsonObject? {
    if (get("build_status") == null) return null
    val grouped = get("inspect") != null
    val args = buildJsonObject { put("runId", id) }
    return buildJsonObject {
        put("name", if (grouped) "inspect" else "build_status")
        if (grouped) {
            putJsonObject("arguments") {
                put("tool", "build_status")
                put("arguments", args)
            }
        } else {
            put("arguments", args)
        }
    }
}
