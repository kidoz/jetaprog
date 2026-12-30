package su.kidoz.jetaprog.platform.filesystem

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.name

/**
 * Watches a project recursively. Inside nested virtual environments the local JVM watcher
 * tracks interpreter inputs and the paths to [openFiles] instead of installed packages.
 * Explicit directory watches and plugin subscriptions keep their ordinary [FileSystem.watch] semantics.
 */
public fun FileSystem.watchProject(
    path: String,
    openFiles: Flow<Set<String>> = emptyFlow(),
): Flow<FileSystemEvent> =
    if (this is JvmFileSystem) {
        watchDirectories(Path.of(path).toAbsolutePath().normalize(), recursive = true, openFiles)
    } else {
        watch(path, recursive = true)
    }

internal fun watchDirectories(
    root: Path,
    recursive: Boolean,
    openFiles: Flow<Set<String>>? = null,
): Flow<FileSystemEvent> =
    callbackFlow {
        val service = root.fileSystem.newWatchService()
        val watcher = DirectoryWatcher(service, root, recursive, project = openFiles != null)
        watcher.registerTree(root)
        if (openFiles != null) {
            launch(Dispatchers.IO) { openFiles.collect { watcher.updateOpenFiles(it) } }
        }
        val thread =
            Thread {
                try {
                    while (!Thread.currentThread().isInterrupted) {
                        var rescan = false
                        watcher.process(service.take()) { event ->
                            if (!rescan && (event.type == FileSystemEventType.RESCAN || trySend(event).isFailure)) {
                                rescan = true
                            }
                        }
                        if (rescan) {
                            val event = FileSystemEvent(FileSystemEventType.RESCAN, root.toString(), true)
                            if (trySendBlocking(event).isFailure) break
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
            service.close()
        }
    }

internal fun requiresRescan(events: List<WatchEvent<*>>): Boolean = events.any { it.kind() == OVERFLOW }

private const val ENVIRONMENT_MARKER = "pyvenv.cfg"

// ProjectFileActions.paste builds its copy here. On Windows, watching a nested
// directory holds a handle that prevents moving the completed folder into place.
private val pasteStagingDirectory = Regex("""\.jetaprog-paste-[0-9]+""")

private class DirectoryWatcher(
    private val service: WatchService,
    private val root: Path,
    private val recursive: Boolean,
    private val project: Boolean,
) {
    // A key can survive a rename with its original watchable. Keep both mappings current.
    private val directories = mutableMapOf<WatchKey, Path>()
    private val registrations = mutableMapOf<Path, WatchKey>()
    private val environments = mutableMapOf<Path, Set<Path>>()
    private var openFiles = emptySet<Path>()

    private fun unregister(dir: Path) {
        val key = registrations.remove(dir) ?: return
        directories.remove(key)
        key.cancel()
    }

    private fun forgetTree(removed: Path) {
        if (removed !in registrations && removed !in environments) return
        environments.keys.removeAll { it.startsWith(removed) }
        registrations.keys.filter { it.startsWith(removed) }.forEach(::unregister)
    }

    private fun register(dir: Path) {
        if (registrations[dir]?.isValid == true) return
        runCatching { dir.register(service, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE) }
            .onSuccess { key ->
                directories.put(key, dir)?.let { registrations.remove(it) }
                registrations.put(dir, key)?.let { previous ->
                    directories.remove(previous)
                    previous.cancel()
                }
            }
    }

    private fun isEnvironment(dir: Path): Boolean =
        project && dir != root && (dir.name == ".venv" || Files.isRegularFile(dir.resolve(ENVIRONMENT_MARKER)))

    private fun isExcluded(path: Path): Boolean =
        pasteStagingDirectory.matches(path.name) ||
            ScanExclusions.isExcludedRelativePath(root.relativize(path).toString())

    fun registerTree(start: Path) {
        if (!recursive || (start == root && Files.isSymbolicLink(start))) {
            register(start)
            return
        }
        try {
            Files.walkFileTree(
                start,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(
                        dir: Path,
                        attrs: BasicFileAttributes,
                    ): FileVisitResult {
                        if (dir != root && isExcluded(dir)) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        register(dir)
                        if (isEnvironment(dir)) {
                            watchEnvironment(dir)
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        return FileVisitResult.CONTINUE
                    }
                },
            )
        } catch (_: IOException) {
            // A directory can disappear during traversal. Keep the keys registered so far.
        }
    }

    @Synchronized
    fun updateOpenFiles(files: Set<String>) {
        openFiles = files.mapNotNullTo(mutableSetOf()) { runCatching { Path.of(it).normalize() }.getOrNull() }
        environments.keys.forEach(::watchEnvironment)
    }

    // Only register the chain to each selected file. Watching its ancestors also detects
    // package removal and recreation while the tab remains open.
    private fun watchEnvironment(env: Path) {
        val selected =
            mutableSetOf(env.resolve(ENVIRONMENT_MARKER), env.resolve("bin/python"), env.resolve("Scripts/python.exe"))
        openFiles.filterTo(selected) { it.startsWith(env) && it != env }
        val paths = mutableSetOf<Path>()
        for (file in selected) {
            var parent = env
            for (name in env.relativize(file)) {
                val child = parent.resolve(name)
                paths.add(child)
                if (child == file || !Files.isDirectory(child, NOFOLLOW_LINKS)) break
                register(child)
                parent = child
            }
        }
        val previous = environments.put(env, paths).orEmpty()
        (previous - paths).forEach(::unregister)
    }

    @Synchronized
    fun process(
        key: WatchKey,
        emit: (FileSystemEvent) -> Unit,
    ) {
        val parent = directories[key] ?: return
        val events = key.pollEvents()
        if (requiresRescan(events)) {
            // Recover registrations too. A missing create may have introduced a whole subtree.
            forgetTree(root)
            registerTree(root)
            emit(FileSystemEvent(FileSystemEventType.RESCAN, root.toString(), true))
            return
        }
        for (event in events) {
            val name = event.context() as? Path ?: continue
            val type =
                when (event.kind()) {
                    ENTRY_CREATE -> FileSystemEventType.CREATED
                    ENTRY_MODIFY -> FileSystemEventType.MODIFIED
                    ENTRY_DELETE -> FileSystemEventType.DELETED
                    else -> continue
                }
            change(parent.resolve(name), type)?.let(emit)
        }
        if (!key.reset() && key in directories) {
            // Some providers invalidate the child key before delivering its parent's delete.
            // Report the old directory while we still know its type, even if it was replaced.
            forgetTree(parent)
            val replaced = Files.isDirectory(parent, NOFOLLOW_LINKS)
            if (replaced) registerTree(parent)
            if (parent == root || replaced) {
                emit(FileSystemEvent(FileSystemEventType.RESCAN, root.toString(), true))
            } else {
                emit(FileSystemEvent(FileSystemEventType.DELETED, parent.toString(), true))
            }
        }
    }

    private fun change(
        path: Path,
        type: FileSystemEventType,
    ): FileSystemEvent? {
        val parent = path.parent
        val env = environments.keys.firstOrNull { parent.startsWith(it) }
        if (env != null) {
            if (path !in environments.getValue(env)) return null
        } else if (isExcluded(path)) {
            return null
        }
        val directory = path in registrations || Files.isDirectory(path)
        if (type == FileSystemEventType.DELETED) forgetTree(path)
        if (project && path.name == ENVIRONMENT_MARKER && (env == null || env == parent) &&
            isEnvironment(parent) != (parent in environments)
        ) {
            // An existing source directory can become an environment, or vice versa.
            forgetTree(parent)
            registerTree(parent)
        } else if (recursive && directory && type == FileSystemEventType.CREATED) {
            if (env == null) registerTree(path) else watchEnvironment(env)
        }
        return FileSystemEvent(type, path.toString(), directory)
    }
}
