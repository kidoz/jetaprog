package su.kidoz.jetaprog.platform.filesystem

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isHidden
import kotlin.io.path.isRegularFile
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.name

/**
 * JVM implementation of FileSystem using Java NIO.
 *
 * @param privateStorage Restrict text writes and their containing directories to the owner.
 * Use only for dedicated user data directories.
 */
public class JvmFileSystem(
    private val privateStorage: Boolean = false,
) : FileSystem {
    override suspend fun readBytes(path: String): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            runCatching { Files.readAllBytes(Paths.get(path)) }
        }

    override suspend fun readText(
        path: String,
        charset: String,
    ): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching { Files.readString(Paths.get(path), Charset.forName(charset)) }
        }

    override suspend fun writeBytes(
        path: String,
        content: ByteArray,
    ): Result<Unit> =
        writeLock(path).withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val p = Paths.get(path)
                    p.parent?.let { Files.createDirectories(it) }
                    currentCoroutineContext().ensureActive()
                    Files.write(p, content)
                    Unit
                }
            }
        }

    override suspend fun writeText(
        path: String,
        content: String,
        charset: String,
    ): Result<Unit> = writeText(path, content, charset, expected = null).map { check(it) }

    /**
     * Replace an existing UTF-8 editor file without creating missing folders.
     * Returns false if the text changed before replacement. Missing paths fail the operation.
     */
    public suspend fun replaceExistingText(
        path: String,
        content: String,
        expected: String,
    ): Result<Boolean> = writeText(path, content, "UTF-8", expected)

    // Bound lock storage and coordinate editor and MCP saves even across filesystem instances.
    private companion object {
        val writes = Array(64) { Mutex() }

        fun writeLock(path: String): Mutex {
            // Invalid paths still go through the normal Result failure path inside the lock.
            val key =
                runCatching {
                    Paths
                        .get(path)
                        .toAbsolutePath()
                        .normalize()
                        .hashCode()
                }.getOrDefault(0)
            return writes[Math.floorMod(key, writes.size)]
        }
    }

    override suspend fun writeReviewedText(
        path: String,
        content: String,
        expected: String?,
        canCommit: () -> Boolean,
    ): Result<Boolean> {
        if (expected != null) return writeText(path, content, "UTF-8", expected, canCommit)
        return writeLock(path).withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val target = Paths.get(path).toAbsolutePath()
                    if (!canCommit()) return@runCatching false
                    Files.createDirectories(target.parent)
                    currentCoroutineContext().ensureActive()
                    if (!canCommit()) return@runCatching false
                    try {
                        Files.writeString(target, content, StandardOpenOption.CREATE_NEW)
                        true
                    } catch (_: FileAlreadyExistsException) {
                        false
                    }
                }
            }
        }
    }

    private suspend fun writeText(
        path: String,
        content: String,
        charset: String,
        expected: String?,
        canCommit: () -> Boolean = { true },
    ): Result<Boolean> =
        writeLock(path).withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val target = Paths.get(path).toAbsolutePath()
                    require(
                        !Files.isSymbolicLink(target),
                    ) { "Refusing to replace a symbolic link. Choose a regular file." }
                    val parent = checkNotNull(target.parent) { "Cannot replace a filesystem root" }
                    if (expected == null) Files.createDirectories(parent)
                    if (privateStorage) restrictToOwner(parent)
                    val encoding = Charset.forName(charset)
                    var temporary: Path? = null
                    try {
                        val temporaryFile = Files.createTempFile(parent, ".${target.fileName}.", ".tmp")
                        temporary = temporaryFile
                        if (privateStorage) restrictToOwner(temporaryFile)
                        Files.writeString(temporaryFile, content, encoding)
                        if (!privateStorage) carryOverPermissions(temporaryFile, target)
                        // Validate the target again after preparing the replacement.
                        if (Files.isSymbolicLink(target)) return@runCatching false
                        if (expected != null && Files.readString(target, encoding) != expected) return@runCatching false
                        if (!canCommit()) return@runCatching false
                        currentCoroutineContext().ensureActive()
                        replaceFile(temporaryFile, target)
                        true
                    } finally {
                        temporary?.let { Files.deleteIfExists(it) }
                    }
                }
            }
        }

    /**
     * Both replacement paths stay in one directory, so the non-atomic fallback never
     * copies across filesystems or deletes the target before the replacement is ready.
     */
    private fun replaceFile(
        source: Path,
        target: Path,
    ) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /**
     * Gives the replacement the permissions the target should have, because the move in
     * [replaceFile] makes the target take the replacement's mode: a temporary file starts
     * as owner-only `rw-------`, which would silently drop a script's executable bit and
     * make a shared file unreadable for others. An existing target keeps its own
     * permissions; a new file gets `rw-rw-r--`, the usual mode for files the user creates.
     * File systems without POSIX permissions are left alone.
     */
    private fun carryOverPermissions(
        replacement: Path,
        target: Path,
    ) {
        if ("posix" !in FileSystems.getDefault().supportedFileAttributeViews()) return
        try {
            val permissions =
                if (target.exists()) {
                    Files.getPosixFilePermissions(target)
                } else {
                    setOf(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.GROUP_READ,
                        PosixFilePermission.GROUP_WRITE,
                        PosixFilePermission.OTHERS_READ,
                    )
                }
            Files.setPosixFilePermissions(replacement, permissions)
        } catch (_: UnsupportedOperationException) {
            // The store does not expose POSIX permissions after all; the content is still saved.
        }
    }

    /** Delete only an unchanged, regular UTF-8 file under the same lock used for reviewed writes. */
    public suspend fun deleteReviewedText(
        path: String,
        expected: String,
        canCommit: () -> Boolean,
    ): Result<Boolean> =
        writeLock(path).withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val target = Paths.get(path)
                    if (!canCommit() || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                        return@runCatching false
                    }
                    if (Files.size(target) != expected.toByteArray().size.toLong() ||
                        Files.readString(target) != expected
                    ) {
                        return@runCatching false
                    }
                    if (!canCommit() ||
                        !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    ) {
                        return@runCatching false
                    }
                    currentCoroutineContext().ensureActive()
                    Files.deleteIfExists(target)
                }
            }
        }

    override suspend fun delete(path: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                Files.deleteIfExists(Paths.get(path))
                Unit
            }
        }

    override suspend fun deleteRecursively(path: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val p = Paths.get(path)
                if (Files.exists(p)) {
                    Files.walkFileTree(
                        p,
                        object : SimpleFileVisitor<Path>() {
                            override fun visitFile(
                                file: Path,
                                attrs: BasicFileAttributes,
                            ): FileVisitResult {
                                Files.delete(file)
                                return FileVisitResult.CONTINUE
                            }

                            override fun postVisitDirectory(
                                dir: Path,
                                exc: IOException?,
                            ): FileVisitResult {
                                Files.delete(dir)
                                return FileVisitResult.CONTINUE
                            }
                        },
                    )
                }
                Unit
            }
        }

    override suspend fun createDirectory(path: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val directory = Files.createDirectories(Paths.get(path))
                if (privateStorage) restrictToOwner(directory)
                Unit
            }
        }

    override suspend fun listDirectory(path: String): Result<List<FileEntry>> =
        withContext(Dispatchers.IO) {
            runCatching {
                Files.list(Paths.get(path)).use { stream ->
                    stream.map { it.toFileEntry() }.toList()
                }
            }
        }

    override suspend fun exists(path: String): Boolean =
        withContext(Dispatchers.IO) {
            Paths.get(path).exists()
        }

    override suspend fun isDirectory(path: String): Boolean =
        withContext(Dispatchers.IO) {
            Paths.get(path).isDirectory()
        }

    override suspend fun isFile(path: String): Boolean =
        withContext(Dispatchers.IO) {
            Paths.get(path).isRegularFile()
        }

    override suspend fun getInfo(path: String): Result<FileEntry> =
        withContext(Dispatchers.IO) {
            runCatching { Paths.get(path).toFileEntry() }
        }

    override suspend fun copy(
        source: String,
        destination: String,
        overwrite: Boolean,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (overwrite) {
                    Files.copy(Paths.get(source), Paths.get(destination), StandardCopyOption.REPLACE_EXISTING)
                } else {
                    Files.copy(Paths.get(source), Paths.get(destination))
                }
                Unit
            }
        }

    override suspend fun move(
        source: String,
        destination: String,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                Files.move(Paths.get(source), Paths.get(destination), StandardCopyOption.REPLACE_EXISTING)
                Unit
            }
        }

    override fun watch(
        path: String,
        recursive: Boolean,
    ): Flow<FileSystemEvent> =
        callbackFlow {
            val watchService = FileSystems.getDefault().newWatchService()
            val watchedPath = Paths.get(path)
            // A directory can keep the same watch key across a rename. Its original watchable
            // then points at the old location, even after registration at the new path.
            val directories = mutableMapOf<WatchKey, Path>()
            val registrations = mutableMapOf<Path, WatchKey>()

            fun forgetTree(removed: Path) {
                if (removed !in registrations) return
                for (dir in registrations.keys.filter { it.startsWith(removed) }) {
                    val key = registrations.remove(dir) ?: continue
                    directories.remove(key)
                    key.cancel()
                }
            }

            fun registerPath(p: Path) {
                runCatching {
                    p.register(
                        watchService,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE,
                    )
                }.onSuccess { key ->
                    directories.put(key, p)?.let { registrations.remove(it) }
                    registrations.put(p, key)?.let { previous ->
                        directories.remove(previous)
                        previous.cancel()
                    }
                }
            }

            fun registerTree(root: Path) {
                registerPath(root)
                if (recursive && Files.isDirectory(root)) {
                    runCatching {
                        // Build output and tool state are never watched: they dwarf the sources and
                        // would use up the process's supply of watch descriptors.
                        Files.walkFileTree(
                            root,
                            object : SimpleFileVisitor<Path>() {
                                override fun preVisitDirectory(
                                    dir: Path,
                                    attrs: BasicFileAttributes,
                                ): FileVisitResult {
                                    if (dir == root) return FileVisitResult.CONTINUE
                                    if (ScanExclusions.isExcludedDirectoryName(dir.fileName.toString())) {
                                        return FileVisitResult.SKIP_SUBTREE
                                    }
                                    registerPath(dir)
                                    return FileVisitResult.CONTINUE
                                }
                            },
                        )
                    }.onFailure {
                        // Best effort: stop descending when the tree cannot be read.
                    }
                }
            }

            registerTree(watchedPath)

            val thread =
                Thread {
                    try {
                        while (!Thread.currentThread().isInterrupted) {
                            val key: WatchKey = watchService.take()
                            val watchablePath = directories[key] ?: continue

                            for (event in key.pollEvents()) {
                                @Suppress("UNCHECKED_CAST")
                                val ev = event as WatchEvent<Path>
                                val eventPath = watchablePath.resolve(ev.context())
                                // An excluded directory is reported by its parent when it appears or
                                // disappears; what happens inside it never is, and that one event is
                                // of no interest to the workspace either.
                                if (ScanExclusions.isExcludedRelativePath(
                                        watchedPath.relativize(eventPath).toString(),
                                    )
                                ) {
                                    continue
                                }
                                val eventType =
                                    when (event.kind()) {
                                        StandardWatchEventKinds.ENTRY_CREATE -> FileSystemEventType.CREATED
                                        StandardWatchEventKinds.ENTRY_MODIFY -> FileSystemEventType.MODIFIED
                                        StandardWatchEventKinds.ENTRY_DELETE -> FileSystemEventType.DELETED
                                        else -> continue
                                    }
                                if (eventType == FileSystemEventType.DELETED) forgetTree(eventPath)
                                val isDirectory = Files.isDirectory(eventPath)
                                // Watch keys were registered once at start-up, so files inside
                                // directories created later never produced events.
                                if (recursive && isDirectory && eventType == FileSystemEventType.CREATED) {
                                    registerTree(eventPath)
                                }
                                trySend(
                                    FileSystemEvent(
                                        type = eventType,
                                        path = eventPath.toString(),
                                        isDirectory = isDirectory,
                                    ),
                                )
                            }
                            if (!key.reset()) {
                                directories.remove(key)?.let { registrations.remove(it) }
                            }
                        }
                    } catch (_: InterruptedException) {
                        // The collector interrupted the watcher during shutdown.
                    } catch (_: ClosedWatchServiceException) {
                        // Closing the service can wake take() before it observes the interrupt.
                    }
                }
            thread.isDaemon = true
            thread.start()

            awaitClose {
                thread.interrupt()
                watchService.close()
            }
        }

    override fun resolve(
        base: String,
        relative: String,
    ): String =
        Paths
            .get(base)
            .resolve(relative)
            .normalize()
            .toString()

    override fun parent(path: String): String? = Paths.get(path).parent?.toString()

    override fun fileName(path: String): String = Paths.get(path).name

    override fun extension(path: String): String = Paths.get(path).extension

    override suspend fun canonicalize(path: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching { Paths.get(path).toRealPath().toString() }
        }

    private fun Path.toFileEntry(): FileEntry {
        val attrs = runCatching { Files.readAttributes(this, BasicFileAttributes::class.java) }.getOrNull()
        return FileEntry(
            name = this.name,
            path = this.toString(),
            isDirectory = this.isDirectory(),
            isFile = this.isRegularFile(),
            isSymbolicLink = this.isSymbolicLink(),
            size = attrs?.size() ?: 0L,
            lastModified = attrs?.lastModifiedTime()?.toMillis() ?: 0L,
            isHidden = runCatching { this.isHidden() }.getOrDefault(false),
        )
    }
}
