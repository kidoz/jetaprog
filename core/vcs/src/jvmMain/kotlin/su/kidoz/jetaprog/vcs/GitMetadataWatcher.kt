package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.nio.file.WatchKey
import java.nio.file.WatchService

private const val SETTLE_MILLIS = 250L

/** Only descend into refs. Objects, reflogs and temporary locks must never trigger status reads. */
internal fun watchGitMetadata(
    gitDir: Path,
    commonDir: Path,
): Flow<Unit> =
    flow {
        FileSystems.getDefault().newWatchService().use { service ->
            val watcher = GitMetadataWatcher(service, gitDir, commonDir)
            watcher.register()
            // Register before the initial status read so an immediate commit cannot be missed.
            emit(Unit)
            while (currentCoroutineContext().isActive) {
                val key = runInterruptible { service.take() }
                if (!watcher.changed(key)) continue
                delay(SETTLE_MILLIS)
                while (currentCoroutineContext().isActive) {
                    watcher.changed(service.poll() ?: break)
                }
                emit(Unit)
            }
        }
    }.flowOn(Dispatchers.IO).conflate()

private class GitMetadataWatcher(
    private val service: WatchService,
    private val gitDir: Path,
    private val commonDir: Path,
) {
    private val refs = commonDir.resolve("refs")
    private val files =
        setOf(
            gitDir.resolve("HEAD"),
            gitDir.resolve("index"),
            gitDir.resolve("MERGE_HEAD"),
            gitDir.resolve("rebase-merge"),
            gitDir.resolve("rebase-apply"),
            gitDir.resolve("config.worktree"),
            commonDir.resolve("config"),
            commonDir.resolve("packed-refs"),
        )

    fun register() {
        gitDir.watch()
        if (commonDir != gitDir) commonDir.watch()
        watchRefs(refs)
    }

    private fun Path.watch() {
        register(service, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE)
    }

    private fun watchRefs(directory: Path) {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return
        try {
            directory.watch()
            Files.newDirectoryStream(directory).use { children ->
                children.forEach(::watchRefs)
            }
        } catch (_: NoSuchFileException) {
            // Git can prune a branch directory while we register it. Its parent stays watched.
        }
    }

    fun changed(key: WatchKey): Boolean {
        val directory = key.watchable() as Path
        var changed = false
        for (event in key.pollEvents()) {
            if (event.kind() == OVERFLOW) {
                watchRefs(refs)
                changed = true
                continue
            }
            val path = directory.resolve(event.context() as Path)
            if (path.fileName.toString().endsWith(".lock")) continue
            if (path in files || path.startsWith(refs)) {
                if (event.kind() == ENTRY_CREATE && path.startsWith(refs)) watchRefs(path)
                changed = true
            }
        }
        key.reset()
        return changed
    }
}
