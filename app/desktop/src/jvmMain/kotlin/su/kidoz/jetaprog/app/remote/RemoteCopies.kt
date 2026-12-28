package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CancellationException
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

@Serializable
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
    val pending: PendingSync? = null,
)

internal data class RemotePlan(
    val endpoint: SshEndpoint,
    val directory: File,
    val snapshot: RemoteSnapshot,
    val changes: List<RemoteChange>,
    val localBytes: Int = 0,
    val localSizes: Map<String, Int> = emptyMap(),
    val remoteSizes: Map<String, Int> = emptyMap(),
    val partial: Boolean = false,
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

internal fun File.checked(relative: String): File {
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
        val replacements = Mutex()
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

    /** Protect pending transfers and open projects, including saved aliases for the same host path. */
    suspend fun worktreeCopies(target: SshEndpoint): List<File> =
        withContext(Dispatchers.IO) {
            val matching =
                overview().filter { item ->
                    val endpoint = item.target
                    endpoint.host == target.host && endpoint.port == target.port &&
                        Json.decodeFromString<CopyRecord>(endpoint.record().readText()).resolved == target.folder
                }
            val endpoints = matching.map { it.target } + target
            check(endpoints.none { pending(it).isNotEmpty() }) {
                "Resolve pending sync for this worktree before removing it."
            }
            endpoints.map { directory(it) }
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
                        SavedWorkspace(
                            target,
                            directory.path,
                            directory.isDirectory,
                            record.summary,
                            PendingStore(folder).count(),
                            record.resolved,
                        )
                    }.getOrNull()
                }.sortedBy { it.target.label }
        }

    suspend fun browse(
        endpoint: SshEndpoint,
        query: FolderQuery,
        resolved: String?,
    ): RemoteSnapshot =
        withContext(Dispatchers.IO) {
            val snapshot = transport.exchange(endpoint, resolved = resolved, listing = query)
            record(endpoint, snapshot.resolved)
            snapshot
        }

    /** Invalidate full comparison counts before sending a change whose acknowledgement could be lost. */
    suspend fun manage(
        target: SshEndpoint,
        resolved: String,
        folder: String,
        change: FolderChange,
    ): RemoteSnapshot =
        withContext(Dispatchers.IO) {
            require(change.problem(folder) == null)
            writes.withLock {
                val previous = record(target, resolved)
                if (previous.summary != null) save(previous.copy(summary = null))
            }
            val query = FolderQuery(folder, 0, FOLDER_PAGE_SIZE)
            transport.exchange(target, resolved = resolved, listing = query, change = change)
        }

    suspend fun search(
        target: SshEndpoint,
        resolved: String,
        query: SearchQuery,
    ): SearchResults =
        withContext(Dispatchers.IO) {
            record(target, resolved)
            checkNotNull(transport.exchange(target, resolved = resolved, search = query).results)
        }

    suspend fun git(
        target: SshEndpoint,
        resolved: String,
        request: GitRequest,
    ): GitStatus =
        withContext(Dispatchers.IO) {
            record(target, resolved)
            checkNotNull(transport.exchange(target, resolved = resolved, git = request).git)
        }

    suspend fun status(
        target: SshEndpoint,
        resolved: String,
        path: String,
    ): FileStatus =
        withContext(Dispatchers.IO) {
            record(target, resolved)
            checkNotNull(transport.exchange(target, resolved = resolved, checkPath = path).status)
        }

    suspend fun preview(
        endpoint: SshEndpoint,
        resolved: String,
        path: String,
    ): RemoteText =
        withContext(Dispatchers.IO) {
            record(endpoint, resolved)
            transport.exchange(endpoint, resolved = resolved, paths = listOf(path)).files.single()
        }

    private fun SshEndpoint.editHistory(): File = home().checked("remote-edits.json")

    private fun SshEndpoint.batchHistory(): File = home().checked("remote-replacements.json")

    private fun File.edits(): List<RemoteEditBackup> =
        if (exists()) Json.decodeFromString<List<RemoteEditBackup>>(readText()) else emptyList()

    suspend fun editHistory(
        target: SshEndpoint,
        resolved: String,
        path: String,
    ): List<RemoteEditBackup> =
        withContext(Dispatchers.IO) {
            writes.withLock {
                record(target, resolved)
                (target.editHistory().edits() + target.batchHistory().edits())
                    .filter { it.path == path && it.resolved == resolved }
                    .sortedByDescending { it.created }
            }
        }

    /** Persist both versions before any upload, including when its acknowledgement might be lost. */
    suspend fun backUpEdit(
        target: SshEndpoint,
        resolved: String,
        original: RemoteText,
        text: String,
        saving: Boolean,
    ) {
        withContext(Dispatchers.IO) {
            require(original.path.split('/').all(::allowedSegment))
            require(original.text.remoteTextProblem() == null && text.remoteTextProblem() == null)
            require(original.text != text)
            writes.withLock {
                val previous = record(target, resolved)
                val entry =
                    RemoteEditBackup(original.path, resolved, original.text, text, System.currentTimeMillis(), saving)
                val history =
                    target.editHistory().edits().filterNot {
                        it.path == entry.path && it.resolved == resolved && it.original == entry.original &&
                            it.text == text
                    }
                val data = Json.encodeToString((listOf(entry) + history).take(5))
                privateFiles.writeText(target.editHistory().path, data).getOrThrow()
                if (!target.record().exists() || (saving && previous.summary != null)) {
                    save(previous.copy(summary = null))
                }
            }
        }
    }

    /** Edit only the reviewed remote version. The local working copy and sync base stay unchanged. */
    suspend fun saveRemote(
        target: SshEndpoint,
        resolved: String,
        original: RemoteText,
        text: String,
    ): RemoteText =
        withContext(Dispatchers.IO) {
            try {
                backUpEdit(target, resolved, original, text, saving = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                throw IllegalStateException("Local backup failed. Nothing was sent.", failure)
            }
            uploadReviewed(target, resolved, original, text, original.version.takeIf { it.isNotBlank() })
        }

    private suspend fun uploadReviewed(
        target: SshEndpoint,
        resolved: String,
        original: RemoteText,
        text: String,
        version: String? = null,
    ): RemoteText {
        val change = Upload(original.path, text, original.executable, original.hash, version)
        return try {
            transport.exchange(target, upload = change, resolved = resolved)
            val saved = preview(target, resolved, original.path)
            check(saved.text == text) { "The remote file changed after saving." }
            saved
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IllegalStateException) {
            throw IllegalStateException("Save unconfirmed. ${failure.message} Review again.", failure)
        }
    }

    suspend fun replacementPreview(
        target: SshEndpoint,
        resolved: String,
        matches: Map<String, List<SearchHit>>,
        replacement: String,
    ): List<Replacement> =
        withContext(Dispatchers.IO) {
            record(target, resolved)
            val files = transport.exchange(target, resolved = resolved, paths = matches.keys.toList()).files
            files.mapNotNull { it.replaced(matches.getValue(it.path), replacement) }.also {
                check(it.isNotEmpty()) { "No changes. Enter different replacement text." }
                check(it.sumOf { entry -> entry.text.encodeToByteArray().size } <= MAX_TOTAL_BYTES) {
                    "Replacement exceeds 12 MiB. Select fewer files."
                }
            }
        }

    private suspend fun backUpBatch(
        target: SshEndpoint,
        resolved: String,
        changes: List<Replacement>,
    ) = writes.withLock {
        val previous = record(target, resolved)
        val now = System.currentTimeMillis()
        val entries =
            changes.map {
                RemoteEditBackup(
                    it.original.path,
                    resolved,
                    it.original.text,
                    it.text,
                    now,
                    saving = true,
                    replacement = true,
                )
            }
        if (!target.record().exists() || previous.summary != null) save(previous.copy(summary = null))
        privateFiles.writeText(target.batchHistory().path, Json.encodeToString(entries)).getOrThrow()
    }

    /** Recheck the entire selection before the first write. Stop on any uncertain acknowledgement. */
    suspend fun applyReplacements(
        target: SshEndpoint,
        resolved: String,
        changes: List<Replacement>,
    ): ReplaceResult =
        withContext(Dispatchers.IO) {
            replacements.withLock {
                val paths = changes.map { it.original.path }
                require(paths.isNotEmpty() && paths.distinct().size == paths.size)
                val current = transport.exchange(target, resolved = resolved, paths = paths).files
                current.forEachIndexed { index, file ->
                    check(file == changes[index].original) {
                        "${file.path} changed. Nothing was sent. Search again."
                    }
                }
                try {
                    backUpBatch(target, resolved, changes)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    throw IllegalStateException("Local backup failed. Nothing was sent.", failure)
                }
                val saved = mutableMapOf<String, SavedReplacement>()
                for (change in changes) {
                    try {
                        val original = change.original
                        val file = uploadReviewed(target, resolved, original, change.text, original.version)
                        saved[file.path] = SavedReplacement(file.text.encodeToByteArray().size, file.version)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        break
                    }
                }
                ReplaceResult(saved.toMap())
            }
        }

    suspend fun selection(
        endpoint: SshEndpoint,
        resolved: String,
        paths: List<String>,
    ): RemotePlan {
        require(paths.isNotEmpty())
        val snapshot = transport.exchange(endpoint, resolved = resolved, paths = paths)
        return plan(endpoint, snapshot, partial = true)
    }

    suspend fun compare(endpoint: SshEndpoint): RemotePlan =
        plan(endpoint, transport.exchange(endpoint), partial = false)

    private suspend fun plan(
        endpoint: SshEndpoint,
        snapshot: RemoteSnapshot,
        partial: Boolean,
    ): RemotePlan =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val root = endpoint.checkedDirectory()
                val previous = record(endpoint, snapshot.resolved)
                val local = mutableMapOf<String, String>()
                val sizes = mutableMapOf<String, Int>()
                var bytes = 0
                if (root.exists()) {
                    for (file in root.walkTopDown().onEnter {
                        it == root || (allowedSegment(it.name) && !Files.isSymbolicLink(it.toPath()))
                    }) {
                        if (!allowedSegment(file.name)) continue
                        val text = file.regularText() ?: continue
                        val size = text.encodeToByteArray().size
                        bytes += size
                        check(bytes <= MAX_TOTAL_BYTES && local.size < MAX_FILES) {
                            "The local working copy exceeds the sync limit."
                        }
                        val path = file.relativeTo(root).invariantSeparatorsPath
                        local[path] = text.digest()
                        sizes[path] = size
                    }
                }
                val remote = snapshot.files.associate { it.path to it.hash }
                val hashes = previous.hashes.toMutableMap()
                val paths = if (partial) remote.keys else local.keys + remote.keys
                val changes =
                    paths.sorted().mapNotNull { path ->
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
                if (!partial && root.isDirectory) {
                    save(previous.copy(hashes = hashes, summary = changes.summary(snapshot.skipped)), snapshot.files)
                }
                val remoteSizes = snapshot.files.associate { it.path to it.text.encodeToByteArray().size }
                RemotePlan(endpoint, root, snapshot, changes, bytes, sizes, remoteSizes, partial)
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
            val reviewed = FileReview(change, local, remote, base)
            val draft =
                if (change.direction == SyncDirection.CONFLICT) {
                    PendingStore(plan.endpoint.home()).read(change.path, true)?.takeIf {
                        it.resolved == plan.snapshot.resolved && it.matches(reviewed)
                    }
                } else {
                    null
                }
            reviewed.copy(pending = draft)
        }

    suspend fun pending(target: SshEndpoint): List<PendingSync> =
        withContext(Dispatchers.IO) { writes.withLock { PendingStore(target.home()).list() } }

    suspend fun discard(
        target: SshEndpoint,
        entry: PendingSync,
    ) = withContext(Dispatchers.IO) { writes.withLock { PendingStore(target.home()).remove(entry) } }

    suspend fun saveDraft(
        plan: RemotePlan,
        review: FileReview,
        draft: MergeDraft,
        expected: PendingSync?,
    ): PendingSync =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val change = review.change
                require(change in plan.changes && change.direction == SyncDirection.CONFLICT)
                check(draft.result?.mergeProblem() == null) { "Fix the result to save this draft." }
                val store = PendingStore(plan.endpoint.home())
                check(store.read(change.path, true) == expected) { "Another draft exists. Review pending sync." }
                val saved = record(plan.endpoint, plan.snapshot.resolved)
                check(saved.hashes[change.path] == change.base) { "Sync state changed. Compare again." }
                store.put(saved.resolved, change, checkNotNull(change.local), draft)
            }
        }

    /** Re-read the destination first. The upload helper also checks it at replacement time. */
    suspend fun retry(
        target: SshEndpoint,
        entry: PendingSync,
        dirty: (File) -> Boolean,
    ): Boolean =
        withContext(Dispatchers.IO) {
            require(entry.draft == null && !entry.downloading)
            val snapshot = transport.exchange(target, resolved = entry.resolved)
            val remote = snapshot.files.find { it.path == entry.path }?.hash
            writes.withLock {
                val store = PendingStore(target.home())
                store.requireCurrent(entry)
                val previous = record(target, entry.resolved)
                val file = target.checkedDirectory().checked(entry.path)
                val local = file.regularText()
                check(local != null && local.digest() == entry.local && !dirty(file)) {
                    "Local file changed or has unsaved edits. Compare again."
                }
                val accepted = remote == entry.local
                val base = previous.hashes[entry.path]
                check(base == entry.base || (accepted && base == entry.local)) { "Sync state changed. Compare again." }
                if (!accepted) {
                    check(remote == entry.remote) { "Remote file changed. Compare again." }
                    val others = snapshot.files.filter { it.path != entry.path }
                    val bytes = others.sumOf { it.text.encodeToByteArray().size }
                    check(others.size < MAX_FILES && bytes + local.encodeToByteArray().size <= MAX_TOTAL_BYTES) {
                        "The upload would exceed the sync limits."
                    }
                    val upload = Upload(entry.path, local, file.canExecute(), entry.remote)
                    transport.exchange(target, upload, entry.resolved)
                }
                save(
                    previous.copy(hashes = previous.hashes + (entry.path to local.digest()), summary = null),
                    listOf(RemoteText(entry.path, local)),
                )
                store.remove(entry)
                accepted
            }
        }

    /** Revalidate both sides before taking a backup, then conditionally replace each changed file. */
    suspend fun merge(
        plan: RemotePlan,
        change: RemoteChange,
        result: String,
        localSaved: (File) -> Unit = {},
        expectedDraft: PendingSync? = null,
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
                val store = PendingStore(target.home())
                val draft = store.read(path, true)
                if (expectedDraft != null) store.requireCurrent(expectedDraft)
                target.backup(MergeBackup(path, local, remote.text, System.currentTimeMillis()))
                val ticket = store.put(resolved, change, result.digest())
                if (result != local) {
                    val written =
                        files
                            .writeReviewedText(file.path, result, local) {
                                !dirty(file) && target.checkedDirectory().checked(path) == file
                            }.getOrThrow()
                    check(written) { "Local file changed. Compare again." }
                    localSaved(file)
                }
                if (draft != null && draft == expectedDraft && draft.local == change.local &&
                    draft.remote == change.remote &&
                    draft.base == change.base && draft.resolved == resolved
                ) {
                    store.remove(draft)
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
                store.remove(ticket)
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

    suspend fun retryDownload(
        target: SshEndpoint,
        entry: PendingSync,
        dirty: (File) -> Boolean,
    ): List<File> {
        require(entry.downloading && entry.draft == null)
        val fresh = selection(target, entry.resolved, entry.incoming.map { it.path })
        val remaining = fresh.changes.associateBy { it.path }
        val incoming = fresh.snapshot.files.associateBy { it.path }
        val needed =
            entry.incoming.filter { original ->
                require(
                    original.remote != null && (
                        original.direction == SyncDirection.PULL ||
                            (original.direction == SyncDirection.MISSING && original.local == null)
                    ),
                )
                val current = remaining[original.path]
                check(incoming[original.path]?.hash == original.remote && (current == null || current == original)) {
                    "Download changed. Compare again before replacing files."
                }
                current != null
            }
        return receive(fresh, needed, dirty, entry)
    }

    private suspend fun receive(
        plan: RemotePlan,
        changes: List<RemoteChange>,
        dirty: (File) -> Boolean,
        retry: PendingSync? = null,
        queued: Boolean = false,
    ): List<File> =
        withContext(Dispatchers.IO) {
            if (plan.partial) {
                val count = plan.localSizes.size + changes.count { it.local == null }
                val bytes =
                    plan.localBytes +
                        changes.sumOf {
                            plan.remoteSizes.getValue(it.path) - (plan.localSizes[it.path] ?: 0)
                        }
                check(count <= MAX_FILES && bytes <= MAX_TOTAL_BYTES) {
                    "Select fewer files. The local limit is 1,500 files and 12 MiB."
                }
            }
            val store = PendingStore(plan.endpoint.home())
            val ticket =
                retry ?: if (changes.isEmpty()) {
                    null
                } else {
                    writes.withLock {
                        val previous = record(plan.endpoint, plan.snapshot.resolved)
                        if (!plan.endpoint.record().exists()) save(previous)
                        store.downloads(previous.resolved, changes)
                    }
                }
            val expected = changes.associate { it.path to checkNotNull(it.remote) }
            if (expected.isNotEmpty()) {
                transport.exchange(plan.endpoint, resolved = plan.snapshot.resolved, verify = expected)
            }
            writes.withLock {
                if (ticket != null) store.requireCurrent(ticket)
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
                val completed =
                    retry?.incoming.orEmpty().filterNot { it.path in expected }.map { original ->
                        val file = root.checked(original.path)
                        val remote = incoming.getValue(original.path)
                        check(file.regularText()?.digest() == remote.hash) { "Local file changed. Compare again." }
                        hashes[original.path] = remote.hash
                        remote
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
                val summary =
                    if (queued || plan.partial) {
                        null
                    } else {
                        plan.changes.filterNot { it.path in expected }.summary(plan.snapshot.skipped)
                    }
                save(
                    previous.copy(hashes = hashes, summary = summary),
                    updates.map { it.third } + completed,
                )
                if (ticket != null) store.remove(ticket)
                updates.map { it.first }
            }
        }

    /** Reconcile an interrupted write before attempting it again. Never adopt a new version on retry. */
    suspend fun transfer(
        plan: RemotePlan,
        change: RemoteChange,
        retrying: Boolean,
        dirty: (File) -> Boolean,
    ): List<File> =
        withContext(Dispatchers.IO) {
            require(change in plan.changes && !change.needsResolution)
            val target = plan.endpoint
            val sending = change.direction == SyncDirection.PUSH
            if (retrying) {
                val file = target.checkedDirectory().checked(change.path)
                check(!dirty(file)) { "Save the file and compare again." }
                val store = PendingStore(target.home())
                val entry =
                    writes.withLock {
                        if (sending) store.read(change.path, false) else store.download(listOf(change))
                    }
                if (entry != null) {
                    check(
                        entry.resolved == plan.snapshot.resolved && entry.local == change.local &&
                            entry.remote == change.remote && entry.base == change.base,
                    ) {
                        "Another transfer replaced this request. Compare again."
                    }
                    if (!sending) {
                        val downloaded = retryDownload(target, entry, dirty)
                        return@withContext downloaded.ifEmpty { listOf(file) }
                    }
                    retry(target, entry, dirty)
                    return@withContext emptyList()
                }
                val fresh = compare(target)
                val current = fresh.changes.find { it.path == change.path }
                val desired = if (sending) change.local else change.remote
                if (current == null && file.regularText()?.digest() == desired) {
                    return@withContext if (sending) emptyList() else listOf(file)
                }
                check(current == change) { "File changed. Compare again." }
            }
            if (sending) {
                upload(plan, change, dirty)
                emptyList()
            } else {
                receive(plan, listOf(change), dirty, queued = true)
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
            val store = PendingStore(plan.endpoint.home())
            val ticket = store.put(previous.resolved, change, text.digest())
            transport.exchange(plan.endpoint, data, plan.snapshot.resolved)
            save(
                previous.copy(hashes = previous.hashes + (change.path to text.digest()), summary = null),
                listOf(RemoteText(change.path, text)),
            )
            store.remove(ticket)
        }
    }
}
