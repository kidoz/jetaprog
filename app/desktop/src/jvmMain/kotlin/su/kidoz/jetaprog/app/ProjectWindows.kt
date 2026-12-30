package su.kidoz.jetaprog.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.Channel
import su.kidoz.jetaprog.app.build.DotNetIntent
import su.kidoz.jetaprog.app.remote.IntegrationMonitor
import su.kidoz.jetaprog.app.remote.TaskJournal
import su.kidoz.jetaprog.app.ui.welcome.WelcomeIntent
import su.kidoz.jetaprog.app.viewmodel.needsRecovery
import su.kidoz.jetaprog.build.dotnet.isDotNetEntry
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.mcp.server.SseConfig
import su.kidoz.jetaprog.settings.recent.RecentProjectsService
import su.kidoz.jetaprog.settings.window.WindowStateStore
import java.io.File
import java.io.IOException

/** The desktop owns the windows. Each window owns its editor, services and unsaved-change guard. */
internal class ProjectWindows(
    initialProject: String? = null,
) {
    private val recents = RecentProjectsService()
    private val bounds = WindowStateStore()
    private val tasks by lazy { TaskJournal() }
    private val windows = mutableStateListOf<ProjectWindow>()
    private val monitor by lazy {
        IntegrationMonitor(tasks.state) { path ->
            windows.mapNotNull { it.app.session.value }.singleOrNull { it.projectPath == path }?.watchProject
        }
    }
    private var checkingQuit = false
    var lastFocused by mutableStateOf<ProjectWindow?>(null)
        private set
    val open: List<ProjectWindow> get() = windows

    init {
        newWindow(initialProject)
    }

    /** Keep every window visible until unresolved previews have been dealt with. */
    suspend fun requestQuit() {
        if (checkingQuit) return
        checkingQuit = true
        try {
            val snapshot = windows.toList()
            // Drain earlier editor commands in every window, then inspect all current states together.
            for (window in snapshot) {
                window.app.editorForTransition()
                if (window.app.session.value
                        ?.saveLibrary() == false
                ) {
                    window.focus()
                    return
                }
            }
            if (snapshot != windows) return
            val busy = windows.firstOrNull { it.choice != null || it.app.pendingProjectTransition.value != null }
            if (busy != null) {
                busy.focus()
                return
            }
            val target =
                windows.firstOrNull { it.editor?.previewToReview != null }
                    ?: windows.firstOrNull { window -> window.editor?.tabs?.any { it.needsRecovery } == true }
                    ?: windows.firstOrNull { it.editor?.hasUnsavedChanges == true }
            if (target == null) {
                windows.clear()
            } else {
                target.focus()
                target.confirmQuit()
            }
        } finally {
            checkingQuit = false
        }
    }

    fun newWindow(path: String? = null) {
        if (path != null && focusExisting(path)) return
        val app =
            JetaProgApplication(
                windowStateStore = bounds,
                recentProjectsService = recents,
                // A direct project launch can run alongside an IDE already on the default port.
                mcpPort = if (windows.isEmpty() && path == null) SseConfig().port else 0,
            )
        windows.add(ProjectWindow(app, path))
    }

    // A symlink and its target share workspace state and the same per-project MCP configuration.
    private fun projectRoot(path: String): File =
        try {
            File(path).canonicalFile.let { if (it.isFile && path.isDotNetEntry()) it.parentFile else it }
        } catch (_: IOException) {
            File(path).absoluteFile.normalize()
        }

    private fun focusExisting(path: String): Boolean {
        val target = projectRoot(path)
        val existing = windows.firstOrNull { it.owns(target) } ?: return false
        if (path.isDotNetEntry() && File(path).isFile) {
            val session = existing.app.session.value
            if (session != null && projectRoot(session.projectPath) == target) {
                val entry = File(session.projectPath, File(path).name)
                session.dotNet.dispatch(DotNetIntent.Open(entry.path))
            }
        }
        existing.focus()
        return true
    }

    inner class ProjectWindow(
        val app: JetaProgApplication,
        initialPath: String?,
    ) {
        val workspaceWindows: List<ProjectWindow> get() = open
        val taskJournal: TaskJournal get() = tasks
        val integrationMonitor: IntegrationMonitor get() = monitor
        val jumps = Channel<JumpTarget>(Channel.CONFLATED)
        val parallelRequests = Channel<ProjectSession>(Channel.CONFLATED)

        /** Focus the owning window. A closed project still uses the normal open and unsaved-change flow. */
        suspend fun jumpTo(target: JumpTarget) {
            val owner =
                windows.firstOrNull {
                    it.app.session.value
                        ?.projectPath == target.project
                }
            if (owner == null) {
                if (target.kind == JumpKind.PROJECT) requestOpen(target.project)
                return
            }
            if (owner !== this) owner.focus()
            if (target.kind != JumpKind.PROJECT) owner.jumps.trySend(target)
        }

        var focus: () -> Unit = {}
        var choice by mutableStateOf<String?>(null)
            private set
        private var opening = initialPath

        val editor
            get() =
                app.session.value
                    ?.editorViewModel
                    ?.state
                    ?.value
        var quitting by mutableStateOf(false)
            private set

        suspend fun confirmQuit() {
            quitting = true
            app.requestExit(::close)
        }

        fun cancelTransition() {
            quitting = false
            app.cancelPendingProjectTransition()
        }

        suspend fun reviewTransition() {
            quitting = false
            app.reviewPendingProjectTransition()
        }

        fun owns(target: File): Boolean {
            val pending = app.pendingProjectTransition.value as? PendingProjectTransition.OpenProject
            return listOfNotNull(opening, app.session.value?.projectPath, pending?.projectPath)
                .any { projectRoot(it) == target }
        }

        suspend fun initialize() {
            app.initialize()
            opening?.let { openHere(it) }
        }

        suspend fun requestOpen(path: String) {
            when {
                focusExisting(path) -> {
                    // A Welcome row sets a progress indicator before dispatching its open effect.
                    app.welcomeViewModel.perform(WelcomeIntent.OpeningChanged(null))
                }

                app.session.value == null -> {
                    openHere(path)
                }

                else -> {
                    choice = path
                }
            }
        }

        fun cancelChoice() {
            choice = null
        }

        suspend fun chooseCurrent() {
            val path = choice ?: return
            choice = null
            if (!focusExisting(path)) openHere(path)
        }

        fun chooseNew() {
            val path = choice ?: return
            choice = null
            newWindow(path)
        }

        fun openNewWindow(path: String? = null) = newWindow(path)

        private suspend fun openHere(path: String) {
            withTarget(path) { app.openProject(path) }
        }

        suspend fun resumeTransition(
            saveAll: Boolean,
            confirmedFiles: List<RecoverySource>? = null,
            requireClean: Boolean = false,
        ) {
            val pending = app.pendingProjectTransition.value ?: return
            // The guard consumes the pending request before saving. Keep its destination reserved.
            withTarget((pending as? PendingProjectTransition.OpenProject)?.projectPath) {
                val resumed =
                    if (saveAll) {
                        app.saveAllAndResumePendingProjectTransition(requireClean)
                    } else {
                        app.discardPendingProjectTransition(confirmedFiles)
                    }
                // A stale response leaves the original request, including a multi-window Quit, pending.
                if (app.pendingProjectTransition.value != null) return@withTarget
                val continueQuit = quitting
                quitting = false
                if (resumed is PendingProjectTransition.Exit) {
                    close()
                    if (continueQuit) requestQuit()
                }
            }
        }

        private suspend fun withTarget(
            path: String?,
            action: suspend () -> Unit,
        ) {
            opening = path
            try {
                action()
            } finally {
                opening = null
            }
        }

        fun markFocused() {
            if (this in windows) lastFocused = this
        }

        fun close() {
            if (lastFocused === this) lastFocused = null
            windows.remove(this)
        }
    }
}
