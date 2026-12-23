package su.kidoz.jetaprog.app

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.platform.filesystem.watchProject

/** Keeps project editor buffers, indexes and Git in sync with the same filesystem event stream. */
internal suspend fun observeProjectFiles(
    projectPath: String,
    fileSystem: FileSystem,
    editor: EditorViewModel,
    refreshGit: () -> Unit,
    debounceMillis: Long,
    invalidate: (FileSystemEvent) -> Unit = {},
    onFileEvent: suspend (FileSystemEvent) -> Unit,
): Unit =
    coroutineScope {
        var gitRefresh: Job? = null
        var rescan: Job? = null
        val openFiles =
            editor.state
                .map { state -> state.tabs.map { it.uri } }
                .distinctUntilChanged()
                .map { tabs -> tabs.mapTo(mutableSetOf()) { it.value.filePath() } }
        fileSystem.watchProject(projectPath, openFiles).collect { event ->
            invalidate(event)
            if (event.type == FileSystemEventType.RESCAN) {
                rescan?.cancel()
                rescan =
                    launch {
                        delay(debounceMillis)
                        editor.dispatch(EditorIntent.RecheckPath(projectPath))
                        onFileEvent(event)
                    }
            } else if (event.type == FileSystemEventType.DELETED ||
                (event.isDirectory && event.type == FileSystemEventType.CREATED)
            ) {
                // A deleted directory may already be gone when the watcher queries its type.
                editor.dispatch(EditorIntent.RecheckPath(event.path))
            } else if (!event.isDirectory) {
                editor.dispatch(EditorIntent.ReloadFile(event.path))
            }
            if (event.type != FileSystemEventType.RESCAN) onFileEvent(event)
            gitRefresh?.cancel()
            gitRefresh =
                launch {
                    delay(debounceMillis)
                    refreshGit()
                }
        }
    }
