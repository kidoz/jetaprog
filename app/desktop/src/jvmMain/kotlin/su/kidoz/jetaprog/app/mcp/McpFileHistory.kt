package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.security.MessageDigest
import java.util.UUID

private const val MAX_FILE_CHARS = 2_000_000
private const val MAX_FILE_LINES = 50_000
private const val MAX_SNAPSHOTS = 32
private const val MAX_RETAINED_LINES = 100_000
private val lineBreak = Regex("\\r\\n|[\\r\\n]")
private val tooLarge = ToolResult.Error("File too large for line tracking. Retry without since or cursor.")
private val staleCursor = ToolResult.Error("Invalid or stale cursor. Retry with the same since and no cursor.")

private data class FileSnapshot(
    val path: String,
    val source: String,
    val hash: String,
    val lines: List<String>,
)

/** The server retains only fingerprints. Replacement text always comes from a fresh authorized read. */
internal class McpFileHistory {
    private val lock = Mutex()
    private val snapshots = linkedMapOf<String, FileSnapshot>()
    private var owner: ProjectSession? = null
    private var scope = ""

    suspend fun read(
        session: ProjectSession,
        path: String,
        content: String,
        metadata: JsonObject,
        args: JsonObject,
        compact: Boolean,
    ): ToolResult =
        lock.withLock {
            if (owner !== session) {
                snapshots.clear()
                owner = session
                scope = UUID.randomUUID().toString()
            }
            val source = requireNotNull(metadata.sourceString("source"))
            val hash = requireNotNull(metadata.sourceString("sourceSha256"))
            val since = args.sourceString("since")
            val base = snapshots[since]
            if (since != "start" && (base == null || base.path != path || base.source != source)) {
                return ToolResult.Error("Unknown or expired file revision. Retry with since=start and no cursor.")
            }
            if (content.length > MAX_FILE_CHARS) return tooLarge
            val context = currentCoroutineContext()
            val current =
                if (base?.hash == hash) {
                    base
                } else {
                    snapshots.values.find {
                        it.path == path && it.source == source && it.hash == hash
                    }
                }
            val lines =
                if ((base == null && current != null) || base?.hash == hash) {
                    emptyList()
                } else {
                    content.terminatedLines() ?: return tooLarge
                }
            val snapshot by lazy(LazyThreadSafetyMode.NONE) {
                current ?: run {
                    val digest = MessageDigest.getInstance("SHA-256")
                    FileSnapshot(
                        path,
                        source,
                        hash,
                        lines.map {
                            context.ensureActive()
                            digest.digest(it.encodeToByteArray()).toHexString()
                        },
                    )
                }
            }
            val edits =
                when {
                    base == null -> listOf(FileEdit(1, 0, content))
                    base.hash == hash -> emptyList()
                    else -> fileEdits(base.lines, snapshot.lines, lines) { context.ensureActive() }
                }
            val binding = sourceSha256("$scope:$since:$source:$hash:$path")
            val page = editPage(edits, args.sourceString("cursor"), binding, compact) ?: return staleCursor
            context.ensureActive()
            val data =
                buildJsonObject {
                    metadata.forEach { (key, value) -> put(key, value) }
                    if (base == null) {
                        put("text", page.parts.single().text)
                    } else {
                        put("baseSha256", base.hash)
                        put("edits", JsonArray(page.parts.map { it.json() }))
                    }
                    put("clipped", page.next != null)
                    if (page.next == null) put("revision", remember(snapshot)) else put("nextCursor", page.next)
                }
            structured(data)
        }

    private fun remember(snapshot: FileSnapshot): String {
        val existing = snapshots.entries.firstOrNull { it.value === snapshot }?.key
        val id = existing ?: UUID.randomUUID().toString()
        snapshots.remove(id)
        snapshots[id] = snapshot
        while (snapshots.size > MAX_SNAPSHOTS || snapshots.values.sumOf { it.lines.size } > MAX_RETAINED_LINES) {
            snapshots.remove(snapshots.keys.first())
        }
        return id
    }
}

/** Include the exact separator in each line. A trailing terminator creates no extra line. */
internal fun String.fileLines(): Sequence<String> =
    sequence {
        var start = 0
        for (match in lineBreak.findAll(this@fileLines)) {
            val end = match.range.last + 1
            yield(substring(start, end))
            start = end
        }
        if (start < length) yield(substring(start))
    }

internal fun String.terminatedLines(): List<String>? =
    fileLines().take(MAX_FILE_LINES + 1).toList().takeIf { it.size <= MAX_FILE_LINES }
