package su.kidoz.jetaprog.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.mcp.McpActionAuthorizer
import su.kidoz.jetaprog.app.mcp.McpApprovalRequests
import su.kidoz.jetaprog.app.mcp.McpEditHistory
import su.kidoz.jetaprog.app.mcp.McpSensitiveAction
import su.kidoz.jetaprog.app.mcp.contextEnabled
import su.kidoz.jetaprog.app.mcp.databaseContext
import su.kidoz.jetaprog.app.mcp.mcpDatabaseTools
import su.kidoz.jetaprog.app.mcp.registerDatabaseTools
import su.kidoz.jetaprog.app.mcp.registerIdeTools
import su.kidoz.jetaprog.app.notification.Notification
import su.kidoz.jetaprog.app.notification.NotificationAction
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.app.plugin.PluginDialogRequests
import su.kidoz.jetaprog.app.remote.RemoteCopies
import su.kidoz.jetaprog.app.remote.SshTransport
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerViewModel
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpening
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpeningStage
import su.kidoz.jetaprog.app.ui.welcome.WelcomeIntent
import su.kidoz.jetaprog.app.ui.welcome.WelcomeViewModel
import su.kidoz.jetaprog.app.viewmodel.CloneRepositoryViewModel
import su.kidoz.jetaprog.app.viewmodel.IdeMcpEndpoint
import su.kidoz.jetaprog.app.viewmodel.NewProjectViewModel
import su.kidoz.jetaprog.app.viewmodel.SettingsViewModel
import su.kidoz.jetaprog.app.viewmodel.needsRecovery
import su.kidoz.jetaprog.build.dotnet.isDotNetEntry
import su.kidoz.jetaprog.database.JvmDatabaseProfileStore
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.provider.LintProviderRegistry
import su.kidoz.jetaprog.lint.providers.DockerfileLintProvider
import su.kidoz.jetaprog.lint.providers.JsonLintProvider
import su.kidoz.jetaprog.lint.providers.MakefileLintProvider
import su.kidoz.jetaprog.lint.providers.PkgbuildLintProvider
import su.kidoz.jetaprog.lint.providers.XmlLintProvider
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.RateLimitingConfig
import su.kidoz.jetaprog.mcp.server.SecurityConfig
import su.kidoz.jetaprog.mcp.server.SseConfig
import su.kidoz.jetaprog.mcp.server.TransportsConfig
import su.kidoz.jetaprog.platform.JvmPlatform
import su.kidoz.jetaprog.platform.Platform
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.infrastructure.InfrastructureLintProvider
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import su.kidoz.jetaprog.settings.DefaultSettingsService
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.recent.RecentProjectsService
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import su.kidoz.jetaprog.settings.storage.SettingsStorage
import su.kidoz.jetaprog.settings.window.WindowStateStore
import java.io.File
import java.io.IOException
import java.net.BindException
import java.util.UUID

/**
 * Application services and session for one JetaProg IDE window.
 *
 * Manages the current [ProjectSession].
 * When the user opens a different project, the old session is shut down and a new one
 * is created via [openProject].
 *
 * @param settingsStorage Where the IDE, user and workspace settings are read from and written to.
 * @param windowStateStore Where the size and position of the main window are kept between runs.
 */
public class JetaProgApplication(
    settingsStorage: SettingsStorage = JvmSettingsStorage(),
    windowStateStore: WindowStateStore = WindowStateStore(),
    private val recentProjectsService: RecentProjectsService = RecentProjectsService(),
    private val mcpPort: Int = SseConfig().port,
) {
    /**
     * The platform instance.
     */
    public val platform: Platform = JvmPlatform()

    /**
     * The file system instance.
     */
    public val fileSystem: JvmFileSystem = JvmFileSystem()

    /**
     * The process executor instance.
     */
    public val processExecutor: JvmProcessExecutor = JvmProcessExecutor()

    internal val remoteCopies by lazy { RemoteCopies(SshTransport(processExecutor)) }

    /** The embedded server is replaced, including its authentication token, on every open. */
    public var mcpServer: EmbeddedMcpServer = newProjectMcpServer(mcpPort)
        private set

    internal val gradleApprovals = McpApprovalRequests()
    private var mcpEdits: McpEditHistory? = null
    private var clientConfig: File? = null
    private var projectMcpNotice: Long? = null

    /**
     * The language server manager for LSP servers.
     */
    private val languageServerManager: LanguageServerManager = LanguageServerManager()

    /**
     * The lint engine.
     */
    private val lintEngine: DefaultLintEngine = DefaultLintEngine()

    /**
     * The lint provider registry.
     */
    private val lintProviderRegistry: LintProviderRegistry =
        LintProviderRegistry(lintEngine).apply {
            register(DockerfileLintProvider())
            register(JsonLintProvider())
            register(InfrastructureLintProvider())
            register(MakefileLintProvider())
            register(PkgbuildLintProvider())
            register(XmlLintProvider())
        }

    /** Password-free database profile persistence under the IDE configuration directory. */
    private val databaseProfileStore: JvmDatabaseProfileStore =
        JvmDatabaseProfileStore(
            File(settingsStorage.getPath(SettingsScope.IDE)).resolveSibling("database-connections.json"),
        )

    /** Process-only database passwords, deliberately never written to disk. */
    private val databaseCredentialStore: SessionDatabaseCredentialStore = SessionDatabaseCredentialStore()

    /**
     * The settings service.
     */
    private val settingsService: DefaultSettingsService = DefaultSettingsService(settingsStorage)

    init {
        // The stored settings must be in effect for the very first frame: the theme picks the
        // palette there, before any effect could run. The settings file is small, so blocking is fine.
        runBlocking { settingsService.initialize() }
    }

    /**
     * The application-wide keymap. Custom overrides are re-applied whenever
     * the user edits shortcuts in Settings → Keymap (or the settings file).
     */
    public val keymapManager: KeymapManager = KeymapManager()

    /** Long-lived scope for application-level observers (settings → keymap). */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val transitions = ProjectTransitionQueue(appScope)

    /**
     * The appearance settings stream, used to drive the IDE color theme.
     */
    public val appearanceSettings: Flow<AppearanceSettings> = settingsService.appearance

    /** The appearance settings in effect right now, for the frame drawn before the stream is collected. */
    public val currentAppearance: AppearanceSettings
        get() = settingsService.getCurrentSettings().appearance

    /**
     * The settings view model (global).
     */
    public val settingsViewModel: SettingsViewModel =
        SettingsViewModel(
            settingsService,
            connections = { _session.value?.mcpConnections },
            endpointStatus = { endpointStatus() },
            editHistory = { _session.value?.let { mcpEdits } },
            embeddedServer = { _session.value?.let { mcpServer } },
            retryMcp = { retryMcp() },
            restartMcp = { retryMcp(restart = it) },
            shouldRetryMcp = { !mcpServer.running || clientConfig == null },
            newAgentChat = { _session.value?.agentSessionViewModel?.dispatch(AgentIntent.NewChat) },
        )

    /**
     * The clone repository view model (global).
     */
    public val cloneRepositoryViewModel: CloneRepositoryViewModel =
        CloneRepositoryViewModel(processExecutor)

    /**
     * The new project view model (global).
     */
    public val newProjectViewModel: NewProjectViewModel = NewProjectViewModel(fileSystem, processExecutor)

    /**
     * The IDE's own file picker, shared by every browse action (open project,
     * open file, save as, project location, clone destination).
     */
    public val filePickerViewModel: FilePickerViewModel = FilePickerViewModel(fileSystem)

    /** IDE-scoped persistence for the size and position of the main window. */
    internal val windowStateStore: WindowStateStore = windowStateStore

    /**
     * The Welcome Hub view model (global). Shown when no project is open.
     */
    public val welcomeViewModel: WelcomeViewModel = WelcomeViewModel(recentProjectsService)

    /**
     * Window notification hub. ViewModels push toasts here; the UI
     * overlay subscribes for rendering.
     */
    public val notificationCenter: NotificationCenter = NotificationCenter()

    /**
     * Queue of pending plugin modal requests (input box, quick pick),
     * rendered by the dialog host in the main shell.
     */
    public val pluginDialogRequests: PluginDialogRequests = PluginDialogRequests()

    /**
     * Pending Allow / Deny prompts for MCP tools that write, build, or control the debugger.
     */
    public val mcpApprovals: McpApprovalRequests = McpApprovalRequests()

    // ========================================================================
    // Project Session
    // ========================================================================

    private val _session = MutableStateFlow<ProjectSession?>(null)

    /**
     * The current project session, or null if no project is open.
     * Observe this to react to project switches.
     */
    public val session: StateFlow<ProjectSession?> = _session.asStateFlow()

    private val projectTransitions =
        ProjectTransitionGuard(
            hasUnsavedChanges = { editorForTransition()?.hasUnsavedChanges == true },
            reviewPreview = { _session.value?.editorViewModel?.reviewTransitionPreview() == true },
            saveAll = {
                val currentSession = _session.value ?: return@ProjectTransitionGuard false
                val savedState = currentSession.editorViewModel.perform(EditorIntent.SaveAll)
                _session.value === currentSession && !savedState.hasUnsavedChanges
            },
            openProjectAction = ::replaceProject,
            closeProjectAction = ::closeCurrentProject,
            beforeClose = { _session.value?.beforeDatabaseClose() != false },
        )

    internal val pendingProjectTransition: StateFlow<PendingProjectTransition?> = projectTransitions.pending

    /**
     * Opens a project at the given path.
     *
     * Prompts before replacing a session with unsaved changes. Once the transition is
     * allowed, shuts down the current session (if any) and initializes the new path.
     *
     * @param projectPath The root path of the project to open.
     */
    public suspend fun openProject(projectPath: String) {
        transitions.run { if (_session.value?.saveLibrary() != false) projectTransitions.openProject(projectPath) }
    }

    private suspend fun replaceProject(projectPath: String) {
        welcomeViewModel.perform(WelcomeIntent.OpeningChanged(ProjectOpening(projectPath)))
        var failed: ProjectOpening? = null
        try {
            val entry = projectPath.takeIf { it.isDotNetEntry() && fileSystem.isFile(it) }
            val folder = entry?.let(fileSystem::parent) ?: projectPath
            check(
                fileSystem.isDirectory(folder),
            ) { "This folder is unavailable. Check its location or reconnect the drive." }
            startProject(folder, entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = failure.message?.takeIf { it.isNotBlank() } ?: "Check the folder and try again."
            if (_session.value == null) {
                failed = ProjectOpening(projectPath, message)
            } else {
                notificationCenter.error(title = "Could not open project", message = message)
            }
        } finally {
            welcomeViewModel.perform(WelcomeIntent.OpeningChanged(failed))
        }
    }

    private suspend fun startProject(
        projectPath: String,
        entry: String?,
    ) {
        suspend fun report(stage: ProjectOpeningStage) {
            welcomeViewModel.perform(WelcomeIntent.OpeningChanged(ProjectOpening(projectPath, stage = stage)))
        }

        report(ProjectOpeningStage.PREPARING_PROJECT)
        stopSession()
        var starting: ProjectSession? = null

        fun current() = _session.value?.takeIf { it === starting }
        val server =
            newProjectMcpServer(mcpPort) { name ->
                name !in settingsService.getCurrentSettings().tools.disabledMcpEntries &&
                    (
                        (name !in mcpDatabaseTools && name !in databaseContext) ||
                            current()?.databaseViewModel?.mcpDatabase?.visible(name) == true
                    )
            }
        mcpServer = server
        try {
            // Only a fully published session can serve requests, even if the server binds first.
            registerProjectTools(server, ::current)
            supervisorScope {
                val startup = async(Dispatchers.IO) { server.start() }
                settingsService.initialize(projectPath)
                val newSession =
                    withContext(Dispatchers.Default) {
                        // Retain ownership for cleanup even if cancellation wins the dispatch back to Main.
                        createProjectSession(projectPath, server).also { starting = it }
                    }
                newSession.initialize(::report, entry)
                report(ProjectOpeningStage.FINISHING)
                try {
                    startup.await()
                    server.endpoint?.let { endpoint ->
                        clientConfig = writeProjectMcpConfig(projectPath, endpoint, requireNotNull(server.authToken))
                    }
                } catch (failure: Exception) {
                    // CIO can cancel its own startup job when another application owns the port.
                    // Only cancellation of the project opening itself should prevent publication.
                    currentCoroutineContext().ensureActive()
                    val reason = generateSequence<Throwable>(failure) { it.cause }.last()
                    val message =
                        if (reason is BindException) {
                            "Port $mcpPort is busy. Retry on a free port in Settings > Tools."
                        } else {
                            reason.message
                        }
                    val title = if (server.running) "MCP client config unavailable" else "MCP integration unavailable"
                    notificationCenter.push(
                        Notification(
                            severity = NotificationSeverity.WARNING,
                            title = title,
                            message = message,
                            actions =
                                listOf(
                                    NotificationAction("MCP settings") {
                                        settingsViewModel.dispatch(SettingsIntent.ShowMcp)
                                    },
                                ),
                        ),
                    )
                }
                _session.value = newSession
                checkProjectMcp(newSession)
            }
            // The editor can render while the recent-project list is persisted.
            recordRecentProject(projectPath)
        } finally {
            if (_session.value == null) {
                withContext(NonCancellable) {
                    stopMcp()
                    starting?.shutdown(saveWorkspace = false)
                    settingsService.initialize(null)
                }
            }
        }
    }

    private fun endpointStatus(): String =
        when {
            _session.value == null -> "No project open"
            !mcpServer.running -> "Server unavailable"
            clientConfig == null -> "Listening at ${mcpServer.endpoint} · Private configuration unavailable"
            else -> "Listening at ${mcpServer.endpoint} · ${clientConfig?.path}"
        }

    private suspend fun retryMcp(restart: EmbeddedMcpServer? = null) {
        transitions.run {
            val session = _session.value ?: return@run
            val server = mcpServer
            if (restart != null && restart !== server) return@run
            dismissProjectMcpNotice()
            try {
                withContext(Dispatchers.IO) {
                    if (restart != null) {
                        server.stop()
                        val old = clientConfig
                        clientConfig = null
                        if (old != null && old.exists() && !old.delete()) {
                            notificationCenter.warning(title = "Could not remove previous MCP configuration")
                        }
                    }
                    if (!server.running) server.start(useAvailablePort = true)
                    val endpoint = server.endpoint ?: return@withContext
                    clientConfig =
                        writeProjectMcpConfig(session.projectPath, endpoint, requireNotNull(server.authToken))
                }
                checkProjectMcp(session)
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                notificationCenter.warning(title = "MCP retry failed", message = failure.message)
            }
        }
    }

    private fun dismissProjectMcpNotice() {
        projectMcpNotice?.let(notificationCenter::dismiss)
        projectMcpNotice = null
    }

    private suspend fun checkProjectMcp(session: ProjectSession) {
        val endpoint = mcpServer.endpoint ?: return
        if (clientConfig == null) return
        val notice =
            projectMcpSuggestion(session.projectPath, endpoint) { change ->
                appScope.launch { saveProjectMcp(session, endpoint, change) }
            }
        projectMcpNotice = notice?.let(notificationCenter::push)
    }

    private suspend fun saveProjectMcp(
        session: ProjectSession,
        endpoint: String,
        change: McpProjectChange,
    ) {
        transitions.run {
            fun active() = _session.value === session && mcpServer.endpoint == endpoint
            if (!active()) return@run
            try {
                session.applyProjectMcpChange(fileSystem, change, ::active)
                notificationCenter.success(
                    title = "Saved .mcp.json",
                    message =
                        if (change.stdio) {
                            "Reload your client from the project root. Keep the project open in JetaProg."
                        } else {
                            "Set JETA_TOKEN from the private mcp.json in Settings → Tools → MCP Servers, " +
                                "then reload your client."
                        },
                )
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                notificationCenter.warning(
                    title = "Could not save .mcp.json",
                    message = "Check for changes on disk, unsaved edits or missing write permissions.",
                )
            }
        }
    }

    private suspend fun stopSession() {
        val previous = _session.value
        _session.value = null
        stopMcp()
        previous?.shutdown()
    }

    private suspend fun stopMcp() {
        dismissProjectMcpNotice()
        mcpEdits?.clear()
        mcpEdits = null
        withContext(Dispatchers.IO) {
            // The project owns these handlers even when startup fails before the transport binds.
            // Stop accepting requests before releasing the callbacks that capture the session.
            with(mcpServer) {
                stop()
                tools.clear()
                resources.clear()
                prompts.list().forEach { prompts.unregister(it.name) }
            }
            clientConfig?.let { file ->
                if (!file.delete() && file.exists()) {
                    notificationCenter.warning(
                        title = "Could not remove expired MCP configuration",
                        message = file.path,
                    )
                }
            }
            clientConfig = null
        }
    }

    /**
     * Prompts for unsaved changes, then closes the project and returns to the Welcome Hub.
     */
    public suspend fun closeProject() {
        transitions.run { if (_session.value?.saveLibrary() != false) projectTransitions.closeProject() }
    }

    private suspend fun closeCurrentProject() {
        stopSession()
        // The closed project's settings no longer apply
        settingsService.initialize(null)
        welcomeViewModel.dispatch(WelcomeIntent.Refresh)
    }

    internal suspend fun editorForTransition(): EditorState? = _session.value?.editorViewModel?.stateForTransition()

    internal suspend fun requestExit(onExit: () -> Unit) {
        transitions.run { if (_session.value?.saveLibrary() != false) projectTransitions.requestExit(onExit) }
    }

    internal suspend fun reviewPendingProjectTransition() {
        transitions.run {
            projectTransitions.reviewPending {
                val editor = _session.value?.editorViewModel ?: return@reviewPending
                val tabs = editor.state.value.tabs
                val index =
                    tabs.indexOfFirst { it.needsRecovery }.takeIf { it >= 0 } ?: tabs.indexOfFirst { it.isDirty }
                if (index >= 0) editor.perform(EditorIntent.SwitchTab(index, requestFocus = true))
            }
        }
    }

    internal fun cancelPendingProjectTransition() {
        projectTransitions.cancelPending()
    }

    internal suspend fun discardPendingProjectTransition(
        confirmedFiles: List<RecoverySource>? = null,
    ): PendingProjectTransition? =
        transitions.run {
            val editor = _session.value?.editorViewModel
            if (editor?.canResolveTransition(discard = confirmedFiles) == false) return@run null
            projectTransitions.discardPending()
        }

    internal suspend fun saveAllAndResumePendingProjectTransition(
        requireClean: Boolean = false,
    ): PendingProjectTransition? =
        transitions.run {
            val editor = _session.value?.editorViewModel
            if (editor?.canResolveTransition(requireClean = requireClean) == false) return@run null
            projectTransitions.saveAllAndResumePending()
        }

    /**
     * Initializes the application.
     *
     * Launches into the Welcome Hub. Each project starts its own MCP server.
     */
    public suspend fun initialize() {
        // Seed custom shortcuts from the persisted settings and keep them in
        // sync when the settings change at runtime.
        keymapManager.applyFromSettings(settingsService.getCurrentSettings().keymap)
        appScope.launch {
            settingsService.settings.collect { settings -> keymapManager.applyFromSettings(settings.keymap) }
        }
    }

    private fun createProjectSession(
        projectPath: String,
        server: EmbeddedMcpServer,
    ): ProjectSession =
        ProjectSession(
            projectPath = projectPath,
            fileSystem = fileSystem,
            processExecutor = processExecutor,
            settingsService = settingsService,
            lintEngine = lintEngine,
            lintProviderRegistry = lintProviderRegistry,
            languageServerManager = languageServerManager,
            databaseProfileStore = databaseProfileStore,
            databaseCredentialStore = databaseCredentialStore,
            notificationCenter = notificationCenter,
            pluginDialogRequests = pluginDialogRequests,
            keymapManager = keymapManager,
            ideMcpEndpoint = {
                server.endpoint?.let { IdeMcpEndpoint(url = it, authToken = server.authToken) }
            },
            isCurrent = { _session.value === it && pendingProjectTransition.value == null },
            approveWorkspace = {
                gradleApprovals.confirm(
                    title = "Trust this project?",
                    message =
                        "Git, language tools and builds can run code from $projectPath. " +
                            "Stay restricted to edit without running those tools. Your choice is saved on this computer.",
                    allowLabel = "Trust",
                    denyLabel = "Stay restricted",
                )
            },
            approveDotNet = {
                gradleApprovals.confirm(
                    title = "Trust this .NET workspace?",
                    message =
                        "MSBuild and Roslyn can run code from $projectPath and imported projects. " +
                            "Allow evaluation and automatic refresh for this session only if you trust these files.",
                )
            },
            approveMaven = {
                gradleApprovals.confirm(
                    title = "Allow Maven for this project?",
                    message =
                        "Maven wrappers, plugins and extensions can execute code from $projectPath. " +
                            "Allow sync and builds for this session only if you trust this project.",
                )
            },
            approveGradle = {
                gradleApprovals.confirm(
                    title = "Allow Gradle for this project?",
                    message =
                        "Gradle can run code from $projectPath on your computer. " +
                            "Allow builds and sync for this session only if you trust this project. " +
                            "Deny to continue editing without Gradle.",
                )
            },
        )

    private fun registerProjectTools(
        server: EmbeddedMcpServer,
        currentSession: () -> ProjectSession?,
    ) {
        val edits =
            McpEditHistory(fileSystem, currentSession) { message ->
                notificationCenter.warning(title = "MCP edit history", message = message)
            }
        mcpEdits = edits
        val approve: suspend (McpSensitiveAction, String) -> Boolean = { action, description ->
            val session = currentSession()
            session != null && approveMcpAction(session, action, description) && currentSession() === session
        }
        val compact = { settingsService.getCurrentSettings().tools.compactMcp }
        registerDatabaseTools(server, { currentSession()?.databaseViewModel?.mcpDatabase }, compact, approve)
        registerIdeTools(
            editHistory = edits,
            server = server,
            fileSystem = fileSystem,
            currentSession = currentSession,
            compact = compact,
            requireReview = { it in settingsService.getCurrentSettings().tools.reviewMcpTools },
            onDestructiveTool = { message ->
                notificationCenter.info(title = "MCP agent action", message = message)
            },
            approve = approve,
        )
    }

    private suspend fun approveMcpAction(
        session: ProjectSession,
        action: McpSensitiveAction,
        description: String,
    ): Boolean =
        McpActionAuthorizer(
            permissions = { session.agentSessionViewModel.state.value.permissions },
            ask = { message -> mcpApprovals.confirm(title = "Allow MCP action?", message = message) },
            fullAccess = { session.agentSessionViewModel.state.value.effectiveFullAccess },
        ).allow(action, description)

    /**
     * Shuts down the application.
     */
    public suspend fun shutdown() {
        appScope.cancel()
        stopSession()
        cloneRepositoryViewModel.dispose()
        welcomeViewModel.dispose()
        newProjectViewModel.dispose()
        filePickerViewModel.dispose()
        settingsViewModel.dispose()
        databaseCredentialStore.dispose()
    }

    private suspend fun recordRecentProject(projectPath: String) {
        try {
            recentProjectsService.push(projectPath, System.currentTimeMillis())
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: IOException) {
            warnRecentProjectNotUpdated(exception)
        } catch (exception: RuntimeException) {
            warnRecentProjectNotUpdated(exception)
        }
    }

    private fun warnRecentProjectNotUpdated(exception: Exception) {
        notificationCenter.warning(
            title = "Recent projects were not updated",
            message = exception.message,
        )
    }
}

/** The project lifetime belongs to the application, independent of the requesting screen. */
internal class ProjectTransitionQueue(
    private val applicationScope: CoroutineScope,
) {
    private val mutex = Mutex()

    suspend fun <T> run(block: suspend () -> T): T = applicationScope.async { mutex.withLock { block() } }.await()
}

internal sealed interface PendingProjectTransition {
    public data class OpenProject(
        val projectPath: String,
    ) : PendingProjectTransition

    public data object CloseProject : PendingProjectTransition

    public data object Exit : PendingProjectTransition
}

/** Prefer the visible preview, then follow tab order for previews in other files. */
internal val EditorState.previewToReview: EditorTab?
    get() = activeTab?.takeIf { it.replacementPreview != null } ?: tabs.firstOrNull { it.replacementPreview != null }

internal class ProjectTransitionGuard(
    private val hasUnsavedChanges: suspend () -> Boolean,
    private val saveAll: suspend () -> Boolean,
    private val openProjectAction: suspend (String) -> Unit,
    private val closeProjectAction: suspend () -> Unit,
    private val reviewPreview: suspend () -> Boolean = { false },
    private val beforeClose: suspend () -> Boolean = { true },
) {
    private val _pending = MutableStateFlow<PendingProjectTransition?>(null)
    public val pending: StateFlow<PendingProjectTransition?> = _pending.asStateFlow()

    public suspend fun openProject(projectPath: String) {
        request(PendingProjectTransition.OpenProject(projectPath))
    }

    public suspend fun closeProject() {
        request(PendingProjectTransition.CloseProject)
    }

    public suspend fun requestExit(onExit: () -> Unit) {
        if (_pending.value != null) return
        if (hasUnsavedChanges()) {
            _pending.compareAndSet(null, PendingProjectTransition.Exit)
        } else if (beforeClose()) {
            onExit()
        }
    }

    public fun cancelPending() {
        _pending.value = null
    }

    suspend fun reviewPending(reviewUnsaved: suspend () -> Unit = {}) {
        if (takePending() != null && !reviewPreview()) reviewUnsaved()
    }

    public suspend fun discardPending(): PendingProjectTransition? = resolvePending(save = false)

    public suspend fun saveAllAndResumePending(): PendingProjectTransition? = resolvePending(save = true)

    private suspend fun resolvePending(save: Boolean): PendingProjectTransition? {
        val transition = takePending() ?: return null
        // A preview can arrive between displaying the ordinary prompt and handling its response.
        if (reviewPreview()) return null
        if (save && !saveAll()) return null
        return resume(transition)
    }

    private fun takePending(): PendingProjectTransition? {
        while (true) {
            val pending = _pending.value ?: return null
            if (_pending.compareAndSet(pending, null)) return pending
        }
    }

    private suspend fun request(transition: PendingProjectTransition) {
        if (_pending.value != null) return
        if (hasUnsavedChanges()) {
            _pending.compareAndSet(null, transition)
        } else {
            resume(transition)
        }
    }

    private suspend fun resume(transition: PendingProjectTransition): PendingProjectTransition? {
        if (!beforeClose()) return null
        return when (transition) {
            is PendingProjectTransition.OpenProject -> {
                openProjectAction(transition.projectPath)
                null
            }

            PendingProjectTransition.CloseProject -> {
                closeProjectAction()
                null
            }

            PendingProjectTransition.Exit -> {
                transition
            }
        }
    }
}

internal fun newProjectMcpServer(
    port: Int = SseConfig().port,
    allowed: (String) -> Boolean = { true },
): EmbeddedMcpServer =
    EmbeddedMcpServer(
        McpServerConfig(
            transports = TransportsConfig(sse = SseConfig(port = port)),
            security =
                SecurityConfig(
                    authenticationEnabled = true,
                    authToken = UUID.randomUUID().toString(),
                    rateLimiting = RateLimitingConfig(requestsPerMinute = 600),
                ),
        ),
        serverVersion = AppVersion.current,
        allowTool = allowed,
        allowResource = { contextEnabled(it, allowed) },
        allowPrompt = { contextEnabled(it, allowed) },
    )

/** Keep the generated client configuration entirely outside the user's checkout. */
internal suspend fun writeProjectMcpConfig(
    projectPath: String,
    endpoint: String,
    authToken: String,
): File {
    val file = projectUserData(projectPath).resolve("mcp.json")
    JvmFileSystem(privateStorage = true)
        .writeText(file.path, mcpClientConfigJson(endpoint, authToken))
        .getOrThrow()
    return file
}
