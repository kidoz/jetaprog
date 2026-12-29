package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.mcp.server.tools.ToolResult

/** A short-lived progress record. Only active preparation can interrupt the driver. */
internal class DatabaseTransfer(
    var driver: DatabaseSessionService?,
    var job: Job?,
) {
    @Volatile var total: Int? = null

    @Volatile var processed = 0

    @Volatile var cancelled = false
    var state = "running"
    var previews = emptySet<String>()
    var expires = Long.MAX_VALUE

    fun advance() {
        processed++
    }
}

internal fun DatabaseGrant.transferStatus(args: JsonObject): ToolResult =
    synchronized(transfers) {
        val record = transfers.getValue(args.text("transferId"))
        require(record.expires > System.nanoTime())
        if (record.state == "prepared" && record.previews.none { previews[it]?.fresh() == true }) {
            record.state = "consumed"
        }
        if (args.text("action") == "cancel" && record.state in setOf("running", "prepared")) {
            record.cancelled = true
            record.state = "cancelled"
            record.previews.forEach { previews.remove(it) }
            record.job?.cancel()
            record.driver?.cancel()
        }
        structured(
            buildJsonObject {
                put("status", record.state)
                put("processed", record.processed)
                record.total?.let { put("total", it) }
            },
        )
    }

internal suspend fun DatabaseRequest.runQuery(
    name: String,
    args: JsonObject,
    compact: Boolean,
): ToolResult {
    val records = grant.transfers
    val progress =
        args["transferId"]?.let {
            records.entries.removeIf { entry -> entry.value.expires < System.nanoTime() }
            require(records.size < 64)
            DatabaseTransfer(service, currentCoroutineContext().job).also { record ->
                require(records.putIfAbsent(args.text("transferId"), record) == null)
                transfer = record
            }
        }
    val before = grant.previews.keys.toSet()
    var success = false
    try {
        val result = query(name, args, compact)
        checkAccess()
        if (result is ToolResult.Success) {
            val payload = checkNotNull(result.structuredContent)
            if (payload.toString().encodeToByteArray().size > maxBytes) {
                return ToolResult.Error("Result exceeds the shared limit. Reduce the selection or batch.")
            }
            synchronized(records) {
                if (progress != null) {
                    require(!progress.cancelled)
                    progress.previews = grant.previews.keys - before
                    if (name == "db_export") {
                        progress.processed = payload.getValue("rows").jsonPrimitive.int
                        progress.total = progress.processed
                    }
                    progress.state = if (progress.previews.isEmpty()) "complete" else "prepared"
                    progress.driver = null
                }
                success = true
            }
        }
        return result
    } finally {
        synchronized(records) {
            if (!success) (grant.previews.keys - before).forEach { grant.previews.remove(it) }
            if (progress != null) {
                progress.driver = null
                progress.job = null
                if (progress.state == "running") progress.state = "failed"
                progress.expires = System.nanoTime() + 180_000_000_000L
            }
        }
    }
}
