package su.kidoz.jetaprog.app.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** A draft never restores a confirmation or initiates a transfer. */
@Serializable
internal data class MergeDraft(
    val choices: List<MergeSide?>,
    val index: Int,
    val result: String?,
    val hasBase: Boolean,
)

@Serializable
internal data class PendingSync(
    val path: String,
    val resolved: String,
    val local: String?,
    val remote: String?,
    val base: String?,
    val revision: String,
    val draft: MergeDraft? = null,
    val incoming: List<RemoteChange> = emptyList(),
) {
    val downloading get() = incoming.isNotEmpty()
    val label get() = if (incoming.size > 1) "$path and ${incoming.size - 1} more" else path

    fun matches(review: FileReview): Boolean =
        path == review.change.path && local == review.change.local && remote == review.change.remote &&
            base == review.change.base && draft?.hasBase == (review.baseText != null)
}

/** One atomic file per operation, outside the working copy. Listings need no source text or SSH. */
internal class PendingStore(
    private val home: File,
) {
    private val files = JvmFileSystem(privateStorage = true)

    private fun downloadFile(changes: List<RemoteChange>): File {
        val key = changes.joinToString("\n") { it.path }.digest()
        return home.checked("download-$key.json")
    }

    private fun entryFile(entry: PendingSync): File =
        if (entry.downloading) downloadFile(entry.incoming) else file(entry.path, entry.draft != null)

    private fun entries(): List<File> =
        home.listFiles().orEmpty().filter {
            (it.name.startsWith("upload-") || it.name.startsWith("draft-") || it.name.startsWith("download-")) &&
                it.name.endsWith(".json")
        }

    fun count(): Int = entries().size

    private fun file(
        path: String,
        draft: Boolean,
    ): File {
        val kind = if (draft) "draft" else "upload"
        return home.checked("$kind-${path.digest()}.json")
    }

    private fun decode(source: File): PendingSync {
        check(!Files.isSymbolicLink(source.toPath()) && source.isFile) { "Invalid pending sync file." }
        val entry = Json.decodeFromString<PendingSync>(source.readText())
        check(source == entryFile(entry)) { "Invalid pending sync entry." }
        return entry
    }

    fun read(
        path: String,
        draft: Boolean,
    ): PendingSync? = file(path, draft).takeIf { it.exists() }?.let(::decode)

    fun download(changes: List<RemoteChange>): PendingSync? =
        downloadFile(changes).takeIf { it.exists() }?.let(::decode)

    fun list(): List<PendingSync> = entries().sortedByDescending { it.lastModified() }.map(::decode)

    suspend fun downloads(
        resolved: String,
        changes: List<RemoteChange>,
    ): PendingSync {
        val first = changes.first()
        val entry =
            PendingSync(
                first.path,
                resolved,
                first.local,
                first.remote,
                first.base,
                UUID.randomUUID().toString(),
                incoming = changes,
            )
        files.writeText(entryFile(entry).path, Json.encodeToString(entry)).getOrThrow()
        return entry
    }

    suspend fun put(
        resolved: String,
        change: RemoteChange,
        local: String,
        draft: MergeDraft? = null,
    ): PendingSync {
        val entry =
            PendingSync(change.path, resolved, local, change.remote, change.base, UUID.randomUUID().toString(), draft)
        val destination = file(change.path, draft != null)
        val json = Json.encodeToString(entry)
        if (draft != null) {
            val existing = entries().filter { it != destination && it.name.startsWith("draft-") }.sumOf { it.length() }
            check(existing + json.encodeToByteArray().size <= MAX_TOTAL_BYTES) {
                "Draft storage is full. Discard old drafts in Pending sync."
            }
        }
        files.writeText(destination.path, json).getOrThrow()
        return entry
    }

    fun requireCurrent(entry: PendingSync) {
        val stored = entryFile(entry)
        check(stored.exists() && decode(stored) == entry) { "Pending item changed. Reopen pending sync." }
    }

    fun remove(entry: PendingSync) {
        requireCurrent(entry)
        Files.delete(entryFile(entry).toPath())
    }
}
