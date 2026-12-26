package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

internal enum class SyncDirection(
    val label: String,
) {
    PULL("Remote change"),
    PUSH("Local change"),
    CONFLICT("Both changed"),
    MISSING("Missing on one side"),
}

internal data class RemoteChange(
    val path: String,
    val local: String?,
    val remote: String?,
    val direction: SyncDirection,
)

internal data class RemotePlan(
    val endpoint: SshEndpoint,
    val directory: File,
    val snapshot: RemoteSnapshot,
    val changes: List<RemoteChange>,
) {
    val downloads: List<RemoteChange> get() = changes.filter { it.direction == SyncDirection.PULL }
}

@Serializable
private data class CopyRecord(
    val endpoint: SshEndpoint,
    val resolved: String,
    val hashes: Map<String, String> = emptyMap(),
)

private fun direction(
    local: String?,
    remote: String?,
    base: String?,
): SyncDirection? =
    when {
        local == remote -> null
        base != null && (local == null || remote == null) -> SyncDirection.MISSING
        local == base -> SyncDirection.PULL
        remote == base -> SyncDirection.PUSH
        else -> SyncDirection.CONFLICT
    }

private fun File.regularText(): String? {
    if (!Files.isRegularFile(toPath(), LinkOption.NOFOLLOW_LINKS) || length() > MAX_FILE_BYTES) return null
    val data = inputStream().use { it.readNBytes(MAX_FILE_BYTES + 1) }
    if (data.size > MAX_FILE_BYTES || 0.toByte() in data) return null
    return try {
        data.decodeToString(throwOnInvalidSequence = true)
    } catch (_: java.nio.charset.CharacterCodingException) {
        null
    }
}

private fun File.checked(relative: String): File {
    var current = this
    check(!Files.isSymbolicLink(current.toPath())) { "Refusing a linked workspace." }
    for (segment in relative.split('/')) {
        require(allowedSegment(segment)) { "Unsupported filename." }
        current = current.resolve(segment)
        check(!Files.isSymbolicLink(current.toPath())) { "Refusing a symbolic link in $relative." }
    }
    return current
}

/** Separate local working copies. Metadata stays outside roots that the editor, build and agents can change. */
internal class RemoteCopies(
    private val transport: SshTransport,
    private val storage: File = File(JvmSettingsStorage().getPath(SettingsScope.IDE)).resolveSibling("ssh-workspaces"),
) {
    private val privateFiles = JvmFileSystem(privateStorage = true)
    private val files = JvmFileSystem()

    private companion object {
        val writes = Mutex()
    }

    private fun SshEndpoint.home(): File = storage.checked(id)

    private fun SshEndpoint.record(): File = home().checked("connection.json")

    fun directory(endpoint: SshEndpoint): File {
        val name =
            endpoint.folder
                .trimEnd('/')
                .substringAfterLast('/')
                .filter { it.isLetterOrDigit() || it == '-' }
        return storage.resolve(endpoint.id).resolve("SSH-" + name.take(48).ifBlank { "workspace" })
    }

    private fun SshEndpoint.checkedDirectory(): File = home().checked(directory(this).name)

    private fun record(
        endpoint: SshEndpoint,
        resolved: String,
    ): CopyRecord {
        val file = endpoint.record()
        if (!file.exists()) return CopyRecord(endpoint, resolved)
        val saved = Json.decodeFromString<CopyRecord>(file.readText())
        check(saved.endpoint == endpoint && saved.resolved == resolved) {
            "Remote folder changed its physical location."
        }
        return saved
    }

    private suspend fun save(record: CopyRecord) {
        privateFiles.writeText(record.endpoint.record().path, Json.encodeToString(record)).getOrThrow()
    }

    suspend fun saved(): List<SshEndpoint> =
        withContext(Dispatchers.IO) {
            storage
                .listFiles()
                .orEmpty()
                .mapNotNull { folder ->
                    runCatching {
                        val file = storage.checked(folder.name).checked("connection.json")
                        val target = Json.decodeFromString<CopyRecord>(file.readText()).endpoint
                        target.takeIf { it.problem == null && it.id == folder.name }?.also { it.checkedDirectory() }
                    }.getOrNull()
                }.sortedBy { it.label }
        }

    suspend fun compare(endpoint: SshEndpoint): RemotePlan =
        withContext(Dispatchers.IO) {
            val snapshot = transport.exchange(endpoint)
            writes.withLock {
                val root = endpoint.checkedDirectory()
                val previous = record(endpoint, snapshot.resolved)
                val local = mutableMapOf<String, String>()
                var bytes = 0
                if (root.exists()) {
                    for (file in root.walkTopDown().onEnter {
                        it == root || (allowedSegment(it.name) && !Files.isSymbolicLink(it.toPath()))
                    }) {
                        if (!allowedSegment(file.name)) continue
                        val text = file.regularText() ?: continue
                        bytes += text.encodeToByteArray().size
                        check(bytes <= MAX_TOTAL_BYTES && local.size < MAX_FILES) {
                            "The local working copy exceeds the sync limit."
                        }
                        local[file.relativeTo(root).invariantSeparatorsPath] = text.digest()
                    }
                }
                val remote = snapshot.files.associate { it.path to it.hash }
                val hashes = previous.hashes.toMutableMap()
                val changes =
                    (local.keys + remote.keys).sorted().mapNotNull { path ->
                        val source = root.checked(path)
                        val here = local[path]
                        val there = remote[path]
                        val change =
                            if (here == null &&
                                source.exists()
                            ) {
                                SyncDirection.CONFLICT
                            } else {
                                direction(here, there, hashes[path])
                            }
                        if (change == null) {
                            if (here != null) hashes[path] = here
                            null
                        } else {
                            RemoteChange(path, here, there, change)
                        }
                    }
                if (root.exists() && hashes != previous.hashes) save(previous.copy(hashes = hashes))
                RemotePlan(endpoint, root, snapshot, changes)
            }
        }

    suspend fun download(
        plan: RemotePlan,
        dirty: (File) -> Boolean,
    ): List<File> =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val root = plan.endpoint.checkedDirectory()
                check(root == plan.directory)
                val previous = record(plan.endpoint, plan.snapshot.resolved)
                val incoming = plan.snapshot.files.associateBy { it.path }
                val hashes = previous.hashes.toMutableMap()
                val updates =
                    plan.downloads.map { change ->
                        val file = root.checked(change.path)
                        check(!dirty(file)) { "Save or close ${change.path} before downloading." }
                        val existing = file.regularText()
                        check(existing?.digest() == change.local && (existing != null || !file.exists())) {
                            "Local file changed. Compare again."
                        }
                        Triple(file, existing, incoming.getValue(change.path))
                    }
                privateFiles.createDirectory(plan.endpoint.home().path).getOrThrow()
                privateFiles.createDirectory(root.path).getOrThrow()
                for ((file, existing, incomingFile) in updates) {
                    val committed =
                        files
                            .writeReviewedText(file.path, incomingFile.text, existing) {
                                !dirty(file) && root.checked(incomingFile.path) == file
                            }.getOrThrow()
                    check(committed) { "Local file changed. Compare again." }
                    if (incomingFile.executable && existing == null) file.setExecutable(true, true)
                    hashes[incomingFile.path] = incomingFile.hash
                }
                save(previous.copy(hashes = hashes))
                updates.map { it.first }
            }
        }

    suspend fun upload(
        plan: RemotePlan,
        change: RemoteChange,
        dirty: (File) -> Boolean,
    ) = withContext(Dispatchers.IO) {
        writes.withLock {
            require(change.direction == SyncDirection.PUSH && change in plan.changes)
            val file = plan.endpoint.checkedDirectory().checked(change.path)
            val previous = record(plan.endpoint, plan.snapshot.resolved)
            val text = file.regularText()
            check(!dirty(file) && text != null && text.digest() == change.local) { "Save the file and compare again." }
            check(previous.hashes[change.path] == change.remote) { "Sync state changed. Compare again." }
            val data = Upload(change.path, text, file.canExecute(), change.remote)
            transport.exchange(plan.endpoint, data, plan.snapshot.resolved)
            save(previous.copy(hashes = previous.hashes + (change.path to text.digest())))
        }
    }
}
