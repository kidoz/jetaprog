package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.vcs.GitChange
import java.util.UUID

private const val START = "start"
private const val HISTORY_SIZE = 8
internal const val MAX_CHANGE_ROWS = 50_000
internal const val MAX_CHANGE_CHARS = 2_000_000

internal fun JsonObjectBuilder.changeFields() {
    pageFields()
    putJsonObject("since") {
        put("type", "string")
        put(
            "description",
            "Use start for a snapshot, then the last revision for additions and removals. Keep since while paging.",
        )
    }
}

/** One bounded history per registered tool. A revision belongs to one open project, never a global last poll. */
internal class McpChangeHistory {
    private val lock = Mutex()

    private data class Snapshot(
        val stream: String,
        val rows: List<String>,
    )

    private val snapshots = linkedMapOf<String, Snapshot>()
    private var owner: ProjectSession? = null
    private var scope = ""

    suspend fun query(
        session: ProjectSession,
        args: JsonObject,
        compact: Boolean,
        rows: Sequence<String>,
        stream: String = "",
        sourceRevision: String = "",
    ): ToolResult =
        lock.withLock {
            val context = currentCoroutineContext()
            if (owner !== session) {
                snapshots.clear()
                owner = session
                scope = UUID.randomUUID().toString()
            }
            val since = args.sourceString("since")
            val previous =
                if (since == START) {
                    null
                } else {
                    snapshots[since]?.takeIf { it.stream == stream }?.rows
                        ?: return ToolResult.Error("Unknown or expired revision. Retry with since=start and no cursor.")
                }
            val current = mutableListOf<String>()
            var chars = 0L
            for (row in rows) {
                context.ensureActive()
                chars += row.length
                if (current.size >= MAX_CHANGE_ROWS || chars > MAX_CHANGE_CHARS) {
                    return ToolResult.Error("Snapshot too large for change tracking. Retry without since or cursor.")
                }
                current.add(row)
            }
            current.sort()
            val page = McpPage("$scope:$since:$stream:$sourceRevision", args.sourceString("cursor"), compact)
            if (previous == null) {
                current.forEach { page.addEntry(it) }
            } else {
                addDifference(previous, current, page)
            }
            context.ensureActive()
            page.finish(
                empty = if (previous == null) "No entries." else "No changes.",
                changes = previous != null,
                checkpoint = { remember(Snapshot(stream, current)) },
            )
        }

    /** Merge sorted multisets so reordered reports are quiet and duplicate findings remain countable. */
    private fun addDifference(
        previous: List<String>,
        current: List<String>,
        page: McpPage,
    ) {
        var old = 0
        var new = 0
        while (old < previous.size || new < current.size) {
            when {
                new == current.size || (old < previous.size && previous[old] < current[new]) -> {
                    page.addEntry(previous[old++], "- ")
                }

                old == previous.size || current[new] < previous[old] -> {
                    page.addEntry(current[new++], "+ ")
                }

                else -> {
                    old++
                    new++
                }
            }
        }
    }

    // Keep an entry identical on addition and removal even if the client switches page sizes.
    private fun McpPage.addEntry(
        row: String,
        prefix: String = "",
    ) {
        val limit = COMPACT_BYTES - 2
        if (row.length <= limit / 3 || row.encodeToByteArray().size <= limit) {
            add(prefix + row)
        } else {
            val suffix = " [sha256=${sourceSha256(row)}]"
            add(prefix + row.bytePreview(limit - suffix.length) + suffix, alreadyClipped = true)
        }
    }

    private fun remember(rows: Snapshot): String {
        val existing = snapshots.entries.firstOrNull { it.value == rows }?.key
        val id = existing ?: UUID.randomUUID().toString()
        snapshots.remove(id)
        snapshots[id] = rows
        while (snapshots.size > HISTORY_SIZE || snapshots.values.sumOf { it.rows.size } > MAX_CHANGE_ROWS ||
            snapshots.values.sumOf { entries -> entries.rows.sumOf { it.length } } > MAX_CHANGE_CHARS
        ) {
            snapshots.remove(snapshots.keys.first())
        }
        return id
    }
}

internal fun WorkspaceDiagnostic.changeRow(): String {
    val start = diagnostic.range.start
    val end = diagnostic.range.end
    val location = "${start.line + 1}:${start.column + 1}-${end.line + 1}:${end.column + 1}"
    return buildString {
        append("[${diagnostic.severity}] ${JsonPrimitive(uri.value.filePath())}:$location")
        diagnostic.source?.let { append(" source=${JsonPrimitive(it)}") }
        diagnostic.code?.let { append(" code=${JsonPrimitive(it)}") }
        append(" ${JsonPrimitive(diagnostic.message)}")
    }
}

internal fun GitState.changeRows(): Sequence<String> =
    sequence {
        if (!isRepository) {
            yield("No Git repository")
            return@sequence
        }
        yield("branch ${JsonPrimitive(branch)} ahead=$ahead behind=$behind")
        staged.forEach { yield(it.changeRow("staged")) }
        unstaged.forEach { yield(it.changeRow("unstaged")) }
    }

private fun GitChange.changeRow(area: String): String =
    "$area $type ${JsonPrimitive(path)}" + (originalPath?.let { " from ${JsonPrimitive(it)}" } ?: "")
