package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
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
    val base: String? = null,
) {
    val reviewable get() = direction != SyncDirection.CONFLICT || local != null
    val needsResolution get() = direction == SyncDirection.CONFLICT || direction == SyncDirection.MISSING
}

internal enum class SyncSource { LOCAL, REMOTE }

internal data class FileReview(
    val change: RemoteChange,
    val localText: String?,
    val remoteText: String?,
    val baseText: String? = null,
)

internal data class RemotePlan(
    val endpoint: SshEndpoint,
    val directory: File,
    val snapshot: RemoteSnapshot,
    val changes: List<RemoteChange>,
    val localBytes: Int = 0,
) {
    val downloads: List<RemoteChange> get() = changes.filter { it.direction == SyncDirection.PULL }
}

@Serializable
private data class CopyRecord(
    val endpoint: SshEndpoint,
    val resolved: String,
    val hashes: Map<String, String> = emptyMap(),
    val summary: SyncSummary? = null,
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

    private fun SshEndpoint.bases(): Map<String, String> {
        val file = home().checked("merge-bases.json")
        if (!file.exists()) return emptyMap()
        return try {
            Json.decodeFromString<Map<String, String>>(file.readText())
        } catch (_: SerializationException) {
            emptyMap()
        }
    }

    private suspend fun save(
        record: CopyRecord,
        candidates: List<RemoteText> = emptyList(),
    ) {
        privateFiles.writeText(record.endpoint.record().path, Json.encodeToString(record)).getOrThrow()
        if (candidates.isEmpty()) return
        val old = record.endpoint.bases()
        val bases = mutableMapOf<String, String>()
        var bytes = 0

        fun retain(
            path: String,
            text: String,
        ) {
            if (path in bases || bases.size >= MAX_FILES || record.hashes[path] != text.digest()) return
            val size = text.encodeToByteArray().size
            if (bytes + size <= MAX_TOTAL_BYTES) {
                bytes += size
                bases[path] = text
            }
        }
        candidates.forEach { retain(it.path, it.text) }
        old.forEach { (path, text) -> retain(path, text) }
        if (bases != old) {
            val file = record.endpoint.home().checked("merge-bases.json")
            privateFiles.writeText(file.path, Json.encodeToString(bases)).getOrThrow()
        }
    }

    private fun SshEndpoint.backups(): List<MergeBackup> {
        val file = home().checked("recovery.json")
        return if (!file.exists()) emptyList() else Json.decodeFromString<List<MergeBackup>>(file.readText())
    }

    private suspend fun SshEndpoint.backup(entry: MergeBackup) {
        val history = (listOf(entry) + backups()).take(5)
        val file = home().checked("recovery.json")
        privateFiles.writeText(file.path, Json.encodeToString(history)).getOrThrow()
    }

    suspend fun recovery(target: SshEndpoint): List<Recovery> =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val root = target.checkedDirectory()
                target.backups().map { backup -> Recovery(backup, root.checked(backup.path).regularText()?.digest()) }
            }
        }

    suspend fun restore(
        target: SshEndpoint,
        recovery: Recovery,
        source: SyncSource,
        dirty: (File) -> Boolean,
    ): File =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val backup = recovery.backup
                check(backup in target.backups()) { "Backup no longer available. Reopen backups." }
                val text = if (source == SyncSource.LOCAL) backup.local else checkNotNull(backup.remote)
                check(text.mergeProblem() == null) { "Invalid backup contents." }
                val root = target.checkedDirectory()
                val file = root.checked(backup.path)
                val old = file.regularText()
                check(!dirty(file) && old?.digest() == recovery.currentHash && (old != null || !file.exists())) {
                    "Local file changed. Save it and reopen backups."
                }
                if (old != null &&
                    old != text
                ) {
                    target.backup(MergeBackup(backup.path, old, null, System.currentTimeMillis()))
                }
                val saved =
                    files
                        .writeReviewedText(file.path, text, old) {
                            !dirty(file) && target.checkedDirectory().checked(backup.path) == file
                        }.getOrThrow()
                check(saved) { "Local file changed. Reopen backups." }
                file
            }
        }

    suspend fun saved(): List<SshEndpoint> = overview().map { it.target }

    suspend fun localPath(target: SshEndpoint): String =
        withContext(Dispatchers.IO) {
            val root = target.checkedDirectory()
            check(root.isDirectory)
            root.path
        }

    suspend fun checkConnection(target: SshEndpoint) {
        withContext(Dispatchers.IO) {
            val result = transport.exchange(target, probe = true)
            record(target, result.resolved)
        }
    }

    suspend fun resources(target: SshEndpoint): HostResources =
        withContext(Dispatchers.IO) {
            val result = transport.exchange(target, resources = true)
            record(target, result.resolved)
            checkNotNull(result.resources) { "Resource information unavailable." }.validated()
        }

    suspend fun overview(): List<SavedWorkspace> =
        withContext(Dispatchers.IO) {
            storage
                .listFiles()
                .orEmpty()
                .mapNotNull { folder ->
                    runCatching {
                        val file = storage.checked(folder.name).checked("connection.json")
                        val record = Json.decodeFromString<CopyRecord>(file.readText())
                        val target = record.endpoint
                        require(target.problem == null && target.id == folder.name)
                        val directory = target.checkedDirectory()
                        SavedWorkspace(target, directory.path, directory.isDirectory, record.summary)
                    }.getOrNull()
                }.sortedBy { it.target.label }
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
                            RemoteChange(path, here, there, change, hashes[path])
                        }
                    }
                if (root.isDirectory) {
                    save(previous.copy(hashes = hashes, summary = changes.summary(snapshot.skipped)), snapshot.files)
                }
                RemotePlan(endpoint, root, snapshot, changes, bytes)
            }
        }

    suspend fun review(
        plan: RemotePlan,
        change: RemoteChange,
    ): FileReview =
        withContext(Dispatchers.IO) {
            require(change in plan.changes && change.reviewable)
            val file = plan.endpoint.checkedDirectory().checked(change.path)
            val local = file.regularText()
            check(local?.digest() == change.local && (local != null || !file.exists())) {
                "Local file changed or is not supported. Compare again."
            }
            val remote =
                plan.snapshot.files
                    .find { it.path == change.path }
                    ?.text
            check(remote?.digest() == change.remote) { "Invalid snapshot. Compare again." }
            val base =
                if (change.direction == SyncDirection.CONFLICT && change.base != null) {
                    plan.endpoint.bases()[change.path]?.takeIf { it.digest() == change.base }
                } else {
                    null
                }
            FileReview(change, local, remote, base)
        }

    /** Revalidate both sides before taking a backup, then conditionally replace each changed file. */
    suspend fun merge(
        plan: RemotePlan,
        change: RemoteChange,
        result: String,
        localSaved: (File) -> Unit = {},
        dirty: (File) -> Boolean,
    ): List<File> =
        withContext(Dispatchers.IO) {
            require(change in plan.changes && change.direction == SyncDirection.CONFLICT && change.reviewable)
            require(result.mergeProblem() == null)
            val target = plan.endpoint
            val path = change.path
            val remote = plan.snapshot.files.single { it.path == path }
            check(change.remote == remote.hash)
            val size = result.encodeToByteArray().size
            val otherBytes = plan.snapshot.files.sumOf { if (it.path == path) 0 else it.text.encodeToByteArray().size }
            check(otherBytes + size <= MAX_TOTAL_BYTES) { "The merged remote workspace would exceed 12 MiB." }
            val resolved = plan.snapshot.resolved
            transport.exchange(target, resolved = resolved, verify = mapOf(path to remote.hash))
            writes.withLock {
                val root = target.checkedDirectory()
                check(root == plan.directory)
                val previous = record(target, resolved)
                check(previous.hashes[path] == change.base) { "Sync state changed. Compare again." }
                val file = root.checked(path)
                val local = file.regularText()
                check(!dirty(file) && local != null && local.digest() == change.local) {
                    "Local file changed. Save it and compare again."
                }
                check(plan.localBytes - local.encodeToByteArray().size + size <= MAX_TOTAL_BYTES) {
                    "The merged local workspace would exceed 12 MiB."
                }
                target.backup(MergeBackup(path, local, remote.text, System.currentTimeMillis()))
                if (result != local) {
                    val written =
                        files
                            .writeReviewedText(file.path, result, local) {
                                !dirty(file) && target.checkedDirectory().checked(path) == file
                            }.getOrThrow()
                    check(written) { "Local file changed. Compare again." }
                    localSaved(file)
                }
                if (result != remote.text) {
                    check(!dirty(file) && target.checkedDirectory().checked(path).regularText() == result) {
                        "Local file changed. Compare again before uploading."
                    }
                    transport.exchange(target, Upload(path, result, file.canExecute(), change.remote), resolved)
                }
                save(
                    previous.copy(hashes = previous.hashes + (path to result.digest()), summary = null),
                    listOf(RemoteText(path, result)),
                )
                if (result != local) listOf(file) else emptyList()
            }
        }

    suspend fun resolve(
        plan: RemotePlan,
        change: RemoteChange,
        source: SyncSource,
        dirty: (File) -> Boolean,
    ): List<File> {
        require(change in plan.changes && change.needsResolution && change.reviewable)
        if (change.direction == SyncDirection.CONFLICT) {
            val review = review(plan, change)
            val chosen = if (source == SyncSource.LOCAL) review.localText else review.remoteText
            return merge(plan, change, checkNotNull(chosen), dirty = dirty)
        }
        return when (source) {
            SyncSource.LOCAL -> {
                require(change.local != null)
                send(plan, change, dirty)
                emptyList()
            }

            SyncSource.REMOTE -> {
                require(change.remote != null)
                receive(plan, listOf(change), dirty)
            }
        }
    }

    suspend fun download(
        plan: RemotePlan,
        selected: Set<String> = plan.downloads.map { it.path }.toSet(),
        dirty: (File) -> Boolean,
    ): List<File> {
        val changes = plan.downloads.filter { it.path in selected }
        require(changes.size == selected.size) { "Select only incoming files." }
        return receive(plan, changes, dirty)
    }

    private suspend fun receive(
        plan: RemotePlan,
        changes: List<RemoteChange>,
        dirty: (File) -> Boolean,
    ): List<File> =
        withContext(Dispatchers.IO) {
            val expected = changes.associate { it.path to checkNotNull(it.remote) }
            if (expected.isNotEmpty()) {
                transport.exchange(plan.endpoint, resolved = plan.snapshot.resolved, verify = expected)
            }
            writes.withLock {
                val root = plan.endpoint.checkedDirectory()
                check(root == plan.directory)
                val previous = record(plan.endpoint, plan.snapshot.resolved)
                val incoming = plan.snapshot.files.associateBy { it.path }
                val hashes = previous.hashes.toMutableMap()
                val updates =
                    changes.map { change ->
                        check(previous.hashes[change.path] == change.base) { "Sync state changed. Compare again." }
                        val file = root.checked(change.path)
                        check(!dirty(file)) { "Save or close ${change.path} before downloading." }
                        val existing = file.regularText()
                        check(existing?.digest() == change.local && (existing != null || !file.exists())) {
                            "Local file changed. Compare again."
                        }
                        val next = incoming.getValue(change.path)
                        check(next.hash == change.remote) { "Invalid snapshot. Compare again." }
                        Triple(file, existing, next)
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
                val remaining = plan.changes.filterNot { it.path in expected }
                save(
                    previous.copy(hashes = hashes, summary = remaining.summary(plan.snapshot.skipped)),
                    updates.map { it.third },
                )
                updates.map { it.first }
            }
        }

    suspend fun upload(
        plan: RemotePlan,
        change: RemoteChange,
        dirty: (File) -> Boolean,
    ) {
        require(change.direction == SyncDirection.PUSH && change in plan.changes && change.remote == change.base)
        send(plan, change, dirty)
    }

    private suspend fun send(
        plan: RemotePlan,
        change: RemoteChange,
        dirty: (File) -> Boolean,
    ) = withContext(Dispatchers.IO) {
        writes.withLock {
            val file = plan.endpoint.checkedDirectory().checked(change.path)
            val previous = record(plan.endpoint, plan.snapshot.resolved)
            val text = file.regularText()
            check(!dirty(file) && text != null && text.digest() == change.local) { "Save the file and compare again." }
            check(previous.hashes[change.path] == change.base) { "Sync state changed. Compare again." }
            val data = Upload(change.path, text, file.canExecute(), change.remote)
            transport.exchange(plan.endpoint, data, plan.snapshot.resolved)
            save(
                previous.copy(hashes = previous.hashes + (change.path to text.digest()), summary = null),
                listOf(RemoteText(change.path, text)),
            )
        }
    }
}
