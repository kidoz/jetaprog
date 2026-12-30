package su.kidoz.jetaprog.app

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.adapter.EditorServiceBridge
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentCheckoutStore
import su.kidoz.jetaprog.app.agent.AgentChoice
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.GitAgentWorkspaceReviewSource
import su.kidoz.jetaprog.app.agent.GitAgentWorktreeLauncher
import su.kidoz.jetaprog.app.agent.GitHubPulls
import su.kidoz.jetaprog.app.agent.GitHubWorkspace
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.app.agent.scanAgentCatalog
import su.kidoz.jetaprog.app.build.DotNetIntent
import su.kidoz.jetaprog.app.build.DotNetSession
import su.kidoz.jetaprog.app.build.DotNetTools
import su.kidoz.jetaprog.app.build.MsBuildCompletion
import su.kidoz.jetaprog.app.build.WorkspaceBuildModelService
import su.kidoz.jetaprog.app.build.java.JavaLevels
import su.kidoz.jetaprog.app.build.java.SessionJavaLevels
import su.kidoz.jetaprog.app.build.java.agentContext
import su.kidoz.jetaprog.app.build.java.buildLevelFor
import su.kidoz.jetaprog.app.build.nuGetFeature
import su.kidoz.jetaprog.app.build.testExplorerFeature
import su.kidoz.jetaprog.app.command.CommandPaletteIntent
import su.kidoz.jetaprog.app.command.CommandPaletteViewModel
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseViewModel
import su.kidoz.jetaprog.app.database.SqlDatabaseCompletionProvider
import su.kidoz.jetaprog.app.dotnet.CSharpSmartCompletion
import su.kidoz.jetaprog.app.gradle.GradleImportCoordinator
import su.kidoz.jetaprog.app.gradle.GradleScriptAssistance
import su.kidoz.jetaprog.app.gradle.ProjectGradle
import su.kidoz.jetaprog.app.gradle.affectsGradleScripts
import su.kidoz.jetaprog.app.gradle.hasGradleBuild
import su.kidoz.jetaprog.app.gradle.isGradleScript
import su.kidoz.jetaprog.app.inspection.FileInspection
import su.kidoz.jetaprog.app.inspection.FileInspectionRunner
import su.kidoz.jetaprog.app.keymap.CommandActions
import su.kidoz.jetaprog.app.keymap.DoubleShiftGesture
import su.kidoz.jetaprog.app.keymap.IdeActions
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.ToolWindowActions
import su.kidoz.jetaprog.app.library.LibraryIntent
import su.kidoz.jetaprog.app.library.LibraryStore
import su.kidoz.jetaprog.app.library.LibraryViewModel
import su.kidoz.jetaprog.app.maven.ProjectMaven
import su.kidoz.jetaprog.app.mcp.McpApprovalRequests
import su.kidoz.jetaprog.app.mcp.McpConnections
import su.kidoz.jetaprog.app.navigation.DefaultNavigationService
import su.kidoz.jetaprog.app.navigation.DiskFileContentProvider
import su.kidoz.jetaprog.app.navigation.EmbeddedServerDocumentSync
import su.kidoz.jetaprog.app.navigation.IndexPower
import su.kidoz.jetaprog.app.navigation.IndexedSymbolLookup
import su.kidoz.jetaprog.app.navigation.IndexedSymbolSearch
import su.kidoz.jetaprog.app.navigation.KotlinIndexNavigationService
import su.kidoz.jetaprog.app.navigation.KotlinLinks
import su.kidoz.jetaprog.app.navigation.NavigationLinks
import su.kidoz.jetaprog.app.navigation.ProjectSearchIndex
import su.kidoz.jetaprog.app.navigation.ResidentIndex
import su.kidoz.jetaprog.app.navigation.ScriptCache
import su.kidoz.jetaprog.app.navigation.ScriptIndex
import su.kidoz.jetaprog.app.navigation.ScriptNavigationService
import su.kidoz.jetaprog.app.navigation.SessionIndex
import su.kidoz.jetaprog.app.navigation.WorkspaceSymbolIndexService
import su.kidoz.jetaprog.app.navigation.heapUnderPressure
import su.kidoz.jetaprog.app.navigation.monitorIndexPressure
import su.kidoz.jetaprog.app.navigation.pythonSyntax
import su.kidoz.jetaprog.app.navigation.webSyntax
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.notification.NotificationCenterBridge
import su.kidoz.jetaprog.app.plugin.ClangdServers
import su.kidoz.jetaprog.app.plugin.DotPrologActions
import su.kidoz.jetaprog.app.plugin.DotPrologServers
import su.kidoz.jetaprog.app.plugin.DotPrologSnippets
import su.kidoz.jetaprog.app.plugin.PYTHON_ID
import su.kidoz.jetaprog.app.plugin.PluginDialogRequests
import su.kidoz.jetaprog.app.plugin.ProjectFeatures
import su.kidoz.jetaprog.app.plugin.ProjectLanguageServers
import su.kidoz.jetaprog.app.plugin.ProjectPluginScan
import su.kidoz.jetaprog.app.plugin.ProjectPlugins
import su.kidoz.jetaprog.app.plugin.RustRoot
import su.kidoz.jetaprog.app.plugin.affectsPythonEnvironment
import su.kidoz.jetaprog.app.plugin.goServers
import su.kidoz.jetaprog.app.plugin.hasSpringConfiguration
import su.kidoz.jetaprog.app.plugin.javaScriptServers
import su.kidoz.jetaprog.app.plugin.javaServers
import su.kidoz.jetaprog.app.plugin.jvmProjectMarkers
import su.kidoz.jetaprog.app.plugin.kotlinServers
import su.kidoz.jetaprog.app.plugin.observeRoslynDocuments
import su.kidoz.jetaprog.app.plugin.pluginReports
import su.kidoz.jetaprog.app.plugin.rustServers
import su.kidoz.jetaprog.app.plugin.terraformServers
import su.kidoz.jetaprog.app.plugin.toCFamilyOptions
import su.kidoz.jetaprog.app.plugin.valaServers
import su.kidoz.jetaprog.app.project.ProjectFileActions
import su.kidoz.jetaprog.app.project.registerGitignoreCompletion
import su.kidoz.jetaprog.app.python.PythonAnalysisSettings
import su.kidoz.jetaprog.app.python.PythonAnalysisSettingsStore
import su.kidoz.jetaprog.app.python.PythonEnvInfo
import su.kidoz.jetaprog.app.python.PythonEnvironments
import su.kidoz.jetaprog.app.python.PythonIntent
import su.kidoz.jetaprog.app.python.PythonServers
import su.kidoz.jetaprog.app.python.PythonTools
import su.kidoz.jetaprog.app.python.PythonWorkbench
import su.kidoz.jetaprog.app.quickfix.KotlinQuickFixService
import su.kidoz.jetaprog.app.refactoring.KotlinRenameService
import su.kidoz.jetaprog.app.refactoring.RenameOutcome
import su.kidoz.jetaprog.app.refactoring.RenamePlan
import su.kidoz.jetaprog.app.refactoring.RenamePreparation
import su.kidoz.jetaprog.app.refactoring.UNSUPPORTED_RENAME_MESSAGE
import su.kidoz.jetaprog.app.refactoring.prepareCSharpRename
import su.kidoz.jetaprog.app.remote.PortForwards
import su.kidoz.jetaprog.app.remote.RemoteChat
import su.kidoz.jetaprog.app.remote.SshEndpoint
import su.kidoz.jetaprog.app.remote.WatchProject
import su.kidoz.jetaprog.app.tooling.NativeBuildDiagnosticsPublisher
import su.kidoz.jetaprog.app.ui.agent.MentionMatch
import su.kidoz.jetaprog.app.ui.agent.isCheckInput
import su.kidoz.jetaprog.app.ui.debug.DebugUiState
import su.kidoz.jetaprog.app.ui.editor.evaluationSelection
import su.kidoz.jetaprog.app.ui.navigation.NavigationIntent
import su.kidoz.jetaprog.app.ui.navigation.NavigationViewModel
import su.kidoz.jetaprog.app.ui.navigation.SearchMode
import su.kidoz.jetaprog.app.ui.navigation.handleNavigationKeyEvent
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpeningStage
import su.kidoz.jetaprog.app.viewmodel.AgentAttentionTracker
import su.kidoz.jetaprog.app.viewmodel.AgentSessionHost
import su.kidoz.jetaprog.app.viewmodel.AgentSessionViewModel
import su.kidoz.jetaprog.app.viewmodel.ConfigurationViewModel
import su.kidoz.jetaprog.app.viewmodel.DebugViewModel
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.GradleViewModel
import su.kidoz.jetaprog.app.viewmodel.IdeMcpEndpoint
import su.kidoz.jetaprog.app.viewmodel.MercurialViewModel
import su.kidoz.jetaprog.app.viewmodel.ParallelAgents
import su.kidoz.jetaprog.app.viewmodel.ParallelWorkspaceStore
import su.kidoz.jetaprog.app.viewmodel.RepositorySetupViewModel
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import su.kidoz.jetaprog.app.viewmodel.TextSearchViewModel
import su.kidoz.jetaprog.app.viewmodel.VcsWorkspace
import su.kidoz.jetaprog.app.viewmodel.attentionSessions
import su.kidoz.jetaprog.app.viewmodel.debuggerFeature
import su.kidoz.jetaprog.app.viewmodel.editorSnippet
import su.kidoz.jetaprog.app.viewmodel.repositoryRelativePath
import su.kidoz.jetaprog.build.cargo.CargoMetadata
import su.kidoz.jetaprog.build.dotnet.DotNetTestDebugger
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.execution.JvmGradleExecutionService
import su.kidoz.jetaprog.build.gradle.importer.GradleClasspathResolver
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.completion.CompletionStatistics
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationManager
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.DeploymentSource
import su.kidoz.jetaprog.configuration.JavaBuildTool
import su.kidoz.jetaprog.configuration.JvmConfigurationStorage
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.configuration.discovery.ConfigurationDiscovery
import su.kidoz.jetaprog.configuration.discovery.NativeDiscoverySettings
import su.kidoz.jetaprog.configuration.discovery.NativeTargetCatalog
import su.kidoz.jetaprog.configuration.discovery.ProjectDetector
import su.kidoz.jetaprog.configuration.discovery.configurations
import su.kidoz.jetaprog.configuration.execution.ExecutionOrchestrator
import su.kidoz.jetaprog.configuration.execution.NativeBuildToolPaths
import su.kidoz.jetaprog.configuration.tomcatDeployments
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.NativeDebugOptions
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.navigation.NavigationHistory
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.navigation.index.InMemorySymbolIndex
import su.kidoz.jetaprog.editor.navigation.index.IndexedNavigationService
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractorRegistry
import su.kidoz.jetaprog.editor.navigation.index.SymbolIndexer
import su.kidoz.jetaprog.editor.navigation.index.csharpSymbols
import su.kidoz.jetaprog.editor.navigation.index.goSymbols
import su.kidoz.jetaprog.editor.navigation.index.javaSymbols
import su.kidoz.jetaprog.editor.navigation.index.prologSymbols
import su.kidoz.jetaprog.editor.navigation.index.rustSymbols
import su.kidoz.jetaprog.editor.navigation.index.sqlSymbols
import su.kidoz.jetaprog.editor.quickfix.AutoImportProvider
import su.kidoz.jetaprog.editor.quickfix.QuickFixProvider
import su.kidoz.jetaprog.editor.search.ProjectTextSearcher
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.LineChangeMarker
import su.kidoz.jetaprog.lint.JvmLintConfigurationStorage
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.provider.LintProviderRegistry
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.lsp.server.DefaultServerRegistry
import su.kidoz.jetaprog.lsp.server.EmbeddedServerConfig
import su.kidoz.jetaprog.lsp.server.EmbeddedServerRegistry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.platform.filesystem.isCanonicalPathInside
import su.kidoz.jetaprog.platform.filesystem.watchProject
import su.kidoz.jetaprog.platform.process.CommandResolver
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.cfamily.CFamilyProject
import su.kidoz.jetaprog.plugins.cfamily.CPlugin
import su.kidoz.jetaprog.plugins.cfamily.CppPlugin
import su.kidoz.jetaprog.plugins.cmake.CMakePlugin
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.dotnet.ef.EntityFrameworkPlugin
import su.kidoz.jetaprog.plugins.dotnet.prolog.DotPrologPlugin
import su.kidoz.jetaprog.plugins.go.GoPlugin
import su.kidoz.jetaprog.plugins.go.GoRoots
import su.kidoz.jetaprog.plugins.infrastructure.TerraformPlugin
import su.kidoz.jetaprog.plugins.infrastructure.manifestCompletion
import su.kidoz.jetaprog.plugins.java.JavaPlugin
import su.kidoz.jetaprog.plugins.java.spring.SpringPlugin
import su.kidoz.jetaprog.plugins.javascript.JavaScriptProjects
import su.kidoz.jetaprog.plugins.javascript.JavaScriptTypeScriptPlugin
import su.kidoz.jetaprog.plugins.just.JustPlugin
import su.kidoz.jetaprog.plugins.just.justSymbols
import su.kidoz.jetaprog.plugins.kotlin.KotlinPlugin
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbolIndex
import su.kidoz.jetaprog.plugins.kotlin.analysis.LazyKotlinSemanticAnalyzer
import su.kidoz.jetaprog.plugins.kotlin.mpp.KotlinMultiplatformPlugin
import su.kidoz.jetaprog.plugins.kotlin.server.KotlinEmbeddedServer
import su.kidoz.jetaprog.plugins.meson.MesonPlugin
import su.kidoz.jetaprog.plugins.python.PyprojectPlugin
import su.kidoz.jetaprog.plugins.python.PythonPlugin
import su.kidoz.jetaprog.plugins.runtime.activation.ActivationEventServiceImpl
import su.kidoz.jetaprog.plugins.runtime.activation.ContributionRegistryImpl
import su.kidoz.jetaprog.plugins.runtime.activation.LazyPluginActivator
import su.kidoz.jetaprog.plugins.runtime.activation.PluginActivator
import su.kidoz.jetaprog.plugins.runtime.context.ServiceContainer
import su.kidoz.jetaprog.plugins.runtime.manager.BundledPlugin
import su.kidoz.jetaprog.plugins.runtime.manager.JvmPluginManager
import su.kidoz.jetaprog.plugins.runtime.services.CommandServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.EditorServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.LanguageServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.LintServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.NotificationServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.SettingsAccessServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.StorageServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.TerminalServiceImpl
import su.kidoz.jetaprog.plugins.runtime.services.WorkspaceServiceImpl
import su.kidoz.jetaprog.plugins.rust.RustPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import su.kidoz.jetaprog.plugins.support.toLspTextEdit
import su.kidoz.jetaprog.plugins.vala.ValaPlugin
import su.kidoz.jetaprog.project.service.JvmFileOperations
import su.kidoz.jetaprog.project.service.ProjectDirectoryService
import su.kidoz.jetaprog.project.state.CompletionUsageEntry
import su.kidoz.jetaprog.project.state.CursorState
import su.kidoz.jetaprog.project.state.PanelLayout
import su.kidoz.jetaprog.project.state.TabState
import su.kidoz.jetaprog.project.state.WorkspaceState
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.ideHomeDirectory
import su.kidoz.jetaprog.vcs.GitLineChangeType
import su.kidoz.jetaprog.vcs.MercurialService
import su.kidoz.jetaprog.vcs.RepositoryInitializer
import su.kidoz.jetaprog.vcs.VcsSystem
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Encapsulates all project-scoped services for a single open project.
 *
 * When the user switches projects, the current session is shut down and a new one is created.
 * This ensures all services see the correct project path and no stale state leaks between projects.
 *
 * @param projectPath The root path of the open project.
 * @param fileSystem Global file system instance.
 * @param processExecutor Global process executor instance.
 * @param settingsService Global settings service instance.
 * @param lintEngine Global lint engine instance.
 * @param lintProviderRegistry Global lint provider registry instance.
 * @param languageServerManager Global language server manager instance.
 * @param databaseProfileStore Global password-free database profile persistence.
 * @param databaseCredentialStore Process-only database credential storage.
 * @param ideMcpEndpoint Supplies the session's embedded MCP endpoint for the agent.
 * @param approveGradle Asks the user before the first Gradle operation in this session.
 */
public class ProjectSession(
    public val projectPath: String,
    private val fileSystem: FileSystem,
    private val processExecutor: ProcessExecutor,
    private val settingsService: SettingsService,
    private val lintEngine: DefaultLintEngine,
    private val lintProviderRegistry: LintProviderRegistry,
    private val languageServerManager: LanguageServerManager,
    databaseProfileStore: DatabaseProfileStore,
    databaseCredentialStore: SessionDatabaseCredentialStore,
    /** Process-wide toast hub the plugin notification service renders into. */
    private val notificationCenter: NotificationCenter,
    /** Host for the plugin API's modal requests (input box, quick pick). */
    private val pluginDialogRequests: PluginDialogRequests,
    /** Application-wide keymap honoring user shortcut overrides. */
    private val keymapManager: KeymapManager,
    private val ideMcpEndpoint: () -> IdeMcpEndpoint? = { null },
    private val isCurrent: (ProjectSession) -> Boolean = { true },
    approveWorkspace: suspend () -> Boolean = { false },
    approveDotNet: suspend () -> Boolean = { false },
    approveGradle: suspend () -> Boolean = { false },
    approveMaven: suspend () -> Boolean = { false },
) : Disposable {
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal val workspaceTrust = WorkspaceTrust(projectPath, approveWorkspace)
    private val processes = ProjectProcesses(processExecutor, workspaceTrust)
    internal val launchConfirmation = McpApprovalRequests()

    private suspend fun saveBeforeLaunch(): Boolean =
        workspaceTrust.allow() &&
            editorViewModel.saveBeforeLaunch {
                launchConfirmation.confirm(
                    title = "Save modified files?",
                    allowLabel = "Save and Continue",
                    message = "Auto-Save is off. Save all modified project files before continuing?",
                )
            }

    private val libraryDelegate =
        lazy {
            val userData = projectUserData(projectPath)
            LibraryViewModel(
                LibraryStore(
                    File(projectPath),
                    userData.resolve("library"),
                    userData.parentFile.parentFile.resolve("library"),
                ),
            )
        }
    internal val library by libraryDelegate

    internal suspend fun saveLibrary(): Boolean {
        if (!libraryDelegate.isInitialized()) return true
        if (!library.perform(LibraryIntent.Save).dirty) return true
        notificationCenter.warning(
            title = "Unsaved changes in Scratches & Notes",
            message = "Return to Scratches & Notes to retry the save or copy the text.",
        )
        return false
    }

    internal suspend fun reviewTrust() {
        if (workspaceTrust.allow(reconsider = true)) {
            gitViewModel.refresh()
            configurationViewModel.dispatch(ConfigurationIntent.RefreshPython)
            tools.value?.dispatch(PythonIntent.Refresh)
            editorViewModel.relintActiveDocument()
        }
    }

    private val gradleScripts =
        GradleScriptAssistance(projectPath) { path ->
            openDocumentContent(path) ?: fileSystem.readText(path).getOrNull()
        }

    internal val gradle =
        ProjectGradle(sessionScope, projectPath, fileSystem, {
            workspaceTrust.allow() && approveGradle()
        }, ::saveBeforeLaunch) {
            JvmGradleExecutionService(processes, ::openFilePaths)
        }
    internal val maven =
        ProjectMaven(
            sessionScope,
            projectPath,
            processes,
            { workspaceTrust.allow() && approveMaven() },
            ::refreshMaven,
            saveBeforeBuild = ::saveBeforeLaunch,
            edited = { editorViewModel.dispatch(EditorIntent.ReloadFile(it)) },
            dirty = { file ->
                editorViewModel.state.value.tabs.any {
                    (it.isDirty || it.replacementPreview != null) && File(it.uri.value.filePath()).canonicalFile == file
                }
            },
        )
    private val dotNetLocator = DotNetTools()
    private val dotNetTools = { dotNetLocator.resolve(settingsService.getCurrentSettings().languages.dotNet) }
    private val nativeBuildDiagnostics by lazy {
        NativeBuildDiagnosticsPublisher(sessionScope) { languageRegistry }
    }
    private val nativeBuildTools = {
        val buildSystems = settingsService.getCurrentSettings().tools.buildSystems
        NativeBuildToolPaths(
            buildSystems.cmake.executable.ifBlank { "cmake" },
            buildSystems.meson.executable.ifBlank { "meson" },
        )
    }
    internal val executionOrchestrator =
        ExecutionOrchestrator(
            processExecutor = processes,
            scope = sessionScope,
            dotNetTools = dotNetTools,
            buildTools = nativeBuildTools,
            onBuildDiagnostic = { diagnostic ->
                nativeBuildDiagnostics.report(
                    diagnostic.filePath,
                    diagnostic.line,
                    diagnostic.column,
                    diagnostic.severity,
                    diagnostic.message,
                )
            },
            onBuildStart = { nativeBuildDiagnostics.clearAll() },
        )
    private val databaseExecutionService = JvmDatabaseExecutionService()

    /**
     * The persisted layout of the IDE around the project — left panel width,
     * visible sidebar item, and the active bottom tab. The UI reads the
     * initial values and writes changes back; [saveWorkspaceState] persists
     * the latest snapshot.
     */
    public val panelLayout: MutableStateFlow<PanelLayout> = MutableStateFlow(PanelLayout())

    /**
     * Expanded directories of the project tree, mirrored from the panel so
     * they survive a restart.
     */
    public val treeExpansion: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet())

    /** Database connections, schema metadata, and query execution for this project session. */
    public val databaseViewModel: DatabaseViewModel =
        DatabaseViewModel(
            profileStore = databaseProfileStore,
            credentialStore = databaseCredentialStore,
            executionService = databaseExecutionService,
            auditDirectory = projectUserData(projectPath).resolve("database-audit"),
            sharingDirectory = projectUserData(projectPath).resolve("database-sharing"),
            migrationRoot = File(projectPath),
            migrationTrusted = { workspaceTrust.trusted },
            confirmUnverified = { profile ->
                launchConfirmation.confirm(
                    title = "Send a password without verified TLS?",
                    message =
                        "The server at ${profile.host}:${profile.port} may receive your password without " +
                            "encryption or identity verification. Choose Verify Full to verify the server.",
                    allowLabel = "Connect once",
                    denyLabel = "Cancel",
                )
            },
        )

    internal suspend fun beforeDatabaseClose(targets: Set<String>? = null): Boolean =
        databaseViewModel.beforeClose(targets) { message ->
            launchConfirmation.confirm("End manual transaction?", message, "Roll back and close", "Cancel")
        }

    // ========================================================================
    // LSP
    // ========================================================================

    private val embeddedServerConfig: EmbeddedServerConfig =
        EmbeddedServerConfig(
            rootUri = fileUri(projectPath),
            workspaceFolders = listOf(fileUri(projectPath)),
        )

    /**
     * The embedded server registry for in-process language servers.
     */
    public val embeddedServerRegistry: EmbeddedServerRegistry =
        DefaultServerRegistry(embeddedServerConfig)

    // ========================================================================
    // Navigation
    // ========================================================================

    internal val searchIndex = ProjectSearchIndex(fileSystem, projectPath)

    /**
     * Local Kotlin symbol index powering Go to Class/Symbol, file structure and
     * declaration navigation until a real language server is registered.
     */
    private val kotlinFilesPresent = MutableStateFlow(false)
    private val kotlinSymbols: Lazy<KotlinSymbolIndex> =
        lazy { KotlinSymbolIndex(fileSystem, ::prepareKotlinRead, kotlinFilesPresent, ::retryKotlinRead) }
    private val kotlinSymbolIndex by kotlinSymbols
    internal val currentKotlinSymbolIndex: KotlinSymbolIndex?
        get() = if (kotlinSymbols.isInitialized()) kotlinSymbols.value else null

    private val indexPower = IndexPower()
    internal val kotlinIndex =
        SessionIndex(
            sessionScope,
            scan = { kotlinSymbolIndex.indexDirectory(projectPath, publish = it) },
            clearIfIdle = { currentKotlinSymbolIndex?.clearIfIdle() == true },
            externalFiles = kotlinFilesPresent,
            foregroundBusy = ::foregroundBusy,
            onBattery = indexPower::onBattery,
            recoverDirectory = { kotlinSymbolIndex.indexDirectory(projectPath, it) },
            dirtyFiles = { dirtySources(::isKotlinSource) },
            indexLive = { path, text -> if (indexableFile(path)) kotlinSymbolIndex.indexFile(path, text) },
            update = { path ->
                if (indexableFile(path)) kotlinSymbolIndex.indexFile(path) else kotlinSymbolIndex.removeFile(path)
            },
        )

    private fun retryKotlinRead(path: String): Unit = kotlinIndex.retryOnRead(path)

    private fun retryWorkspaceRead(path: String): Unit = workspaceIndex.retryOnRead(path)

    private suspend fun prepareKotlinRead(path: String?) {
        if (path == null) {
            if (projectPlugins.features.value.kotlin || kotlinIndex.started) kotlinIndex.prepare(null)
        } else if (isKotlinSource(path)) {
            kotlinIndex.prepare(path)
        }
    }

    private fun isKotlinSource(path: String): Boolean = path.endsWith(".kt") || path.endsWith(".kts")

    private suspend fun indexableFile(path: String): Boolean {
        if (WorkspaceSymbolIndexService.isExcluded(projectPath, path)) return false
        val root = fileSystem.canonicalize(projectPath).getOrNull() ?: return false
        val file = fileSystem.canonicalize(path).getOrNull() ?: return false
        return isCanonicalPathInside(root, file) && fileSystem.isFile(file)
    }

    // Navigation, rename, plugin providers and the embedded server share one project-owned analyzer.
    private val kotlinSemanticAnalyzer = LazyKotlinSemanticAnalyzer(::kotlinClasspath)
    internal val kotlinAnalyzerInitialized: Boolean get() = kotlinSemanticAnalyzer.isInitialized

    /**
     * Generic workspace symbol index for languages that have a symbol extractor but no
     * dedicated analyzer, so Go to Class/Symbol and definition fallback work without LSP.
     */
    private val workspaceSymbolIndex =
        InMemorySymbolIndex(
            prepareRead = ::prepareWorkspaceRead,
            // The index stores plain paths while tabs expose file:// URIs; compare like with like.
            openFilesProvider = { openFilePaths().toSet() },
            activeFileProvider = {
                editorViewModel.state.value.activeTab
                    ?.takeIf { it.library == null }
                    ?.uri
                    ?.value
                    ?.filePath()
            },
        )

    private val workspaceExtractors =
        SymbolExtractorRegistry().apply {
            // Kotlin uses its own symbol index.
            register(javaSymbols)
            register(webSyntax)
            register(pythonSyntax)
            register(goSymbols)
            register(rustSymbols)
            register(csharpSymbols)
            register(sqlSymbols)
            register(prologSymbols)
            register(justSymbols)
        }
    internal val initializedWorkspaceExtractors: Set<String> get() = workspaceExtractors.getInitializedLanguages()

    private suspend fun pauseIndexWrite() {
        while (foregroundBusy()) delay(100)
        if (indexPower.onBattery() || heapUnderPressure(75)) delay(20)
    }

    private val navigationLinks =
        NavigationLinks(sessionScope, { projectUserData(projectPath).resolve("navigation-v3.bin") }, ::pauseIndexWrite)
    private val scripts =
        ScriptIndex(
            sessionScope,
            ScriptCache { projectUserData(projectPath).resolve("syntax-v5.zip") },
            navigationLinks,
            ::pauseIndexWrite,
        )
    internal val indexingActivity = scripts.progress.asStateFlow()
    private val workspaceSymbolIndexer = SymbolIndexer(workspaceSymbolIndex, workspaceExtractors)
    private val workspaceSymbolIndexService =
        WorkspaceSymbolIndexService(workspaceSymbolIndexer, fileSystem, ::retryWorkspaceRead).also {
            it.scripts = scripts
        }
    internal val workspaceIndex =
        SessionIndex(
            sessionScope,
            scan = { publish ->
                scripts.scanning(true)
                var success = false
                try {
                    workspaceSymbolIndexService.indexWorkspace(projectPath, publish = publish)
                    success = true
                } finally {
                    scripts.scanning(false, success)
                }
            },
            clearIfIdle = ::clearWorkspaceIndexIfIdle,
            foregroundBusy = ::foregroundBusy,
            onBattery = indexPower::onBattery,
            recoverDirectory = { workspaceSymbolIndexService.indexWorkspace(projectPath, it) },
            dirtyFiles = { dirtySources(workspaceSymbolIndexer::canIndex) },
            indexLive = { path, text -> if (indexableFile(path)) workspaceSymbolIndexService.indexFile(path, text) },
            update = { path ->
                if (indexableFile(path)) {
                    workspaceSymbolIndexService.indexFile(path)
                } else {
                    workspaceSymbolIndexService.remove(path)
                }
            },
        )

    private fun clearWorkspaceIndexIfIdle(): Boolean {
        if (!workspaceSymbolIndex.clearIfIdle()) return false
        scripts.clear()
        workspaceExtractors.releaseExtractors()
        return true
    }

    private fun openFilePaths(): List<String> =
        editorViewModel.state.value.tabs.mapNotNull { tab ->
            tab.uri.value
                .takeIf { it.startsWith("file:") }
                ?.filePath()
        }

    private fun dirtySources(accept: (String) -> Boolean): Map<String, String> =
        buildMap {
            for (tab in editorViewModel.state.value.tabs) {
                if (!tab.isDirty) continue
                val path = tab.uri.value.filePath()
                if (accept(path)) openDocumentContent(path)?.let { put(path, it) }
            }
        }

    private suspend fun usageFiles(scope: SearchScope): List<String> =
        withContext(Dispatchers.IO) {
            val paths =
                when (scope) {
                    SearchScope.FILE -> {
                        listOfNotNull(
                            editorViewModel.state.value.activeTab
                                ?.takeIf { it.library == null }
                                ?.uri
                                ?.value
                                ?.filePath(),
                        )
                    }

                    SearchScope.OPEN_FILES -> {
                        openFilePaths()
                    }

                    else -> {
                        searchIndex.files().map { it.path }
                    }
                }
            paths.filter { path ->
                workspaceSymbolIndexer.canIndex(path) &&
                    !WorkspaceSymbolIndexService.isExcluded(projectPath, path) &&
                    File(path).length() <= WorkspaceSymbolIndexService.MAX_INDEXED_FILE_BYTES
            }
        }

    private suspend fun prepareWorkspaceRead(path: String?) {
        if (path == null || workspaceSymbolIndexer.canIndex(path)) workspaceIndex.prepare(path)
    }

    private val indexedSymbolSearch =
        IndexedSymbolSearch(workspaceSymbolIndex) {
            if (projectPlugins.features.value.kotlin) kotlinSymbolIndex else currentKotlinSymbolIndex
        }

    /**
     * Looks up [query] in the symbol indexes Go to Symbol already fills.
     *
     * @param limit Maximum number of matches.
     */
    public suspend fun searchIndexedSymbols(
        query: String,
        limit: Int,
    ): List<IndexedSymbolLookup> = indexedSymbolSearch.search(query, limit)

    /**
     * Runs registered inspections on one file.
     *
     * Honors the project lint configuration. Does not apply fixes.
     */
    public suspend fun inspectFile(
        absolutePath: String,
        content: String,
        languageId: String,
    ): FileInspection = FileInspectionRunner(lintService).inspect(absolutePath, content, languageId)

    /**
     * One back stack for the whole navigation service chain. Each layer used to own
     * its own history, so recent files seeded into the innermost one were never
     * served by the outermost, which is the one the UI talks to.
     */
    private val navigationHistory = NavigationHistory()

    // Find Usages and rename share the searcher. Each scan keeps its own matches and limits.
    private val kotlinProjectSearch = lazy { ProjectTextSearcher(fileSystem, index = searchIndex.text) }
    internal val kotlinSearchInitialized: Boolean get() = kotlinProjectSearch.isInitialized()

    /** One acceptance history for every editor in the project, saved with the workspace. */
    private val completionStatistics = CompletionStatistics()

    /**
     * The navigation service for code navigation features.
     *
     * Layering, most authoritative first: embedded servers and the language registry
     * (native providers + external LSP), the Kotlin index, then the generic workspace
     * symbol index as the LSP-free fallback for other languages.
     */
    private val providerNavigation =
        KotlinIndexNavigationService(
            delegate =
                DefaultNavigationService(
                    lspClient = null,
                    fileSystem = fileSystem,
                    embeddedServerRegistry = embeddedServerRegistry,
                    workspacePath = projectPath,
                    projectFiles = searchIndex::files,
                    // Lazy: the registry (and its LSP servers) spins up after navigation is built
                    languageRegistryProvider = { languageRegistry },
                    history = navigationHistory,
                    liveContent = ::openDocumentContent,
                    csharpDecompileFallback = { filePath, position -> decompileCSharpAt(filePath, position) },
                ),
            symbols = kotlinSymbols,
            fileSystem = fileSystem,
            workspacePath = projectPath,
            projectSearch = kotlinProjectSearch,
            semanticAnalyzer = kotlinSemanticAnalyzer,
            liveContent = ::openDocumentContent,
            openPaths = ::openFilePaths,
            links = KotlinLinks(navigationLinks, ::kotlinClasspath),
        )

    private val indexedNavigation =
        IndexedNavigationService(
            symbolIndex = workspaceSymbolIndex,
            lspDelegate = providerNavigation,
            history = navigationHistory,
            fileContentProvider =
                DiskFileContentProvider(
                    liveContent = ::openDocumentContent,
                    projectRoot = File(projectPath),
                ),
            usageFiles = ::usageFiles,
        )

    public val navigationService: NavigationService =
        ScriptNavigationService(
            indexedNavigation,
            providerNavigation,
            ::scriptGraph,
            ::indexableFile,
            ::openFilePaths,
            DiskFileContentProvider(File(projectPath), ::openDocumentContent),
        )

    private suspend fun scriptGraph(path: String?): su.kidoz.jetaprog.app.navigation.ScriptGraph {
        workspaceIndex.prepare(path)
        navigationLinks.prepare()
        return scripts.snapshot(projectPath)
    }

    /** The editor's current text for [path] when it is open, so navigation sees unsaved edits. */
    private fun openDocumentContent(path: String): String? = editorViewModel.openDocumentContent(path)

    /**
     * The navigation view model.
     */
    public val navigationViewModel: NavigationViewModel = NavigationViewModel(navigationService)

    private val palette = MutableStateFlow<CommandPaletteViewModel?>(null)

    /** Observing the palette must not create it on startup or on an unrelated key press. */
    internal val currentCommandPalette = palette.asStateFlow()

    /** The first request creates the palette. Later requests reuse it and refresh its commands. */
    public val commandPaletteViewModel: CommandPaletteViewModel by lazy {
        CommandPaletteViewModel(
            listCommandIds = { commandService.getCommands() },
            listManifests = {
                pluginManager.manifests
            },
            executeCommand = { id -> commandService.executeCommand(id) },
        ).also { palette.value = it }
    }

    // ========================================================================
    // Refactoring
    // ========================================================================

    private val kotlinQuickFixes = lazy { KotlinQuickFixService(kotlinSymbolIndex) }

    /** Inspect the shared service without activating it. */
    internal val currentKotlinQuickFixes: KotlinQuickFixService?
        get() = if (kotlinQuickFixes.isInitialized()) kotlinQuickFixes.value else null

    private fun kotlinQuickFixesFor(path: String): KotlinQuickFixService? =
        if (isKotlinSource(path)) kotlinQuickFixes.value else null

    /** Create/rename/delete operations offered by the project tree. */
    public val projectFileActions: ProjectFileActions = ProjectFileActions(fileSystem)

    private val renameDelegate =
        lazy {
            KotlinRenameService(
                fileSystem = fileSystem,
                symbolIndex = kotlinSymbolIndex,
                semanticAnalyzer = kotlinSemanticAnalyzer,
                workspacePath = projectPath,
                projectSearch = kotlinProjectSearch,
                refresh = { path ->
                    searchIndex.invalidate(path, membershipChanged = false)
                    kotlinIndex.refresh(path)
                },
            )
        }
    internal val renameService: KotlinRenameService by renameDelegate
    internal val kotlinRenameInitialized: Boolean get() = renameDelegate.isInitialized()

    private var renameJob: Job? = null
    private val _renamePlan = MutableStateFlow<RenamePlan?>(null)

    /** The pending rename, shown in the rename dialog; null when no rename is in progress. */
    public val renamePlan: StateFlow<RenamePlan?> = _renamePlan.asStateFlow()

    private val _renameMessages = Channel<String>(Channel.BUFFERED)

    /** User-facing rename outcomes, surfaced as notifications by the UI layer. */
    public val renameMessages: Flow<String> = _renameMessages.receiveAsFlow()

    /**
     * Prepares a rename for the symbol under the caret, opening the dialog on
     * success and reporting why not otherwise.
     */
    public fun startRename() {
        if (_renamePlan.value != null || renameJob?.isActive == true) return
        renameJob =
            sessionScope.launch(Dispatchers.Main) {
                val state = editorViewModel.renameSource() ?: return@launch
                val path = state.activeDocumentUri?.value?.filePath()
                if (path == null) {
                    notify("Open a file to rename a symbol in it.")
                    return@launch
                }
                val preparation =
                    withContext(Dispatchers.Default) {
                        if (path.endsWith(".cs", ignoreCase = true)) {
                            prepareCSharpRename(
                                languageRegistry,
                                fileSystem,
                                projectPath,
                                path,
                                state.cursor.position,
                                state.content,
                            )
                        } else if (isKotlinSource(path)) {
                            renameService.prepare(path, state.cursor.position, state.content)
                        } else {
                            RenamePreparation.Unavailable(UNSUPPORTED_RENAME_MESSAGE)
                        }
                    }
                when (preparation) {
                    is RenamePreparation.Ready -> {
                        if (editorViewModel.canShowRename(preparation.plan)) _renamePlan.value = preparation.plan
                    }

                    is RenamePreparation.Unavailable -> {
                        notify(preparation.reason)
                    }
                }
            }
    }

    /** Applies the pending rename, rewriting every affected file. */
    public fun applyRename(newName: String) {
        val plan = _renamePlan.value ?: return
        if (renameJob?.isActive == true) return
        // Keep the dialog over the source until the disk writes and buffer updates have finished.
        renameJob =
            sessionScope.launch(Dispatchers.Main) {
                val outcome =
                    try {
                        if (plan.serverRename != null) {
                            editorViewModel.applyServerRename(plan, newName)
                            null
                        } else {
                            editorViewModel.applyRename(plan) { renameService.apply(plan, newName) }
                        }
                    } finally {
                        _renamePlan.value = null
                    } ?: return@launch
                when (outcome) {
                    is RenameOutcome.Applied -> {
                        val count = outcome.occurrencesReplaced
                        notify("Renamed $count occurrences in ${outcome.filesChanged} files.")
                    }

                    is RenameOutcome.Failed -> {
                        notify(outcome.reason)
                    }
                }
            }
    }

    /** Dismisses the rename dialog before the rewrite starts. */
    public fun cancelRename() {
        if (renameJob?.isActive != true) _renamePlan.value = null
    }

    /** Close tabs below a path deleted or renamed from the project tree. */
    public fun closeTabFor(path: String) {
        editorViewModel.closeTabsForRemovedPath(path)
    }

    private suspend fun notify(message: String) {
        _renameMessages.send(message)
    }

    // ========================================================================
    // Language
    // ========================================================================

    /**
     * The language registry for language features.
     */
    public val languageRegistry: LanguageRegistry by lazy {
        LanguageRegistry(languageServerManager, settingsService)
    }

    // ========================================================================
    // Plugin infrastructure
    // ========================================================================

    private val workspaceService: WorkspaceServiceImpl by lazy {
        WorkspaceServiceImpl(fileSystem, projectPath, SettingsAccessServiceImpl(settingsService))
    }

    private val activationEventService: ActivationEventServiceImpl by lazy {
        ActivationEventServiceImpl(workspaceService)
    }

    internal val commandService: CommandServiceImpl by lazy {
        CommandServiceImpl(activationEventService)
    }

    private val contributionRegistry: ContributionRegistryImpl by lazy {
        ContributionRegistryImpl(commandService)
    }

    private val lintService: LintServiceImpl by lazy {
        LintServiceImpl(lintEngine, lintProviderRegistry)
    }

    private val editorServiceBridge: EditorServiceBridge by lazy {
        EditorServiceBridge(editorViewModel)
    }

    private val editorService: EditorServiceImpl by lazy {
        EditorServiceImpl(
            openDocumentHandler = { uri, options -> editorServiceBridge.openDocument(uri, options) },
            showDocumentHandler = { document, options -> editorServiceBridge.showDocument(document, options) },
        )
    }

    private val serviceContainer: ServiceContainer by lazy {
        ServiceContainer(
            workspace = workspaceService,
            editor = editorService,
            languages = LanguageServiceImpl(languageRegistry, projectPath),
            commands = commandService,
            notifications = NotificationServiceImpl(NotificationCenterBridge(notificationCenter, pluginDialogRequests)),
            terminal = TerminalServiceImpl(processes, projectPath),
            lint = lintService,
            storageFactory = { pluginId -> StorageServiceImpl(pluginId, projectPath) },
            activationEvents = activationEventService,
            settingsAccess = SettingsAccessServiceImpl(settingsService),
            buildModel = buildModelService,
        )
    }

    private val lazyActivator: LazyPluginActivator by lazy {
        LazyPluginActivator(
            activationEventService = activationEventService,
            contributionRegistry = contributionRegistry,
            pluginActivator = PluginActivator { pluginId -> pluginManager.activatePlugin(pluginId) },
            scope = sessionScope,
        )
    }

    private val bundles by lazy {
        listOf(
            BundledPlugin(KotlinPlugin.descriptor()) {
                KotlinPlugin(
                    classpathProvider = { kotlinClasspathResolver?.workspaceClasspath().orEmpty() },
                    sharedSemanticAnalyzer = kotlinSemanticAnalyzer,
                    sharedSymbolIndex = kotlinSymbolIndex,
                    startProjectServers = ::startKotlinServers,
                )
            },
            BundledPlugin(KotlinMultiplatformPlugin.descriptor()) { KotlinMultiplatformPlugin() },
            BundledPlugin(CPlugin.descriptor()) {
                CPlugin(
                    clangdHost = clangdServers,
                    processExecutor = processes,
                    toolOptions = { settingsService.getCurrentSettings().tools.toCFamilyOptions() },
                    onBuildDiagnostic = { _, diagnostic ->
                        diagnostic.file?.let { file ->
                            nativeBuildDiagnostics.report(
                                file,
                                diagnostic.line ?: 1,
                                diagnostic.column,
                                diagnostic.severity,
                                diagnostic.message,
                            )
                        }
                    },
                    onBuildStarted = { nativeBuildDiagnostics.clearAll() },
                )
            },
            BundledPlugin(
                CppPlugin.descriptor(),
            ) {
                CppPlugin(
                    clangdHost = clangdServers,
                    processExecutor = processes,
                    toolOptions = { settingsService.getCurrentSettings().tools.toCFamilyOptions() },
                    onBuildDiagnostic = { _, diagnostic ->
                        diagnostic.file?.let { file ->
                            nativeBuildDiagnostics.report(
                                file,
                                diagnostic.line ?: 1,
                                diagnostic.column,
                                diagnostic.severity,
                                diagnostic.message,
                            )
                        }
                    },
                    onBuildStarted = { nativeBuildDiagnostics.clearAll() },
                )
            },
            BundledPlugin(DotNetPlugin.descriptor()) {
                DotNetPlugin(dotNet.state, dotNetTools, dotNet::buildFinished) { plugin ->
                    sessionScope.observeRoslynDocuments(
                        plugin,
                        languageRegistry,
                        dotNet.state,
                        projectPlugins.idleMillis,
                    )
                }
            },
            BundledPlugin(EntityFrameworkPlugin.descriptor()) {
                EntityFrameworkPlugin(dotNet.state, dotNetTools)
            },
            BundledPlugin(DotPrologPlugin.descriptor()) {
                DotPrologPlugin(dotNet.state, processes, dotNetTools, prologActions::execute)
            },
            BundledPlugin(GoPlugin.descriptor()) {
                GoPlugin(startProjectServers = { goServers.start(sessionScope, workspaceTrust::awaitTrusted) })
            },
            BundledPlugin(TerraformPlugin.descriptor()) {
                TerraformPlugin(
                    buffers = {
                        dirtySources { it.endsWith(".tf") || it.endsWith(".tf.json") || it.endsWith(".tfvars") }
                    },
                    startServers = {
                        CommandResolver.find("terraform-ls")?.let { executable ->
                            terraformServers(projectPath, executable, languageRegistry, projectPlugins.idleMillis)
                                .start(sessionScope, workspaceTrust::awaitTrusted)
                        }
                    },
                    runValidation = { directory ->
                        processes
                            .execute(
                                listOf("terraform", "validate", "-json"),
                                workingDirectory = directory,
                                environment = mapOf("CHECKPOINT_DISABLE" to "1", "TF_IN_AUTOMATION" to "1"),
                                timeoutMillis = 30_000L,
                            ).getOrNull()
                            ?.stdout
                    },
                    publish = {
                        uri,
                        results,
                        ->
                        languageRegistry.publishExternalDiagnostics("terraform validate", uri, results)
                    },
                )
            },
            BundledPlugin(JavaPlugin.descriptor()) {
                JavaPlugin(startProjectServers = { javaServers.start(sessionScope, workspaceTrust::awaitTrusted) })
            },
            BundledPlugin(SpringPlugin.descriptor()) { SpringPlugin() },
            BundledPlugin(JavaScriptTypeScriptPlugin.descriptor()) {
                JavaScriptTypeScriptPlugin(
                    startProjectServers = { frontendServers.start(sessionScope, workspaceTrust::awaitTrusted) },
                )
            },
            BundledPlugin(PythonPlugin.descriptor()) {
                PythonPlugin(
                    executor = processes,
                    startProjectServers = { pythonServers.start(sessionScope, workspaceTrust::awaitTrusted) },
                    ruffForDocument = { path -> pythonServers.ruffFor(path) },
                    pythonForDocument = { path ->
                        pythonServers.pythonFor(path)
                            ?: pythonEnvironments.resolve(pythonEnvironments.locate(path)).executable
                    },
                    mypyOptionsFor = {
                        val config = pythonAnalysisSettings.value
                        su.kidoz.jetaprog.plugins.python.lint.MypyLintOptions(
                            config.mypyEnabled && workspaceTrust.trusted,
                            su.kidoz.jetaprog.app.python
                                .mypyExtraArgsList(config.mypyExtraArgs),
                        )
                    },
                    projectRootForDocument = { path ->
                        runCatching { pythonEnvironments.locate(path).project.rootPath }.getOrNull() ?: projectPath
                    },
                )
            },
            BundledPlugin(PyprojectPlugin.descriptor()) { PyprojectPlugin() },
            BundledPlugin(RustPlugin.descriptor()) {
                RustPlugin(
                    startProjectServers = { rustServers.start(sessionScope, workspaceTrust::awaitTrusted) },
                    processExecutor = processes,
                    saveBeforeLaunch = ::saveBeforeLaunch,
                    importWorkspace = ::importCargoWorkspace,
                    clearDiagnostics = { nativeBuildDiagnostics.clearAll() },
                    reportDiagnostic = { problem ->
                        nativeBuildDiagnostics.report(
                            problem.path,
                            problem.line,
                            problem.column,
                            problem.severity,
                            listOfNotNull(problem.code, problem.message).joinToString(" "),
                        )
                    },
                )
            },
            BundledPlugin(ValaPlugin.descriptor()) {
                ValaPlugin(startProjectServers = { valaServers.start(sessionScope, workspaceTrust::awaitTrusted) })
            },
            BundledPlugin(MesonPlugin.descriptor()) {
                MesonPlugin {
                    if (languageRegistry.openDocuments.value.values
                            .any { it == "c" || it == "cpp" }
                    ) {
                        clangdServers.refresh()
                    }
                }
            },
            BundledPlugin(CMakePlugin.descriptor()) {
                CMakePlugin(
                    languageServerPath = {
                        settingsService
                            .getCurrentSettings()
                            .tools.cFamily.cmakeLanguageServer
                    },
                )
            },
            BundledPlugin(JustPlugin.descriptor()) {
                JustPlugin(fileSystem) { registerEditing ->
                    sessionScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        languageRegistry.openDocuments.first { "just" in it.values }
                        registerEditing()
                    }
                }
            },
        )
    }

    private val projectPlugins: ProjectPlugins by lazy { ProjectPlugins(pluginManager, bundles) }
    internal val pluginReports by lazy {
        pluginReports(projectPlugins.diagnostics, languageServerManager, ::loadedFeatures)
    }

    internal fun loadedFeatures(): List<String> =
        buildList {
            debugger.description("Debugger")?.let(::add)
            gradle.tools.description("Gradle")?.let(::add)
            tests.description("Test Explorer")?.let(::add)
            packages.description("NuGet")?.let(::add)
            if (workspaceIndex.started) add("Workspace index")
            if (kotlinIndex.started) add("Kotlin index")
            if (tools.value != null) add("Python tools")
        }

    private val pluginScan by lazy {
        ProjectPluginScan(
            workspaceService,
            buildModelService,
            bundles.map { it.manifest },
        )
    }
    private val pluginRefresh = Channel<Unit>(Channel.CONFLATED)
    private var pluginRefreshJob: Job? = null

    private suspend fun scanPlugins(): ProjectFeatures =
        pluginScan.detect(
            dotNet.state.value.takeIf { dotNet.explicitSelection },
            springConfigurationOpen = hasSpringConfiguration(languageRegistry.openDocuments.value),
        )

    private fun refreshPluginScope() {
        pluginRefresh.trySend(Unit)
    }

    private val pluginManager: JvmPluginManager by lazy {
        JvmPluginManager(serviceContainer, lazyActivator)
    }

    // ========================================================================
    // ViewModels
    // ========================================================================

    /**
     * The editor view model.
     */
    public val editorViewModel: EditorViewModel by lazy {
        EditorViewModel(
            fileSystem = fileSystem,
            settingsService = settingsService,
            navigationService = navigationService,
            languageRegistry = languageRegistry,
            formatters = languageRegistry.formatters,
            lintService = lintService,
            quickFixProvider =
                QuickFixProvider { path, content, position ->
                    kotlinQuickFixesFor(path)?.quickFixes(path, content, position).orEmpty()
                },
            sessionActive = { isCurrent(this) },
            beforeTabsClose = ::beforeDatabaseClose,
            javaLevel = { path -> buildModelService.languageLevel(path, "java") },
            autoImportProvider =
                AutoImportProvider { path, content, name ->
                    kotlinQuickFixesFor(path)?.importEditFor(path, content, name)
                },
            pluginEditorService = editorService,
            workspacePath = projectPath,
            completionStatistics = completionStatistics,
            breakpointModel = { file, restoring ->
                debugger.current.value ?: run {
                    val saved = debugger.snapshot()?.breakpoints.orEmpty()
                    if (restoring || saved.any { it.file == file }) debugger.activate() else null
                }
            },
        ).also { editor ->
            editor.csharpSmartCompletion =
                CSharpSmartCompletion(
                    sessionScope,
                    processes,
                    { dotNet.state.value },
                    dotNetTools,
                    { dirtySources { it.endsWith(".cs", ignoreCase = true) } },
                )
        }
    }

    private val recoveryStore = WorkspaceRecoveryStore(projectPath, fileSystem)
    internal val recovery = recoveryStore.state

    private val terminalInstance = MutableStateFlow<TerminalViewModel?>(null)
    internal val activeTerminal = terminalInstance.asStateFlow()
    private val terminalDelegate =
        lazy {
            TerminalViewModel(
                defaultWorkingDirectory = projectPath,
                settings = { settingsService.getCurrentSettings().tools.terminal },
                editorAppearance = { settingsService.getCurrentSettings().appearance },
            ).also { model ->
                model.restore(recovery.value.terminals)
                terminalInstance.value = model
                sessionScope.launch {
                    model.state.map { it.locations() }.distinctUntilChanged().collect { tabs ->
                        recovery.update { it.copy(terminals = tabs) }
                    }
                }
            }
        }

    /** The panel and terminal commands share one model until project shutdown. */
    public val terminalViewModel: TerminalViewModel by terminalDelegate

    /** Inspect or dispose the terminal without creating it in an unused project. */
    internal val currentTerminal: TerminalViewModel?
        get() = if (terminalDelegate.isInitialized()) terminalDelegate.value else null

    /** The build panel, created on the first build action. */
    public val gradleViewModel: GradleViewModel get() = checkNotNull(gradle.tools.activate()).panel

    /** The import coordinator for the current Gradle tool lifetime. */
    public val gradleImportCoordinator: GradleImportCoordinator get() = checkNotNull(gradle.tools.activate()).sync

    internal fun currentBuild(): GradleState = gradle.state.value

    private val initialGradleImport =
        lazy { sessionScope.launch(start = CoroutineStart.LAZY) { loadGradleModel() } }

    internal fun requestGradleModel() {
        if (gradle.state.value.project != null && !dotNet.explicitSelection) initialGradleImport.value.start()
    }

    /**
     * Persistence for the `.jetaprog` project directory (workspace state, config files).
     */
    private val projectDirectoryService: ProjectDirectoryService =
        ProjectDirectoryService(projectPath, JvmFileOperations())

    /**
     * The Kotlin compile classpath derived from the Gradle import, populated
     * asynchronously on the first Gradle or JVM source request. Fed to the Kotlin plugin for
     * classpath-aware analysis.
     */
    @Volatile
    private var kotlinClasspathResolver: GradleClasspathResolver? = null

    /** Last successfully imported Gradle model; feeds the build model service. */
    @Volatile
    private var gradleImportModel: GradleImportModel? = null

    private val javaSupport =
        SessionJavaLevels(sessionScope, projectPath, PROJECT_WATCH_REFRESH_DEBOUNCE_MS, ::observeJavaLevels) {
            projectDirectoryService
                .loadModulesConfig()
                .getOrNull()
                ?.modules
                .orEmpty()
        }
    internal val javaLevels = javaSupport.levels
    internal val javaLevelsStarted: Boolean get() = javaSupport.started

    private fun refreshMaven() {
        refreshPluginScope()
        val snapshot = maven.state.value
        sessionScope.launch {
            javaSupport.mavenImported(snapshot.project?.takeUnless { snapshot.stale || it.problems.isNotEmpty() })
        }
    }

    internal fun requestJavaLevels() = javaSupport.request()

    internal suspend fun awaitJavaLevels(): JavaLevels = javaSupport.awaitLevels()

    private fun observeJavaLevels() {
        sessionScope.launch(Dispatchers.Main) {
            combine(javaLevels, settingsService.languages.map { it.javaLevels }) { levels, choices ->
                levels to choices
            }.distinctUntilChanged().collect {
                editorViewModel.refreshJavaLanguageLevel()
                agentSessionViewModel.refreshJavaReview()
            }
        }
    }

    internal val dotNet: DotNetSession =
        DotNetSession(
            projectPath,
            fileSystem,
            processes,
            sessionScope,
            { workspaceTrust.allow() && approveDotNet() },
            dotNetTools,
            saveBeforeTests = ::saveBeforeLaunch,
            testDebugger =
                DotNetTestDebugger { pid, stop ->
                    debugger.withFeature { it.attachTestHost(pid, stop) }
                },
        ) {
            configurationViewModel.dispatch(ConfigurationIntent.RefreshDotNet)
            editorViewModel.refreshDotNetDiagnostics()
            refreshPluginScope()
        }
    internal val tests = testExplorerFeature(sessionScope, dotNet)
    internal val packages = nuGetFeature(sessionScope, dotNet, ::editorHasUnsavedBuffer, ::reloadWorkspaceFiles)

    /** Shared Java compatibility context for ACP turns and MCP project queries. */
    internal suspend fun javaAgentContext(files: List<String>): String? =
        javaSupport
            .forContext(files, projectPlugins.features.value.java)
            .agentContext(files, settingsService.getCurrentSettings().languages.javaLevels)

    /**
     * Read-only build model (dependencies, classpath) exposed to plugins for
     * framework detection and metadata lookup.
     */
    public val buildModelService: WorkspaceBuildModelService =
        WorkspaceBuildModelService(
            workspacePath = projectPath,
            gradleModelProvider = { gradleImportModel },
            maven = { maven.state.value.resolved },
            dotNet = { dotNet.state.value },
            javaLevelProvider = { file ->
                requestJavaLevels()
                javaLevels.value.forFile(file)?.effective(settingsService.getCurrentSettings().languages.javaLevels)
            },
        )

    /**
     * Set while [agentSessionHost] is being created so `/worktree` can attach the second session.
     */
    private var agentHostSlot: AgentSessionHost? = null

    internal val watchProject by lazy {
        WatchProject(sessionScope, workspaceTrust.state, notificationCenter, GitHubPulls(processExecutor)::tracked)
    }

    internal val github =
        GitHubWorkspace(
            sessionScope,
            GitHubPulls(processes),
            trusted = { workspaceTrust.trusted },
            open = { agentHostSlot?.sessionAt(it) != null },
        )

    internal val automation =
        WorkspaceAutomation(
            sessionScope,
            recovery,
            processes,
            trusted = { workspaceTrust.trusted },
            ownerAt = { agentHostSlot?.sessionAt(it) },
            reportFailure = { notificationCenter.error(title = "Workspace Automation", message = it) },
        )

    /** The agent a new chat launches on the main checkout; new worktrees start with this choice. */
    private val agentChoice: AgentChoice = AgentChoice()
    internal val portForwards = PortForwards(sessionScope) { workspaceTrust.allow(reconsider = true) }

    private val sshChat = MutableStateFlow<RemoteChat?>(null)
    internal val currentRemoteChat = sshChat.asStateFlow()

    /** Shared across the docked, split and full-width Agent panels. Opening one never starts SSH. */
    internal fun remoteChat(target: SshEndpoint): RemoteChat {
        sshChat.value?.let {
            check(it.target == target)
            return it
        }
        return RemoteChat(
            target,
            sessionScope,
            projectUserData(projectPath).resolve("ssh-agent.json"),
            trust = { workspaceTrust.allow(reconsider = true) },
        ).also { sshChat.value = it }
    }

    /** Creates each linked worktree, and looks after it once its session ends. */
    internal val worktreeLauncher: GitAgentWorktreeLauncher = GitAgentWorktreeLauncher(processes, fileSystem)

    /**
     * MCP approvals are held only while this project is open.
     */
    internal val mcpConnections = McpConnections(effective = { settingsService.getCurrentSettings().tools.mcpServers })

    /** Main checkout agent, with per-project server approvals. */
    public val agentSessionViewModel: AgentSessionViewModel =
        AgentSessionViewModel(
            projectPath = projectPath,
            fileSystem = fileSystem,
            historyProcesses = processes,
            workspaceReviewSource = GitAgentWorkspaceReviewSource(processes, projectPath),
            ideMcpEndpoint = ideMcpEndpoint,
            mcpConnections = mcpConnections,
            editorContext = { editorSnippet(projectPath, editorViewModel.state.value) },
            javaContext = ::javaAgentContext,
            javaBuildLevel = javaSupport::buildLevel,
            awaitJavaBuildLevel = { path -> awaitJavaLevels().buildLevelFor(path) },
            mentionSearch = agentFileSearch(navigationService),
            openInIdeDiff = { absolutePath ->
                gitViewModel.openWorkingTreeDiff(repositoryRelativePath(projectPath, absolutePath))
            },
            openInEditor = { absolutePath, line -> openAgentFileLocation(absolutePath, line) },
            openJavaFinding = { editorViewModel.dispatch(it) },
            openDocumentContent = ::openDocumentContent,
            isEditorDirty = { absolutePath -> editorHasUnsavedBuffer(absolutePath) },
            onWorkspaceFilesChanged = { paths -> reloadWorkspaceFiles(paths) },
            checkout = AgentCheckout.MAIN,
            worktreeLauncher = worktreeLauncher,
            onWorktreeReady = { tree -> agentHostSlot?.attach(tree) },
            discoverCatalog = ::scanAgentCatalog,
            agentChoice = agentChoice,
        ).also { it.observeEditorAvailability(editorViewModel.state) }

    private val agentCheckoutStore = AgentCheckoutStore(fileSystem, processes, projectPath)
    private val worktreeWatchers = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /** The main agent session and any created or restored linked checkout sessions. */
    public val agentSessionHost: AgentSessionHost =
        AgentSessionHost(
            main = agentSessionViewModel,
            loadCheckouts = agentCheckoutStore::load,
            saveCheckouts = agentCheckoutStore::save,
            onWorktreeClosed = { path ->
                github.forget(path)
                worktreeWatchers.remove(path)?.cancel()
            },
            stopWorkflows = { path -> automation.cancel(path)?.join() },
            openWorktree = ::worktreeAgent,
            // What a closing worktree holds decides whether its folder goes.
            leftoversOf = { tree -> worktreeLauncher.leftovers(projectPath, tree).getOrNull() },
            removeWorktree = { tree -> worktreeLauncher.remove(projectPath, tree) },
            // Without Git there is nothing to open again.
            listWorktrees = { worktreeLauncher.list(projectPath).getOrDefault(emptyList()) },
        ).also { agentHostSlot = it }

    internal val parallelAgents =
        ParallelAgents(
            scope = sessionScope,
            host = agentSessionHost,
            trusted = { workspaceTrust.trusted },
            prepare = { worktreeLauncher.prepareAlternatives(projectPath) },
            store = ParallelWorkspaceStore(fileSystem, projectPath),
            conflict = { commit, relative, current ->
                worktreeLauncher.mainConflict(projectPath, commit, relative, current)
            },
            create = { plan, ref, name -> worktreeLauncher.createNamed(projectPath, plan, ref, name) },
        )

    /** Tells the user which agent sessions hold something new while the Agent window is not showing them. */
    public val agentAttention: AgentAttentionTracker =
        AgentAttentionTracker(
            sessions = agentSessionHost.attentionSessions(sessionScope),
            notifications = notificationCenter,
            show = agentSessionHost::reveal,
            scope = sessionScope,
        )

    // Workspace restoration finishes before the session is published to the UI.
    private var restoredSearchHistory = emptyList<String>()
    private var restoredReplaceHistory = emptyList<String>()
    private val textSearchDelegate =
        lazy {
            TextSearchViewModel(
                projectPath = projectPath,
                fileSystem = fileSystem,
                index = searchIndex.text,
                onReplaced = ::reindexFile,
            ).apply {
                seedHistories(restoredSearchHistory, restoredReplaceHistory)
                restoredSearchHistory = emptyList()
                restoredReplaceHistory = emptyList()
            }
        }

    /** Find in Files and Replace in Files share one model from first use until project shutdown. */
    public val textSearchViewModel: TextSearchViewModel by textSearchDelegate

    /** Inspect, save or dispose search without creating it in an unused project. */
    internal val currentTextSearch: TextSearchViewModel?
        get() = if (textSearchDelegate.isInitialized()) textSearchDelegate.value else null

    /**
     * The Git workflow view model (status, diff, stage/unstage, commit).
     */
    public val gitViewModel: GitViewModel = gitModel(projectPath)

    private val ignoreVersion = MutableStateFlow(0)
    internal val gitignoreVersion = ignoreVersion.asStateFlow()

    internal fun invalidateGitignore() {
        ignoreVersion.update { it + 1 }
    }

    internal val repositorySetup = RepositorySetupViewModel(RepositoryInitializer(processes))

    internal val versionControl =
        VcsWorkspace(projectPath, gitViewModel) { root ->
            when (root.system) {
                VcsSystem.GIT -> gitModel(root.path)
                VcsSystem.MERCURIAL -> MercurialViewModel(MercurialService(processes, root.path))
            }
        }

    private fun gitModel(path: String) =
        GitViewModel(
            processExecutor = processes,
            projectPath = path,
            onError = { message -> notificationCenter.error(title = "Git", message = message) },
            moveToTrash = ::moveFileToTrash,
        )

    // ========================================================================
    // Configuration
    // ========================================================================

    private val configurationStorage: JvmConfigurationStorage = JvmConfigurationStorage(ideHomeDirectory())

    private val configurationManager: ConfigurationManager =
        ConfigurationManager(configurationStorage)

    private val javaServers: ProjectLanguageServers<String> by lazy {
        javaServers(projectPath, languageRegistry, projectPlugins.idleMillis)
    }

    private val kotlinServers: ProjectLanguageServers<String> by lazy {
        kotlinServers(projectPath, languageRegistry, projectPlugins.idleMillis)
    }

    private fun startKotlinServers(): Job =
        sessionScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val factory =
                embeddedServerRegistry.registerServerFactory("kotlin") {
                    KotlinEmbeddedServer(kotlinSymbolIndex, kotlinSemanticAnalyzer, kotlinIndex::refresh)
                }
            try {
                val sync =
                    languageRegistry.attachDocumentSyncListener(
                        "kotlin",
                        EmbeddedServerDocumentSync(embeddedServerRegistry),
                    )
                try {
                    kotlinServers.start(this, workspaceTrust::awaitTrusted)
                    awaitCancellation()
                } finally {
                    sync.dispose()
                }
            } finally {
                factory.dispose()
                withContext(NonCancellable) {
                    embeddedServerRegistry.shutdownServer("kotlin")
                    kotlinSemanticAnalyzer.clearCaches()
                }
            }
        }

    private val clangdServers: ClangdServers by lazy {
        ClangdServers(
            sessionScope,
            projectPath,
            languageRegistry,
            projectPlugins.idleMillis,
            workspaceTrust::awaitTrusted,
            toolOptions = { settingsService.getCurrentSettings().tools.toCFamilyOptions() },
        )
    }

    private val prologServers by lazy {
        DotPrologServers(projectPath, languageRegistry, projectPlugins.idleMillis, dotNetLocator::resolve)
    }
    private var prologServerJob: Job? = null
    private val prologActions by lazy {
        DotPrologActions(
            root = projectPath,
            activePath = {
                editorViewModel.state.value
                    .takeIf { it.languageId == LanguageId.DOTPROLOG }
                    ?.activeDocumentUri
                    ?.value
                    ?.filePath()
            },
            workspace = dotNet.state,
            tools = dotNetTools,
            save = ::saveBeforeLaunch,
            terminal = {
                terminalViewModel.dispatch(it)
                _ideActionRequests.tryEmit(ToolWindowActions.TERMINAL)
            },
            debug = { configurationViewModel.dispatch(ConfigurationIntent.EditorTarget(it, true)) },
            restart = prologServers::restart,
        )
    }

    private val goServers: ProjectLanguageServers<GoRoots> by lazy {
        goServers(projectPath, languageRegistry, projectPlugins.idleMillis)
    }

    private val rustServers: ProjectLanguageServers<RustRoot> by lazy {
        rustServers(projectPath, languageRegistry, projectPlugins.idleMillis, processes)
    }

    private val valaServers: ProjectLanguageServers<String> by lazy {
        valaServers(projectPath, languageRegistry, projectPlugins.idleMillis)
    }

    private val frontendServers: ProjectLanguageServers<String> by lazy {
        javaScriptServers(projectPath, languageRegistry, projectPlugins.idleMillis)
    }

    private val pythonEnvironments by lazy {
        PythonEnvironments(projectPath, fileSystem, processes, trusted = { workspaceTrust.trusted })
    }
    internal val pythonAnalysisSettings =
        MutableStateFlow(
            PythonAnalysisSettingsStore(projectPath).load {
                notificationCenter.warning(
                    title = "Python analysis",
                    message = "Project mypy options were ignored. Enable mypy in the Python panel.",
                )
            },
        )
    private val pythonServers: PythonServers by lazy {
        PythonServers(languageRegistry, pythonEnvironments, projectPlugins.idleMillis) { pythonAnalysisSettings.value }
    }
    internal val pythonEnabled =
        MutableStateFlow(PYTHON_ID !in settingsService.getCurrentSettings().plugins.disabledPlugins)
    internal val pythonConsoleInputs = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 64)
    internal val pythonConsoleFocusRequests = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    private var pythonConsoleCommandDisposable: Disposable? = null
    internal val pythonOpenDatabaseRequests = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    private val tools = MutableStateFlow<PythonTools?>(null)
    internal val pythonTools = tools.asStateFlow()
    private var releaseTools: Job? = null

    /** Called on the editor dispatcher. Metadata files resolve an environment only on explicit request. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun focusPython(
        path: String?,
        show: Boolean = false,
    ) {
        releaseTools?.cancel()
        if (path == null || !pythonEnabled.value) {
            val current = tools.value ?: return
            current.dispatch(PythonIntent.Focus(null))
            releaseTools =
                sessionScope.launch(Dispatchers.Main) {
                    if (pythonEnabled.value) {
                        projectPlugins.idleMillis
                            .mapLatest { timeout ->
                                if (timeout == 0L) awaitCancellation()
                                delay(timeout)
                                current.state.first { !it.busy }
                            }.first()
                    } else {
                        current.state.first { !it.busy }
                    }
                    if (tools.compareAndSet(current, null)) current.dispose()
                }
            return
        }
        val model = tools.value ?: createPythonTools().also { tools.value = it }
        if (model.state.value.path != path) model.dispatch(PythonIntent.Focus(path))
        if (show) model.dispatch(PythonIntent.Show(true))
    }

    private fun createPythonTools(): PythonTools =
        PythonTools(
            pythonEnvironments,
            processes,
            refreshServers = { pythonServers.refresh() },
            dispatchConfiguration = configurationViewModel::dispatch,
            openFileAt = { path, line ->
                editorViewModel.dispatch(EditorIntent.OpenFile(path, requestFocus = true))
                editorViewModel.dispatch(EditorIntent.GoToLine(line))
            },
        )

    internal fun createPythonWorkbench(): PythonWorkbench {
        ensurePythonConsoleCommand()
        return PythonWorkbench(
            root = projectPath,
            pythonFor = { path -> pythonEnvironments.resolve(pythonEnvironments.locate(path)).executable },
            processExecutor = processes,
            launchConfiguration = { config, debug ->
                configurationViewModel.dispatch(ConfigurationIntent.EditorTarget(config, debug))
            },
            openFileAt = { path, line ->
                editorViewModel.dispatch(EditorIntent.OpenFile(path, requestFocus = true))
                editorViewModel.dispatch(EditorIntent.GoToLine(line))
            },
            envInfo = {
                val env = pythonEnvironments.resolve(pythonEnvironments.locate(null))
                PythonEnvInfo(env.label, env.executable, env.manifest.versionRequest, env.root)
            },
            selectInterpreter = { interpreter -> selectPythonInterpreter(interpreter) },
            consoleInputs = pythonConsoleInputs,
            consoleFocusRequests = pythonConsoleFocusRequests,
            sendEditorToConsole = { sendActiveEditorToPythonConsole() },
            activeEditorPath = {
                editorViewModel.state.value.activeDocumentUri?.value?.let { uri ->
                    runCatching { java.io.File(java.net.URI(uri)).path }.getOrNull()
                }
            },
            activeEditorSource = {
                editorViewModel.state.value.activeDocumentUri?.let { uri ->
                    val path = runCatching { java.io.File(java.net.URI(uri.value)).path }.getOrNull()
                    if (path != null && path.endsWith(".py")) editorViewModel.state.value.content else null
                }
            },
            readLaunchJson = {
                val file = java.io.File(projectPath, ".vscode/launch.json")
                if (file.isFile) {
                    kotlinx.coroutines.withContext(
                        kotlinx.coroutines.Dispatchers.IO,
                    ) { file.readText() }
                } else {
                    null
                }
            },
            openDatabaseProfile = { profile, credential ->
                databaseViewModel.dispatch(DatabaseIntent.SaveProfile(profile, credential))
                databaseViewModel.dispatch(DatabaseIntent.SelectProfile(profile.id))
                pythonOpenDatabaseRequests.tryEmit(Unit)
            },
            saveConfigurations = { configs ->
                configs.forEach { config -> configurationViewModel.dispatch(ConfigurationIntent.Create(config)) }
                configurationViewModel.dispatch(ConfigurationIntent.Initialize(projectPath))
            },
            analysisSettings = { pythonAnalysisSettings.value },
            saveAnalysisSettings = { next -> updatePythonAnalysisSettings(next) },
            runRuffOnActive = { mode ->
                val active = editorViewModel.state.value
                val uri = active.activeDocumentUri
                val path = uri?.value?.let { java.io.File(java.net.URI(it)).path }
                val source = active.content
                if (path == null || !path.endsWith(".py")) {
                    su.kidoz.jetaprog.plugins.python.RuffBatchResult(
                        false,
                        source,
                        "Open a Python file in the editor first",
                    )
                } else {
                    val result =
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            su.kidoz.jetaprog.plugins.python
                                .RuffBatchRunner(
                                    executor = processes,
                                    ruffForDocument = { pythonServers.ruffFor(path) },
                                ).apply(source, path, mode)
                        }
                    if (result.ok && result.source != source && editorViewModel.state.value.activeDocumentUri == uri) {
                        editorViewModel.dispatch(EditorIntent.UpdateContent(result.source))
                    }
                    result
                }
            },
        )
    }

    private fun ensurePythonConsoleCommand() {
        if (pythonConsoleCommandDisposable != null) return
        pythonConsoleCommandDisposable =
            commandService.registerCommand("python.console.sendSelection") {
                sendActiveEditorToPythonConsole()
                null
            }
    }

    private suspend fun sendActiveEditorToPythonConsole() {
        val active = editorViewModel.state.value
        val selected = active.evaluationSelection()
        val code =
            selected.ifBlank {
                active.content
                    .lines()
                    .getOrNull(active.cursor.position.line)
                    .orEmpty()
                    .trim()
            }
        if (code.isNotBlank()) {
            pythonConsoleInputs.emit(code)
            pythonConsoleFocusRequests.tryEmit(Unit)
        }
    }

    internal fun updatePythonAnalysisSettings(next: PythonAnalysisSettings) {
        if (!PythonAnalysisSettingsStore(projectPath).save(next)) {
            notificationCenter.error(title = "Python analysis", message = "Could not save Python analysis settings.")
            return
        }
        pythonAnalysisSettings.value = next
        pythonServers.refresh()
        tools.value?.dispatch(PythonIntent.Refresh)
        configurationViewModel.dispatch(ConfigurationIntent.RefreshPython)
        editorViewModel.relintActiveDocument()
    }

    private suspend fun selectPythonInterpreter(interpreter: String) {
        val env = pythonEnvironments.resolve(pythonEnvironments.locate(interpreter))
        pythonEnvironments.select(env.root, env.preference, interpreter)
        pythonServers.refresh()
        tools.value?.dispatch(PythonIntent.Refresh)
        configurationViewModel.dispatch(ConfigurationIntent.RefreshPython)
    }

    private val cargoRefresh = Channel<Unit>(Channel.CONFLATED)

    private suspend fun refreshCargoTargets() {
        if (!fileSystem.exists("$projectPath/Cargo.toml")) return
        try {
            importCargoWorkspace(CargoMetadata.load(processes, projectPath))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the last usable targets during edits. Explicit refresh surfaces Cargo's diagnostic.
        }
    }

    private suspend fun importCargoWorkspace(metadata: CargoMetadata) {
        val targets = withContext(Dispatchers.IO) { metadata.configurations(projectPath) }
        configurationViewModel.perform(ConfigurationIntent.RefreshCargo(targets))
    }

    private val projectDetector: ProjectDetector =
        ProjectDetector(fileSystem, pythonFactory = { pythonEnvironments.projects }) { dotNet.state.value }

    private val nativeTargetCatalog =
        NativeTargetCatalog(processes) {
            val tools = settingsService.getCurrentSettings().tools
            NativeDiscoverySettings(
                cmakeExecutable = tools.buildSystems.cmake.executable,
                cmakeBuildDir = tools.buildSystems.cmake.buildDir,
                cmakeBuildType = tools.buildSystems.cmake.buildType.value,
                mesonExecutable = tools.buildSystems.meson.executable,
                mesonBuildDir = tools.buildSystems.meson.buildDir,
                mesonBuildType = tools.buildSystems.meson.buildType.value,
                preferredPreset = tools.cFamily.cmakePreset,
            )
        }

    private val configurationDiscovery: ConfigurationDiscovery =
        ConfigurationDiscovery(projectDetector, nativeTargetCatalog)

    internal val debugger =
        debuggerFeature(sessionScope, projectPath, fileSystem) {
            DebugService(
                dotNetTools = dotNetTools,
                processExecutor = processes,
                scope = sessionScope,
                dotNetBreakpoints = { debugViewModel.dotNetBreakpoints() },
                nativeDebugOptions = {
                    val native = settingsService.getCurrentSettings().tools.nativeDebug
                    NativeDebugOptions(
                        debugger = native.debugger.name.lowercase(),
                        executable = native.executable,
                        adapterArguments = native.adapterArguments,
                    )
                },
            )
        }

    internal fun currentDebug(): DebugUiState =
        debugger.current.value
            ?.state
            ?.value ?: debugger.snapshot() ?: DebugUiState()

    /** The debugger is shared by the gutter, the debug panel and configuration launches. */
    public val debugViewModel: DebugViewModel get() = checkNotNull(debugger.activate())

    /**
     * The configuration view model.
     */
    public val configurationViewModel: ConfigurationViewModel =
        ConfigurationViewModel(
            configurationManager = configurationManager,
            processExecutor = processes,
            gradleExecutionService = gradle,
            configurationDiscovery = configurationDiscovery,
            dotNet = { dotNet.state.value },
            saveBeforeLaunch = ::saveBeforeLaunch,
            dotNetBuildFinished = dotNet::buildFinished,
            discoverPython = { pythonEnabled.value && projectPlugins.features.value.python },
            prepareTarget = { config, debug ->
                when (val settings = config.settings) {
                    is TomcatLocalSettings, is TomcatRemoteSettings -> {
                        val mavenBuild =
                            su.kidoz.jetaprog.configuration.BeforeLaunchTask.Build in config.beforeLaunch &&
                                File(projectPath, "pom.xml").isFile
                        if (mavenBuild ||
                            settings.tomcatDeployments.any { it.source is DeploymentSource.MavenArtifact }
                        ) {
                            maven.requireTrust()
                        }
                        config
                    }

                    is ConfigurationSettings.Java -> {
                        if (settings.buildTool == JavaBuildTool.MAVEN) maven.requireTrust()
                        config
                    }

                    is su.kidoz.jetaprog.configuration.SpringBootSettings -> {
                        maven.prepareBoot(config, settings, debug) {
                            val path = File(projectPath).resolve(settings.modulePath).resolve("application.properties")
                            buildModelService.jvmModule(path.path)?.classpath.orEmpty()
                        }
                    }

                    is ConfigurationSettings.Python, is ConfigurationSettings.Uv, is ConfigurationSettings.Poetry -> {
                        check(
                            pythonEnabled.value,
                        ) { "Enable Python Language Support in Settings → Plugins to run this target." }
                        pythonEnvironments.prepare(config, debug)
                    }

                    is ConfigurationSettings.CMakeBuild,
                    is ConfigurationSettings.MesonBuild,
                    is ConfigurationSettings.MesonRun,
                    -> {
                        nativeTargetCatalog.prepare(config, projectPath, debug)
                    }

                    is ConfigurationSettings.Application -> {
                        if (settings.nativeTarget != null) {
                            nativeTargetCatalog.prepare(config, projectPath, debug)
                        } else {
                            dotNet.prepare(config)
                        }
                    }

                    else -> {
                        dotNet.prepare(config)
                    }
                }
            },
            executionOrchestrator = executionOrchestrator,
            startDebug = { config, path ->
                debugger.withFeature { it.debugService.startDebugSession(config, path) }
            },
            stopDebug = { id ->
                debugger.withFeature { it.debugService.stopSession(id) }
            },
        )

    // ========================================================================
    // Lifecycle
    // ========================================================================

    /**
     * Initializes all project-scoped services.
     * Registers bundled plugins, activates eager ones, and starts listening for activation triggers.
     */
    public suspend fun initialize(): Unit = initialize({})

    internal suspend fun initialize(
        report: suspend (ProjectOpeningStage) -> Unit,
        entry: String? = null,
    ) {
        if (entry != null) dotNet.initialize(entry)
        report(ProjectOpeningStage.RESTORING_SESSIONS)
        agentSessionHost.restore()
        parallelAgents.restore()
        report(ProjectOpeningStage.LOADING_PLUGINS)
        withContext(Dispatchers.Default) { initializeProjectServices() }
        report(ProjectOpeningStage.RESTORING_WORKSPACE)
        databaseViewModel.restoreSharing()
        val database = databaseViewModel.state.value
        if (database.mcpStartup.isNotEmpty()) {
            val active = database.mcpAccess.size
            val paused = database.mcpStartup.size - active
            notificationCenter.info(
                "Project database sharing · $active active · $paused paused",
                "Open Database to review permissions, resume sharing or revoke access for all MCP clients.",
            )
        }
        recoveryStore.load()
        restoreWorkspaceState()
        sessionScope.launch(start = CoroutineStart.UNDISPATCHED) {
            recovery.drop(1).collectLatest {
                delay(500)
                if (!recoveryStore.save()) notificationCenter.warning("Could not save workspace layout")
            }
        }
    }

    private fun configureUnloading(settings: PerformanceSettings) {
        fun minutes(value: Int) = if (settings.automaticUnloading) value.minutes else 0.minutes
        tests.setIdleDelay(minutes(settings.testExplorerIdleMinutes))
        packages.setIdleDelay(minutes(settings.nuGetIdleMinutes))
        gradle.tools.setIdleDelay(minutes(settings.gradleIdleMinutes))
        debugger.setIdleDelay(minutes(settings.debuggerIdleMinutes))
        projectPlugins.idleMillis.value =
            if (settings.automaticUnloading) settings.pluginIdleSeconds.seconds.inWholeMilliseconds else 0L
    }

    private suspend fun initializeProjectServices() {
        configureUnloading(settingsService.getCurrentSettings().performance)
        sessionScope.launch {
            settingsService.tools.distinctUntilChanged().drop(1).collect {
                clangdServers.refresh()
            }
        }
        val performance = settingsService.settings.map { it.performance }.distinctUntilChanged()
        sessionScope.launch { performance.collect(::configureUnloading) }
        languageRegistry.registerGitignoreCompletion(projectPath, fileSystem)
        for (language in listOf("groovy", "kotlin")) {
            languageRegistry
                .registerCompletionProvider(language, gradleScripts, priority = 100, triggerCharacters = setOf('.'))
            languageRegistry.registerDefinitionProvider(language, gradleScripts, priority = 100)
        }
        languageRegistry.registerCompletionProvider("dotprolog", DotPrologSnippets)
        for (language in listOf("yaml", "json")) {
            languageRegistry.registerCompletionProvider(language, manifestCompletion, triggerCharacters = setOf(':'))
        }
        languageRegistry.registerCompletionProvider(
            languageId = "msbuild",
            provider =
                MsBuildCompletion(
                    versionLookup = { packageId -> nuGetVersionCatalog.versions(packageId, prerelease = true) },
                    model = { dotNet.state.value },
                ),
            triggerCharacters = setOf('<', '>', '(', '"', ';'),
        )
        editorViewModel.csharpFormatOnSave =
            settingsService
                .getCurrentSettings()
                .languages.dotNet.formatOnSave
        registerDotNetSessionCommands()
        commandService.registerCommand("project.rebuildProjectIndexes") {
            rebuildProjectIndexes()
            "Project indexes refreshed"
        }

        // Register schema-aware SQL completion for PostgreSQL, StarRocks, and portable SQL tabs.
        val sqlCompletionProvider = SqlDatabaseCompletionProvider(databaseViewModel::ensureProfiles)
        SqlDatabaseCompletionProvider.SUPPORTED_LANGUAGES.forEach { sqlLanguageId ->
            languageRegistry.registerCompletionProvider(
                languageId = sqlLanguageId,
                provider = sqlCompletionProvider,
                triggerCharacters = SqlDatabaseCompletionProvider.TRIGGER_CHARACTERS,
            )
        }

        // Load the project lint configuration (.jetaprog/lint.json)
        val lintStorage = JvmLintConfigurationStorage()
        editorViewModel.defaultDotNetLintOnType = !lintStorage.exists(projectPath)
        lintStorage
            .load(projectPath)
            .onSuccess { lintService.setConfiguration(it) }

        if (!dotNet.explicitSelection && hasGradleBuild(fileSystem, projectPath)) {
            gradle.state.value = GradleState(project = GradleProject(rootPath = projectPath))
        }
        // Persisted breakpoints must appear in the gutter before a debug panel is opened.
        if (fileSystem.exists("$projectPath/.jetaprog/debug-prefs.json")) debugger.activate()

        val features =
            pluginScan.detect(dotNet.state.value.takeIf { dotNet.explicitSelection }) {
                if (!dotNet.explicitSelection) dotNet.initialize(null)
            }
        projectPlugins.features.value = features
        configurationViewModel.dispatch(ConfigurationIntent.Initialize(projectPath))
        val disabled = settingsService.plugins.map { it.disabledPlugins }.distinctUntilChanged()
        sessionScope.launch {
            combine(workspaceTrust.state, disabled) { trust, ids ->
                trust == TrustDecision.TRUSTED && RustPlugin.descriptor().id !in ids
            }.distinctUntilChanged().collectLatest { enabled ->
                if (enabled) {
                    refreshCargoTargets()
                    cargoRefresh.receiveAsFlow().collectLatest {
                        delay(PROJECT_WATCH_REFRESH_DEBOUNCE_MS)
                        refreshCargoTargets()
                    }
                }
            }
        }
        prologServerJob =
            prologServers.start(
                sessionScope,
                dotNet.state,
                settingsService.languages.map { it.dotNet },
                disabled,
                workspaceTrust::awaitTrusted,
            )
        projectPlugins.start(
            sessionScope,
            languageRegistry.openDocuments,
            disabled,
            commandService.runningCommands,
            settingsService.getCurrentSettings().plugins.disabledPlugins,
        )
        lazyActivator.start()
        activationEventService.fireStartupFinished()
        sessionScope.launch {
            disabled.collect { ids ->
                val enabled = PYTHON_ID !in ids
                if (enabled != pythonEnabled.value) {
                    pythonEnabled.value = enabled
                    if (!enabled) withContext(Dispatchers.Main) { focusPython(null) }
                    configurationViewModel.dispatch(ConfigurationIntent.RefreshPython)
                }
            }
        }
        sessionScope.launch {
            languageRegistry.openDocuments.map(::hasSpringConfiguration).distinctUntilChanged().collect { open ->
                if (open) refreshPluginScope()
            }
        }
        pluginRefreshJob =
            sessionScope.launch {
                pluginRefresh.receiveAsFlow().collectLatest {
                    delay(PROJECT_WATCH_REFRESH_DEBOUNCE_MS)
                    val previous = projectPlugins.features.value
                    val next = scanPlugins()
                    projectPlugins.features.value = next
                    if (pythonEnabled.value && (previous.python || next.python)) {
                        configurationViewModel.dispatch(ConfigurationIntent.RefreshPython)
                    }
                }
            }
        sessionScope.launch {
            languageRegistry.openDocuments.first { documents -> "java" in documents.values }
            requestJavaLevels()
        }
        sessionScope.launch {
            settingsService.languages.map { it.dotNet }.distinctUntilChanged().drop(1).collect {
                editorViewModel.csharpFormatOnSave = it.formatOnSave
                if (dotNet.state.value.entry != null) dotNet.dispatch(DotNetIntent.Refresh)
            }
        }
        if (gradle.state.value.project != null) {
            sessionScope.launch {
                languageRegistry.openDocuments.first { documents ->
                    documents.any { (uri, language) ->
                        !isGradleScript(uri) && (language == "java" || language == "kotlin" || language == "groovy")
                    }
                }
                requestGradleModel()
            }
        }

        // Keep editor gutter VCS markers in sync with the active document and git state
        sessionScope.launch { observeGitLineMarkers() }
        sessionScope.launch { observeProjectFileEvents() }
        sessionScope.launch { monitorIndexes(workspaceIndex, kotlinIndex, searchIndex) }
        sessionScope.launch { observeAgentCheckEdits() }
        if (java.lang.Boolean.getBoolean("jetaprog.index.idle")) {
            sessionScope.launch {
                editorViewModel.state.first { it.activeDocumentUri != null }
                delay(3000)
                val busy = { foregroundBusy() || heapUnderPressure(80) }
                while (busy() || indexPower.onBattery()) delay(1000)
                val current =
                    editorViewModel.state.value.activeDocumentUri
                        ?.value
                val active = current?.takeIf { it.startsWith("file:") }?.filePath()
                val priority = (listOfNotNull(active) + openFilePaths()).distinct().take(12)
                workspaceIndex.warm(priority.filter(workspaceSymbolIndexer::canIndex), busy)
                if (projectPlugins.features.value.kotlin) {
                    kotlinIndex.warm(priority.filter { it.endsWith(".kt") || it.endsWith(".kts") }, busy)
                }
            }
        }

        // Keep the plugin editor surface aligned with tab switches initiated by the UI.
        sessionScope.launch {
            editorViewModel.state
                .map { it.activeDocumentUri }
                .distinctUntilChanged()
                .collect { uri ->
                    val editor = uri?.let(editorServiceBridge::editorFor)
                    editorService.setActiveEditor(editor)
                    editorService.setVisibleEditors(editor?.let(::listOf).orEmpty())
                }
        }
    }

    /**
     * Re-indexes a single file in the symbol indexes.
     *
     * Call after a file is saved or opened so navigation stays in sync with edits;
     * each index ignores files it does not understand.
     */
    public fun reindexFile(path: String) {
        searchIndex.invalidate(path, membershipChanged = false)
        if (WorkspaceSymbolIndexService.isExcluded(projectPath, path)) return
        sessionScope.launch { updateSymbolIndexes(path) }
    }

    /** Rebuild resident symbol scopes only. File lists and literal filters refill on the next search. */
    internal suspend fun rebuildProjectIndexes() {
        searchIndex.clear()
        kotlinIndex.rescan()
        withContext(Dispatchers.IO) { scripts.invalidateCache() }
        workspaceIndex.rescan()
    }

    private val doubleShift = DoubleShiftGesture(keymapManager)

    private val _ideActionRequests = MutableSharedFlow<String>(extraBufferCapacity = IDE_ACTION_REQUEST_BUFFER)

    /** Resolves shell shortcuts to their actions, once per key press. */
    private val ideActions = IdeActions(keymapManager)

    /**
     * Shell actions triggered by their shortcuts (File and Run menus, tool
     * windows), as [su.kidoz.jetaprog.app.keymap.IdeActions] ids. The main
     * screen collects this and runs each one the way its menu item does, since
     * they change layout state only the shell owns.
     */
    public val ideActionRequests: SharedFlow<String> = _ideActionRequests.asSharedFlow()

    /**
     * Handles an IDE-wide key event for navigation shortcuts.
     *
     * Routed from the window's preview key handler. Recognizes the [su.kidoz.jetaprog.app.keymap.KeymapManager]
     * navigation chords (Go to Class/File/Symbol, declaration, usages, structure, back/forward)
     * plus double-Shift for Search Everywhere. Shell shortcuts are forwarded to
     * [ideActionRequests] instead, unless an in-window modal dialog is open.
     *
     * @return true when the event triggered a navigation or shell action and should not propagate.
     */
    public fun handleKeyEvent(
        event: KeyEvent,
        modalOpen: Boolean = false,
    ): Boolean {
        // While a navigation popup is open it owns the keyboard.
        val navState = navigationViewModel.state.value
        val popupOpen =
            navState.isSearchPopupVisible ||
                navState.isFileStructureVisible ||
                navState.isQuickDefinitionVisible ||
                navState.isUsagesPopupVisible ||
                navState.hierarchy != null ||
                navState.isRecentFilesVisible ||
                palette.value
                    ?.state
                    ?.value
                    ?.isVisible == true
        if (modalOpen || popupOpen) {
            keymapManager.sequence.reset()
            if (event.type == KeyEventType.KeyUp) ideActions.onKeyEvent(event)
            return false
        }
        if (keymapManager.sequence.preview(event, keymapManager.bindings.value)) return true
        val ideAction = ideActions.onKeyEvent(event)

        if (event.type == KeyEventType.KeyDown &&
            keymapManager.findAction(event) == CommandActions.COMMAND_PALETTE
        ) {
            commandPaletteViewModel.dispatch(CommandPaletteIntent.Show)
            return true
        }

        if (doubleShift.onKeyEvent(event)) {
            sessionScope.launch {
                navigationViewModel.processIntent(NavigationIntent.ShowSearchPopup(SearchMode.ALL))
            }
            return true
        }

        // Shell chords are consumed even while held: their auto-repeat must neither
        // run the action again nor reach the focused component on its own.
        if (ideActions.isShortcut(event)) {
            if (ideAction != null) _ideActionRequests.tryEmit(ideAction)
            return true
        }

        if (event.type == KeyEventType.KeyDown &&
            keymapManager.findAction(event) == NavigationActions.RENAME
        ) {
            startRename()
            return true
        }

        if (event.type == KeyEventType.KeyDown) {
            when (keymapManager.findAction(event)) {
                NavigationActions.GOTO_DECLARATION -> {
                    val active = editorViewModel.state.value.activeTab
                    if (active?.replacementPreview != null) {
                        editorViewModel.dispatch(EditorIntent.GoToDefinition)
                        return true
                    }
                }

                NavigationActions.NEXT_ERROR -> {
                    editorViewModel.dispatch(EditorIntent.GoToNextDiagnostic)
                    return true
                }

                NavigationActions.PREV_ERROR -> {
                    editorViewModel.dispatch(EditorIntent.GoToPreviousDiagnostic)
                    return true
                }
            }
        }
        val editorState = editorViewModel.state.value
        val cursor = editorState.cursor.position
        return handleNavigationKeyEvent(
            event = event,
            viewModel = navigationViewModel,
            library = editorState.activeTab?.library,
            currentFilePath =
                editorState.activeTab
                    ?.takeIf { it.library == null }
                    ?.uri
                    ?.value
                    ?.filePath() ?: "",
            currentFileName = editorState.activeTab?.name ?: "",
            currentLine = cursor.line,
            currentColumn = cursor.column,
            scope = sessionScope,
            keymapManager = keymapManager,
        )
    }

    /**
     * Watches the project tree for file events (editor saves, external edits,
     * branch switches): every event re-indexes its file, and the Git state — the
     * panel, branch chip and editor gutters — refreshes once a burst has settled.
     *
     * The two must not share one `collectLatest`: it cancelled the in-flight
     * re-index whenever the next event arrived, so a checkout or build silently
     * dropped index updates for every file but the last.
     */
    private suspend fun observeProjectFileEvents() =
        observeProjectFiles(
            projectPath = projectPath,
            fileSystem = fileSystem,
            editor = editorViewModel,
            refreshGit = gitViewModel::refreshIfIdle,
            debounceMillis = PROJECT_WATCH_REFRESH_DEBOUNCE_MS,
            invalidate = searchIndex::onEvent,
        ) { event ->
            if (event.type == FileSystemEventType.RESCAN) {
                kotlinIndex.rescan()
                workspaceIndex.rescan()
                agentSessionViewModel.invalidateCheckEvidence()
            }
            if (!event.isDirectory || event.type == FileSystemEventType.RESCAN) {
                prologServers.changed(event.path, event.type)
            }
            if (!event.isDirectory) dotNet.fileChanged(event.path, event.type == FileSystemEventType.MODIFIED)
            if (!event.isDirectory && isCheckInput(projectPath, event.path)) {
                agentSessionViewModel.invalidateCheckEvidence()
            }
            val changed = File(event.path)
            if (event.type == FileSystemEventType.RESCAN || changed.name == ".gitignore" ||
                changed.invariantSeparatorsPath.endsWith("/.git/info/exclude")
            ) {
                invalidateGitignore()
            }
            if (event.type == FileSystemEventType.RESCAN || affectsGradleScripts(event.path)) {
                gradleScripts.models = emptyMap()
            }
            if (!event.isDirectory) maven.invalidate(changed)
            if (event.isDirectory || pluginScan.relevant(changed, event.type == FileSystemEventType.MODIFIED)) {
                refreshPluginScope()
            }
            if (changed.name in jvmProjectMarkers) {
                val open = languageRegistry.openDocuments.value.values
                if ("java" in open) javaServers.refresh()
                if ("kotlin" in open) kotlinServers.refresh()
            }
            if (changed.name in CFamilyProject.markers &&
                languageRegistry.openDocuments.value.values
                    .any { it == "c" || it == "cpp" }
            ) {
                clangdServers.refresh()
            }
            if (changed.name == "meson.build" &&
                languageRegistry.openDocuments.value.values
                    .any { it == "vala" || it == "vapi" }
            ) {
                valaServers.refresh()
            }
            if ((changed.name == "go.mod" || changed.name == "go.work") &&
                "go" in languageRegistry.openDocuments.value.values
            ) {
                goServers.refresh()
            }
            if (changed.name == "Cargo.toml") {
                if ("rust" in languageRegistry.openDocuments.value.values) rustServers.refresh()
                cargoRefresh.trySend(Unit)
            } else if (changed.extension == "rs" && event.type != FileSystemEventType.MODIFIED) {
                cargoRefresh.trySend(Unit)
            }
            if (changed.name in JavaScriptProjects.markers) scripts.settingsChanged()
            if (changed.name in JavaScriptProjects.markers &&
                languageRegistry.openDocuments.value.values
                    .any { it == "javascript" || it == "typescript" }
            ) {
                frontendServers.refresh()
            }
            if (pythonEnabled.value && changed.affectsPythonEnvironment()) {
                val model = tools.value
                if (model != null) {
                    model.dispatch(PythonIntent.Refresh)
                } else if (languageRegistry.openDocuments.value.containsValue("python")) {
                    pythonServers.refresh()
                }
            }
            if (!event.isDirectory) javaSupport.fileChanged(event.path)
            reindexChangedFile(event)
        }

    /**
     * Updates the symbol indexes for a single changed file. Deleted files are
     * dropped from both indexes; each index ignores files it does not understand.
     */
    private suspend fun reindexChangedFile(event: FileSystemEvent) {
        val path = event.path
        if (event.isDirectory) {
            if (event.type != FileSystemEventType.CREATED && event.type != FileSystemEventType.DELETED) return
            if (WorkspaceSymbolIndexService.isExcluded(projectPath, path, directory = true)) return
            kotlinIndex.subtree(path) {
                kotlinSymbolIndex.removeDirectory(path)
                kotlinSymbolIndex.indexDirectory(projectPath, path)
            }
            workspaceIndex.subtree(path) {
                scripts.removeDirectory(path)
                workspaceSymbolIndex.removeDirectory(path)
                workspaceSymbolIndexService.indexWorkspace(projectPath, path)
            }
        } else if (!WorkspaceSymbolIndexService.isExcluded(projectPath, path)) {
            updateSymbolIndexes(path)
        }
    }

    private suspend fun updateSymbolIndexes(path: String) {
        if (isKotlinSource(path)) kotlinIndex.changed(path)
        if (workspaceSymbolIndexer.canIndex(path)) workspaceIndex.changed(path)
    }

    @Volatile
    private var lastEditNanos: Long? = null

    private fun foregroundBusy(): Boolean =
        gradle.state.value.isRunning || maven.state.value.busy ||
            lastEditNanos?.let { System.nanoTime() - it < 1_000_000_000L } == true

    /** Unsaved editor changes also invalidate command results, before a disk event arrives. */
    private suspend fun observeAgentCheckEdits() {
        val versions = mutableMapOf<String, Int>()
        editorViewModel.state.collect { state ->
            agentSessionViewModel.setCheckUnsavedEdits(
                state.tabs.any {
                    it.isDirty &&
                        it.uri.value
                            .filePath()
                            .startsWith(projectPath + File.separator)
                },
            )
            val worktree = agentSessionHost.worktree.value
            val worktreePath = worktree?.state?.value?.workspacePath
            worktree?.setCheckUnsavedEdits(
                state.tabs.any {
                    it.isDirty &&
                        it.uri.value
                            .filePath()
                            .startsWith(worktreePath + File.separator)
                },
            )
            val path = state.activeDocumentUri?.value?.filePath() ?: return@collect
            val previous = versions.put(path, state.documentVersion)
            val dirty = state.tabs.any { it.uri == state.activeDocumentUri && it.isDirty }
            if (dirty && previous != state.documentVersion) {
                lastEditNanos = System.nanoTime()
                if (path.startsWith("${projectPath.trimEnd('/')}/")) agentSessionViewModel.invalidateCheckEvidence()
                if (worktreePath != null && path.startsWith("$worktreePath/")) worktree.invalidateCheckEvidence()
            }
        }
    }

    private suspend fun observeGitLineMarkers() {
        val activeDocument =
            editorViewModel.state
                .map { state ->
                    val isDirty = state.tabs.getOrNull(state.activeTabIndex)?.isDirty ?: false
                    state.activeDocumentUri?.value to isDirty
                }.distinctUntilChanged()
        val gitChanges =
            gitViewModel.state
                .map { it.staged to it.unstaged }
                .distinctUntilChanged()

        combine(activeDocument, gitChanges) { document, _ -> document }
            .collect { (uri, isDirty) -> refreshGitLineMarkers(uri, isDirty) }
    }

    private suspend fun refreshGitLineMarkers(
        uri: String?,
        isDirty: Boolean,
    ) {
        if (uri == null || !uri.startsWith("file://")) {
            editorViewModel.dispatch(EditorIntent.SetLineChangeMarkers(emptyMap()))
            return
        }
        // While the document has unsaved edits the disk-based diff is stale;
        // keep the last markers until the next save.
        if (isDirty) return

        val path = uri.filePath().removePrefix("$projectPath/")
        val markers =
            gitViewModel
                .lineChanges(path)
                .associate { change -> change.line to change.type.toLineChangeMarker() }
        editorViewModel.dispatch(EditorIntent.SetLineChangeMarkers(markers))
    }

    private fun GitLineChangeType.toLineChangeMarker(): LineChangeMarker =
        when (this) {
            GitLineChangeType.ADDED -> LineChangeMarker.ADDED
            GitLineChangeType.MODIFIED -> LineChangeMarker.MODIFIED
            GitLineChangeType.DELETED -> LineChangeMarker.DELETED
        }

    private suspend fun restoreWorkspaceState() {
        val state = projectDirectoryService.loadWorkspaceState().getOrNull() ?: return

        panelLayout.value = state.panelLayout
        treeExpansion.value = state.expandedPaths
        navigationService.seedRecentFiles(state.recentFiles)
        restoredSearchHistory = state.searchHistory.take(WorkspaceState.MAX_HISTORY_SIZE)
        restoredReplaceHistory = state.replaceHistory.take(WorkspaceState.MAX_HISTORY_SIZE)
        completionStatistics.restore(
            state.completionUsage.mapValues { (_, entry) ->
                CompletionStatistics.StatEntry(count = entry.count, lastUsed = entry.lastUsed)
            },
        )

        if (state.openTabs.isEmpty()) return

        val activeTab = state.openTabs.getOrNull(state.activeTabIndex)
        editorViewModel.perform(
            EditorIntent.RestoreSession(
                filePaths = state.openTabs.map { tab -> resolveWorkspacePath(tab.filePath) },
                activeTabIndex = state.activeTabIndex,
                cursors =
                    state.openTabs.associate { tab ->
                        resolveWorkspacePath(tab.filePath) to
                            TextPosition(
                                tab.cursor.line.coerceAtLeast(0),
                                tab.cursor.column.coerceAtLeast(0),
                            )
                    },
                cursor =
                    activeTab?.cursor?.let {
                        TextPosition(it.line.coerceAtLeast(0), it.column.coerceAtLeast(0))
                    },
            ),
        )
    }

    private fun resolveWorkspacePath(filePath: String): String =
        if (File(filePath).isAbsolute) filePath else "$projectPath/$filePath"

    private suspend fun saveWorkspaceState() {
        currentTerminal?.let { model -> recovery.update { it.copy(terminals = model.state.value.locations()) } }
        if (!recoveryStore.save()) notificationCenter.warning("Could not save workspace layout")
        val editorState = editorViewModel.state.value
        val existing =
            projectDirectoryService
                .loadWorkspaceState()
                .getOrDefault(WorkspaceState())
        val openTabs =
            editorState.tabs.mapNotNull { tab ->
                val uri = tab.uri.value
                if (!uri.startsWith("file://")) return@mapNotNull null
                val path = uri.filePath()
                val position = editorViewModel.openDocumentCursor(tab.uri) ?: TextPosition.Zero
                val cursor = CursorState(line = position.line, column = position.column)
                TabState(
                    filePath = path.removePrefix("$projectPath/"),
                    cursor = cursor,
                    isDirty = tab.isDirty,
                )
            }
        val searchState = currentTextSearch?.state?.value
        projectDirectoryService.saveWorkspaceState(
            existing.copy(
                openTabs = openTabs,
                activeTabIndex =
                    editorState.tabs
                        .take(editorState.activeTabIndex.coerceAtLeast(0))
                        .count { it.uri.value.startsWith("file://") }
                        .coerceAtMost(openTabs.lastIndex.coerceAtLeast(0)),
                expandedPaths = treeExpansion.value,
                panelLayout = panelLayout.value,
                recentFiles = navigationService.getRecentFiles(WorkspaceState.MAX_RECENT_FILES).map { it.filePath },
                searchHistory = searchState?.searchHistory ?: existing.searchHistory,
                replaceHistory = searchState?.replaceHistory ?: existing.replaceHistory,
                completionUsage =
                    completionStatistics.snapshot().mapValues { (_, entry) ->
                        CompletionUsageEntry(count = entry.count, lastUsed = entry.lastUsed)
                    },
            ),
        )
    }

    private suspend fun loadGradleModel() {
        gradleScripts.models = emptyMap()
        if (!gradleImportCoordinator.isGradleProject()) return
        val result =
            gradleImportCoordinator
                .importModel()
                .onSuccess { model ->
                    gradleScripts.models = model.scripts
                    gradle.imported(model)
                    gradleImportModel = model
                    kotlinClasspathResolver = GradleClasspathResolver(projectPath, model)
                }
        javaSupport.imported(result)
        if (result.isSuccess) refreshPluginScope()
    }

    /**
     * Reimports the Gradle project model and refreshes module-aware Kotlin classpaths.
     * The previous successful model remains active if synchronization fails.
     */
    public fun syncGradleProject() {
        if (!initialGradleImport.isInitialized() && gradle.state.value.project != null) {
            requestGradleModel()
        } else {
            sessionScope.launch { loadGradleModel() }
        }
    }

    private suspend fun monitorIndexes(vararg indexes: ResidentIndex) {
        settingsService.settings
            .map { settings ->
                val policy = settings.performance
                val idle = if (policy.automaticUnloading) policy.indexIdleMinutes else 0
                idle to policy.indexHeapPercent
            }.distinctUntilChanged()
            .collectLatest { (idle, threshold) ->
                monitorIndexPressure(*indexes, idleMinutes = idle, heapPercent = threshold)
            }
    }

    private fun agentFileSearch(service: NavigationService): suspend (String) -> List<MentionMatch> =
        { query ->
            service.searchFiles(query, SearchScope.PROJECT, MENTION_FILE_LIMIT).map { result ->
                val path = result.target.filePath
                MentionMatch(label = File(path).name.ifBlank { result.target.name }, path = path)
            }
        }

    /**
     * The second agent session. Its working directory is the linked checkout, and it does not
     * receive the main project's editor context or IDE tools.
     */
    private fun worktreeAgent(tree: AgentWorktree): AgentSessionViewModel {
        // A linked checkout can have different compiler settings. Never run its build or reuse the main model.
        val owner = SupervisorJob(sessionScope.coroutineContext[Job])
        val checkoutScope = CoroutineScope(sessionScope.coroutineContext + owner)
        val levels = SessionJavaLevels(checkoutScope, tree.path, PROJECT_WATCH_REFRESH_DEBOUNCE_MS)
        val treeIndex = ProjectSearchIndex(fileSystem, tree.path)
        checkoutScope.launch { monitorIndexes(treeIndex) }
        return AgentSessionViewModel(
            projectPath = tree.path,
            fileSystem = fileSystem,
            historyProcesses = processes,
            workspaceReviewSource = GitAgentWorkspaceReviewSource(processes, tree.path),
            ideMcpEndpoint = { null },
            editorContext = { editorSnippet(tree.path, editorViewModel.state.value) },
            javaContext = { files ->
                levels.forContext(files, projectPlugins.features.value.java).agentContext(files, emptyMap())
            },
            javaBuildLevel = levels::buildLevel,
            awaitJavaBuildLevel = { path -> levels.awaitLevels().buildLevelFor(path) },
            mentionSearch =
                agentFileSearch(
                    DefaultNavigationService(
                        lspClient = null,
                        fileSystem = fileSystem,
                        workspacePath = tree.path,
                        projectFiles = treeIndex::files,
                    ),
                ),
            openInIdeDiff = { absolutePath ->
                editorViewModel.dispatch(EditorIntent.OpenFile(absolutePath))
            },
            openInEditor = { absolutePath, line -> openAgentFileLocation(absolutePath, line) },
            openJavaFinding = { editorViewModel.dispatch(it) },
            openDocumentContent = ::openDocumentContent,
            isEditorDirty = { absolutePath -> editorHasUnsavedBuffer(absolutePath) },
            onWorkspaceFilesChanged = { paths -> reloadWorkspaceFiles(paths) },
            checkout = AgentCheckout.WORKTREE,
            onBringBack = { changes ->
                val outcome = agentSessionViewModel.importBroughtChanges(changes)
                if (outcome.imported > 0) agentHostSlot?.showMain()
                outcome
            },
            discoverCatalog = ::scanAgentCatalog,
            agentChoice = agentChoice.forWorktree(),
            remembersAgentChoice = false,
        ).also { agent ->
            agent.observeEditorAvailability(editorViewModel.state)
            checkoutScope.launch(Dispatchers.Main) {
                levels.levels.collect { agent.refreshJavaReview() }
            }
            checkoutScope.launch {
                fileSystem.watchProject(tree.path).collect { event ->
                    treeIndex.onEvent(event)
                    if (!event.isDirectory) {
                        levels.fileChanged(event.path)
                        if (isCheckInput(tree.path, event.path)) agent.invalidateCheckEvidence()
                    }
                }
            }
            worktreeWatchers.put(tree.path, owner)?.cancel()
        }
    }

    /** Opens a project-contained file from the agent surface, jumping to a one-based [line] when present. */
    private fun openAgentFileLocation(
        absolutePath: String,
        line: Int?,
    ) {
        if (line != null) {
            editorViewModel.dispatch(
                EditorIntent.NavigateTo(
                    path = absolutePath,
                    position = TextPosition(line = (line - 1).coerceAtLeast(0), column = 0),
                ),
            )
        } else {
            editorViewModel.dispatch(EditorIntent.OpenFile(path = absolutePath, requestFocus = true))
        }
    }

    /** Whether [absolutePath] is open with unsaved edits. */
    private fun editorHasUnsavedBuffer(absolutePath: String): Boolean {
        val uri = DocumentUri.file(absolutePath)
        return editorViewModel.state.value.tabs
            .any { it.uri == uri && it.isDirty }
    }

    /** Reloads editor buffers and Git status after the agent rewrites files. */
    private fun reloadWorkspaceFiles(paths: List<String>) {
        paths.forEach { path -> editorViewModel.dispatch(EditorIntent.ReloadFile(path)) }
        gitViewModel.refreshIfIdle()
    }

    private fun kotlinClasspath(filePath: String?): List<String> {
        if (filePath != null && isGradleScript(filePath)) {
            return gradleScripts.models[filePath]?.classpath.orEmpty()
        }
        if (filePath != null) {
            val file = File(projectPath).resolve(filePath).normalize()
            val module =
                maven.state.value.resolved
                    ?.owner(file)
            if (module != null && module.sources.any { file.toPath().startsWith(it.toPath()) }) {
                val test =
                    file.toPath().startsWith(module.directory.resolve("src/test").toPath()) ||
                        file.toPath().startsWith(module.sources[1].toPath())
                return module.classpaths[if (test) "test" else "compile"].orEmpty()
            }
        }
        val resolver = kotlinClasspathResolver ?: return emptyList()
        return filePath?.let(resolver::classpathFor) ?: resolver.workspaceClasspath()
    }

    /**
     * Shuts down all project-scoped services in order. Disable [saveWorkspace] for failed startup.
     */
    public suspend fun shutdown(saveWorkspace: Boolean = true) {
        tests.dispose()
        packages.dispose()
        agentAttention.close()
        if (libraryDelegate.isInitialized()) {
            library.dispose()
        }
        parallelAgents.shutdown()
        github.shutdown()
        automation.shutdown()
        portForwards.shutdown()
        sshChat.value?.shutdown()
        agentSessionHost.shutdown()
        maven.cancel()
        gradle.tools.dispose()
        gradle.history.clear()
        executionOrchestrator.dispose()
        if (saveWorkspace) saveWorkspaceState()
        pluginRefreshJob?.cancelAndJoin()
        prologServerJob?.cancelAndJoin()
        projectPlugins.stop()
        pluginManager.shutdown()
        embeddedServerRegistry.shutdownAll()
        kotlinSemanticAnalyzer.dispose()
        languageRegistry.shutdown()
        editorViewModel.dispose()
        palette.value?.dispose()
        currentTerminal?.dispose()
        currentTextSearch?.dispose()
        repositorySetup.dispose()
        versionControl.dispose()
        gitViewModel.dispose()
        releaseTools?.cancel()
        tools.value?.dispose()
        configurationViewModel.dispose()
        databaseViewModel.dispose()
        debugger.dispose()
        embeddedServerRegistry.dispose()
        sessionScope.coroutineContext[Job]?.cancelAndJoin()
        kotlinx.coroutines.withTimeoutOrNull(1000) { navigationLinks.flush() }
        scripts.clear()
        searchIndex.clear()
    }

    override fun dispose() {
        keymapManager.sequence.reset()
        palette.value?.dispose()
        currentTerminal?.dispose()
        currentTextSearch?.dispose()
        tests.dispose()
        packages.dispose()
        if (libraryDelegate.isInitialized()) library.dispose()
        agentAttention.close()
        maven.cancel()
        gradle.tools.dispose()
        gradle.history.clear()
        debugger.dispose()
        sessionScope.cancel()
        scripts.clear()
        searchIndex.clear()
        kotlinSemanticAnalyzer.dispose()
        pythonConsoleCommandDisposable?.dispose()
        pythonConsoleCommandDisposable = null
        dotNetCommandDisposables.forEach { it.dispose() }
        dotNetCommandDisposables.clear()
        if (dotNetWatchRunnerDelegate.isInitialized()) dotNetWatchRunner.closeActive()
    }

    private val dotNetCommandDisposables = mutableListOf<Disposable>()
    private var dotNetCommandsRegistered = false
    private val nuGetVersionCatalog by lazy {
        su.kidoz.jetaprog.build.dotnet
            .NuGetVersionCatalog()
    }
    private val ilSpyDecompiler by lazy {
        su.kidoz.jetaprog.build.dotnet.IlSpyDecompiler(
            su.kidoz.jetaprog.platform.process
                .JvmProcessExecutor(),
            dotNetTools(),
        )
    }
    private val dotNetWatchRunnerDelegate =
        lazy {
            su.kidoz.jetaprog.app.dotnet
                .DotNetWorkbenchTools(dotNetTools, processes, sessionScope)
        }
    internal val dotNetWatchRunner by dotNetWatchRunnerDelegate

    /** Create the MVI model for the .NET bottom workbench. */
    internal fun createDotNetWorkbench(): su.kidoz.jetaprog.app.dotnet.DotNetWorkbenchModel =
        su.kidoz.jetaprog.app.dotnet.DotNetWorkbenchModel(
            root = projectPath,
            workspaceProvider = { dotNet.state.value },
            clients = dotNetWatchRunner,
            openFileAt = { path, line ->
                editorViewModel.dispatch(
                    su.kidoz.jetaprog.editor.state.EditorIntent.NavigateTo(
                        path = path,
                        position = TextPosition(line.coerceAtLeast(0), 0),
                    ),
                )
            },
        )

    private fun registerDotNetSessionCommands() {
        if (dotNetCommandsRegistered) return
        dotNetCommandsRegistered = true
        dotNetCommandDisposables +=
            commandService.registerCommand("dotnet.organizeUsings") {
                organizeCSharpUsings()
            }
        dotNetCommandDisposables +=
            commandService.registerCommand("dotnet.decompileType") { args ->
                val typeName = args.filterIsInstance<String>().firstOrNull()
                decompileCSharpCommand(typeName)
            }
    }

    private suspend fun organizeCSharpUsings(): String {
        val active = editorViewModel.state.value
        if (active.languageId.value != "csharp" || active.activeDocumentUri == null) {
            return "Open a C# file to organize usings"
        }
        val document =
            su.kidoz.jetaprog.app.adapter
                .TextDocumentAdapter(active)
        val lines = active.content.lines()
        val endLine = (lines.size - 1).coerceAtLeast(0)
        val fullRange = TextRange(TextPosition(0, 0), TextPosition(endLine, lines.lastOrNull()?.length ?: 0))
        val titles = setOf("Sort Usings", "Remove unnecessary usings")
        var actions =
            languageRegistry
                .provideLspCodeActions(
                    document,
                    fullRange,
                    CodeActionContext(diagnostics = emptyList(), only = listOf(CodeActionKind.SourceOrganizeImports)),
                ).filter { it.title in titles }
        if (actions.isEmpty()) {
            actions =
                languageRegistry
                    .provideLspCodeActions(
                        document,
                        fullRange,
                        CodeActionContext(diagnostics = emptyList()),
                    ).filter { it.title in titles }
        }
        var applied = 0
        for (action in actions) {
            val edit = action.edit ?: action.resolveEdit?.invoke() ?: continue
            val lspEdit =
                LspWorkspaceEdit(
                    changes = edit.changes.mapValues { (_, value) -> value.map { it.toLspTextEdit() } },
                )
            if (languageRegistry.applyWorkspaceEdit(action.title, lspEdit)) applied++
        }
        return if (applied > 0) {
            "Applied $applied Roslyn using action(s)"
        } else {
            "No Roslyn using actions available. Sync .NET and wait for Roslyn to start."
        }
    }

    private suspend fun decompileCSharpCommand(typeName: String?): String {
        val active = editorViewModel.state.value
        val source = active.content
        val word = typeName ?: wordAt(source, active.cursor.position)
        if (word.isBlank()) return "Place the caret on a type name or pass a type name argument"
        val filePath = active.activeDocumentUri?.value?.let { value -> runCatching { value.filePath() }.getOrNull() }
        val target = findAndCacheDecompiledType(word, filePath)
        return target?.let { "Decompiled $word to ${it.absolutePath}" }
            ?: "Could not locate type $word in referenced assemblies"
    }

    private suspend fun decompileCSharpAt(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? {
        val text =
            openDocumentContent(filePath)
                ?: withContext(kotlinx.coroutines.Dispatchers.IO) { fileSystem.readText(filePath).getOrNull() }
                ?: return null
        val word = wordAt(text, position)
        if (word.isBlank() || !word.first().isUpperCase()) return null
        val decompiled = findAndCacheDecompiledType(word, filePath) ?: return null
        return NavigationTarget(
            name = word,
            qualifiedName = word,
            kind = NavigationSymbolKind.CLASS,
            filePath = decompiled.absolutePath,
            position = TextPosition.Zero,
            detail = "Decompiled from referenced assembly (ilspycmd)",
            library = LibraryDocument("ilspy", fileUri(decompiled.absolutePath), "csharp"),
            languageId = "csharp",
        )
    }

    private suspend fun findAndCacheDecompiledType(
        typeName: String,
        contextFile: String?,
    ): java.io.File? =
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.withTimeoutOrNull(DECOMPILE_TIMEOUT_MS) {
                val candidates = candidateAssembliesForDecompile(contextFile)
                val found =
                    ilSpyDecompiler.findType(typeName, candidates, maxAssemblies = 60) ?: return@withTimeoutOrNull null
                ilSpyDecompiler.decompileToCacheFile(found.second, found.first).getOrNull()
            }
        }

    private fun candidateAssembliesForDecompile(contextFile: String?): List<String> {
        val result = LinkedHashSet<String>()
        val workspace = dotNet.state.value
        val activeTarget = contextFile?.let { workspace.compilation(it) } ?: workspace.startup
        val targetsToUse = listOfNotNull(activeTarget) + workspace.targets.filter { it != activeTarget }
        for (target in targetsToUse) {
            val outputDir = target.output?.let { java.io.File(it).parentFile }
            val binDlls =
                outputDir?.listFiles { f -> f.isFile && f.extension.equals("dll", ignoreCase = true) }.orEmpty()
            for (dll in binDlls) result += dll.absolutePath
            for (pkg in target.packages) {
                val version = pkg.version ?: pkg.restoredVersion ?: continue
                val nugetCache = java.io.File(System.getProperty("user.home"), ".nuget/packages")
                val pkgDir = java.io.File(nugetCache, pkg.id.lowercase())
                val versionDir = java.io.File(pkgDir, version)
                val libDir =
                    java.io.File(versionDir, "lib").takeIf { it.isDirectory } ?: java.io.File(versionDir, "ref")
                val tfmDir = libDir.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name } ?: continue
                val dlls = tfmDir.listFiles { f -> f.isFile && f.extension.equals("dll", ignoreCase = true) }.orEmpty()
                for (dll in dlls) result += dll.absolutePath
            }
        }
        val cliFile = runCatching { java.io.File(dotNetTools().cli).canonicalFile }.getOrNull()
        val dotnetRoot = cliFile?.parentFile
        val sharedDir = dotnetRoot?.let { java.io.File(java.io.File(it, "shared"), "Microsoft.NETCore.App") }
        val runtimeDir = sharedDir?.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name }
        val preferred =
            listOf(
                "System.Private.CoreLib.dll",
                "System.Runtime.dll",
                "System.Collections.dll",
                "System.Linq.dll",
                "System.Net.Http.dll",
                "System.Threading.Tasks.dll",
            )
        val coreDlls = preferred.mapNotNull { name -> runtimeDir?.listFiles { f -> f.name == name }?.firstOrNull() }
        val otherDlls = runtimeDir?.listFiles { f -> f.extension.equals("dll", ignoreCase = true) }.orEmpty().toList()
        (coreDlls + otherDlls).forEach { result += it.absolutePath }
        return result.toList()
    }

    private fun wordAt(
        text: String,
        position: TextPosition,
    ): String {
        val lines = text.lines()
        val lineText = lines.getOrNull(position.line) ?: return ""
        val col = position.column.coerceIn(0, lineText.length)
        var start = col
        while (start > 0 && (lineText[start - 1].isLetterOrDigit() || lineText[start - 1] == '_')) start--
        var end = col
        while (end < lineText.length && (lineText[end].isLetterOrDigit() || lineText[end] == '_')) end++
        return lineText.substring(start, end)
    }

    private companion object {
        /** Debounce for repository file events before refreshing Git state. */
        const val PROJECT_WATCH_REFRESH_DEBOUNCE_MS = 400L
        const val DECOMPILE_TIMEOUT_MS = 25_000L

        /** How many project files the agent `@` menu asks navigation to return. */
        const val MENTION_FILE_LIMIT = 8

        /** Room for shell shortcut requests queued ahead of the main screen's collector. */
        const val IDE_ACTION_REQUEST_BUFFER = 16
    }
}

/** Moves [path] to the OS Trash when supported by the desktop environment. */
private fun moveFileToTrash(path: String): Boolean {
    if (!java.awt.Desktop.isDesktopSupported()) return false
    val desktop = java.awt.Desktop.getDesktop()
    if (!desktop.isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH)) return false
    return runCatching { desktop.moveToTrash(File(path)) }.getOrDefault(false)
}
