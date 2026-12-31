package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.North
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.South
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.AppVersion
import su.kidoz.jetaprog.app.JumpKind
import su.kidoz.jetaprog.app.JumpTarget
import su.kidoz.jetaprog.app.PendingProjectTransition
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import su.kidoz.jetaprog.app.SavedLayout
import su.kidoz.jetaprog.app.SplitTool
import su.kidoz.jetaprog.app.WorkflowTemplate
import su.kidoz.jetaprog.app.WorkspaceSplit
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.PullAction
import su.kidoz.jetaprog.app.agent.PullState
import su.kidoz.jetaprog.app.build.DotNetSelection
import su.kidoz.jetaprog.app.build.NuGetDialog
import su.kidoz.jetaprog.app.build.NuGetIntent
import su.kidoz.jetaprog.app.command.CommandPaletteIntent
import su.kidoz.jetaprog.app.database.DatabaseEffect
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseViewModel
import su.kidoz.jetaprog.app.database.GoToSql
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlReview
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.database.summary
import su.kidoz.jetaprog.app.gradle.GradleSyncState
import su.kidoz.jetaprog.app.jumpKey
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.AgentActions
import su.kidoz.jetaprog.app.keymap.CommandActions
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.FileActions
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.keymap.ToolWindowActions
import su.kidoz.jetaprog.app.keymap.VcsActions
import su.kidoz.jetaprog.app.launchProblem
import su.kidoz.jetaprog.app.library.Capture
import su.kidoz.jetaprog.app.library.LibraryIntent
import su.kidoz.jetaprog.app.library.LibraryKind
import su.kidoz.jetaprog.app.library.LibraryPanel
import su.kidoz.jetaprog.app.maven.MavenDialog
import su.kidoz.jetaprog.app.notification.Notification
import su.kidoz.jetaprog.app.notification.NotificationAction
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.app.previewToReview
import su.kidoz.jetaprog.app.python.PythonIntent
import su.kidoz.jetaprog.app.python.PythonToolsDialog
import su.kidoz.jetaprog.app.python.PythonWorkbenchPanel
import su.kidoz.jetaprog.app.python.pytestTargets
import su.kidoz.jetaprog.app.remote.AgentLocation
import su.kidoz.jetaprog.app.remote.RemoteRunDialog
import su.kidoz.jetaprog.app.remote.RemoteWorkspaceDialog
import su.kidoz.jetaprog.app.remote.SshEndpoint
import su.kidoz.jetaprog.app.remote.remoteCommand
import su.kidoz.jetaprog.app.replace
import su.kidoz.jetaprog.app.ui.agent.AgentActivityCenter
import su.kidoz.jetaprog.app.ui.agent.AgentCheckoutLoading
import su.kidoz.jetaprog.app.ui.agent.AgentDesktopAlerts
import su.kidoz.jetaprog.app.ui.agent.AgentFileDrag
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentPerspective
import su.kidoz.jetaprog.app.ui.agent.AgentSessionPicker
import su.kidoz.jetaprog.app.ui.agent.AgentSessionShortcutHints
import su.kidoz.jetaprog.app.ui.agent.AgentTaskSidebarState
import su.kidoz.jetaprog.app.ui.agent.AgentToolWindow
import su.kidoz.jetaprog.app.ui.agent.AgentUsageDashboard
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherActions
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherState
import su.kidoz.jetaprog.app.ui.agent.GitHubPullDialog
import su.kidoz.jetaprog.app.ui.agent.LocalAgentFileDrag
import su.kidoz.jetaprog.app.ui.agent.NewWorktreeDialog
import su.kidoz.jetaprog.app.ui.agent.ParallelAgentsDialog
import su.kidoz.jetaprog.app.ui.agent.ProjectTemplates
import su.kidoz.jetaprog.app.ui.agent.ReviewTaskComparison
import su.kidoz.jetaprog.app.ui.agent.RunBrowser
import su.kidoz.jetaprog.app.ui.agent.RunPage
import su.kidoz.jetaprog.app.ui.agent.WorkspaceAutomationDialog
import su.kidoz.jetaprog.app.ui.agent.WorktreeCloseDialog
import su.kidoz.jetaprog.app.ui.agent.appendPullEvidence
import su.kidoz.jetaprog.app.ui.agent.checkoutSummary
import su.kidoz.jetaprog.app.ui.agent.dockAgentToToolWindow
import su.kidoz.jetaprog.app.ui.agent.openActivity
import su.kidoz.jetaprog.app.ui.agent.preferences
import su.kidoz.jetaprog.app.ui.agent.restoreLayout
import su.kidoz.jetaprog.app.ui.agent.withActivity
import su.kidoz.jetaprog.app.ui.agent.worktreeCloseNotice
import su.kidoz.jetaprog.app.ui.command.CommandPaletteHost
import su.kidoz.jetaprog.app.ui.components.ActivityBadge
import su.kidoz.jetaprog.app.ui.components.ActivityBar
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.app.ui.components.BreadcrumbSegment
import su.kidoz.jetaprog.app.ui.components.BreadcrumbType
import su.kidoz.jetaprog.app.ui.components.Breadcrumbs
import su.kidoz.jetaprog.app.ui.components.BuildStatus
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.FileMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJEditorTabs
import su.kidoz.jetaprog.app.ui.components.IntelliJStatusBar
import su.kidoz.jetaprog.app.ui.components.ManageRecentProjects
import su.kidoz.jetaprog.app.ui.components.MenuBarItem
import su.kidoz.jetaprog.app.ui.components.MenuEntry
import su.kidoz.jetaprog.app.ui.components.MenuFocus
import su.kidoz.jetaprog.app.ui.components.NotificationOverlay
import su.kidoz.jetaprog.app.ui.components.NotificationSummary
import su.kidoz.jetaprog.app.ui.components.PlLanguageSelector
import su.kidoz.jetaprog.app.ui.components.RecentProjectActions
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.VerticalSplitter
import su.kidoz.jetaprog.app.ui.components.WindowMenu
import su.kidoz.jetaprog.app.ui.components.WorkspaceSidebar
import su.kidoz.jetaprog.app.ui.components.createBreadcrumbsFromPath
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.database.DatabaseConsoleBar
import su.kidoz.jetaprog.app.ui.database.DatabasePasswordPromptHost
import su.kidoz.jetaprog.app.ui.database.DatabaseQueryResultsPanel
import su.kidoz.jetaprog.app.ui.database.DatabaseToolWindow
import su.kidoz.jetaprog.app.ui.database.LocalDatabaseForwards
import su.kidoz.jetaprog.app.ui.database.LocalDatabaseWorkspace
import su.kidoz.jetaprog.app.ui.database.ResultView
import su.kidoz.jetaprog.app.ui.database.SqlContextBar
import su.kidoz.jetaprog.app.ui.database.SqlReviewDialog
import su.kidoz.jetaprog.app.ui.database.TableBrowser
import su.kidoz.jetaprog.app.ui.database.inlineTiming
import su.kidoz.jetaprog.app.ui.database.isSqlDocument
import su.kidoz.jetaprog.app.ui.database.languageIdForDialect
import su.kidoz.jetaprog.app.ui.database.rememberDatabaseWorkspace
import su.kidoz.jetaprog.app.ui.database.sqlScope
import su.kidoz.jetaprog.app.ui.database.sqlWarningRanges
import su.kidoz.jetaprog.app.ui.debug.BreakpointsDialog
import su.kidoz.jetaprog.app.ui.debug.DebugBottomContent
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DebugSidePanel
import su.kidoz.jetaprog.app.ui.debug.DebugStatus
import su.kidoz.jetaprog.app.ui.debug.QuickEvaluateDialog
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.dialogs.LocalModalFocus
import su.kidoz.jetaprog.app.ui.dialogs.RepositorySetupDialog
import su.kidoz.jetaprog.app.ui.dialogs.clone.CloneRepositoryDialog
import su.kidoz.jetaprog.app.ui.dialogs.clone.CloneRepositoryEffect
import su.kidoz.jetaprog.app.ui.dialogs.clone.CloneRepositoryIntent
import su.kidoz.jetaprog.app.ui.dialogs.configuration.RunConfigurationDialog
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerEffect
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerHost
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerIntent
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerPurpose
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerRequest
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectDialog
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectEffect
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectIntent
import su.kidoz.jetaprog.app.ui.dialogs.rename.RenameDialog
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsDialog
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsEffect
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.JavaSettingsPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.javaLabel
import su.kidoz.jetaprog.app.ui.editor.BindEditorLineCommands
import su.kidoz.jetaprog.app.ui.editor.CodeEditor
import su.kidoz.jetaprog.app.ui.editor.EditorBreakpoints
import su.kidoz.jetaprog.app.ui.editor.EditorDebugInfo
import su.kidoz.jetaprog.app.ui.editor.EditorHistory
import su.kidoz.jetaprog.app.ui.editor.EditorLineCommands
import su.kidoz.jetaprog.app.ui.editor.EditorLineIndexCache
import su.kidoz.jetaprog.app.ui.editor.EmptyEditorPlaceholder
import su.kidoz.jetaprog.app.ui.editor.GutterRunTarget
import su.kidoz.jetaprog.app.ui.editor.ImageViewer
import su.kidoz.jetaprog.app.ui.editor.LocalEditorHistory
import su.kidoz.jetaprog.app.ui.editor.LocalEditorLineCache
import su.kidoz.jetaprog.app.ui.editor.LocalEditorLineCommands
import su.kidoz.jetaprog.app.ui.editor.MarkdownEditor
import su.kidoz.jetaprog.app.ui.editor.MissingFileBar
import su.kidoz.jetaprog.app.ui.editor.SvgEditor
import su.kidoz.jetaprog.app.ui.editor.evaluationSelection
import su.kidoz.jetaprog.app.ui.editor.recoveryRequest
import su.kidoz.jetaprog.app.ui.editor.rememberCSharpGutter
import su.kidoz.jetaprog.app.ui.editor.rememberLspInlayHints
import su.kidoz.jetaprog.app.ui.editor.toEditorUsageHighlights
import su.kidoz.jetaprog.app.ui.mcp.McpApprovalHost
import su.kidoz.jetaprog.app.ui.navigation.NavigationHost
import su.kidoz.jetaprog.app.ui.navigation.NavigationIntent
import su.kidoz.jetaprog.app.ui.navigation.SearchMode
import su.kidoz.jetaprog.app.ui.navigation.hierarchyIntent
import su.kidoz.jetaprog.app.ui.navigation.workspaceMatches
import su.kidoz.jetaprog.app.ui.panels.BottomPanel
import su.kidoz.jetaprog.app.ui.panels.BottomTab
import su.kidoz.jetaprog.app.ui.panels.BreadcrumbDirectoryPopup
import su.kidoz.jetaprog.app.ui.panels.BuildOutputPanel
import su.kidoz.jetaprog.app.ui.panels.FindInFilesPanel
import su.kidoz.jetaprog.app.ui.panels.ProblemsContent
import su.kidoz.jetaprog.app.ui.panels.ProjectFileDialogHost
import su.kidoz.jetaprog.app.ui.panels.ProjectPanel
import su.kidoz.jetaprog.app.ui.panels.PushDialog
import su.kidoz.jetaprog.app.ui.panels.RepositoryPicker
import su.kidoz.jetaprog.app.ui.panels.RunOutputPanel
import su.kidoz.jetaprog.app.ui.panels.SolutionExplorer
import su.kidoz.jetaprog.app.ui.panels.SolutionView
import su.kidoz.jetaprog.app.ui.panels.TestExplorer
import su.kidoz.jetaprog.app.ui.panels.TestResultsPanel
import su.kidoz.jetaprog.app.ui.panels.VcsChangesPanel
import su.kidoz.jetaprog.app.ui.panels.VcsHistoryPanel
import su.kidoz.jetaprog.app.ui.panels.VcsMainArea
import su.kidoz.jetaprog.app.ui.panels.WorkspaceTerminalPanel
import su.kidoz.jetaprog.app.ui.panels.needsPanelWorkspace
import su.kidoz.jetaprog.app.ui.panels.rememberDiffEditor
import su.kidoz.jetaprog.app.ui.panels.terminalFileIntent
import su.kidoz.jetaprog.app.ui.plugin.PluginDialogHost
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.app.ui.toolbar.BranchSelector
import su.kidoz.jetaprog.app.ui.toolbar.RunConfigurationSelector
import su.kidoz.jetaprog.app.ui.welcome.WelcomeEffect
import su.kidoz.jetaprog.app.ui.welcome.WelcomeIntent
import su.kidoz.jetaprog.app.ui.welcome.WelcomeScreen
import su.kidoz.jetaprog.app.viewmodel.AgentAttentionLink
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.RepositorySetupIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.app.viewmodel.VcsRoot
import su.kidoz.jetaprog.app.viewmodel.WorktreeClose
import su.kidoz.jetaprog.app.viewmodel.isPlSource
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.state.BuildResult
import su.kidoz.jetaprog.build.gradle.state.GradleIntent
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.build.gradle.test.GradleTestRun
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.configuration.ConfigurationEffect
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.SpringBootDevServerSettings
import su.kidoz.jetaprog.configuration.SpringBootSettings
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.SqlSchemaCompletion
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorEffect
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.NotificationType
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.EditorSettings
import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.vcs.GitChangeType
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File

/** Activity-bar items that render a panel in the left tool window. */
private val SIDEBAR_PANEL_ITEMS =
    setOf(
        ActivityBarItem.PROJECT,
        ActivityBarItem.VCS,
        ActivityBarItem.SOLUTION,
        ActivityBarItem.TEST_EXPLORER,
        ActivityBarItem.SEARCH,
        ActivityBarItem.AGENT,
        ActivityBarItem.DEBUG,
        ActivityBarItem.DATABASE,
    )

/**
 * Main screen of the JetaProg IDE - IntelliJ IDEA style.
 */
@Composable
internal fun MainScreen(window: ProjectWindow) {
    val app = window.app
    val session by app.session.collectAsState()
    val settingsState by app.settingsViewModel.state.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    // Handle New Project effects
    LaunchedEffect(app) {
        app.newProjectViewModel.effects.collect { effect ->
            when (effect) {
                is NewProjectEffect.ProjectCreated -> {
                    window.requestOpen(effect.path)
                    if (app.session.value?.projectPath == effect.path) {
                        app.notificationCenter.success(title = "Project created", message = effect.path)
                    }
                }

                // The wizard keeps the error alongside the editable options until retry.
                is NewProjectEffect.ShowError -> {
                    if (!app.newProjectViewModel.state.value.isVisible) {
                        app.notificationCenter.error(title = "Could not create project", message = effect.message)
                    }
                }

                is NewProjectEffect.OpenDirectoryPicker -> {
                    // Handled via onBrowseLocation callback
                }
            }
        }
    }

    // Global Settings effects
    LaunchedEffect(app) {
        app.settingsViewModel.effects.collect { effect ->
            when (effect) {
                is SettingsEffect.ShowError -> {
                    app.notificationCenter.error(title = "Settings", message = effect.message)
                }

                else -> {
                    // Do nothing
                }
            }
        }
    }

    // Every browse action goes through the IDE's own file picker; the picked
    // path comes back as a FilePickerEffect, routed by purpose below.
    val showFilePicker: (FilePickerRequest) -> Unit = { request ->
        app.filePickerViewModel.dispatch(FilePickerIntent.Show(request))
    }

    // Directory picker for new project location
    val browseLocation: () -> Unit = {
        showFilePicker(FilePickerRequest.newProjectLocation(app.newProjectViewModel.state.value.projectLocation))
    }

    // Open an existing project from the Welcome Hub via a directory picker.
    val openProjectFromWelcome: () -> Unit = {
        showFilePicker(FilePickerRequest.openProject(System.getProperty("user.home").orEmpty()))
    }

    // Route the file picker's result to whoever asked for it. This is the only
    // collector: effects are delivered once, so a second one would steal them.
    LaunchedEffect(app) {
        app.filePickerViewModel.effects.collect { effect ->
            when (effect) {
                is FilePickerEffect.Picked -> handlePickedPath(window, effect)
            }
        }
    }

    var welcomeRemote by remember(app) { mutableStateOf(false) }

    // Handle Welcome Hub effects
    LaunchedEffect(app) {
        app.welcomeViewModel.effects.collect { effect ->
            when (effect) {
                is WelcomeEffect.OpenProject -> {
                    window.requestOpen(effect.path)
                }

                is WelcomeEffect.ShowNewProject -> {
                    app.newProjectViewModel.dispatch(NewProjectIntent.Show)
                }

                is WelcomeEffect.BrowseToOpen -> {
                    openProjectFromWelcome()
                }

                WelcomeEffect.ShowRemote -> {
                    welcomeRemote = true
                }

                is WelcomeEffect.StartClone -> {
                    app.cloneRepositoryViewModel.dispatch(CloneRepositoryIntent.Show)
                }

                is WelcomeEffect.OpenInNewWindow -> {
                    window.openNewWindow(effect.path)
                }
            }
        }
    }

    // Project startup must survive removal of the Welcome Hub.
    LaunchedEffect(app.cloneRepositoryViewModel) {
        app.cloneRepositoryViewModel.effects.collect { effect ->
            when (effect) {
                is CloneRepositoryEffect.Cloned -> {
                    window.requestOpen(effect.projectPath)
                    if (app.session.value?.projectPath == effect.projectPath) {
                        app.notificationCenter.info(
                            title = "Repository cloned",
                            message = "Opened ${File(effect.projectPath).name}.",
                        )
                    }
                }
            }
        }
    }

    val currentSession = session
    if (currentSession == null) {
        // No project open — show the Welcome Hub.
        val welcomeSettingsState by app.settingsViewModel.state.collectAsState()
        Box(modifier = Modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
            WelcomeScreen(
                viewModel = app.welcomeViewModel,
                settingsViewModel = app.settingsViewModel,
                nowEpochMillis = System.currentTimeMillis(),
                onOpenSettings = { app.settingsViewModel.dispatch(SettingsIntent.Show) },
                modifier = Modifier.fillMaxSize(),
            )
            NotificationOverlay(center = app.notificationCenter)
            if (welcomeRemote) {
                RemoteWorkspaceDialog(window, onOpen = { path ->
                    welcomeRemote = false
                    coroutineScope.launch { window.requestOpen(path) }
                }, onDismiss = { welcomeRemote = false })
            }
            SettingsDialog(
                state = welcomeSettingsState,
                onIntent = { intent -> app.settingsViewModel.dispatch(intent) },
            )
            CloneRepositoryDialog(
                viewModel = app.cloneRepositoryViewModel,
                onBrowseDestination = {
                    showFilePicker(
                        FilePickerRequest.cloneDestination(
                            app.cloneRepositoryViewModel.state.value.destinationDirectory,
                        ),
                    )
                },
            )
            // New Project is reachable from the Welcome Hub, so its dialog lives here too.
            NewProjectDialog(
                viewModel = app.newProjectViewModel,
                onBrowseLocation = browseLocation,
            )
            // Above the dialogs that open it.
            FilePickerHost(viewModel = app.filePickerViewModel)
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val style = editorTextStyle()
        val measure = rememberTextMeasurer()
        val density = LocalDensity.current
        val codeWidth =
            remember(style, measure, density) {
                val sample = "M".repeat(Dimensions.editorMinColumns)
                with(density) {
                    measure
                        .measure(sample, style)
                        .size.width
                        .toDp()
                }
            }
        val panelBudget =
            maxWidth - codeWidth - Dimensions.editorFixedInsets.dp -
                Dimensions.activityBarWidth.dp - Dimensions.splitterHandleHitArea.dp - Dimensions.splitterThickness.dp
        val narrow = panelBudget < Dimensions.toolWindowMinWidth.dp
        // Preserve the saved selection while space is temporarily constrained.
        var selectedActivityItem by remember(currentSession) {
            mutableStateOf(
                currentSession.panelLayout.value
                    .restoredSidebar()
                    ?.takeUnless {
                        it == ActivityBarItem.AGENT && SplitTool.AGENT in currentSession.recovery.value.split
                    },
            )
        }
        var compactItem by remember(currentSession, narrow) {
            mutableStateOf(selectedActivityItem.takeIf { it == ActivityBarItem.AGENT })
        }
        val selected = if (narrow) compactItem else selectedActivityItem
        val sidebarLimit =
            if (narrow) Dimensions.toolWindowDefaultWidth.dp else minOf(panelBudget, Dimensions.toolWindowMaxWidth.dp)
        val platformUris = LocalUriHandler.current
        val projectUris =
            remember(currentSession, platformUris) {
                val editor = currentSession.editorViewModel
                ProjectUriHandler(
                    platformUris,
                    File(currentSession.projectPath),
                    document = {
                        editor.state.value.activeDocumentUri
                            ?.value
                            ?.filePath()
                            ?.let(::File)
                    },
                    open = { editor.dispatch(EditorIntent.OpenFile(it.path)) },
                    blocked = {
                        app.notificationCenter.warning(
                            title = "Link blocked",
                            message = "Unsupported link or file outside this project.",
                        )
                    },
                )
            }
        CompositionLocalProvider(
            LocalUriHandler provides projectUris,
            LocalAgentFileDrag provides remember(currentSession) { AgentFileDrag() },
        ) {
            WorkspaceViewportHost(currentSession) {
                MainScreenContent(
                    window = window,
                    narrowWorkspace = narrow,
                    sidebarLimit = sidebarLimit,
                    shortWorkspace = needsPanelWorkspace(maxHeight),
                    session = currentSession,
                    settingsState = settingsState,
                    selectedActivityItem = selected,
                    changeActivity = { item ->
                        if (narrow) {
                            compactItem = item
                        } else {
                            selectedActivityItem = item
                            currentSession.panelLayout.update { it.withSidebar(item) }
                        }
                    },
                    browseLocation = browseLocation,
                    coroutineScope = coroutineScope,
                )
            }
        }
    }
}

/** Hands a path chosen in the file picker to the feature that asked for it. */
private suspend fun handlePickedPath(
    window: ProjectWindow,
    picked: FilePickerEffect.Picked,
) {
    val app = window.app
    when (picked.purpose) {
        FilePickerPurpose.OPEN_PROJECT -> {
            window.requestOpen(picked.path)
        }

        FilePickerPurpose.NEW_PROJECT_LOCATION -> {
            app.newProjectViewModel.dispatch(NewProjectIntent.LocationSelected(picked.path))
        }

        FilePickerPurpose.CLONE_DESTINATION -> {
            app.cloneRepositoryViewModel.dispatch(CloneRepositoryIntent.SetDestinationDirectory(picked.path))
        }

        FilePickerPurpose.REPOSITORY_DIRECTORY -> {
            app.session.value
                ?.repositorySetup
                ?.dispatch(RepositorySetupIntent.Directory(picked.path))
        }

        FilePickerPurpose.OPEN_FILE -> {
            app.session.value
                ?.editorViewModel
                ?.dispatch(EditorIntent.OpenFile(picked.path))
        }

        FilePickerPurpose.SAVE_FILE_AS -> {
            app.session.value
                ?.editorViewModel
                ?.dispatch(EditorIntent.SaveAs(picked.path, picked.recovery))
        }
    }
}

/** Build information consumed outside the output panel. Log batches must not invalidate the editor. */
internal data class WorkspaceBuild(
    val project: GradleProject?,
    val isRunning: Boolean,
    val lastBuildResult: BuildResult?,
    val testRun: GradleTestRun?,
)

internal fun GradleState.workspaceBuild(): WorkspaceBuild = WorkspaceBuild(project, isRunning, lastBuildResult, testRun)

/** Only changes visible outside the editor and status bar should invalidate the workspace. */
internal data class WorkspaceEditor(
    val activeTabUri: DocumentUri?,
    val activeTabIndex: Int,
    val activeDocumentUri: DocumentUri?,
    val languageId: LanguageId,
    val caretSyncVersion: Long,
    val cursorLine: Int,
    val hasSelection: Boolean,
    val workspaceDiagnostics: List<WorkspaceDiagnostic>,
)

internal fun EditorState.workspaceEditor(): WorkspaceEditor =
    WorkspaceEditor(
        activeTab?.uri,
        activeTabIndex,
        activeDocumentUri,
        languageId,
        caretSyncVersion,
        cursor.position.line,
        cursor.hasSelection,
        workspaceDiagnostics,
    )

/**
 * Main screen content rendered when a project session is active.
 */
@Composable
@Suppress("LongParameterList")
private fun MainScreenContent(
    window: ProjectWindow,
    narrowWorkspace: Boolean,
    sidebarLimit: Dp,
    shortWorkspace: Boolean,
    session: ProjectSession,
    settingsState: su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState,
    selectedActivityItem: ActivityBarItem?,
    changeActivity: (ActivityBarItem?) -> Unit,
    browseLocation: () -> Unit,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
) {
    val app = window.app
    val bindings by app.keymapManager.bindings.collectAsState()
    val shortcuts = bindings.shortcuts
    // Layout persisted in the workspace state: seed the initial UI values once
    // per session and write changes back so they survive a restart.
    var selectedBottomTab by remember(session) {
        val saved =
            session.panelLayout.value
                .activeBottomPanel
        mutableStateOf(
            BottomTab.entries.firstOrNull {
                it.name == saved &&
                    !(it == BottomTab.TERMINAL && SplitTool.TERMINAL in session.recovery.value.split)
            },
        )
    }
    var layoutDialog by remember(session) { mutableStateOf(false) }
    val split by remember(session) { session.recovery.map { it.split }.distinctUntilChanged() }
        .collectAsState(session.recovery.value.split)
    val splitVisibility = remember(session) { SplitVisibility() }
    val splitAgent = SplitTool.AGENT in split
    val splitDiff = SplitTool.DIFF in split
    val splitTerminal = SplitTool.TERMINAL in split
    val editor = session.editorViewModel.state.collectAsState()
    val editorTabs = remember(editor) { derivedStateOf { editor.value.tabs } }
    val workspace by remember(editor) { derivedStateOf { editor.value.workspaceEditor() } }
    val editorSettings by session.editorViewModel.settings.collectAsState()
    session.packages.current
        .collectAsState()
        .value
        ?.let { NuGetDialog(it, session.dotNet, session.projectPath) }
    val buildApproval by app.gradleApprovals.requests.collectAsState()
    val saveRequest by session.launchConfirmation.requests.collectAsState()
    if (buildApproval == null && saveRequest == null) {
        MavenDialog(session.maven, session.configurationViewModel::dispatch) { file, line ->
            session.editorViewModel.dispatch(
                EditorIntent.NavigateTo(path = file.path, position = TextPosition(line, 0)),
            )
        }
    }
    val pythonEnabled by session.pythonEnabled.collectAsState()
    val pythonAnalysisState by session.pythonAnalysisSettings.collectAsState()
    val pythonTools by session.pythonTools.collectAsState()
    val python = pythonTools?.state?.collectAsState()?.value
    val pythonPath =
        workspace.activeDocumentUri?.value?.filePath()?.takeIf {
            pythonEnabled && (
                workspace.languageId == LanguageId.PYTHON ||
                    File(it).name in setOf("pyproject.toml", "uv.lock", "poetry.lock", "uv.toml")
            )
        }
    LaunchedEffect(session, pythonPath, workspace.languageId) {
        session.focusPython(pythonPath?.takeIf { workspace.languageId == LanguageId.PYTHON })
    }
    if (python?.open == true) {
        PythonToolsDialog(
            state = python,
            dirty =
                editor.value.tabs.any {
                    it.isDirty &&
                        (it.uri == workspace.activeDocumentUri || it.uri.value.endsWith("pyproject.toml"))
                },
            inline =
                editor.value.content
                    .lineSequence()
                    .any { it.trimEnd() == "# /// script" },
            dispatch = { pythonTools?.dispatch(it) },
        )
    }
    val javaLevels by session.javaLevels.collectAsState()
    val javaScope =
        remember(javaLevels, workspace.activeDocumentUri, workspace.languageId) {
            val uri = workspace.activeDocumentUri?.value
            if (workspace.languageId == LanguageId.JAVA && uri != null && uri.startsWith("file:")) {
                javaLevels.forFile(uri.filePath())
            } else {
                null
            }
        }
    val navigationState by session.navigationViewModel.state.collectAsState()
    // Visits are recorded by the editor, outside the navigation view model, so Back and
    // Forward availability is re-read whenever the shown document changes.
    LaunchedEffect(workspace.activeDocumentUri, workspace.activeTabIndex, workspace.caretSyncVersion) {
        session.navigationViewModel.processIntent(NavigationIntent.RefreshHistory)
    }
    // Ctrl/Cmd+Click in the editor: same path as the Go to Declaration shortcut.
    val goToDeclaration: (String, TextPosition) -> Unit = { uri, position ->
        coroutineScope.launch {
            val tab = editor.value.activeTab?.takeIf { it.uri.value == uri } ?: return@launch
            session.navigationViewModel.processIntent(
                NavigationIntent.GoToDeclaration(
                    tab.library?.displayPath ?: uri.filePath(),
                    position.line,
                    position.column,
                    tab.library,
                ),
            )
        }
    }
    // The editor context menu's Find Usages: same path as its shortcut.
    val findUsages: (String, TextPosition) -> Unit = { uri, position ->
        coroutineScope.launch {
            session.navigationViewModel.processIntent(
                NavigationIntent.ShowUsages(uri.filePath(), position.line, position.column),
            )
        }
    }
    // Printed next to those two items, the way the Navigate menu prints them.
    val goToDeclarationShortcut =
        app.keymapManager
            .getShortcut(
                NavigationActions.GOTO_DECLARATION,
            )?.toDisplayString(DefaultKeymap.isMac)
    val findUsagesShortcut =
        app.keymapManager
            .getShortcut(
                NavigationActions.FIND_USAGES,
            )?.toDisplayString(DefaultKeymap.isMac)
    val viewports = rememberWorkspaceViewports()
    LaunchedEffect(editorTabs, viewports) {
        snapshotFlow { editorTabs.value }.collect { tabs ->
            val open = tabs.map { it.uri }.toSet()
            viewports.editors.keys.retainAll(open)
            viewports.images.keys.retainAll(open)
        }
    }
    val build = session.gradle.state
    val gradleState by remember(build) {
        build.map { it.workspaceBuild() }.distinctUntilChanged()
    }.collectAsState(remember(build) { build.value.workspaceBuild() })
    val gradleSyncState by session.gradle.syncState.collectAsState()
    val configurationState by session.configurationViewModel.state.collectAsState()
    val vcs by session.versionControl.state.collectAsState()
    val changesOpen = selectedActivityItem == ActivityBarItem.VCS
    val historyOpen = selectedBottomTab == BottomTab.VCS
    val historyState = rememberSaveableStateHolder()
    var previewRequested by remember(session) { mutableStateOf(false) }
    val inVcs = changesOpen || historyOpen || previewRequested || splitDiff
    var requestedDiff by remember(session) { mutableStateOf<String?>(null) }
    var createdRoot by remember(session) { mutableStateOf<VcsRoot?>(null) }
    LaunchedEffect(session, inVcs, requestedDiff, createdRoot) {
        if (inVcs) {
            session.versionControl.open(workspace.activeTabUri?.value?.filePath(), requestedDiff, createdRoot)
        } else {
            createdRoot = null
            requestedDiff = null
        }
    }
    val review = if (inVcs) vcs.model else session.gitViewModel
    val activeGit = review as? GitViewModel
    val gitState by key(review) { review.state.collectAsState() }
    if (activeGit != null) {
        gitState.pushPreview?.let { preview ->
            PushDialog(
                preview = preview,
                repository = gitState.repositoryPath,
                busy = gitState.isBusy,
                onDismiss = activeGit::dismissPush,
                onConfirm = { force -> activeGit.confirmPush(preview, force) },
            )
        }
    }
    val selectorBranches =
        remember(gitState.branches, gitState.remoteBranches) { gitState.branches + gitState.remoteBranches }
    val projectGit by session.gitViewModel.state.collectAsState()
    val debugger by session.debugger.current.collectAsState()
    val debugState = debugger?.state?.collectAsState()?.value ?: session.currentDebug()
    val watchedExpressions = remember(debugState.watches) { debugState.watches.map { it.expr }.toSet() }
    val quickEvaluate: ((String) -> Unit)? =
        if (debugState.canEvaluate) {
            { expression -> session.debugViewModel.dispatch(DebugIntent.OpenQuickEvaluate(expression)) }
        } else {
            null
        }
    val openDebugLocation: (SourceLocation) -> Unit = { location ->
        session.editorViewModel.dispatch(
            EditorIntent.NavigateTo(
                path = location.path,
                position = TextPosition((location.line - 1).coerceAtLeast(0), 0),
            ),
        )
    }
    var showBreakpointsDialog by remember { mutableStateOf(false) }
    val breakpointFile =
        workspace.activeDocumentUri
            ?.value
            ?.takeIf { it.startsWith("file:") }
            ?.filePath()
    val breakpoints =
        remember(
            session,
            breakpointFile,
            debugState.breakpoints,
            debugState.status,
            debugState.breakpointsMuted,
            debugState.pendingCommand,
            debugState.cursorTarget,
            shortcuts,
        ) {
            breakpointFile?.let { path ->
                EditorBreakpoints(
                    file = path,
                    projectMarkers = debugState.breakpoints,
                    onOpenLocation = openDebugLocation,
                    byLine = debugState.breakpoints.filter { it.file == path }.associateBy { it.line },
                    groups =
                        debugState.breakpoints
                            .mapNotNull { it.group }
                            .distinct()
                            .sorted(),
                    live = debugState.status != DebugStatus.TERMINATED,
                    muted = debugState.breakpointsMuted,
                    shortcut = shortcuts[RunActions.TOGGLE_BREAKPOINT],
                    canRunToCursor = debugState.status == DebugStatus.PAUSED && debugState.pendingCommand == null,
                    cursorLine = debugState.cursorTarget?.takeIf { it.path == path }?.line,
                    dispatch = { session.debugViewModel.dispatch(it) },
                    showAll = { showBreakpointsDialog = true },
                )
            }
        }
    val databaseState by session.databaseViewModel.state.collectAsState()
    val gitignoreVersion by session.gitignoreVersion.collectAsState()
    val gitStatuses =
        remember(projectGit.staged, projectGit.unstaged) {
            buildMap {
                projectGit.staged.forEach { put(it.path, it.type) }
                projectGit.unstaged.forEach { put(it.path, it.type) }
            }
        }
    // The main session owns the agent's docked flag even while the worktree agent is
    // showing, so layout changes made there are mirrored onto it.
    val agentViewModel by session.agentSessionHost.active.collectAsState()
    val mainAgent = session.agentSessionViewModel.state
    val mainDocked by remember(mainAgent) {
        mainAgent.map { it.docked }.distinctUntilChanged()
    }.collectAsState(mainAgent.value.docked)
    val viewingWorktree = agentViewModel !== session.agentSessionViewModel
    val mirrorLayout = if (viewingWorktree) session.agentSessionViewModel::dispatch else null

    val panelOnly = shortWorkspace && selectedBottomTab != null
    var toolbarFitsBranch by remember { mutableStateOf(true) }
    if (selectedActivityItem == ActivityBarItem.DEBUG || selectedBottomTab == BottomTab.DEBUGGER ||
        showBreakpointsDialog
    ) {
        DisposableEffect(session.debugger) {
            session.debugger.activate(showPanel = true)
            onDispose { session.debugger.hidePanel() }
        }
    }
    if (selectedBottomTab == BottomTab.BUILD && gradleState.project != null) {
        DisposableEffect(session.gradle) {
            session.gradle.showPanel()
            session.requestGradleModel()
            onDispose { session.gradle.hidePanel() }
        }
    }
    LaunchedEffect(session, selectedBottomTab) {
        session.panelLayout.update { it.copy(activeBottomPanel = selectedBottomTab?.name) }
    }
    // Bumped whenever the editor is revealed. The editor takes the keyboard and
    // reports the request served, so it is not repeated when the editor is next
    // composed for an unrelated reason.
    var editorFocusRequest by remember(session) { mutableStateOf(0) }

    var focusDatabaseResults by remember(session) { mutableStateOf(false) }
    val databaseWorkspace =
        rememberDatabaseWorkspace(session, databaseState) { uri ->
            val index = editor.value.tabs.indexOfFirst { it.uri.value == uri }
            if (index >= 0) session.editorViewModel.dispatch(EditorIntent.SwitchTab(index, requestFocus = true))
        }
    var terminalFocusRequest by remember(session) { mutableStateOf(0) }
    val closeBottomPanel: () -> Unit = { selectedBottomTab = null }

    val compactTool =
        narrowWorkspace && selectedActivityItem in SIDEBAR_PANEL_ITEMS &&
            !(selectedActivityItem == ActivityBarItem.AGENT && !mainDocked)
    LaunchedEffect(session, splitAgent, selectedActivityItem) {
        if (splitAgent && selectedActivityItem == ActivityBarItem.AGENT &&
            SplitTool.AGENT in session.recovery.value.split
        ) {
            changeActivity(null)
        }
    }
    val previewOpen =
        !splitDiff && previewRequested && (gitState.selected != null || gitState.selectedCommitFile != null)
    val diffEditor =
        rememberDiffEditor(
            vcs.root.path,
            vcs.model,
            gitState.selected.takeIf { previewOpen || splitDiff },
            app.fileSystem,
            session.editorViewModel,
            rememberCoroutineScope(),
        )
    val showingEditor =
        !previewOpen && !compactTool && !(splitVisibility.single && splitVisibility.showTool) &&
            !(selectedActivityItem == ActivityBarItem.AGENT && !mainDocked)

    val lineCache = remember(showingEditor, workspace.activeDocumentUri) { EditorLineIndexCache() }

    val dismissBottomPanel: () -> Unit = {
        closeBottomPanel()
        if (showingEditor && workspace.activeTabUri != null) {
            editorFocusRequest++
        }
    }

    var beforeDebug by remember(session) { mutableStateOf<ActivityBarItem?>(null) }
    val onSelectedActivityItemChange: (ActivityBarItem?) -> Unit = { item ->
        if (item == ActivityBarItem.DEBUG && selectedActivityItem != item) beforeDebug = selectedActivityItem
        val target = if (item == null && selectedActivityItem == ActivityBarItem.DEBUG) beforeDebug else item
        if (target == null && workspace.activeTabUri != null) editorFocusRequest++
        if (panelOnly) closeBottomPanel()
        if (target == ActivityBarItem.AGENT && splitAgent) {
            splitVisibility.reveal(SplitTool.AGENT)
            if (compactTool) changeActivity(null)
        } else {
            changeActivity(target)
        }
    }

    LaunchedEffect(session) {
        session.pythonOpenDatabaseRequests.collect {
            onSelectedActivityItemChange(ActivityBarItem.DATABASE)
        }
    }

    val showChanges: () -> Unit = {
        onSelectedActivityItemChange(ActivityBarItem.VCS)
    }
    val showVersionControl: () -> Unit = {
        showChanges()
        if (selectedBottomTab == null && !shortWorkspace && !narrowWorkspace) selectedBottomTab = BottomTab.VCS
    }
    val toggleVersionControl: () -> Unit = {
        if (changesOpen) onSelectedActivityItemChange(null) else showVersionControl()
    }

    // The attention link counts a session as seen once the Agent window shows it, asks for
    // that window when the user opens a session from a toast, and keeps the system informed
    // of what waits while the user is in another program.
    val systemAttention = LocalSystemAttention.current
    AgentDesktopAlerts(session.agentSessionHost, session.agentAttention, systemAttention) {
        window.focus()
        onSelectedActivityItemChange(ActivityBarItem.AGENT)
    }
    val selectActivityItem by rememberUpdatedState(onSelectedActivityItemChange)
    val agentAttention =
        remember(session, systemAttention) {
            AgentAttentionLink(
                tracker = session.agentAttention,
                system = systemAttention,
                notifications = app.notificationCenter,
                showAgentWindow = { selectActivityItem(ActivityBarItem.AGENT) },
                scope = coroutineScope,
            )
        }
    var creatingWorktree by remember(session) { mutableStateOf(false) }
    var remoteDialog by remember(session) { mutableStateOf<String?>(null) }
    var remoteProject by remember(session) { mutableStateOf<SshEndpoint?>(null) }
    var runRemote by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session) {
        if (File(session.projectPath).name.startsWith("SSH-")) {
            val copies = app.remoteCopies
            remoteProject = copies.saved().find { copies.directory(it).path == session.projectPath }
        }
    }
    var showingProjects by remember(session) { mutableStateOf(false) }
    var showingParallel by remember(session) { mutableStateOf(false) }
    LaunchedEffect(window, session) {
        for (requested in window.parallelRequests) {
            if (requested === session) showingParallel = true
        }
    }
    val parallelBatch by session.parallelAgents.batch.collectAsState()
    var comparePath by remember(session) { mutableStateOf<String?>(null) }
    var pullPath by remember(session) { mutableStateOf<String?>(null) }
    val github by session.github.states.collectAsState()
    var automationRuns by remember(session) { mutableStateOf<Boolean?>(null) }
    var worktreeTemplate by remember(session) { mutableStateOf<WorkflowTemplate?>(null) }
    var showingUsage by remember(session) { mutableStateOf(false) }
    var showingActivity by remember(session) { mutableStateOf(false) }
    val taskSidebar =
        remember(session) {
            AgentTaskSidebarState { path, target ->
                session.agentSessionHost.openActivity(path, target) { pullPath = it }
            }
        }
    LaunchedEffect(session, taskSidebar) {
        val owner = session.agentSessionHost.main
        taskSidebar.restoreLayout(owner.savedLayout())
        snapshotFlow { taskSidebar.preferences() }.collect { owner.rememberLayout(it) }
    }
    val openAgentPalette: () -> Unit = {
        onSelectedActivityItemChange(ActivityBarItem.AGENT)
        taskSidebar.palette = true
    }
    val openAgentInbox: () -> Unit = {
        onSelectedActivityItemChange(ActivityBarItem.AGENT)
        taskSidebar.requestInbox()
    }
    var findingSession by remember(session) { mutableStateOf(false) }
    val agentUnseen by agentAttention.unseen.collectAsState()
    val agentWindowShown =
        !panelOnly &&
            (
                selectedActivityItem == ActivityBarItem.AGENT ||
                    (splitAgent && !compactTool && SplitTool.AGENT in splitVisibility.visible)
            )
    // A session owns one checkout for its lifetime. Reading the path does not require the transcript.
    val activeAgentPath = agentViewModel.state.value.workspacePath
    LaunchedEffect(agentAttention, agentWindowShown, activeAgentPath) {
        agentAttention.window(agentWindowShown, activeAgentPath)
    }
    DisposableEffect(agentAttention) {
        onDispose { agentAttention.close() }
    }
    val agentBadge =
        if (agentUnseen.count > 0) {
            mapOf(ActivityBarItem.AGENT to ActivityBadge(agentUnseen.count, warning = agentUnseen.needsDecision))
        } else {
            emptyMap()
        }

    val currentProjectPath = session.projectPath
    val initializeRepository: (String) -> Unit = { path ->
        session.repositorySetup.dispatch(RepositorySetupIntent.Show(path))
    }
    LaunchedEffect(session) {
        session.repositorySetup.effects.collect { created ->
            requestedDiff = null
            createdRoot = created.root
            previewRequested = false
            selectActivityItem(ActivityBarItem.VCS)
            app.notificationCenter.success(
                title = created.root.system.label,
                message = "Initialized repository in ${created.root.path}",
            )
        }
    }
    val dotNetWorkspace by session.dotNet.state.collectAsState()
    val solutionView = remember(session, dotNetWorkspace.entry) { SolutionView() }
    val showSolution =
        dotNetWorkspace.entries.isNotEmpty() ||
            selectedActivityItem == ActivityBarItem.SOLUTION || selectedActivityItem == ActivityBarItem.TEST_EXPLORER
    val notificationCenter = app.notificationCenter
    var showNotifications by remember(notificationCenter) { mutableStateOf(false) }

    // Closing a worktree session goes the safe way: what its folder holds decides whether
    // the folder goes, and the user answers for one that holds changes Main lacks.
    val worktreeCloseQuestion by session.agentSessionHost.closeQuestion.collectAsState()

    fun reportWorktreeClose(
        path: String,
        outcome: WorktreeClose?,
    ) {
        worktreeCloseNotice(path.substringAfterLast('/'), outcome)?.let(notificationCenter::push)
    }
    var editorConfirmation by remember(session) { mutableStateOf<EditorEffect.ShowConfirmation?>(null) }

    DisposableEffect(gradleSyncState, session) {
        val failure = gradleSyncState as? GradleSyncState.Failed
        val notificationId =
            failure?.let {
                notificationCenter.push(
                    Notification(
                        severity = NotificationSeverity.ERROR,
                        title = "Gradle sync failed",
                        message = it.message,
                        actions = listOf(NotificationAction("Retry sync", session::syncGradleProject)),
                        autoDismissMs = null,
                    ),
                )
            }
        onDispose { notificationId?.let(notificationCenter::dismiss) }
    }

    val openTerminalTab: () -> Unit = {
        terminalFocusRequest++
        session.terminalViewModel.dispatch(TerminalIntent.EnsureTerminal)
        if (splitTerminal) {
            splitVisibility.reveal(SplitTool.TERMINAL)
            if (compactTool) changeActivity(null)
            closeBottomPanel()
        } else {
            selectedBottomTab = BottomTab.TERMINAL
        }
    }
    val openBuildTab: () -> Unit = {
        selectedBottomTab = BottomTab.BUILD
    }
    val openTestsTab: () -> Unit = {
        selectedBottomTab = BottomTab.TESTS
    }
    val openDebuggerTab: () -> Unit = {
        selectedBottomTab = BottomTab.DEBUGGER
    }
    val dispatchDebug: (DebugIntent) -> Unit = { intent ->
        session.debugViewModel.dispatch(intent)
        if (intent is DebugIntent.AddWatch || intent is DebugIntent.AddVariableWatch) openDebuggerTab()
    }

    var watchFocusId by remember(session) { mutableStateOf<String?>(null) }
    val focusWatch: (String) -> Unit = { expression ->
        debugState.watches.firstOrNull { it.expr == expression }?.let { watch ->
            watchFocusId = watch.id
            openDebuggerTab()
        }
    }

    fun canWatch(path: String): Boolean =
        path.endsWith(".cs", true) && (!debugState.hasSession || debugState.dotNetSession)

    fun watchAction(
        path: String,
        enabled: Boolean,
    ): ((String) -> Unit)? {
        if (!canWatch(path)) return null
        return { expression -> dispatchDebug(DebugIntent.AddWatch(expression, enabled = enabled)) }
    }

    val openDatabaseTab: () -> Unit = {
        selectedBottomTab = BottomTab.DATABASE
    }
    LaunchedEffect(gradleState.testRun) {
        if (gradleState.testRun != null) openTestsTab()
    }

    LaunchedEffect(session) {
        session.databaseViewModel.effects.collect { effect ->
            when (effect) {
                is GoToSql -> {
                    val source = effect.choice.source ?: return@collect
                    val index = editor.value.tabs.indexOfFirst { it.uri.value == source.uri }
                    val state =
                        if (index >=
                            0
                        ) {
                            session.editorViewModel.perform(EditorIntent.SwitchTab(index, requestFocus = true))
                        } else {
                            null
                        }
                    if (state?.activeTab?.uri?.value == source.uri && state.documentVersion == source.version &&
                        state.content.startsWith(effect.choice.sql, source.offset)
                    ) {
                        session.editorViewModel.dispatch(
                            EditorIntent.MoveCursor(TextDocumentAdapter(state).positionAt(source.offset)),
                        )
                        session.editorViewModel.dispatch(EditorIntent.GoToLine(source.line))
                    } else {
                        notificationCenter.info(
                            title = "Database",
                            message = "Source changed or closed. Use View source in Results.",
                        )
                    }
                }

                DatabaseEffect.OpenQueryResults -> {
                    openDatabaseTab()
                }

                is DatabaseEffect.OpenSqlConsole -> {
                    session.editorViewModel.dispatch(
                        EditorIntent.OpenVirtualDocument(
                            uri = DocumentUri(effect.uri),
                            name = effect.title,
                            content = effect.content,
                            languageId = languageIdForDialect(effect.dialect),
                            requestFocus = true,
                        ),
                    )
                }

                is DatabaseEffect.ShowMessage -> {
                    notificationCenter.info(title = "Database", message = effect.message)
                }
            }
        }
    }

    // Same as the Dock button in the agent header.
    val dockAgent: () -> Unit = { dockAgentToToolWindow(agentViewModel::dispatch, mirrorLayout) }

    // Keep the bottom pane open whenever there is room for the editor above it.
    val revealEditor: () -> Unit = {
        if (splitVisibility.single) splitVisibility.showTool = false
        previewRequested = false
        if (panelOnly) closeBottomPanel()
        if (narrowWorkspace) {
            changeActivity(null)
        } else if (shouldDockAgentForEditor(selectedActivityItem, mainDocked)) {
            dockAgent()
        }
    }
    val currentRevealEditor by rememberUpdatedState(revealEditor)

    val previewFile: () -> Unit = {
        if (splitDiff) {
            splitVisibility.reveal(SplitTool.DIFF)
            if (compactTool) changeActivity(null)
        } else {
            revealEditor()
        }
        previewRequested = !splitDiff
    }
    val openReviewFile: (String) -> Unit = { relativePath ->
        val fullPath = "${vcs.root.path}/$relativePath"
        session.editorViewModel.dispatch(EditorIntent.OpenFile(fullPath, requestFocus = true))
        revealEditor()
    }
    val saveForVcs: suspend () -> Boolean = {
        session.editorViewModel
            .perform(EditorIntent.SaveAll)
            .tabs
            .none { it.isDirty }
    }
    val selectRoot: (VcsRoot) -> Unit = { root ->
        previewRequested = false
        session.versionControl.select(root)
    }
    LaunchedEffect(session) {
        session.gitViewModel.diffFocus.collect { path ->
            createdRoot = null
            requestedDiff = path
            selectActivityItem(ActivityBarItem.VCS)
            currentRevealEditor()
            previewRequested = true
        }
    }

    val wizardScope = rememberCoroutineScope()
    // Session-scoped effect collectors: toasts plus navigation effects
    // (go-to-definition jumps, usages popup, symbol search, index refresh).
    LaunchedEffect(session) {
        session.editorViewModel.effects.collect { effect ->
            when (effect) {
                is EditorEffect.SuggestJavaLevel -> {
                    app.settingsViewModel.perform(SettingsIntent.ShowJavaLevels)
                    val level = JavaLevelOverride(effect.version, effect.preview)
                    app.settingsViewModel.perform(SettingsIntent.SetJavaLevel(effect.module, level))
                }

                is EditorEffect.ShowError -> {
                    notificationCenter.error(title = "Editor", message = effect.message)
                }

                // Layout state: read through rememberUpdatedState so the decision
                // uses the activity bar and agent layout as they are now.
                is EditorEffect.RevealEditor -> {
                    currentRevealEditor()
                    // A click in the Project tree reveals the editor but leaves the
                    // keyboard in the tree, so the arrow keys keep navigating it.
                    if (effect.requestFocus) editorFocusRequest++
                }

                is EditorEffect.NavigateTo -> {
                    session.editorViewModel.dispatch(
                        EditorIntent.NavigateTo(
                            path = effect.path,
                            position = effect.position,
                            library = effect.library,
                        ),
                    )
                }

                is EditorEffect.ShowUsages -> {
                    session.navigationViewModel.processIntent(
                        NavigationIntent.ShowUsagesResult(effect.result),
                    )
                }

                is EditorEffect.ShowSymbolSearch -> {
                    session.navigationViewModel.processIntent(
                        NavigationIntent.ShowSearchPopup(SearchMode.SYMBOLS),
                    )
                }

                is EditorEffect.FileSaved -> {
                    session.reindexFile(effect.path)
                }

                is EditorEffect.FileOpened -> {
                    session.reindexFile(effect.path)
                }

                is EditorEffect.ShowNotification -> {
                    when (effect.type) {
                        NotificationType.ERROR -> {
                            notificationCenter.error(title = "Editor", message = effect.message)
                        }

                        NotificationType.WARNING -> {
                            notificationCenter.warning(title = "Editor", message = effect.message)
                        }

                        NotificationType.SUCCESS -> {
                            notificationCenter.success(title = "Editor", message = effect.message)
                        }

                        NotificationType.INFO -> {
                            notificationCenter.info(title = "Editor", message = effect.message)
                        }
                    }
                }

                is EditorEffect.ShowConfirmation -> {
                    editorConfirmation = effect
                }

                is EditorEffect.CopyToClipboard -> {
                    Toolkit.getDefaultToolkit().systemClipboard.setContents(
                        StringSelection(effect.text),
                        null,
                    )
                }

                is EditorEffect.RequestPaste -> {
                    val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                    val text =
                        runCatching {
                            clipboard.getData(DataFlavor.stringFlavor) as? String
                        }.getOrNull()
                    if (text != null) {
                        session.editorViewModel.dispatch(EditorIntent.Paste(text))
                    }
                }

                else -> {
                    // Do nothing
                }
            }
        }
    }
    LaunchedEffect(session) {
        session.renameMessages.collect { message ->
            notificationCenter.info(title = "Rename", message = message)
        }
    }
    LaunchedEffect(session) {
        session.configurationViewModel.effects.collect { effect ->
            when (effect) {
                is ConfigurationEffect.ShowError -> {
                    notificationCenter.error(title = "Run configuration", message = effect.message)
                }

                is ConfigurationEffect.ShowSuccess -> {
                    notificationCenter.success(title = "Run configuration", message = effect.message)
                }

                is ConfigurationEffect.ConfigurationStarted -> {
                    val settings = effect.configuration.settings
                    if (
                        settings is ConfigurationSettings.Compound ||
                        settings is TomcatLocalSettings ||
                        settings is TomcatRemoteSettings ||
                        settings is ConfigurationSettings.Application ||
                        settings is ConfigurationSettings.CMakeBuild ||
                        settings is SpringBootSettings ||
                        settings is SpringBootDevServerSettings ||
                        settings is ConfigurationSettings.Python ||
                        settings is ConfigurationSettings.Poetry ||
                        settings is ConfigurationSettings.Uv ||
                        settings is ConfigurationSettings.Node ||
                        settings is ConfigurationSettings.Java ||
                        settings is ConfigurationSettings.DotNetBuild ||
                        settings is ConfigurationSettings.DotNetRun ||
                        settings is ConfigurationSettings.DotNetTest
                    ) {
                        selectedBottomTab = BottomTab.RUN
                    }
                }

                is ConfigurationEffect.DebugConfigurationStarted -> {
                    selectedBottomTab = BottomTab.DEBUGGER
                }

                is ConfigurationEffect.GoTestsFinished -> {
                    val message =
                        buildString {
                            append("${effect.passed} passed, ${effect.failed} failed, ${effect.skipped} skipped")
                            if (effect.failedPackages.isNotEmpty()) {
                                append("; package failures: ${effect.failedPackages.joinToString()}")
                            }
                        }
                    if (effect.failed > 0 || effect.failedPackages.isNotEmpty()) {
                        notificationCenter.error(title = "Go tests", message = message)
                    } else {
                        notificationCenter.success(title = "Go tests", message = message)
                    }
                }

                else -> {
                    // Do nothing
                }
            }
        }
    }

    val showFilePicker: (FilePickerRequest) -> Unit = { request ->
        app.filePickerViewModel.dispatch(FilePickerIntent.Show(request))
    }

    // Open existing project
    val openProject: () -> Unit = {
        showFilePicker(FilePickerRequest.openProject(File(currentProjectPath).parent.orEmpty()))
    }

    // Open single file
    val openFile: () -> Unit = {
        showFilePicker(FilePickerRequest.openFile(currentProjectPath))
    }
    val saveFileAs: () -> Unit = saveAs@{
        if (editor.value.activeTab?.imageRevision != null) {
            notificationCenter.info(title = "Image viewer", message = "Images are read-only.")
            return@saveAs
        }
        recoveryRequest(editor.value)?.let {
            showFilePicker(it)
            return@saveAs
        }
        if (editor.value.activeTab?.replacementPreview != null) {
            notificationCenter.warning(title = "Editor", message = "Choose Replace or Cancel before saving a copy.")
            return@saveAs
        }
        val activeFile =
            workspace.activeDocumentUri
                ?.value
                ?.filePath()
                ?.let(::File)
        showFilePicker(
            FilePickerRequest.saveFileAs(
                initialDirectory = activeFile?.parent ?: currentProjectPath,
                suggestedFileName = activeFile?.name.orEmpty(),
            ),
        )
    }
    val saveActiveDocument: () -> Unit = {
        if (diffEditor?.draft != null) diffEditor.save() else session.editorViewModel.dispatch(EditorIntent.Save)
    }
    val openSettings: () -> Unit = { app.settingsViewModel.dispatch(SettingsIntent.Show) }

    // Run / Debug / Stop, shared by the Run menu, the toolbar and their shortcuts.
    val setupRun: () -> Unit = {
        val intent =
            if (configurationState.configurations.isEmpty()) {
                ConfigurationIntent.CreateRecommended
            } else {
                ConfigurationIntent.OpenDialog
            }
        session.configurationViewModel.dispatch(intent)
    }
    val runActiveConfiguration: () -> Unit = run@{
        if (configurationState.activeConfiguration?.let { it.launchProblem == null } != true) return@run setupRun()
        val gradleSettings = configurationState.activeConfiguration?.settings as? ConfigurationSettings.Gradle
        if (gradleSettings != null) {
            // Route Gradle runs through the Build panel so output streams live
            session.gradleViewModel.dispatch(
                su.kidoz.jetaprog.build.gradle.state.GradleIntent.RunTask(
                    taskPath = gradleSettings.taskPath,
                    args = gradleSettings.arguments + gradleSettings.jvmArguments.map { "-D$it" },
                ),
            )
            openBuildTab()
        } else {
            session.configurationViewModel.dispatch(ConfigurationIntent.RunActive)
        }
    }
    val debugActiveConfiguration: () -> Unit = debug@{
        if (configurationState.activeConfiguration?.let { it.launchProblem == null } != true) return@debug setupRun()
        session.configurationViewModel.dispatch(ConfigurationIntent.DebugActive)
        openDebuggerTab()
    }
    val stopActiveConfiguration: () -> Unit = {
        session.configurationViewModel.dispatch(ConfigurationIntent.Stop)
    }

    // Session cycling belongs to the agent surface, so it only acts while that is showing.
    val cycleAgentSession: (Boolean) -> Unit = { forward ->
        if (selectedActivityItem == ActivityBarItem.AGENT) {
            session.agentSessionHost.cycleActive(forward)
        }
    }

    fun shortcutLabel(action: String): String? = shortcuts[action]?.toDisplayString(DefaultKeymap.isMac)

    // File, Run and tool-window shortcuts arrive as action ids (see
    // ProjectSession.handleKeyEvent) and run through the same callbacks as their
    // menu items. rememberUpdatedState keeps the collector on the latest callbacks,
    // which close over the layout state of the current composition.
    val lineCommands = remember(session, workspace.activeDocumentUri) { EditorLineCommands(session::editorGitHistory) }
    var projectReveal by remember(session) { mutableStateOf(0) }
    var barFocus by remember(session, workspace.activeTabUri) { mutableStateOf(0) }
    var selectIn by remember(session, workspace.activeTabUri) { mutableStateOf(false) }
    val navigateFromEditor: (String) -> Unit = { action ->
        val active = session.editorViewModel.state.value
        val path =
            active.activeTab
                ?.uri
                ?.value
                ?.filePath()
        when {
            path == null || !File(path).isAbsolute -> {
                notificationCenter.info(title = "Navigation", message = "Open a source file first.")
            }

            action == NavigationActions.SELECT_IN -> {
                selectIn = true
            }

            action == NavigationActions.NAVIGATION_BAR -> {
                revealEditor()
                editorFocusRequest = 0
                barFocus++
            }

            else -> {
                val intent = hierarchyIntent(action, path, active.cursor.position)
                coroutineScope.launch { session.navigationViewModel.processIntent(intent) }
            }
        }
    }
    val changeSplit: (WorkspaceSplit) -> Unit = { next ->
        if (SplitTool.AGENT in next && selectedActivityItem == ActivityBarItem.AGENT) changeActivity(null)
        if (SplitTool.TERMINAL in next && selectedBottomTab == BottomTab.TERMINAL) closeBottomPanel()
        if (SplitTool.DIFF in next || splitDiff) previewRequested = false
        if (next.tool != null && compactTool) changeActivity(null)
        session.recovery.update { it.copy(split = next) }
    }
    val performIdeAction: (String) -> Unit = { action ->
        when (action) {
            NavigationActions.GOTO_SUPER,
            NavigationActions.CALL_HIERARCHY,
            NavigationActions.TYPE_HIERARCHY,
            NavigationActions.SELECT_IN,
            NavigationActions.NAVIGATION_BAR,
            -> {
                navigateFromEditor(action)
            }

            FileActions.SAVE -> {
                saveActiveDocument()
            }

            FileActions.SAVE_AS -> {
                saveFileAs()
            }

            FileActions.OPEN_FILE -> {
                openFile()
            }

            FileActions.REMOTE_DASHBOARD -> {
                remoteDialog = FileActions.REMOTE_DASHBOARD
            }

            FileActions.REMOTE -> {
                remoteDialog = FileActions.REMOTE
            }

            FileActions.OPEN_PROJECT -> {
                openProject()
            }

            FileActions.SETTINGS -> {
                openSettings()
            }

            RunActions.RUN -> {
                runActiveConfiguration()
            }

            RunActions.REMOTE -> {
                if (remoteProject != null) runRemote = true else remoteDialog = FileActions.REMOTE
            }

            RunActions.DEBUG -> {
                debugActiveConfiguration()
            }

            RunActions.RUN_TO_CURSOR -> {
                lineCommands.runToCursor?.invoke()
            }

            EditorActions.INSPECT_LINES -> {
                lineCommands.inspect?.invoke()
            }

            EditorActions.BLAME -> {
                lineCommands.toggleBlame?.invoke()
            }

            RunActions.TOGGLE_BREAKPOINT -> {
                lineCommands.toggleBreakpoint?.invoke()
            }

            RunActions.STOP -> {
                stopActiveConfiguration()
            }

            VcsActions.COMMIT -> {
                showChanges()
            }

            VcsActions.UPDATE -> {
                if (gitState.isRepository && !gitState.isBusy) {
                    activeGit?.pull()
                }
            }

            VcsActions.PUSH -> {
                if (gitState.isRepository && !gitState.isBusy) {
                    activeGit?.push()
                }
            }

            AgentActions.NEXT_SESSION -> {
                cycleAgentSession(true)
            }

            AgentActions.PREVIOUS_SESSION -> {
                cycleAgentSession(false)
            }

            NavigationActions.WORKSPACE -> {
                coroutineScope.launch {
                    session.navigationViewModel.processIntent(NavigationIntent.ShowSearchPopup(SearchMode.WORKSPACE))
                }
            }

            ToolWindowActions.LAYOUTS -> {
                layoutDialog = true
            }

            AgentActions.PULL_REQUEST -> {
                pullPath = activeAgentPath
            }

            AgentActions.AUTOMATION -> {
                automationRuns = false
            }

            AgentActions.USAGE -> {
                showingUsage = true
            }

            AgentActions.PALETTE -> {
                openAgentPalette()
            }

            AgentActions.INBOX -> {
                openAgentInbox()
            }

            AgentActions.ACTIVITY -> {
                showingActivity = true
            }

            AgentActions.FIND_SESSION -> {
                findingSession = true
            }

            AgentActions.NEXT_UNSEEN -> {
                agentAttention.revealFirstUnseen()
            }

            else -> {
                when (val item = toolWindowItemFor(action)) {
                    ActivityBarItem.TERMINAL -> openTerminalTab()
                    ActivityBarItem.VCS -> toggleVersionControl()
                    null -> Unit
                    else -> onSelectedActivityItemChange(toggledActivityItem(selectedActivityItem, item))
                }
            }
        }
    }
    val showJump: suspend (JumpTarget) -> Unit = { target ->
        when (target.kind) {
            JumpKind.PROJECT -> {
                window.focus()
            }

            JumpKind.FILE -> {
                val editor = session.editorViewModel
                val index =
                    editor.state.value.tabs
                        .indexOfFirst { it.jumpKey() == target.key }
                revealEditor()
                if (index >= 0) {
                    editor.dispatch(EditorIntent.SwitchTab(index, requestFocus = true))
                } else {
                    editor.dispatch(EditorIntent.OpenFile(target.key, requestFocus = true))
                }
            }

            JumpKind.AGENT, JumpKind.WORKTREE -> {
                val host = session.agentSessionHost
                if (target.kind == JumpKind.WORKTREE && host.worktrees.value.none { it.tree.path == target.key }) {
                    host.refreshKept()
                    host.keptWorktrees.value
                        .firstOrNull { it.tree.path == target.key }
                        ?.let { host.attach(it.tree) }
                }
                if (target.kind == JumpKind.AGENT || host.worktrees.value.any { it.tree.path == target.key }) {
                    host.reveal(target.key)
                    onSelectedActivityItemChange(ActivityBarItem.AGENT)
                } else {
                    notificationCenter.warning("Worktree is no longer available")
                }
            }

            JumpKind.TERMINAL -> {
                val terminal = session.terminalViewModel
                val index =
                    terminal.state.value.tabs
                        .indexOfFirst { it.navigationId == target.key }
                if (index >= 0) {
                    terminal.dispatch(TerminalIntent.SwitchTerminal(index))
                    openTerminalTab()
                }
            }

            JumpKind.PANE -> {
                val tool = SplitTool.valueOf(target.key)
                if (tool in split) {
                    if (compactTool) changeActivity(null)
                    if (panelOnly) closeBottomPanel()
                    splitVisibility.reveal(tool)
                }
            }

            JumpKind.SIDEBAR -> {
                onSelectedActivityItemChange(ActivityBarItem.valueOf(target.key))
            }

            JumpKind.PANEL -> {
                selectedBottomTab = BottomTab.valueOf(target.key)
            }

            JumpKind.RUN -> {
                val model = session.configurationViewModel
                model.state.value.runningServers.firstOrNull { it.value == target.key }?.let {
                    model.dispatch(ConfigurationIntent.ShowServer(it))
                }
                selectedBottomTab = BottomTab.RUN
            }
        }
    }
    val currentJump by rememberUpdatedState(showJump)
    LaunchedEffect(session, window) {
        for (target in window.jumps) {
            if (target.project == session.projectPath) currentJump(target)
        }
    }

    val currentPerformIdeAction by rememberUpdatedState(performIdeAction)
    LaunchedEffect(session) {
        session.ideActionRequests.collect { action -> currentPerformIdeAction(action) }
    }

    val modals = LocalModalFocus.current
    val projectDialogs = remember(session) { ProjectFileDialogHost() }
    var managingRecents by remember(session) { mutableStateOf(false) }
    val recentActions =
        RecentProjectActions(
            refresh = { app.welcomeViewModel.dispatch(WelcomeIntent.CheckFolders) },
            newWindow = window::openNewWindow,
            reveal = { path ->
                coroutineScope.launch {
                    val revealed =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val desktop = Desktop.getDesktop()
                                if (desktop.isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
                                    desktop.browseFileDirectory(File(path))
                                } else {
                                    desktop.open(File(path))
                                }
                            }.isSuccess
                        }
                    if (!revealed) notificationCenter.warning(title = "Could not show project folder", message = path)
                }
            },
            pin = { path, pinned -> app.welcomeViewModel.dispatch(WelcomeIntent.SetPinned(path, pinned)) },
            remove = { app.welcomeViewModel.dispatch(WelcomeIntent.Remove(it)) },
            manage = { managingRecents = true },
        )
    val menuFocus = remember(session) { MenuFocus(app.keymapManager, modals) { editorFocusRequest++ } }
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = menuFocus.workspaceModifier.fillMaxSize().background(LocalIntelliJColors.current.background),
        ) {
            // Top menu bar
            IntelliJMenuBar(
                showSolution = showSolution,
                recentActions = recentActions,
                menuFocus = menuFocus,
                lineCommands = lineCommands,
                gradleState = gradleState,
                session = session,
                window = window,
                activeEditorIndex = workspace.activeTabIndex.takeIf { workspace.activeTabUri != null },
                gitState = gitState,
                review = review,
                selectedActivityItem = selectedActivityItem,
                onSelectedActivityItemChange = onSelectedActivityItemChange,
                onSelectBottomTab = { selectedBottomTab = it },
                onOpenTerminalTab = openTerminalTab,
                onToggleVersionControl = toggleVersionControl,
                onShowVersionControl = showVersionControl,
                onOpenBuildTab = openBuildTab,
                onToggleBuildTab = {
                    if (selectedBottomTab == BottomTab.BUILD) dismissBottomPanel() else openBuildTab()
                },
                onOpenTestsTab = openTestsTab,
                onOpenDebuggerTab = openDebuggerTab,
                onNewProject = {
                    wizardScope.launch {
                        app.newProjectViewModel.perform(NewProjectIntent.Show)
                        if (showingEditor && workspace.activeTabUri != null) {
                            app.newProjectViewModel.state.first { !it.isVisible }
                            // The File menu that launched the wizard has closed. Return to the editing surface.
                            withFrameNanos { }
                            editorFocusRequest++
                        }
                    }
                },
                onOpenProject = openProject,
                onOpenFile = openFile,
                onSave = saveActiveDocument,
                onSaveAs = saveFileAs,
                onRun = runActiveConfiguration,
                onDebug = debugActiveConfiguration,
                onStop = stopActiveConfiguration,
                onCloseProject = {
                    coroutineScope.launch { app.closeProject() }
                },
                onSettings = openSettings,
                onCycleAgentSession = cycleAgentSession,
                onLayouts = { layoutDialog = true },
                onAgentPalette = openAgentPalette,
                onAgentInbox = openAgentInbox,
                onAgentActivity = { showingActivity = true },
                onAgentUsage = { showingUsage = true },
                onAutomation = { automationRuns = false },
                onRemote = { remoteDialog = FileActions.REMOTE },
                onDashboard = { remoteDialog = FileActions.REMOTE_DASHBOARD },
                onRunRemote = if (remoteProject != null) ({ runRemote = true }) else null,
                onPullRequest = { pullPath = activeAgentPath },
                onFindAgentSession = { findingSession = true },
                onRevealUnseenAgentSession = agentAttention::revealFirstUnseen,
                onNavigateFromEditor = navigateFromEditor,
            )

            // Main toolbar (project chip + branch + search-everywhere + run configuration)
            if (!panelOnly) {
                MainToolbar(
                    shortcut = ::shortcutLabel,
                    projectName = currentProjectPath.substringAfterLast('/'),
                    canGoBack = navigationState.canGoBack,
                    canGoForward = navigationState.canGoForward,
                    onNavigateBack = {
                        coroutineScope.launch {
                            session.navigationViewModel.processIntent(NavigationIntent.GoBack)
                        }
                    },
                    onNavigateForward = {
                        coroutineScope.launch {
                            session.navigationViewModel.processIntent(NavigationIntent.GoForward)
                        }
                    },
                    onSearchEverywhere = {
                        coroutineScope.launch {
                            session.navigationViewModel.processIntent(
                                NavigationIntent.ShowSearchPopup(SearchMode.ALL),
                            )
                        }
                    },
                    branchName = gitState.branch.takeIf { activeGit != null },
                    branches = selectorBranches,
                    onBranchSpaceChange = { toolbarFitsBranch = it },
                    ahead = gitState.ahead,
                    behind = gitState.behind,
                    isGitBusy = gitState.isBusy,
                    onUpdate = { activeGit?.pull() },
                    onPush = { activeGit?.push() },
                    onCheckoutBranch = { name -> activeGit?.checkoutBranch(name) },
                    onCheckoutRemote = { remote, name -> activeGit?.checkoutTrackingBranch(remote, name) },
                    onCreateBranch = { name -> activeGit?.createBranch(name) },
                    onOverwriteBranch = { target -> activeGit?.overwriteBranch(target) },
                    onDeleteBranch = { name -> activeGit?.deleteBranch(name) },
                    onRenameBranch = { oldName, newName -> activeGit?.renameBranch(oldName, newName) },
                    configurationState = configurationState,
                    onSelectConfiguration = { id ->
                        session.configurationViewModel.dispatch(ConfigurationIntent.SelectConfiguration(id))
                    },
                    onRunConfiguration = runActiveConfiguration,
                    onDebugConfiguration = debugActiveConfiguration,
                    onStopConfiguration = stopActiveConfiguration,
                    onEditConfigurations = {
                        session.configurationViewModel.dispatch(ConfigurationIntent.OpenDialog)
                    },
                    onCreateRecommended = {
                        session.configurationViewModel.dispatch(ConfigurationIntent.CreateRecommended)
                    },
                )
            }

            // Main content area
            WorkspaceBody(
                panelOnly,
                rail = {
                    // Activity bar (far left)
                    val stripeShortcuts =
                        remember(shortcuts) {
                            shortcuts
                                .mapNotNull { (action, shortcut) ->
                                    val item =
                                        when (action) {
                                            FileActions.SETTINGS -> ActivityBarItem.SETTINGS
                                            else -> toolWindowItemFor(action)
                                        }
                                    item?.let { it to shortcut.toDisplayString(DefaultKeymap.isMac) }
                                }.toMap()
                        }
                    ActivityBar(
                        showSolution = showSolution,
                        shortcuts = stripeShortcuts,
                        selectedItem = selectedActivityItem,
                        onItemClick = { item ->
                            when (item) {
                                ActivityBarItem.PROJECT,
                                ActivityBarItem.SOLUTION,
                                ActivityBarItem.TEST_EXPLORER,
                                ActivityBarItem.SEARCH,
                                ActivityBarItem.DATABASE,
                                -> {
                                    onSelectedActivityItemChange(if (selectedActivityItem == item) null else item)
                                }

                                ActivityBarItem.AGENT -> {
                                    // Opening the Agent window from its icon lands on the first session with news.
                                    val selecting = selectedActivityItem != ActivityBarItem.AGENT
                                    onSelectedActivityItemChange(if (selecting) ActivityBarItem.AGENT else null)
                                    if (selecting) session.agentAttention.revealFirstUnseen()
                                }

                                ActivityBarItem.DEBUG -> {
                                    val selecting = selectedActivityItem != ActivityBarItem.DEBUG
                                    onSelectedActivityItemChange(if (selecting) ActivityBarItem.DEBUG else null)
                                }

                                ActivityBarItem.VCS -> {
                                    toggleVersionControl()
                                }

                                ActivityBarItem.TERMINAL -> {
                                    if (selectedBottomTab ==
                                        BottomTab.TERMINAL
                                    ) {
                                        dismissBottomPanel()
                                    } else {
                                        openTerminalTab()
                                    }
                                }

                                ActivityBarItem.BUILD -> {
                                    if (selectedBottomTab == BottomTab.BUILD) dismissBottomPanel() else openBuildTab()
                                }

                                // Same dialog as File ▸ Settings…
                                ActivityBarItem.SETTINGS -> {
                                    openSettings()
                                }
                            }
                        },
                        badges = agentBadge,
                        activeOutput =
                            when (selectedBottomTab) {
                                BottomTab.BUILD -> ActivityBarItem.BUILD
                                BottomTab.TERMINAL -> ActivityBarItem.TERMINAL
                                else -> null
                            },
                    )

                    // Vertical divider between activity bar and project panel
                    VerticalSplitter(modifier = Modifier.fillMaxHeight())
                },
                main = main@{
                    // Left tool window (resizable) — content switches with the activity bar
                    val sidebarItem = selectedActivityItem
                    val restoringCheckouts by session.agentSessionHost.restoring.collectAsState()
                    val worktreeEntries by session.agentSessionHost.worktrees.collectAsState()
                    val checkoutLabel =
                        when {
                            viewingWorktree -> "Main"
                            worktreeEntries.isNotEmpty() -> "Worktree"
                            else -> null
                        }
                    val onSwitchCheckout = {
                        if (viewingWorktree) {
                            session.agentSessionHost.showMain()
                        } else {
                            session.agentSessionHost.showWorktree()
                        }
                    }
                    val workspaceSwitcher =
                        if (agentWindowShown) {
                            LaunchedEffect(session.agentSessionHost) {
                                session.agentSessionHost.observeKept(session.gitViewModel.state)
                            }
                            val keptWorktrees by session.agentSessionHost.keptWorktrees.collectAsState()
                            val mainAgentState by mainAgent.collectAsState()
                            val worktreeSummaries =
                                worktreeEntries.map { entry ->
                                    val wtState by entry.session.state.collectAsState()
                                    checkoutSummary(
                                        checkout = AgentCheckout.WORKTREE,
                                        state = wtState,
                                        active = agentViewModel === entry.session,
                                        taskName = entry.tree.taskName,
                                        branch = entry.tree.branch,
                                        unseen = wtState.workspacePath in agentUnseen.paths,
                                    ).withActivity(wtState, github[wtState.workspacePath])
                                }
                            AgentWorkspaceSwitcherState(
                                main =
                                    checkoutSummary(
                                        checkout = AgentCheckout.MAIN,
                                        state = mainAgentState,
                                        active = !viewingWorktree,
                                        branch = gitState.branch,
                                        unseen = mainAgentState.workspacePath in agentUnseen.paths,
                                    ).withActivity(mainAgentState, github[mainAgentState.workspacePath]),
                                worktree = worktreeSummaries.firstOrNull(),
                                worktrees = worktreeSummaries,
                                isGitRepository = projectGit.isRepository,
                                kept = keptWorktrees,
                            )
                        } else {
                            null
                        }
                    val workspaceSwitcherActions =
                        AgentWorkspaceSwitcherActions(
                            onSelectCheckout = { target ->
                                if (target == AgentCheckout.MAIN) {
                                    session.agentSessionHost.showMain()
                                } else {
                                    session.agentSessionHost.showWorktree()
                                }
                            },
                            onSelectWorktree = { path ->
                                session.agentSessionHost.showWorktree(path)
                            },
                            onPullRequest = { pullPath = it },
                            onCompareTasks = { comparePath = it },
                            onParallelAgents = { showingParallel = true },
                            onProjects = { showingProjects = true },
                            onUsage = { showingUsage = true },
                            parallelActive = parallelBatch?.busy == true,
                            onCreateWorktree = { creatingWorktree = true },
                            onQuickCreate = {
                                session.agentSessionHost.main.dispatch(AgentIntent.OpenWorktree)
                            },
                            onBringChanges = {
                                session.agentSessionHost.worktree.value
                                    ?.dispatch(AgentIntent.BringWorktreeChanges)
                            },
                            onBringWorktreeChanges = { path ->
                                session.agentSessionHost.worktrees.value
                                    .firstOrNull { it.tree.path == path }
                                    ?.session
                                    ?.dispatch(AgentIntent.BringWorktreeChanges)
                            },
                            onReviewCheckout = { target ->
                                if (target == AgentCheckout.MAIN) {
                                    session.agentSessionHost.showMain()
                                    session.agentSessionHost.main.dispatch(AgentIntent.ShowReview)
                                } else {
                                    session.agentSessionHost.showWorktree()
                                    session.agentSessionHost.worktree.value
                                        ?.dispatch(AgentIntent.ShowReview)
                                }
                            },
                            onReviewWorktree = { path ->
                                session.agentSessionHost.showWorktree(path)
                                session.agentSessionHost.worktrees.value
                                    .firstOrNull { it.tree.path == path }
                                    ?.session
                                    ?.dispatch(AgentIntent.ShowReview)
                            },
                            onCloseWorktree = { path ->
                                coroutineScope.launch {
                                    reportWorktreeClose(path, session.agentSessionHost.requestClose(path))
                                }
                            },
                            onReopenWorktree = { path ->
                                coroutineScope.launch {
                                    // Listed again first, so that a folder deleted by hand is not opened.
                                    session.agentSessionHost.refreshKept()
                                    session.agentSessionHost.keptWorktrees.value
                                        .firstOrNull { it.tree.path == path }
                                        ?.let { session.agentSessionHost.attach(it.tree) }
                                }
                            },
                            onActivity = { showingActivity = true },
                            onFindSession = { findingSession = true },
                            onCycleSession = cycleAgentSession,
                            sessionShortcuts =
                                AgentSessionShortcutHints(
                                    palette = shortcutLabel(AgentActions.PALETTE),
                                    inbox = shortcutLabel(AgentActions.INBOX),
                                    activity = shortcutLabel(AgentActions.ACTIVITY),
                                    pullRequest = shortcutLabel(AgentActions.PULL_REQUEST),
                                    find = shortcutLabel(AgentActions.FIND_SESSION),
                                    next = shortcutLabel(AgentActions.NEXT_SESSION),
                                    previous = shortcutLabel(AgentActions.PREVIOUS_SESSION),
                                ),
                        )
                    val agentInPerspective = sidebarItem == ActivityBarItem.AGENT && !mainDocked
                    if (sidebarItem in SIDEBAR_PANEL_ITEMS && !agentInPerspective) {
                        WorkspaceSidebar(
                            compact = compactTool,
                            layout = session.panelLayout,
                            limit = sidebarLimit,
                            onReturn = {
                                changeActivity(null)
                                editorFocusRequest++
                            },
                        ) { panelModifier ->
                            when (sidebarItem) {
                                ActivityBarItem.VCS -> {
                                    VcsChangesPanel(
                                        workspace = vcs,
                                        onSelectRoot = selectRoot,
                                        modifier = panelModifier,
                                        onShowHistory = { selectedBottomTab = BottomTab.VCS },
                                        onPreview = previewFile,
                                        onSaveOpenDocuments = saveForVcs,
                                        onOpenFile = openReviewFile,
                                        onGitignoreUpdated = session::invalidateGitignore,
                                        onInitialize = { initializeRepository(currentProjectPath) },
                                    )
                                }

                                ActivityBarItem.TEST_EXPLORER -> {
                                    DisposableEffect(session.tests) {
                                        session.tests.activate(showPanel = true)
                                        onDispose { session.tests.hidePanel() }
                                    }
                                    val explorer =
                                        session.tests.current
                                            .collectAsState()
                                            .value
                                    if (explorer != null) {
                                        val tests by explorer.state.collectAsState()
                                        LaunchedEffect(tests.debugging, debugState.hasSession) {
                                            if (tests.debugging && debugState.hasSession) openDebuggerTab()
                                        }
                                        TestExplorer(
                                            root = currentProjectPath,
                                            workspace = dotNetWorkspace,
                                            state = tests,
                                            dispatch = explorer::dispatch,
                                            navigate = { path, line ->
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.NavigateTo(
                                                        path = path,
                                                        position = TextPosition(line, 0),
                                                    ),
                                                )
                                            },
                                            modifier = panelModifier,
                                        )
                                    }
                                }

                                ActivityBarItem.SOLUTION -> {
                                    val dotNetToolSettings = editorSettings.languages.dotNet
                                    val roslynReady =
                                        remember(dotNetToolSettings) {
                                            val resolved =
                                                su.kidoz.jetaprog.app.build.DotNetTools().resolve(
                                                    dotNetToolSettings,
                                                )
                                            val roslynFile = java.io.File(resolved.roslyn)
                                            roslynFile.isAbsolute && roslynFile.isFile && roslynFile.canExecute()
                                        }
                                    SolutionExplorer(
                                        root = currentProjectPath,
                                        workspace = dotNetWorkspace,
                                        view = solutionView,
                                        activePath = workspace.activeTabUri?.value?.filePath(),
                                        dispatch = session.dotNet::dispatch,
                                        managePackages = { project, id ->
                                            session.packages.activate()?.dispatch(NuGetIntent.Open(project, id))
                                        },
                                        open = { path ->
                                            session.editorViewModel.dispatch(
                                                EditorIntent.OpenFile(path, requestFocus = narrowWorkspace),
                                            )
                                        },
                                        modifier = panelModifier,
                                        toolWarning =
                                            if (!roslynReady) {
                                                "Roslyn language server not found. C# completion, navigation and hints require Roslyn."
                                            } else {
                                                null
                                            },
                                        onToolWarningAction = {
                                            app.settingsViewModel.dispatch(SettingsIntent.Show)
                                            app.settingsViewModel.dispatch(
                                                SettingsIntent.SelectSubItem(
                                                    ".NET",
                                                    su.kidoz.jetaprog.settings.SettingsCategory.LANGUAGES,
                                                ),
                                            )
                                        },
                                    )
                                }

                                ActivityBarItem.SEARCH -> {
                                    FindInFilesPanel(
                                        viewModel = session.textSearchViewModel,
                                        onOpenMatch = { path, line, column ->
                                            session.editorViewModel.dispatch(
                                                EditorIntent.NavigateTo(
                                                    path = path,
                                                    position = TextPosition(line, column),
                                                ),
                                            )
                                        },
                                        dirtyOpenPaths =
                                            editorTabs.value
                                                .filter { it.isDirty }
                                                .map { tab -> tab.uri.value.filePath() }
                                                .toSet(),
                                        onFilesReplaced = { paths ->
                                            paths.forEach { path ->
                                                session.editorViewModel.dispatch(EditorIntent.ReloadFile(path))
                                            }
                                        },
                                        modifier = panelModifier,
                                    )
                                }

                                ActivityBarItem.AGENT -> {
                                    if (restoringCheckouts) {
                                        AgentCheckoutLoading(panelModifier)
                                    } else {
                                        key(agentViewModel) {
                                            AgentLocation(session, remoteProject, panelModifier) { agentModifier ->
                                                AgentToolWindow(
                                                    viewModel = agentViewModel,
                                                    modifier = agentModifier,
                                                    checkoutLabel = checkoutLabel,
                                                    onSwitchCheckout = onSwitchCheckout,
                                                    layoutDocked = mainDocked,
                                                    mirrorLayout = mirrorLayout,
                                                    workspaceSwitcher = workspaceSwitcher,
                                                    workspaceSwitcherActions = workspaceSwitcherActions,
                                                    taskSidebar = taskSidebar,
                                                )
                                            }
                                        }
                                    }
                                }

                                ActivityBarItem.DEBUG -> {
                                    DebugSidePanel(
                                        state = debugState,
                                        onStart =
                                            debugActiveConfiguration.takeIf {
                                                configurationState.activeConfiguration?.let {
                                                    it.launchProblem ==
                                                        null
                                                } ==
                                                    true &&
                                                    !configurationState.isRunning
                                            },
                                        onConfigure = setupRun,
                                        onOpenLocation = openDebugLocation,
                                        dispatch = { intent -> session.debugViewModel.dispatch(intent) },
                                        onShowBreakpoints = { showBreakpointsDialog = true },
                                        modifier = panelModifier,
                                    )
                                }

                                ActivityBarItem.DATABASE -> {
                                    LaunchedEffect(session) { session.databaseViewModel.ensureProfiles() }
                                    CompositionLocalProvider(
                                        LocalDatabaseWorkspace provides databaseWorkspace,
                                        LocalDatabaseForwards provides session.portForwards,
                                    ) {
                                        DatabaseToolWindow(
                                            state = databaseState,
                                            dispatch = { intent -> session.databaseViewModel.dispatch(intent) },
                                            onClose = { onSelectedActivityItemChange(null) },
                                            modifier = panelModifier,
                                        )
                                    }
                                }

                                else -> {
                                    val expandedDirs =
                                        remember(session) {
                                            mutableStateMapOf<String, Boolean>().apply {
                                                session.treeExpansion.value.forEach { path -> put(path, true) }
                                            }
                                        }
                                    LaunchedEffect(session) {
                                        snapshotFlow { expandedDirs.filterValues { expanded -> expanded }.keys.toSet() }
                                            .collect { expanded -> session.treeExpansion.value = expanded }
                                    }
                                    ProjectPanel(
                                        projectPath = currentProjectPath,
                                        activePath = workspace.activeTabUri?.value?.filePath(),
                                        revealRequest = projectReveal,
                                        onRevealHandled = { projectReveal = 0 },
                                        // Keep focus in the tree only when it stays on screen.
                                        onFileOpen = { path ->
                                            session.editorViewModel.dispatch(
                                                EditorIntent.OpenFile(path, requestFocus = narrowWorkspace),
                                            )
                                        },
                                        modifier = panelModifier,
                                        fileSystem = app.fileSystem,
                                        fileActions = session.projectFileActions,
                                        dialogHost = projectDialogs,
                                        onMessage = { message ->
                                            notificationCenter.warning(title = "Project", message = message)
                                        },
                                        onPathRemoved = { path -> session.closeTabFor(path) },
                                        expandedDirs = expandedDirs,
                                        gitStatuses = gitStatuses,
                                        gitignoreVersion = gitignoreVersion,
                                        onInitializeRepository =
                                            if (projectGit.isRepository) null else initializeRepository,
                                        onAddToGit = { relativePath ->
                                            session.gitViewModel.stagePaths(listOf(relativePath))
                                        },
                                        onAddToGitignore = { relativePath ->
                                            session.gitViewModel.addToGitignore(listOf(relativePath)) {
                                                session.invalidateGitignore()
                                            }
                                        },
                                        onShowGitDiff = { relativePath ->
                                            session.gitViewModel.openWorkingTreeDiff(relativePath)
                                        },
                                        onFileCreated = { absolutePath ->
                                            if (projectGit.isRepository) {
                                                val normalizedRoot =
                                                    currentProjectPath
                                                        .trimEnd(
                                                            '/',
                                                            '\\',
                                                        ).replace('\\', '/')
                                                val normalizedPath = absolutePath.replace('\\', '/')
                                                val relativePath =
                                                    normalizedPath
                                                        .takeIf { it.startsWith("$normalizedRoot/") }
                                                        ?.removePrefix("$normalizedRoot/")
                                                if (!relativePath.isNullOrEmpty()) {
                                                    notificationCenter.push(
                                                        Notification(
                                                            severity = NotificationSeverity.INFO,
                                                            title = "Add file to Git?",
                                                            message = relativePath,
                                                            actions =
                                                                listOf(
                                                                    NotificationAction("Add to Git") {
                                                                        session.gitViewModel.stagePaths(
                                                                            listOf(relativePath),
                                                                        )
                                                                    },
                                                                    NotificationAction("Add to .gitignore") {
                                                                        session.gitViewModel.addToGitignore(
                                                                            listOf(relativePath),
                                                                        ) {
                                                                            session.invalidateGitignore()
                                                                        }
                                                                    },
                                                                ),
                                                        ),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (compactTool) return@main
                    // The undocked Agent occupies the editor area.
                    WorkspaceSplitLayout(
                        split,
                        Modifier.weight(1f),
                        changeSplit,
                        configure = { layoutDialog = true },
                        visibility = splitVisibility,
                        secondary = { tool ->
                            when (tool) {
                                SplitTool.AGENT -> {
                                    key(agentViewModel) {
                                        AgentLocation(session, remoteProject, Modifier.fillMaxSize()) { agentModifier ->
                                            AgentToolWindow(
                                                viewModel = agentViewModel,
                                                modifier = agentModifier,
                                                checkoutLabel = checkoutLabel,
                                                onSwitchCheckout = onSwitchCheckout,
                                                layoutDocked = true,
                                                mirrorLayout = { intent ->
                                                    mirrorLayout?.invoke(intent)
                                                    if (intent == AgentIntent.ExpandToPerspective) {
                                                        changeSplit(
                                                            split
                                                                .withPanes(split.panes?.replace(SplitTool.AGENT, null)),
                                                        )
                                                        changeActivity(ActivityBarItem.AGENT)
                                                    }
                                                },
                                                workspaceSwitcher = workspaceSwitcher,
                                                workspaceSwitcherActions = workspaceSwitcherActions,
                                                taskSidebar = taskSidebar,
                                            )
                                        }
                                    }
                                }

                                SplitTool.TERMINAL -> {
                                    WorkspaceTerminalPanel(
                                        model = session.terminalViewModel,
                                        onShellFocus = { session.editorViewModel.requestAutoSave() },
                                        focusRequest = terminalFocusRequest,
                                        projectPath = currentProjectPath,
                                        onOpenFile = { path, position ->
                                            session.editorViewModel.dispatch(terminalFileIntent(path, position))
                                        },
                                        onSettings = { app.settingsViewModel.dispatch(SettingsIntent.ShowTerminal) },
                                    )
                                }

                                SplitTool.BROWSER -> {
                                    WorkspaceBrowser(viewports.browser)
                                }

                                SplitTool.DIFF -> {
                                    WorkspaceDiffPane(
                                        session.recovery,
                                        vcs,
                                        diffEditor,
                                        openReviewFile,
                                    )
                                }
                            }
                        },
                    ) {
                        if (agentInPerspective) {
                            if (restoringCheckouts) {
                                AgentCheckoutLoading(Modifier.fillMaxSize())
                            } else {
                                key(agentViewModel) {
                                    AgentLocation(session, remoteProject, Modifier.fillMaxSize()) { agentModifier ->
                                        AgentPerspective(
                                            viewModel = agentViewModel,
                                            modifier = agentModifier,
                                            checkoutLabel = checkoutLabel,
                                            onSwitchCheckout = onSwitchCheckout,
                                            layoutDocked = mainDocked,
                                            mirrorLayout = mirrorLayout,
                                            workspaceSwitcher = workspaceSwitcher,
                                            workspaceSwitcherActions = workspaceSwitcherActions,
                                            taskSidebar = taskSidebar,
                                        )
                                    }
                                }
                            }
                        } else if (previewOpen) {
                            VcsMainArea(
                                viewModel = vcs.model,
                                rootLabel = vcs.root.label,
                                diffEditor = diffEditor,
                                onReturnToEditor = {
                                    previewRequested = false
                                    editorFocusRequest++
                                },
                                onOpenFile = openReviewFile,
                            )
                        } else {
                            WorkspaceEditorTabs(
                                editorTabs,
                                workspace.activeTabIndex,
                                session,
                                gitStatuses,
                                currentProjectPath,
                                gitignoreVersion,
                            )

                            // Breadcrumbs navigation: file path plus the symbols containing the cursor
                            var breadcrumbPopupDirectory by remember { mutableStateOf<String?>(null) }
                            val activeUri = workspace.activeTabUri
                            val isVirtualSqlConsole =
                                activeUri?.value?.startsWith(DatabaseViewModel.SQL_CONSOLE_URI_PREFIX) == true
                            val isSqlTab =
                                activeUri != null && isSqlDocument(activeUri, workspace.languageId)
                            if (activeUri != null && !isVirtualSqlConsole && !activeUri.value.startsWith("library:")) {
                                val projectName = currentProjectPath.substringAfterLast('/')
                                val filePath = activeUri.value.filePath()
                                val pathBreadcrumbs =
                                    remember(filePath, currentProjectPath) {
                                        createBreadcrumbsFromPath(currentProjectPath, projectName, filePath)
                                    }
                                val cursorLine = workspace.cursorLine
                                var symbolBreadcrumbs by remember(filePath) {
                                    mutableStateOf<List<BreadcrumbSegment>>(emptyList())
                                }
                                LaunchedEffect(filePath, cursorLine, workspace.activeDocumentUri) {
                                    if (workspace.activeDocumentUri == null) return@LaunchedEffect
                                    symbolBreadcrumbs =
                                        session.navigationService
                                            .getBreadcrumbs(filePath, TextPosition(cursorLine, 0))
                                            .filter { it.kind != NavigationSymbolKind.FILE }
                                            .map { crumb ->
                                                BreadcrumbSegment(
                                                    name = crumb.name,
                                                    path = crumb.target.filePath,
                                                    type = BreadcrumbType.SYMBOL,
                                                    position = crumb.target.position,
                                                )
                                            }
                                }
                                // If the bottom panel leaves room for only a few lines, prioritize the source.
                                BoxWithConstraints(Modifier.fillMaxWidth()) {
                                    val reserve = Dimensions.breadcrumbsHeight + Dimensions.toolWindowHeaderHeight * 2
                                    var focused by remember { mutableStateOf(false) }
                                    if (maxHeight < reserve.dp && barFocus == 0 && !focused) return@BoxWithConstraints
                                    Breadcrumbs(
                                        segments = pathBreadcrumbs + symbolBreadcrumbs,
                                        modifier = Modifier.onFocusChanged { focused = it.hasFocus }.focusGroup(),
                                        focusRequest = barFocus,
                                        onFocusHandled = { barFocus = 0 },
                                        onEscape = { editorFocusRequest++ },
                                        onSegmentClick = { segment ->
                                            val position = segment.position
                                            when {
                                                segment.type == BreadcrumbType.SYMBOL && position != null -> {
                                                    session.editorViewModel.dispatch(
                                                        EditorIntent.NavigateTo(
                                                            path = segment.path,
                                                            position = position,
                                                        ),
                                                    )
                                                }

                                                segment.type == BreadcrumbType.FILE -> {
                                                    session.editorViewModel.dispatch(
                                                        EditorIntent.OpenFile(segment.path),
                                                    )
                                                }

                                                segment.type == BreadcrumbType.DIRECTORY ||
                                                    segment.type == BreadcrumbType.PROJECT -> {
                                                    breadcrumbPopupDirectory = segment.path
                                                }
                                            }
                                        },
                                    )
                                }
                                breadcrumbPopupDirectory?.let { directory ->
                                    BreadcrumbDirectoryPopup(
                                        directory = directory,
                                        fileSystem = app.fileSystem,
                                        onOpenFile = { path ->
                                            breadcrumbPopupDirectory = null
                                            session.editorViewModel.dispatch(EditorIntent.OpenFile(path))
                                        },
                                        onOpenDirectory = { breadcrumbPopupDirectory = it },
                                        onDismiss = { breadcrumbPopupDirectory = null },
                                    )
                                }
                            }

                            val attachedSqlProfile =
                                activeUri?.let { tab -> databaseState.profileForDocument(tab.value) }
                            val sqlDialect =
                                attachedSqlProfile?.dialect
                                    ?: if (workspace.languageId == LanguageId.STARROCKS) {
                                        DatabaseDialect.STARROCKS
                                    } else {
                                        DatabaseDialect.POSTGRESQL
                                    }
                            val sqlRange =
                                if (isSqlTab) {
                                    val state = editor.value
                                    remember(
                                        state.content,
                                        state.cursor,
                                        state.documentVersion,
                                        activeUri,
                                        sqlDialect,
                                    ) {
                                        sqlScope(state, sqlDialect)
                                    }
                                } else {
                                    null
                                }
                            val warnings = sqlWarningRanges(databaseState, attachedSqlProfile, sqlRange)
                            val requestSql: (Boolean) -> Unit = { explain ->
                                if (databaseState.isBusy ||
                                    (
                                        databaseState.transaction?.uri != null &&
                                            databaseState.transaction?.uri != activeUri?.value
                                    )
                                ) {
                                    notificationCenter
                                        .info(
                                            title = "Database",
                                            message = "Wait for the current operation or use the transaction owner.",
                                        )
                                } else if (attachedSqlProfile == null || sqlRange == null) {
                                    notificationCenter.info(title = "Database", message = "Choose a connection first.")
                                } else {
                                    session.databaseViewModel.dispatch(
                                        SqlIntent.Request(
                                            SqlReview(
                                                attachedSqlProfile,
                                                sqlRange.choices,
                                                explain,
                                                databaseState.transaction?.token,
                                            ),
                                            sqlRange.ambiguous,
                                        ),
                                    )
                                }
                            }
                            val runActiveSql: () -> Unit = { requestSql(false) }
                            if (activeUri != null && sqlRange != null) {
                                LaunchedEffect(session) { session.databaseViewModel.ensureProfiles() }
                                DatabaseConsoleBar(
                                    databaseState = databaseState,
                                    attachedProfile = attachedSqlProfile,
                                    hasSelection = workspace.hasSelection,
                                    hasStatement = sqlRange.choices.isNotEmpty(),
                                    needsReview = sqlRange.ambiguous || sqlRange.choices.size > 1,
                                    onSelectProfile = { profile ->
                                        session.databaseViewModel.dispatch(
                                            DatabaseIntent.BindDocumentProfile(activeUri.value, profile.id),
                                        )
                                        session.editorViewModel.dispatch(
                                            EditorIntent.SetActiveLanguage(languageIdForDialect(profile.dialect)),
                                        )
                                    },
                                    onRowLimitChange = { limit ->
                                        session.databaseViewModel.dispatch(DatabaseIntent.UpdateRowLimit(limit))
                                    },
                                    onRun = runActiveSql,
                                    onExplain = { requestSql(true) },
                                    documentUri = activeUri.value,
                                    onStop = {
                                        session.databaseViewModel.dispatch(DatabaseIntent.CancelOperation)
                                    },
                                    onOpenResults = {
                                        focusDatabaseResults = true
                                        openDatabaseTab()
                                    },
                                    onOpenDatabasePanel = {
                                        onSelectedActivityItemChange(ActivityBarItem.DATABASE)
                                    },
                                )
                                SqlContextBar(
                                    databaseState,
                                    activeUri.value,
                                    attachedSqlProfile,
                                    sqlRange,
                                    session.databaseViewModel::dispatch,
                                    ownerName = editor.value.activeTab?.name,
                                    selection = workspace.hasSelection,
                                    warningCount = warnings.size,
                                    showHistory = {
                                        val active =
                                            if (databaseState.showPinned) {
                                                databaseState.pinned?.run
                                            } else {
                                                databaseState.run
                                            }
                                        databaseWorkspace.show(active?.id, ResultView.HISTORY)
                                        openDatabaseTab()
                                    },
                                    caretOffset = {
                                        val doc = editor.value
                                        TextDocumentAdapter(doc).offsetAt(doc.cursor.position)
                                    },
                                    definition = {
                                        val doc = editor.value
                                        val offset = TextDocumentAdapter(doc).offsetAt(doc.cursor.position)
                                        val profile =
                                            databaseState.profiles.firstOrNull {
                                                it.id ==
                                                    attachedSqlProfile?.id
                                            }
                                        val schemas = databaseState.schemasByProfileId[profile?.id].orEmpty()
                                        val matches =
                                            SqlSchemaCompletion.definitions(
                                                doc.content,
                                                offset,
                                                sqlDialect,
                                                schemas,
                                            )
                                        if (profile == null || matches.isEmpty()) {
                                            notificationCenter.info(
                                                title = "Database",
                                                message = "No match. Load objects or check scope.",
                                            )
                                        } else {
                                            val choices =
                                                matches.map { (schema, table) ->
                                                    TableStructure(profile, schema, table)
                                                }
                                            session.databaseViewModel.dispatch(SqlIntent.Browse(choices))
                                        }
                                    },
                                    goToOwner = {
                                        val owner = databaseState.transaction?.uri
                                        val index = editor.value.tabs.indexOfFirst { it.uri.value == owner }
                                        if (index >=
                                            0
                                        ) {
                                            session.editorViewModel
                                                .dispatch(EditorIntent.SwitchTab(index, requestFocus = true))
                                        }
                                    },
                                ) {
                                    val state = editor.value
                                    val offset = TextDocumentAdapter(state).offsetAt(state.cursor.position)
                                    val name =
                                        state.content.take(offset).takeLastWhile { it.isLetterOrDigit() || it == '_' } +
                                            state.content.drop(offset).takeWhile { it.isLetterOrDigit() || it == '_' }
                                    attachedSqlProfile?.let {
                                        session.databaseViewModel.dispatch(
                                            DatabaseIntent.SelectProfile(it.id),
                                        )
                                    }
                                    session.databaseViewModel.dispatch(DatabaseIntent.UpdateSchemaFilter(name))
                                    onSelectedActivityItemChange(ActivityBarItem.DATABASE)
                                }
                            }

                            MissingFileBar(
                                tabs = editorTabs,
                                activeIndex = workspace.activeTabIndex,
                                saveAs = saveFileAs,
                                recheck = {
                                    session.editorViewModel.dispatch(
                                        EditorIntent.RecheckPath(it, announce = true),
                                    )
                                },
                            )
                            EditorContentBox(
                                session,
                                lineCache,
                                lineCommands,
                                Modifier.weight(1f),
                                editor,
                                menuFocus.editorModifier,
                                editorFocusRequest,
                                { editorFocusRequest = 0 },
                            ) {
                                val editorState = editor.value

                                val activeTab = editorState.activeTab
                                if (activeTab?.imageRevision != null) {
                                    ImageViewer(
                                        tab = activeTab,
                                        viewports = viewports,
                                        modifier = menuFocus.editorModifier.fillMaxSize(),
                                        focusRequest = editorFocusRequest,
                                        onFocusRequestHandled = { editorFocusRequest = 0 },
                                    )
                                } else if (activeTab != null) {
                                    val isMarkdown =
                                        editorState.activeDocumentUri?.value?.let { path ->
                                            path.endsWith(".md") || path.endsWith(".markdown")
                                        } ?: false

                                    val saveSelection: (String, Int) -> Unit = { text, line ->
                                        val source =
                                            activeTab.uri.value
                                                .takeIf { it.startsWith("file://") }
                                                ?.filePath()
                                                ?.let { File(it).toPath().normalize() }
                                                ?.let { path ->
                                                    val root = File(currentProjectPath).toPath().normalize()
                                                    if (path.startsWith(
                                                            root,
                                                        )
                                                    ) {
                                                        root.relativize(path).toString()
                                                    } else {
                                                        null
                                                    }
                                                }
                                        session.library.dispatch(
                                            LibraryIntent.FromSelection(
                                                Capture(text, editorState.languageId.value, source, line),
                                            ),
                                        )
                                        selectedBottomTab = BottomTab.LIBRARY
                                    }
                                    val insertSnippet = {
                                        session.library.dispatch(
                                            LibraryIntent.Filter(LibraryKind.SNIPPET, editorState.languageId.value),
                                        )
                                        selectedBottomTab = BottomTab.LIBRARY
                                    }
                                    val clipboardEdit: (String) -> Unit = { content ->
                                        session.editorViewModel.dispatch(
                                            EditorIntent.UpdateContent(content, coalesceUndo = false),
                                        )
                                    }
                                    if (isMarkdown) {
                                        BindEditorLineCommands(
                                            delete = { session.editorViewModel.dispatch(EditorIntent.DeleteLine) },
                                            duplicate = {
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.DuplicateLine,
                                                )
                                            },
                                        )
                                        MarkdownEditor(
                                            state = editorState,
                                            onClipboardChange = clipboardEdit,
                                            onSaveSelection = saveSelection,
                                            onInsertSnippet = insertSnippet,
                                            onContentChange = { content ->
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.UpdateContent(content),
                                                )
                                            },
                                            onIntent = { session.editorViewModel.dispatch(it) },
                                            onGoToDefinition = { position ->
                                                goToDeclaration(activeTab.uri.value, position)
                                            },
                                            onFindUsages = { position ->
                                                findUsages(activeTab.uri.value, position)
                                            },
                                            goToDeclarationShortcut = goToDeclarationShortcut,
                                            findUsagesShortcut = findUsagesShortcut,
                                            indentUnit =
                                                if (editorSettings.editor.useTabs) {
                                                    "\t"
                                                } else {
                                                    " ".repeat(editorSettings.editor.tabSize)
                                                },
                                            settings = editorSettings.editor,
                                            modifier = menuFocus.editorModifier.fillMaxSize(),
                                            focusRequest = editorFocusRequest,
                                            onFocusRequestHandled = { editorFocusRequest = 0 },
                                        )
                                    } else {
                                        CodeEditor(
                                            state = editorState,
                                            onClipboardChange = clipboardEdit,
                                            onSaveSelection = saveSelection,
                                            onInsertSnippet = insertSnippet,
                                            onContentChange = { content ->
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.UpdateContent(content),
                                                )
                                            },
                                            onCompletionRequest = { triggerKind, triggerChar, filterText ->
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.RequestCompletion(
                                                        triggerKind = triggerKind,
                                                        triggerCharacter = triggerChar,
                                                        filterText = filterText,
                                                    ),
                                                )
                                            },
                                            onCompletionSelect = { item ->
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.ApplyCompletion(item),
                                                )
                                            },
                                            onCompletionMoveUp = {
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.CompletionMoveUp,
                                                )
                                            },
                                            onCompletionMoveDown = {
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.CompletionMoveDown,
                                                )
                                            },
                                            onCompletionDismiss = {
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.DismissCompletion,
                                                )
                                            },
                                            onCompletionFilterChange = { filterText ->
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.UpdateCompletionFilter(filterText),
                                                )
                                            },
                                            onCursorMove = { position ->
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.MoveCursor(position),
                                                )
                                            },
                                            onGoToDefinition = { position ->
                                                goToDeclaration(activeTab.uri.value, position)
                                            },
                                            onFindUsages = { position ->
                                                findUsages(activeTab.uri.value, position)
                                            },
                                            goToDeclarationShortcut = goToDeclarationShortcut,
                                            findUsagesShortcut = findUsagesShortcut,
                                            onHoverRequest = { position ->
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.RequestHover(position),
                                                )
                                            },
                                            onHoverDismiss = {
                                                session.editorViewModel.dispatch(EditorIntent.DismissHover)
                                            },
                                            onSignatureHelpNextSignature = {
                                                session.editorViewModel.dispatch(EditorIntent.NextSignature)
                                            },
                                            onSignatureHelpPreviousSignature = {
                                                session.editorViewModel.dispatch(EditorIntent.PreviousSignature)
                                            },
                                            onSignatureHelpDismiss = {
                                                session.editorViewModel.dispatch(
                                                    EditorIntent.DismissSignatureHelp,
                                                )
                                            },
                                            onFormatDocument = {
                                                session.editorViewModel.dispatch(EditorIntent.FormatDocument)
                                            },
                                            onIntent = { intent ->
                                                session.editorViewModel.dispatch(intent)
                                            },
                                            usageHighlights =
                                                navigationState.toEditorUsageHighlights {
                                                    coroutineScope.launch {
                                                        session.navigationViewModel.processIntent(
                                                            NavigationIntent.ClearUsageHighlights,
                                                        )
                                                    }
                                                },
                                            indentUnit =
                                                if (
                                                    editorSettings.editor.useTabs ||
                                                    editorState.languageId == LanguageId.MAKEFILE
                                                ) {
                                                    "\t"
                                                } else {
                                                    " ".repeat(editorSettings.editor.tabSize)
                                                },
                                            settings = editorSettings.editor,
                                            debug =
                                                breakpoints?.let { markers ->
                                                    val path = markers.file
                                                    EditorDebugInfo(
                                                        breakpoints = markers,
                                                        breakpointLines = markers.byLine.keys,
                                                        executionLine =
                                                            debugState.frames
                                                                .firstOrNull { it.isCurrent }
                                                                ?.source
                                                                ?.takeIf { it.path == path }
                                                                ?.line,
                                                        variableValues = debugState.variableValues,
                                                        variableTypes = debugState.variableTypes,
                                                        quickEvaluate =
                                                            quickEvaluate?.takeIf {
                                                                path.endsWith(".cs", true)
                                                            },
                                                        addWatch = watchAction(path, enabled = true),
                                                        addDisabledWatch = watchAction(path, enabled = false),
                                                        watchedExpressions = watchedExpressions,
                                                        focusWatch = focusWatch.takeIf { canWatch(path) },
                                                        showInlineValues = debugState.showInlineValues,
                                                        onToggleBreakpoint = markers::toggle,
                                                    )
                                                },
                                            modifier = menuFocus.editorModifier.fillMaxSize(),
                                            focusRequest = editorFocusRequest,
                                            onFocusRequestHandled = { editorFocusRequest = 0 },
                                            onRunAction = if (isSqlTab) runActiveSql else null,
                                            sqlHighlight = sqlRange?.highlight,
                                            sqlWarnings = warnings,
                                            sqlTiming = if (isSqlTab) databaseState.inlineTiming(editorState) else null,
                                            inlayHints =
                                                rememberLspInlayHints(
                                                    languageRegistry = session.languageRegistry,
                                                    document =
                                                        remember(
                                                            editorState,
                                                        ) { TextDocumentAdapter(editorState) },
                                                    text = editorState.content,
                                                    enabled =
                                                        when (editorState.languageId.value) {
                                                            "python" -> {
                                                                pythonAnalysisState.inlayHintsEnabled
                                                            }

                                                            "csharp", "razor", "vb" -> {
                                                                editorSettings.languages.dotNet.inlayHintsEnabled
                                                            }

                                                            else -> {
                                                                true
                                                            }
                                                        },
                                                ),
                                            runTargets =
                                                if (pythonPath != null && !activeTab.isDirty &&
                                                    python?.environment?.executable != null
                                                ) {
                                                    remember(pythonPath, editorState.content, pythonTools) {
                                                        val nodes = pytestTargets(pythonPath, editorState.content)
                                                        nodes.mapValues { (_, node) ->
                                                            listOf(
                                                                GutterRunTarget(
                                                                    node,
                                                                    "Run test",
                                                                    "Debug test",
                                                                    menuFirst = true,
                                                                ) { debug ->
                                                                    pythonTools?.dispatch(
                                                                        PythonIntent.Launch(node, debug),
                                                                    )
                                                                },
                                                            )
                                                        }
                                                    }
                                                } else {
                                                    rememberCSharpGutter(
                                                        session,
                                                        editorState,
                                                        dotNetWorkspace,
                                                        configurationState,
                                                        openTests = {
                                                            onSelectedActivityItemChange(
                                                                ActivityBarItem.TEST_EXPLORER,
                                                            )
                                                        },
                                                        openDebugger = openDebuggerTab,
                                                    )
                                                },
                                        )
                                    }
                                } else {
                                    EmptyEditorPlaceholder(shortcuts = shortcuts) { action ->
                                        when (action) {
                                            CommandActions.COMMAND_PALETTE -> {
                                                session.commandPaletteViewModel.dispatch(CommandPaletteIntent.Show)
                                            }

                                            ToolWindowActions.FIND_IN_FILES -> {
                                                onSelectedActivityItemChange(ActivityBarItem.SEARCH)
                                            }

                                            NavigationActions.GOTO_FILE, NavigationActions.RECENT_FILES -> {
                                                val intent =
                                                    if (action == NavigationActions.RECENT_FILES) {
                                                        NavigationIntent.ShowRecentFiles
                                                    } else {
                                                        NavigationIntent.ShowSearchPopup(SearchMode.FILES)
                                                    }
                                                coroutineScope.launch {
                                                    session.navigationViewModel.processIntent(
                                                        intent,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
            ) {
                // Unified bottom tool window (Terminal / Build / Problems)
                selectedBottomTab?.let { tab ->
                    BottomPanel(
                        modifier = if (panelOnly) Modifier.weight(1f) else Modifier,
                        selectedTab = tab,
                        initialHeight =
                            session.panelLayout
                                .collectAsState()
                                .value.bottomPanelHeight,
                        reserveForAgent = agentWindowShown,
                        onHeightChange = { height ->
                            session.panelLayout.update { it.copy(bottomPanelHeight = height) }
                        },
                        problemsCount = workspace.workspaceDiagnostics.size,
                        failedTestsCount = gradleState.testRun?.failedCount ?: 0,
                        onSelectTab = { newTab ->
                            when (newTab) {
                                BottomTab.TERMINAL -> openTerminalTab()
                                BottomTab.VCS -> selectedBottomTab = BottomTab.VCS
                                BottomTab.RUN -> selectedBottomTab = BottomTab.RUN
                                BottomTab.BUILD -> openBuildTab()
                                BottomTab.TESTS -> openTestsTab()
                                BottomTab.PROBLEMS -> selectedBottomTab = BottomTab.PROBLEMS
                                BottomTab.DEBUGGER -> openDebuggerTab()
                                BottomTab.LIBRARY -> selectedBottomTab = BottomTab.LIBRARY
                                BottomTab.DATABASE -> openDatabaseTab()
                                BottomTab.PYTHON -> selectedBottomTab = BottomTab.PYTHON
                                BottomTab.DOTNET -> selectedBottomTab = BottomTab.DOTNET
                            }
                        },
                        onClose = dismissBottomPanel,
                    ) { currentTab ->
                        when (currentTab) {
                            BottomTab.TERMINAL -> {
                                WorkspaceTerminalPanel(
                                    model = session.terminalViewModel,
                                    onShellFocus = { session.editorViewModel.requestAutoSave() },
                                    focusRequest = terminalFocusRequest,
                                    projectPath = currentProjectPath,
                                    onOpenFile = { path, position ->
                                        session.editorViewModel.dispatch(terminalFileIntent(path, position))
                                    },
                                ) {
                                    app.settingsViewModel.dispatch(SettingsIntent.ShowTerminal)
                                }
                            }

                            BottomTab.VCS -> {
                                historyState.SaveableStateProvider(vcs.root.label) {
                                    VcsHistoryPanel(
                                        viewModel = vcs.model,
                                        onPreview = previewFile,
                                        onInitialize = { initializeRepository(currentProjectPath) },
                                        onSaveOpenDocuments = saveForVcs,
                                        onOpenProject = openProject,
                                        repositoryPicker = {
                                            if ((!changesOpen || panelOnly) && vcs.roots.size > 1) {
                                                RepositoryPicker(vcs, selectRoot, Modifier.fillMaxWidth())
                                            }
                                        },
                                        onCopyHash = { hash ->
                                            copyToClipboard(hash)
                                            notificationCenter.info(
                                                title = vcs.root.system.label,
                                                message = "Copied commit hash",
                                            )
                                        },
                                    )
                                }
                            }

                            BottomTab.RUN -> {
                                val outputConfiguration =
                                    configurationState.outputConfigurationId?.let { id ->
                                        configurationState.configurations.find { it.id == id }
                                            ?: configurationState.editorTarget?.takeIf { it.id == id }
                                    }
                                if (outputConfiguration != null) {
                                    Column(Modifier.fillMaxSize()) {
                                        if (outputConfiguration.id in configurationState.runningServers) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                IntelliJDropdown(
                                                    outputConfiguration.id,
                                                    configurationState.runningServers,
                                                    {
                                                        session.configurationViewModel.dispatch(
                                                            ConfigurationIntent.ShowServer(it),
                                                        )
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                    itemToString = { id ->
                                                        configurationState.configurations.find { it.id == id }?.name
                                                            ?: id.value
                                                    },
                                                    accessibleLabel = "Running Tomcat services",
                                                )
                                                if (outputConfiguration.settings is TomcatLocalSettings) {
                                                    IntelliJButton("Redeploy", {
                                                        session.configurationViewModel.dispatch(
                                                            ConfigurationIntent.Redeploy,
                                                        )
                                                    })
                                                    IntelliJButton("Restart", {
                                                        session.configurationViewModel.dispatch(
                                                            ConfigurationIntent.Restart,
                                                        )
                                                    })
                                                }
                                            }
                                        }
                                        RunOutputPanel(
                                            configurationName = outputConfiguration.name,
                                            onRerun =
                                                if (!configurationState.isRunning) {
                                                    {
                                                        session.configurationViewModel.dispatch(
                                                            ConfigurationIntent.Run(outputConfiguration.id),
                                                        )
                                                    }
                                                } else {
                                                    null
                                                },
                                            onEdit =
                                                if (outputConfiguration.id == configurationState.editorTarget?.id) {
                                                    null
                                                } else {
                                                    {
                                                        session.configurationViewModel.dispatch(
                                                            ConfigurationIntent.EditConfiguration(
                                                                outputConfiguration.id,
                                                            ),
                                                        )
                                                    }
                                                },
                                            output = configurationState.executionOutput,
                                            isRunning =
                                                configurationState.isRunning &&
                                                    configurationState.runningConfigurationId == outputConfiguration.id,
                                            exitCode = configurationState.lastExecutionExitCode,
                                            onStop = {
                                                session.configurationViewModel.dispatch(
                                                    ConfigurationIntent.Stop,
                                                )
                                            },
                                            onClear = {
                                                session.configurationViewModel.dispatch(
                                                    ConfigurationIntent.ClearExecutionOutput,
                                                )
                                            },
                                        )
                                    }
                                } else {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        IntelliJButton(
                                            text = "Edit run configurations",
                                            onClick = {
                                                session.configurationViewModel.dispatch(ConfigurationIntent.OpenDialog)
                                            },
                                        )
                                    }
                                }
                            }

                            BottomTab.BUILD -> {
                                val output by build.collectAsState()
                                BuildOutputPanel(
                                    state = output,
                                    onIntent = { intent ->
                                        if (intent is su.kidoz.jetaprog.build.gradle.state.GradleIntent.RefreshTasks) {
                                            session.syncGradleProject()
                                        }
                                        session.gradleViewModel.dispatch(intent)
                                    },
                                    onOpenDiagnostic = { diagnostic ->
                                        session.editorViewModel.dispatch(
                                            EditorIntent.NavigateTo(
                                                path = File(currentProjectPath).resolve(diagnostic.filePath).path,
                                                position = diagnostic.position,
                                            ),
                                        )
                                    },
                                    onEditConfigurations = {
                                        session.configurationViewModel.dispatch(ConfigurationIntent.OpenDialog)
                                    },
                                    embedded = true,
                                )
                            }

                            BottomTab.PYTHON -> {
                                val workbench = remember(session) { session.createPythonWorkbench() }
                                DisposableEffect(workbench) {
                                    onDispose { workbench.close() }
                                }
                                PythonWorkbenchPanel(workbench, Modifier.fillMaxSize())
                            }

                            BottomTab.DOTNET -> {
                                val workbench = remember(session) { session.createDotNetWorkbench() }
                                DisposableEffect(workbench) {
                                    onDispose { workbench.close() }
                                }
                                su.kidoz.jetaprog.app.dotnet
                                    .DotNetWorkbenchPanel(workbench, Modifier.fillMaxSize())
                            }

                            BottomTab.TESTS -> {
                                TestResultsPanel(
                                    testRun = gradleState.testRun,
                                    onRerunTest = { taskPath, pattern ->
                                        session.gradleViewModel.dispatch(
                                            su.kidoz.jetaprog.build.gradle.state.GradleIntent.RunTask(
                                                taskPath = taskPath,
                                                args = listOf("--tests", pattern),
                                            ),
                                        )
                                    },
                                )
                            }

                            BottomTab.PROBLEMS -> {
                                ProblemsContent(
                                    diagnostics = workspace.workspaceDiagnostics,
                                    onOpenDiagnostic = { workspaceDiagnostic ->
                                        session.editorViewModel.dispatch(
                                            EditorIntent.NavigateTo(
                                                path = workspaceDiagnostic.uri.value.filePath(),
                                                position = workspaceDiagnostic.diagnostic.range.start,
                                            ),
                                        )
                                    },
                                )
                            }

                            BottomTab.DEBUGGER -> {
                                DebugBottomContent(
                                    state = debugState,
                                    watchFocusId = watchFocusId,
                                    onWatchFocusHandled = { watchFocusId = null },
                                    evaluationSeed = {
                                        val current = editor.value
                                        if (current.activeDocumentUri?.value?.endsWith(".cs", true) == true) {
                                            current.evaluationSelection()
                                        } else {
                                            ""
                                        }
                                    },
                                    dispatch = dispatchDebug,
                                    onRestart = {
                                        session.configurationViewModel.dispatch(ConfigurationIntent.Restart)
                                    },
                                    onShowBreakpoints = { showBreakpointsDialog = true },
                                    onOpenLocation = openDebugLocation,
                                    onStart =
                                        if (!configurationState.isRunning &&
                                            configurationState.activeConfiguration != null
                                        ) {
                                            debugActiveConfiguration
                                        } else {
                                            null
                                        },
                                )
                            }

                            BottomTab.LIBRARY -> {
                                val library = session.library
                                val libraryState by library.state.collectAsState()
                                val target = editor.value.activeTab
                                LibraryPanel(
                                    libraryState,
                                    library::dispatch,
                                    insert =
                                        if (target == null || target.replacementPreview != null ||
                                            !showingEditor
                                        ) {
                                            null
                                        } else {
                                            { content ->
                                                session.editorViewModel.dispatch(EditorIntent.InsertText(content))
                                                if (panelOnly) closeBottomPanel()
                                                editorFocusRequest++
                                            }
                                        },
                                    openSource = { path, line ->
                                        library.resolveSource(path)?.let { source ->
                                            session.editorViewModel.dispatch(
                                                EditorIntent.NavigateTo(
                                                    path = source,
                                                    position = TextPosition(line - 1, 0),
                                                ),
                                            )
                                            if (panelOnly) closeBottomPanel()
                                        }
                                    },
                                )
                            }

                            BottomTab.DATABASE -> {
                                LaunchedEffect(session) { session.databaseViewModel.ensureProfiles() }
                                CompositionLocalProvider(LocalDatabaseWorkspace provides databaseWorkspace) {
                                    DatabaseQueryResultsPanel(
                                        state = databaseState,
                                        focusResults = focusDatabaseResults,
                                        onFocusHandled = { focusDatabaseResults = false },
                                        dispatch = { intent -> session.databaseViewModel.dispatch(intent) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val trust by session.workspaceTrust.state.collectAsState()
            if (trust == su.kidoz.jetaprog.app.TrustDecision.RESTRICTED) {
                IntelliJButton(
                    "Restricted mode · Review project trust",
                    { wizardScope.launch { session.reviewTrust() } },
                )
            }
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f)) {
                    WorkspaceStatusBar(
                        indexing = session.indexingActivity.collectAsState(),
                        onRemote = if (remoteProject != null) ({ remoteDialog = FileActions.REMOTE }) else null,
                        editor = editor,
                        javaLabel = javaScope?.effective(editorSettings.languages.javaLevels)?.javaLabel,
                        pythonLabel = if (pythonPath != null) python?.environment?.label ?: "Python" else null,
                        onPythonClick = { session.focusPython(pythonPath, show = true) },
                        onJavaClick = { app.settingsViewModel.dispatch(SettingsIntent.ShowJavaLevels) },
                        onPlLanguageChange = { session.editorViewModel.dispatch(EditorIntent.SetActiveLanguage(it)) },
                        lineCache = lineCache,
                        showingEditor = showingEditor,
                        editorSettings = editorSettings.editor,
                        gitState = gitState,
                        gradleState = gradleState,
                        gradleSyncState = gradleSyncState,
                        onProblemsClick = { selectedBottomTab = BottomTab.PROBLEMS },
                        onBuildClick = openBuildTab,
                        onChangesClick = showChanges,
                        branchSelector = {
                            if ((panelOnly || !toolbarFitsBranch) && activeGit != null) {
                                gitState.branch?.takeIf { it.isNotBlank() }?.let { branch ->
                                    BranchSelector(
                                        branchName = branch,
                                        branches = selectorBranches,
                                        onCheckoutBranch = activeGit::checkoutBranch,
                                        onCheckoutRemote = activeGit::checkoutTrackingBranch,
                                        onCreateBranch = activeGit::createBranch,
                                        onOverwriteBranch = activeGit::overwriteBranch,
                                        onDeleteBranch = activeGit::deleteBranch,
                                        onRenameBranch = activeGit::renameBranch,
                                        modifier = Modifier.widthIn(max = Dimensions.toolbarBranchWidth.dp),
                                        enabled = !gitState.isBusy,
                                        opensUp = true,
                                    )
                                }
                            }
                        },
                    )
                }
                if (agentWindowShown) {
                    NotificationSummary(notificationCenter) { showNotifications = true }
                }
            }
        }

        projectDialogs.Render()

        // New Project Dialog
        NewProjectDialog(
            viewModel = app.newProjectViewModel,
            onBrowseLocation = browseLocation,
        )

        // Run Configuration Dialog
        RunConfigurationDialog(
            state = configurationState,
            workspaceSelector = { DotNetSelection(session.projectPath, session.dotNet) },
            onSave = { config, close ->
                session.configurationViewModel.dispatch(ConfigurationIntent.SaveFromDialog(config, close))
            },
            onDelete = { id ->
                session.configurationViewModel.dispatch(ConfigurationIntent.Delete(id))
            },
            onDuplicate = { id ->
                session.configurationViewModel.dispatch(ConfigurationIntent.Duplicate(id))
            },
            onSelect = { id ->
                session.configurationViewModel.dispatch(ConfigurationIntent.EditConfiguration(id))
                session.configurationViewModel.dispatch(ConfigurationIntent.SelectConfiguration(id))
            },
            onCreateNew = { type ->
                session.configurationViewModel.dispatch(ConfigurationIntent.CreateNew(type))
            },
            onCreateRecommended = {
                session.configurationViewModel.dispatch(ConfigurationIntent.CreateRecommended)
            },
            onClose = {
                session.configurationViewModel.dispatch(ConfigurationIntent.CloseDialog)
            },
        )

        // Settings Dialog
        SettingsDialog(
            state = settingsState,
            pluginReports = session.pluginReports,
            automation = { ProjectTemplates(session) },
            javaSettings = {
                LaunchedEffect(session) { session.requestJavaLevels() }
                val editable = settingsState.activeScope == SettingsScope.WORKSPACE
                JavaSettingsPanel(
                    levels = javaLevels,
                    active = javaScope,
                    overrides =
                        if (editable) {
                            settingsState.effectiveSettings.languages.javaLevels
                        } else {
                            editorSettings.languages.javaLevels
                        },
                    editable = editable && !settingsState.isLoading,
                    onIntent = app.settingsViewModel::dispatch,
                    sync =
                        if (gradleState.project != null && gradleSyncState != GradleSyncState.Syncing) {
                            session::syncGradleProject
                        } else {
                            null
                        },
                )
            },
            onIntent = { intent -> app.settingsViewModel.dispatch(intent) },
        )

        debugState.quickEvaluation?.let { evaluation ->
            QuickEvaluateDialog(
                evaluation,
                dispatchDebug,
                watchedExpressions,
                history = debugState.evaluationHistory,
                pins = debugState.pinnedEvaluationHistory,
                onFocusWatch = focusWatch,
            )
        }

        if (showBreakpointsDialog) {
            BreakpointsDialog(
                state = debugState,
                dispatch = { intent -> session.debugViewModel.dispatch(intent) },
                onDismiss = { showBreakpointsDialog = false },
                dotNetWorkspace = showSolution,
            )
        }

        if (databaseState.browser.isNotEmpty()) TableBrowser(databaseState, session.databaseViewModel::dispatch)
        databaseState.review?.let { SqlReviewDialog(it, session.databaseViewModel::dispatch) }
        databaseState.transaction?.let { tx ->
            databaseState.stopRequestedFor?.let { runId ->
                ConfirmationDialog(
                    title = "Stop and end transaction?",
                    message = "${databaseState.run?.target}\n${tx.summary()}\nStopping discards all pending changes.",
                    confirmLabel = "Stop and discard",
                    onConfirm = { session.databaseViewModel.dispatch(SqlIntent.ResolveStop(runId, true)) },
                    onDismiss = { session.databaseViewModel.dispatch(SqlIntent.ResolveStop(runId, false)) },
                )
            }
            LaunchedEffect(tx, editorTabs.value) {
                if (editorTabs.value.none { it.uri.value == tx.uri }) {
                    session.databaseViewModel.dispatch(SqlIntent.CloseOwner(tx.token))
                }
            }
        }
        // Session-level, so it also opens while the Database tool window is hidden.
        DatabasePasswordPromptHost(
            state = databaseState,
            dispatch = { intent -> session.databaseViewModel.dispatch(intent) },
        )

        TabRecoveryHost(app.fileSystem, session.editorViewModel)

        editorConfirmation?.let { confirmation ->
            ConfirmationDialog(
                title = confirmation.title,
                message = confirmation.message,
                confirmLabel = confirmation.confirmLabel,
                onConfirm = {
                    editorConfirmation = null
                    confirmation.onConfirm()
                },
                onDismiss = {
                    editorConfirmation = null
                    confirmation.onCancel()
                },
                alternateLabel = confirmation.onSave?.let { "Save" },
                onAlternate =
                    confirmation.onSave?.let { save ->
                        {
                            editorConfirmation = null
                            save()
                        }
                    },
            )
        }

        val restoreLayout: (SavedLayout) -> Unit = { saved ->
            splitVisibility.showTool = true
            val panels = saved.panels
            session.panelLayout.value = panels
            val item = panels.restoredSidebar()
            val duplicate = SplitTool.AGENT in saved.split && item == ActivityBarItem.AGENT
            changeActivity(item.takeUnless { duplicate })
            selectedBottomTab =
                BottomTab.entries.firstOrNull {
                    it.name == panels.activeBottomPanel &&
                        !(it == BottomTab.TERMINAL && SplitTool.TERMINAL in saved.split)
                }
            val dock = if (saved.docked) AgentIntent.DockToToolWindow else AgentIntent.ExpandToPerspective
            val target = session.agentSessionHost.active.value
            target.dispatch(dock)
            if (target !== session.agentSessionViewModel) session.agentSessionViewModel.dispatch(dock)
            session.recovery.update { it.copy(split = saved.split) }
            previewRequested = false
            layoutDialog = false
        }

        val restoreTemplate: (WorkflowTemplate) -> Unit = { template ->
            val layout =
                session.recovery.value.layouts
                    .find { it.name == template.layout }
            if (layout != null) restoreLayout(layout) else onSelectedActivityItemChange(ActivityBarItem.AGENT)
        }
        val launchSsh: (TerminalProfile, String?) -> Unit = { profile, agent ->
            remoteDialog = null
            runRemote = false
            coroutineScope.launch {
                if (session.workspaceTrust.allow(reconsider = true) && app.session.value === session) {
                    session.terminalViewModel
                        .dispatch(
                            TerminalIntent.CreateTerminal(name = profile.name, profile = profile, sshAgent = agent),
                        )
                    openTerminalTab()
                }
            }
        }
        if (remoteDialog != null) {
            RemoteWorkspaceDialog(
                window,
                onOpen = { path ->
                    remoteDialog = null
                    if (path != session.projectPath) coroutineScope.launch { window.requestOpen(path) }
                },
                onDismiss = { remoteDialog = null },
                startDashboard = remoteDialog == FileActions.REMOTE_DASHBOARD,
                onTerminal = { target -> launchSsh(target.terminal(), null) },
                onRunRemote =
                    remoteProject?.let {
                        {
                            remoteDialog = null
                            runRemote = true
                        }
                    },
            )
        }
        if (runRemote) {
            remoteProject?.let { target ->
                RemoteRunDialog(
                    target,
                    configurationState,
                    prepare = { session.executionOrchestrator.remoteCommand(it, session.projectPath, target) },
                    onRun = { launchSsh(target.terminal(it), it.agent?.label) },
                    onCompare = {
                        runRemote = false
                        remoteDialog = FileActions.REMOTE
                    },
                    onDismiss = { runRemote = false },
                )
            }
        }
        pullPath?.let { path ->
            val host = session.agentSessionHost
            val trees by host.worktrees.collectAsState()
            val entry = trees.firstOrNull { it.tree.path == path }
            val owner = host.sessionAt(path)
            val state = github[path] ?: PullState()
            LaunchedEffect(session, path, owner) {
                if (owner == null) pullPath = null else session.github.submit(path, PullAction.Refresh)
            }
            if (owner != null) {
                val chat by owner.state.collectAsState()
                val running by session.automation.running.collectAsState()
                GitHubPullDialog(
                    state,
                    path,
                    canClean = entry != null && !chat.isStreaming && running.none { it.path == path },
                    onAction = { action ->
                        session.github.submit(path, action, state.report) { report ->
                            withContext(Dispatchers.Main) {
                                check(
                                    entry != null && entry.tree.branch == report.checkout.branch &&
                                        host.sessionAt(path) === owner && !owner.state.value.isStreaming &&
                                        session.automation.running.value
                                            .none { it.path == path },
                                ) {
                                    "Close running tasks and verify the checked-out branch first."
                                }
                                session.worktreeLauncher.removeMerged(session.projectPath, entry.tree)
                                coroutineScope.launch {
                                    pullPath = null
                                    host.closeWorktree(path)
                                    reportWorktreeClose(path, WorktreeClose.Removed(entry.tree.branch))
                                }
                            }
                        }
                    },
                    onWatch = { session.github.watch(path, it) },
                    onDraft = { text ->
                        if (host.sessionAt(path) === owner) {
                            val current = owner.state.value.composerInput
                            val draft = appendPullEvidence(current, text)
                            owner.dispatch(AgentIntent.HideReview)
                            owner.dispatch(AgentIntent.SetComposerInput(draft))
                            host.reveal(path)
                            onSelectedActivityItemChange(ActivityBarItem.AGENT)
                        }
                        pullPath = null
                    },
                    onDismiss = { pullPath = null },
                )
            }
        }

        automationRuns?.let { runs ->
            WorkspaceAutomationDialog(
                session,
                runs,
                onNew = {
                    automationRuns = null
                    worktreeTemplate = it
                    creatingWorktree = true
                },
                onApply = { template ->
                    automationRuns = null
                    session.automation.apply(agentViewModel, template, newTree = false)
                    if (template.instructions.isNotBlank()) {
                        val draft = template.draft(agentViewModel.state.value.composerInput)
                        agentViewModel.dispatch(AgentIntent.SetComposerInput(draft.orEmpty()))
                    }
                    restoreTemplate(template)
                },
                onDismiss = { automationRuns = null },
            )
        }
        if (creatingWorktree) {
            val host = session.agentSessionHost
            val original = remember(host) { host.active.value }
            NewWorktreeDialog(
                templates = session.recovery.value.templates,
                initialTemplate = worktreeTemplate,
                prepare = { session.worktreeLauncher.prepare(session.projectPath) },
                lookup = session.worktreeLauncher::lookupIssue,
                create = { plan, ref, name ->
                    session.worktreeLauncher
                        .createNamed(session.projectPath, plan, ref, name)
                        .onSuccess {
                            val draft = plan.template?.draft(plan.issue?.draft) ?: plan.issue?.draft
                            host.attach(it, activate = original === host.active.value, initialDraft = draft)
                            val owner = host.sessionAt(it.path)
                            val template = plan.template
                            if (owner != null && template != null) {
                                session.automation.apply(owner, template, newTree = true)
                                if (owner === host.active.value) restoreTemplate(template)
                            }
                        }
                },
                onDismiss = {
                    creatingWorktree = false
                    worktreeTemplate = null
                },
            )
        }

        if (layoutDialog) {
            val recovery by session.recovery.collectAsState()
            WorkspaceLayoutDialog(
                recovery,
                apply = { next ->
                    splitVisibility.showTool = true
                    changeSplit(next)
                    layoutDialog = false
                },
                save = { name ->
                    val saved = SavedLayout(name, split, session.panelLayout.value, mainDocked)
                    session.recovery.update { it.saveLayout(saved) }
                },
                restore = restoreLayout,
                remove = { saved -> session.recovery.update { it.copy(layouts = it.layouts - saved) } },
                dismiss = { layoutDialog = false },
            )
        }

        if (showingUsage) {
            AgentUsageDashboard(
                session.agentSessionHost,
                gitState.branch,
                onDismiss = { showingUsage = false },
                onShow = {
                    showingUsage = false
                    onSelectedActivityItemChange(ActivityBarItem.AGENT)
                },
            )
        }
        if (showingProjects) {
            RunBrowser(window, session.parallelAgents, { showingProjects = false }, RunPage.PROJECTS, {
                showingProjects = false
            }, openCurrent = {
                showingProjects = false
                showingParallel = true
            })
        }
        if (showingParallel) {
            ParallelAgentsDialog(
                window,
                session.parallelAgents,
                session.agentSessionHost,
                github,
                onOpen = { path, target ->
                    session.agentSessionHost.openActivity(path, target) { pullPath = it }
                    showingParallel = false
                },
                onDismiss = { showingParallel = false },
            )
        }
        comparePath?.let { path ->
            ReviewTaskComparison(session.agentSessionHost, path, gitState.branch, github) { comparePath = null }
        }
        if (showingActivity) {
            AgentActivityCenter(
                session.agentSessionHost,
                gitState.branch,
                agentUnseen.paths,
                onDismiss = { showingActivity = false },
                github = github,
                onPullRequest = {
                    showingActivity = false
                    pullPath = it
                },
                onWorkflows = {
                    showingActivity = false
                    automationRuns = true
                },
                onUsage = {
                    showingActivity = false
                    showingUsage = true
                },
                onShow = {
                    showingActivity = false
                    onSelectedActivityItemChange(ActivityBarItem.AGENT)
                },
            )
        }

        if (findingSession) {
            AgentSessionPicker(
                host = session.agentSessionHost,
                branch = gitState.branch,
                onDismiss = { findingSession = false },
                onShow = {
                    findingSession = false
                    onSelectedActivityItemChange(ActivityBarItem.AGENT)
                },
            )
        }

        worktreeCloseQuestion?.let { question ->
            val path = question.tree.path
            WorktreeCloseDialog(
                question = question,
                onRemove = {
                    coroutineScope.launch {
                        reportWorktreeClose(path, session.agentSessionHost.answerClose(remove = true))
                    }
                },
                onKeep = {
                    coroutineScope.launch {
                        reportWorktreeClose(path, session.agentSessionHost.answerClose(remove = false))
                    }
                },
                onCancel = session.agentSessionHost::dismissClose,
            )
        }

        if (managingRecents) {
            val history by app.welcomeViewModel.state.collectAsState()
            ManageRecentProjects(history.recents.filterNot { it.path == session.projectPath }, recentActions) {
                managingRecents = false
            }
        }

        // Rename refactoring (Shift+F6)
        val renamePlan by session.renamePlan.collectAsState()
        RenameDialog(
            plan = renamePlan,
            onRename = { newName -> session.applyRename(newName) },
            onDismiss = { session.cancelRename() },
        )

        if (selectIn) {
            CommandPopup(
                offset = IntOffset.Zero,
                alignment = Alignment.Center,
                initialIndex = 0,
                entries =
                    listOf(
                        IdeContextMenuItem("Select in Project", {
                            onSelectedActivityItemChange(ActivityBarItem.PROJECT)
                            projectReveal++
                        }),
                        IdeContextMenuItem("Navigation Bar", { navigateFromEditor(NavigationActions.NAVIGATION_BAR) }),
                        IdeContextMenuItem("File Structure", {
                            workspace.activeTabUri?.value?.filePath()?.let { path ->
                                coroutineScope.launch {
                                    session.navigationViewModel.processIntent(
                                        NavigationIntent.ShowFileStructure(File(path).name, path),
                                    )
                                }
                            }
                        }),
                    ),
                onDismiss = { selectIn = false },
            )
        }

        // Navigation popups (search, file structure, usages, quick definition)
        NavigationHost(
            viewModel = session.navigationViewModel,
            workspace = { state -> workspaceMatches(window, session, state, coroutineScope) },
            onOpenCommands = { session.commandPaletteViewModel.dispatch(CommandPaletteIntent.Show) },
            onNavigate = { jump ->
                session.editorViewModel.dispatch(
                    if (jump.fileOnly && jump.filePath.endsWith(".svg", ignoreCase = true)) {
                        EditorIntent.OpenFile(jump.filePath)
                    } else {
                        EditorIntent.NavigateTo(
                            path = jump.filePath,
                            position = TextPosition(jump.line, jump.column),
                            scroll = jump.scroll,
                            fromHistory = jump.fromHistory,
                            library = jump.library,
                        )
                    },
                )
            },
            notificationCenter = notificationCenter,
            projectPath = currentProjectPath,
        )

        key(session) {
            val palette by session.currentCommandPalette.collectAsState()
            palette?.let { model ->
                CommandPaletteHost(
                    shortcuts = shortcuts,
                    performIdeAction = performIdeAction,
                    canInspectLines = lineCommands.inspect != null,
                    canToggleBreakpoint = lineCommands.toggleBreakpoint != null,
                    canRunToCursor = lineCommands.runToCursor != null,
                    viewModel = model,
                    notificationCenter = notificationCenter,
                )
            }
        }

        // Plugin modal requests (input box, quick pick) and the toast overlay —
        // last children so they sit above everything except modals.
        PluginDialogHost(requestQueue = app.pluginDialogRequests)
        McpApprovalHost(requests = app.mcpApprovals)
        saveRequest?.let { request ->
            ConfirmationDialog(
                title = request.title,
                message = request.message,
                confirmLabel = request.allowLabel,
                onConfirm = request::allow,
                onDismiss = request::deny,
            )
        }
        McpApprovalHost(requests = app.gradleApprovals)
        val setup by session.repositorySetup.state.collectAsState()
        RepositorySetupDialog(setup, session.repositorySetup::dispatch) { directory ->
            showFilePicker(FilePickerRequest.repositoryDirectory(directory))
        }
        // Keep the picker above the dialogs that open it.
        FilePickerHost(viewModel = app.filePickerViewModel)
        NotificationOverlay(
            center = notificationCenter,
            compact = agentWindowShown || projectDialogs.isOpen,
            showInbox = showNotifications,
            closeInbox = { showNotifications = false },
            modifier = Modifier.padding(bottom = Dimensions.statusBarHeight.dp),
        )
    }
}

/** The first unsaved edit changes the tab indicator without rebuilding the workspace. */
@Composable
private fun WorkspaceEditorTabs(
    editorTabs: State<List<EditorTab>>,
    activeTabIndex: Int,
    session: ProjectSession,
    gitStatuses: Map<String, GitChangeType>,
    currentProjectPath: String,
    gitignoreVersion: Int,
) {
    val database by session.databaseViewModel.state.collectAsState()
    val tabs =
        editorTabs.value.map { tab ->
            if (tab.uri.value in database.documentProfileBindings) {
                val label = database.profileForDocument(tab.uri.value)?.name ?: "Unbound"
                val name =
                    if (tab.uri.value.startsWith(DatabaseViewModel.SQL_CONSOLE_URI_PREFIX)) {
                        "console " + tab.uri.value.substringAfterLast('/')
                    } else {
                        tab.name
                    }
                val marker = if (database.transaction?.uri == tab.uri.value) "Manual · " else ""
                tab.copy(name = "$marker$name [$label]")
            } else {
                tab
            }
        }
    if (tabs.isEmpty()) return
    IntelliJEditorTabs(
        tabs = tabs,
        activeTabIndex = activeTabIndex,
        onTabClick = { index ->
            session.editorViewModel.dispatch(EditorIntent.SwitchTab(index, requestFocus = true))
        },
        onTabNavigate = { index ->
            session.editorViewModel.dispatch(EditorIntent.SwitchTab(index))
        },
        onTabClose = { index ->
            session.editorViewModel.dispatch(EditorIntent.CloseTab(index))
        },
        onTabCloseOthers = { index ->
            session.editorViewModel.dispatch(EditorIntent.CloseOtherTabs(index))
        },
        onTabCloseAll = {
            session.editorViewModel.dispatch(EditorIntent.CloseAllTabs())
        },
        onTabMove = { from, to -> session.editorViewModel.dispatch(EditorIntent.MoveTab(from, to)) },
        onTabCopyPath = ::copyToClipboard,
        gitStatuses = gitStatuses,
        projectRoot = currentProjectPath,
        gitignoreVersion = gitignoreVersion,
    )
}

/** Read the live buffer and caret here so a column change only updates the status and editor. */
@Composable
private fun WorkspaceStatusBar(
    indexing: State<String?>,
    onRemote: (() -> Unit)?,
    javaLabel: String?,
    pythonLabel: String?,
    onPythonClick: () -> Unit,
    onJavaClick: () -> Unit,
    onPlLanguageChange: (LanguageId?) -> Unit,
    editor: State<EditorState>,
    lineCache: EditorLineIndexCache,
    showingEditor: Boolean,
    editorSettings: EditorSettings,
    gitState: GitState,
    gradleState: WorkspaceBuild,
    gradleSyncState: GradleSyncState,
    onProblemsClick: () -> Unit,
    onBuildClick: () -> Unit,
    onChangesClick: () -> Unit,
    branchSelector: @Composable () -> Unit,
) {
    val editorState = editor.value
    IntelliJStatusBar(
        onRemoteClick = onRemote,
        lineEnding =
            if (showingEditor && editorState.activeDocumentUri != null) {
                remember(lineCache, editorState.content) { lineCache.index(editorState.content).lineEnding }
            } else {
                null
            },
        encodingInfo =
            if (showingEditor &&
                editorState.activeDocumentUri?.value?.startsWith("file:") == true
            ) {
                "UTF-8"
            } else {
                null
            },
        isDirty = gitState.staged.isNotEmpty() || gitState.unstaged.isNotEmpty(),
        onProblemsClick = onProblemsClick,
        onBuildClick = onBuildClick,
        errorCount =
            editorState.workspaceDiagnostics.count {
                it.diagnostic.severity == DiagnosticSeverity.ERROR
            },
        warningCount =
            editorState.workspaceDiagnostics.count {
                it.diagnostic.severity == DiagnosticSeverity.WARNING
            },
        lineInfo =
            if (showingEditor && editorState.activeDocumentUri != null) {
                "${editorState.currentLine}:${editorState.currentColumn}"
            } else {
                null
            },
        indentInfo =
            if (showingEditor && editorState.activeDocumentUri != null) {
                if (editorSettings.useTabs) {
                    "Tab"
                } else {
                    "${editorSettings.tabSize} spaces"
                }
            } else {
                null
            },
        languageInfo =
            if (showingEditor && editorState.activeDocumentUri != null) {
                pythonLabel ?: javaLabel ?: editorState.languageId.displayName
            } else {
                null
            },
        activityInfo = if (showingEditor) editorState.languageServerActivity ?: indexing.value else indexing.value,
        languageSelector =
            editorState.activeTab
                ?.takeIf { it.isPlSource }
                ?.let { tab -> { PlLanguageSelector(tab, editorState.languageId, onPlLanguageChange) } },
        onLanguageClick =
            when {
                pythonLabel != null -> onPythonClick
                editorState.languageId == LanguageId.JAVA -> onJavaClick
                else -> null
            },
        isBuilding = gradleState.isRunning,
        buildStatus =
            gradleState.lastBuildResult?.let { result ->
                BuildStatus(
                    success = result.success,
                    message = if (result.success) "Build successful" else "Build failed",
                )
            },
        gradleSyncStatus =
            when (val syncState = gradleSyncState) {
                GradleSyncState.Idle -> null
                GradleSyncState.Syncing -> "Syncing Gradle…"
                is GradleSyncState.Synchronized -> "${syncState.moduleCount} Gradle modules"
                is GradleSyncState.Failed -> "Gradle sync failed"
            },
        isGradleSyncing = gradleSyncState == GradleSyncState.Syncing,
        hasGradleSyncError = gradleSyncState is GradleSyncState.Failed,
        onBranchClick = onChangesClick,
        branchSelector = branchSelector,
        changeCount =
            remember(gitState.staged, gitState.unstaged) {
                (gitState.staged + gitState.unstaged).map { it.path }.distinct().size
            },
    )
}

@Composable
private fun EditorContentBox(
    session: ProjectSession,
    lineCache: EditorLineIndexCache,
    lineCommands: EditorLineCommands,
    modifier: Modifier,
    state: State<EditorState>,
    editorModifier: Modifier,
    focusRequest: Int,
    onFocusRequestHandled: () -> Unit,
    content: @Composable () -> Unit,
) {
    val history =
        remember(session) {
            EditorHistory { document, intent ->
                val editor = session.editorViewModel
                if (editor.state.value.activeDocumentUri == document) editor.perform(intent) else null
            }
        }
    CompositionLocalProvider(
        LocalEditorLineCache provides lineCache,
        LocalEditorHistory provides history,
        LocalEditorLineCommands provides lineCommands,
    ) {
        Box(modifier) {
            val tab = state.value.activeTab
            if (tab?.svgMode == null) {
                content()
            } else {
                SvgEditor(
                    state = state.value,
                    onMode = { session.editorViewModel.dispatch(EditorIntent.SetSvgViewMode(tab.uri, it)) },
                    modifier = editorModifier,
                    focusRequest = focusRequest,
                    onFocusRequestHandled = onFocusRequestHandled,
                    code = content,
                )
            }
        }
    }
}

/** Puts [text] on the system clipboard, as the editor's own Copy does. */
private fun copyToClipboard(text: String) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}

@Composable
internal fun OpenProjectDialog(
    path: String,
    onCurrent: () -> Unit,
    onNew: () -> Unit,
    onCancel: () -> Unit,
) {
    ConfirmationDialog(
        title = "Open Project",
        message = "Where would you like to open this project?\n\n$path",
        confirmLabel = "Current Window",
        onConfirm = onCurrent,
        onDismiss = onCancel,
        alternateLabel = "New Window",
        onAlternate = onNew,
        destructive = false,
    )
}

@Composable
internal fun ProjectTransitionDialog(
    transition: PendingProjectTransition,
    onDiscard: () -> Unit,
    onCancel: () -> Unit,
    onSaveAll: () -> Unit,
    modifier: Modifier = Modifier,
    lastWindow: Boolean = true,
    editor: EditorState? = null,
    onReview: () -> Unit = onCancel,
) {
    val (title, message) =
        when (transition) {
            is PendingProjectTransition.OpenProject -> {
                "Open project?" to
                    "Save changes before opening ${transition.projectPath}?"
            }

            PendingProjectTransition.CloseProject -> {
                "Close project?" to
                    "The project has unsaved files. Save them before closing the project, or discard those changes."
            }

            PendingProjectTransition.Exit -> {
                if (lastWindow) {
                    "Exit JetaProg?" to "There are unsaved files. Save them before exiting, or discard those changes."
                } else {
                    "Close window?" to "Save unsaved files before closing this window, or discard those changes."
                }
            }
        }
    val preview = editor?.previewToReview
    Box(modifier = modifier) {
        if (preview != null) {
            val count = editor.tabs.count { it.replacementPreview != null }
            val summary =
                if (count == 1) {
                    "${preview.name} has a pending replacement."
                } else {
                    "$count files have pending replacements. Review ${preview.name} first."
                }
            ConfirmationDialog(
                title = title,
                message = "$summary Choose Replace or Cancel in the editor, then try again.",
                confirmLabel = "Review draft",
                onConfirm = onReview,
                onDismiss = onCancel,
                destructive = false,
            )
        } else {
            val dirty = editor?.tabs.orEmpty().filter { it.isDirty }
            val details =
                buildString {
                    append(message)
                    if (dirty.isNotEmpty()) {
                        append("\n\n")
                        append(if (dirty.size == 1) "1 unsaved file" else "${dirty.size} unsaved files")
                        dirty.forEach { append("\n• ").append(it.uri.value.filePath()) }
                    }
                }
            ConfirmationDialog(
                title = title,
                message = details,
                onReview = onReview.takeIf { dirty.isNotEmpty() },
                confirmLabel = "Discard",
                onConfirm = onDiscard,
                onDismiss = onCancel,
                alternateLabel = "Save All",
                onAlternate = onSaveAll,
            )
        }
    }
}

/**
 * IntelliJ-style menu bar.
 *
 * Holds top-level menus only. The run-configuration selector and other
 * toolbar actions live in [MainToolbar] beneath.
 */
@Composable
@Suppress("LongParameterList", "CyclomaticComplexMethod")
private fun IntelliJMenuBar(
    showSolution: Boolean,
    recentActions: RecentProjectActions,
    menuFocus: MenuFocus,
    lineCommands: EditorLineCommands,
    gradleState: WorkspaceBuild,
    session: ProjectSession,
    window: ProjectWindow,
    activeEditorIndex: Int?,
    gitState: GitState,
    review: VcsReviewModel,
    selectedActivityItem: ActivityBarItem?,
    onSelectedActivityItemChange: (ActivityBarItem?) -> Unit,
    onSelectBottomTab: (BottomTab?) -> Unit,
    onOpenTerminalTab: () -> Unit,
    onToggleVersionControl: () -> Unit,
    onShowVersionControl: () -> Unit,
    onOpenBuildTab: () -> Unit,
    onToggleBuildTab: () -> Unit,
    onOpenTestsTab: () -> Unit,
    onOpenDebuggerTab: () -> Unit,
    onNewProject: () -> Unit,
    onOpenProject: () -> Unit,
    onOpenFile: () -> Unit,
    onSave: () -> Unit,
    onSaveAs: () -> Unit,
    onRun: () -> Unit,
    onDebug: () -> Unit,
    onStop: () -> Unit,
    onCloseProject: () -> Unit,
    onSettings: () -> Unit,
    onCycleAgentSession: (Boolean) -> Unit,
    onLayouts: () -> Unit,
    onAgentPalette: () -> Unit,
    onAgentInbox: () -> Unit,
    onAgentActivity: () -> Unit,
    onAgentUsage: () -> Unit,
    onAutomation: () -> Unit,
    onRemote: () -> Unit,
    onDashboard: () -> Unit,
    onRunRemote: (() -> Unit)?,
    onPullRequest: () -> Unit,
    onFindAgentSession: () -> Unit,
    onRevealUnseenAgentSession: () -> Unit,
    onNavigateFromEditor: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val app = window.app
    val welcome by app.welcomeViewModel.state.collectAsState()
    val worktreeSessions by session.agentSessionHost.worktrees.collectAsState()
    val palette = LocalIntelliJColors.current
    // Session cycling is an agent-surface action: it needs the surface showing and another session.
    val canCycleAgentSessions = selectedActivityItem == ActivityBarItem.AGENT && worktreeSessions.isNotEmpty()

    fun toggleActivityItem(item: ActivityBarItem) {
        onSelectedActivityItemChange(toggledActivityItem(selectedActivityItem, item))
    }

    fun navigate(intent: NavigationIntent) {
        scope.launch { session.navigationViewModel.processIntent(intent) }
    }

    val menuBindings by app.keymapManager.bindings.collectAsState()

    fun keymapShortcut(action: String): String? = menuBindings.label(action)

    fun editorNavigation(action: String): MenuEntry =
        MenuEntry(ACTION_DISPLAY_NAMES.getValue(action), keymapShortcut(action), enabled = activeEditorIndex != null) {
            onNavigateFromEditor(action)
        }

    MenuStrip(palette.toolWindowHeader, menuFocus.stripModifier) {
        FileMenu(
            modifier = menuFocus.fileModifier,
            shortcut = ::keymapShortcut,
            recentActions = recentActions,
            recentProjects = welcome.recents.filterNot { it.path == session.projectPath },
            onOpenRecent = { path -> scope.launch { window.requestOpen(path) } },
            onNewWindow = { window.openNewWindow() },
            onNewProject = onNewProject,
            onOpenProject = onOpenProject,
            onRemote = onRemote,
            onDashboard = onDashboard,
            onOpenFile = onOpenFile,
            onSave = onSave,
            onSaveAs = onSaveAs,
            onCloseProject = onCloseProject,
            onSettings = onSettings,
        )
        MenuBarItem(
            text = "Edit",
            entries =
                listOf(
                    MenuEntry("Undo", keymapShortcut(EditorActions.UNDO)) {
                        session.editorViewModel.dispatch(EditorIntent.Undo)
                    },
                    MenuEntry("Redo", keymapShortcut(EditorActions.REDO)) {
                        session.editorViewModel.dispatch(EditorIntent.Redo)
                    },
                    null,
                    MenuEntry("Find", keymapShortcut(EditorActions.FIND)) {
                        session.editorViewModel.dispatch(EditorIntent.OpenFindBar(withReplace = false))
                    },
                    MenuEntry("Replace", keymapShortcut(EditorActions.REPLACE)) {
                        session.editorViewModel.dispatch(EditorIntent.OpenFindBar(withReplace = true))
                    },
                    MenuEntry("Find Next", keymapShortcut(NavigationActions.NEXT_HIGHLIGHTED)) {
                        session.editorViewModel.dispatch(EditorIntent.FindNext)
                    },
                    MenuEntry("Find Previous", keymapShortcut(NavigationActions.PREV_HIGHLIGHTED)) {
                        session.editorViewModel.dispatch(EditorIntent.FindPrevious)
                    },
                ),
        )
        val testEntry =
            MenuEntry(ActivityBarItem.TEST_EXPLORER.label) {
                toggleActivityItem(ActivityBarItem.TEST_EXPLORER)
            }
        val solutionEntry = MenuEntry(ActivityBarItem.SOLUTION.label) { toggleActivityItem(ActivityBarItem.SOLUTION) }
        MenuBarItem(
            text = "View",
            entries =
                listOf(
                    // The tool-window chords differ per platform, so they come from the keymap.
                    MenuEntry(
                        "Project",
                        keymapShortcut(ToolWindowActions.PROJECT),
                    ) { toggleActivityItem(ActivityBarItem.PROJECT) },
                    solutionEntry,
                    testEntry,
                    MenuEntry(
                        "Find in Files",
                        keymapShortcut(ToolWindowActions.FIND_IN_FILES),
                    ) { toggleActivityItem(ActivityBarItem.SEARCH) },
                    MenuEntry(
                        "Version Control",
                        keymapShortcut(ToolWindowActions.VCS),
                        onClick = onToggleVersionControl,
                    ),
                    MenuEntry(
                        "Agent",
                        keymapShortcut(ToolWindowActions.AGENT),
                    ) { toggleActivityItem(ActivityBarItem.AGENT) },
                    MenuEntry(
                        ActivityBarItem.DEBUG.label,
                        keymapShortcut(ToolWindowActions.DEBUG),
                    ) { toggleActivityItem(ActivityBarItem.DEBUG) },
                    MenuEntry(
                        "Database",
                        keymapShortcut(ToolWindowActions.DATABASE),
                    ) { toggleActivityItem(ActivityBarItem.DATABASE) },
                    null,
                    MenuEntry(
                        "Next Agent Session",
                        keymapShortcut(AgentActions.NEXT_SESSION),
                        enabled = canCycleAgentSessions,
                    ) {
                        onCycleAgentSession(true)
                    },
                    MenuEntry(
                        "Previous Agent Session",
                        keymapShortcut(AgentActions.PREVIOUS_SESSION),
                        enabled = canCycleAgentSessions,
                    ) {
                        onCycleAgentSession(false)
                    },
                    MenuEntry(
                        "Workspace Layouts…",
                        keymapShortcut(ToolWindowActions.LAYOUTS),
                        onClick = onLayouts,
                    ),
                    MenuEntry(
                        "Agent Command Palette",
                        keymapShortcut(AgentActions.PALETTE),
                        onClick = onAgentPalette,
                    ),
                    MenuEntry(
                        "Agent Inbox",
                        keymapShortcut(AgentActions.INBOX),
                        onClick = onAgentInbox,
                    ),
                    MenuEntry(
                        "Agent Activity Center",
                        keymapShortcut(AgentActions.ACTIVITY),
                        onClick = onAgentActivity,
                    ),
                    MenuEntry(
                        "GitHub Pull Requests…",
                        keymapShortcut(AgentActions.PULL_REQUEST),
                        onClick = onPullRequest,
                    ),
                    MenuEntry(
                        "Workspace Automation…",
                        keymapShortcut(AgentActions.AUTOMATION),
                        onClick = onAutomation,
                    ),
                    MenuEntry(
                        "Agent Usage and Cost…",
                        keymapShortcut(AgentActions.USAGE),
                        onClick = onAgentUsage,
                    ),
                    MenuEntry(
                        "Find Agent Session",
                        keymapShortcut(AgentActions.FIND_SESSION),
                        onClick = onFindAgentSession,
                    ),
                    // It opens the Agent window from anywhere, so it needs nothing showing.
                    MenuEntry(
                        "Next Unseen Agent Session",
                        keymapShortcut(AgentActions.NEXT_UNSEEN),
                    ) {
                        onRevealUnseenAgentSession()
                    },
                    null,
                    MenuEntry("Terminal", keymapShortcut(ToolWindowActions.TERMINAL), onClick = onOpenTerminalTab),
                    MenuEntry("Run", null) { onSelectBottomTab(BottomTab.RUN) },
                    MenuEntry("Build", onClick = onOpenBuildTab),
                    MenuEntry("Tests", onClick = onOpenTestsTab),
                    MenuEntry("Python") { onSelectBottomTab(BottomTab.PYTHON) },
                    MenuEntry(".NET") { onSelectBottomTab(BottomTab.DOTNET) },
                    MenuEntry("Debugger", onClick = onOpenDebuggerTab),
                    MenuEntry("Problems", null) { onSelectBottomTab(BottomTab.PROBLEMS) },
                    MenuEntry("Scratches & Notes") { onSelectBottomTab(BottomTab.LIBRARY) },
                    MenuEntry("Quick Note") {
                        session.library.dispatch(LibraryIntent.FromSelection(null))
                        session.library.dispatch(LibraryIntent.Create(LibraryKind.NOTE))
                        onSelectBottomTab(BottomTab.LIBRARY)
                    },
                ).filterNot { (it === solutionEntry || it === testEntry) && !showSolution },
        )
        MenuBarItem(
            text = "Navigate",
            entries =
                listOf(
                    MenuEntry("Search Everywhere", keymapShortcut(NavigationActions.SEARCH_EVERYWHERE)) {
                        navigate(NavigationIntent.ShowSearchPopup(SearchMode.ALL))
                    },
                    MenuEntry("Jump to Workspace…", keymapShortcut(NavigationActions.WORKSPACE)) {
                        navigate(NavigationIntent.ShowSearchPopup(SearchMode.WORKSPACE))
                    },
                    MenuEntry("Command Palette", keymapShortcut(CommandActions.COMMAND_PALETTE)) {
                        session.commandPaletteViewModel.dispatch(CommandPaletteIntent.Show)
                    },
                    MenuEntry("Go to Class", keymapShortcut(NavigationActions.GOTO_CLASS)) {
                        navigate(NavigationIntent.ShowSearchPopup(SearchMode.CLASSES))
                    },
                    MenuEntry("Go to File", keymapShortcut(NavigationActions.GOTO_FILE)) {
                        navigate(NavigationIntent.ShowSearchPopup(SearchMode.FILES))
                    },
                    MenuEntry("Go to Symbol", keymapShortcut(NavigationActions.GOTO_SYMBOL)) {
                        navigate(NavigationIntent.ShowSearchPopup(SearchMode.SYMBOLS))
                    },
                    null,
                    editorNavigation(NavigationActions.GOTO_SUPER),
                    editorNavigation(NavigationActions.CALL_HIERARCHY),
                    editorNavigation(NavigationActions.TYPE_HIERARCHY),
                    editorNavigation(NavigationActions.SELECT_IN),
                    editorNavigation(NavigationActions.NAVIGATION_BAR),
                    null,
                    MenuEntry("Recent Files", keymapShortcut(NavigationActions.RECENT_FILES)) {
                        navigate(NavigationIntent.ShowRecentFiles)
                    },
                    MenuEntry("Recent Locations", keymapShortcut(NavigationActions.RECENT_LOCATIONS)) {
                        navigate(NavigationIntent.ShowRecentLocations)
                    },
                    null,
                    MenuEntry("Back", keymapShortcut(NavigationActions.BACK)) {
                        navigate(NavigationIntent.GoBack)
                    },
                    MenuEntry("Forward", keymapShortcut(NavigationActions.FORWARD)) {
                        navigate(NavigationIntent.GoForward)
                    },
                ),
        )
        MenuBarItem(
            text = "Code",
            entries =
                buildList {
                    add(
                        MenuEntry("Format Document") {
                            session.editorViewModel.dispatch(EditorIntent.FormatDocument)
                        },
                    )
                    if (lineCommands.entries.isNotEmpty()) {
                        add(null)
                        addAll(lineCommands.entries)
                        lineCommands.inspect?.let { inspect ->
                            add(
                                MenuEntry("Inspect Line or Selection", keymapShortcut(EditorActions.INSPECT_LINES)) {
                                    inspect()
                                },
                            )
                            add(
                                MenuEntry("Toggle Git Blame", keymapShortcut(EditorActions.BLAME)) {
                                    lineCommands.toggleBlame?.invoke()
                                },
                            )
                        }
                    }
                },
        )
        MenuBarItem(
            text = "Refactor",
            entries =
                listOf(
                    MenuEntry("Rename...", keymapShortcut(NavigationActions.RENAME)) { session.startRename() },
                ),
        )
        MenuBarItem(
            text = "Build",
            entries =
                listOf(
                    MenuEntry("Toggle Build Tool Window", onClick = onToggleBuildTab),
                    MenuEntry("Rebuild Project Indexes") {
                        scope.launch {
                            session.rebuildProjectIndexes()
                            app.notificationCenter.info(title = "Navigation", message = "Project indexes refreshed")
                        }
                    },
                    MenuEntry("Maven Projects and Dependencies...", onClick = session.maven::open),
                    null,
                    MenuEntry(
                        "Build Project",
                        enabled =
                            gradleState.project?.tasks?.let { tasks ->
                                tasks.isEmpty() || tasks.any { it.path.removePrefix(":") == "build" }
                            } == true,
                    ) {
                        session.gradleViewModel.dispatch(GradleIntent.RunTask("build"))
                        onOpenBuildTab()
                    },
                    MenuEntry(
                        "Cancel Build",
                        enabled = gradleState.isRunning,
                    ) { session.gradleViewModel.dispatch(GradleIntent.CancelTask) },
                    MenuEntry(
                        "Reload Gradle Project",
                        enabled = gradleState.project != null,
                    ) { session.syncGradleProject() },
                ),
        )
        MenuBarItem(
            text = "Run",
            entries =
                listOf(
                    MenuEntry("Run", keymapShortcut(RunActions.RUN), onClick = onRun),
                    onRunRemote?.let { MenuEntry("Run over SSH…", keymapShortcut(RunActions.REMOTE), onClick = it) },
                    MenuEntry("Start debugging", keymapShortcut(RunActions.DEBUG), onClick = onDebug),
                    MenuEntry("Stop", keymapShortcut(RunActions.STOP), onClick = onStop),
                    MenuEntry(
                        "Run to Cursor",
                        keymapShortcut(RunActions.RUN_TO_CURSOR),
                        enabled = lineCommands.runToCursor != null,
                    ) { lineCommands.runToCursor?.invoke() },
                    null,
                    MenuEntry(
                        "Toggle Line Breakpoint",
                        keymapShortcut(RunActions.TOGGLE_BREAKPOINT),
                        enabled = lineCommands.toggleBreakpoint != null,
                    ) { lineCommands.toggleBreakpoint?.invoke() },
                ),
        )
        MenuBarItem(
            text = if (gitState.isRepository) gitState.system.label else "VCS",
            entries =
                buildList {
                    add(
                        MenuEntry(
                            "Show Version Control",
                            keymapShortcut(ToolWindowActions.VCS),
                        ) { onShowVersionControl() },
                    )
                    add(
                        MenuEntry("Show History") { onSelectBottomTab(BottomTab.VCS) },
                    )
                    add(
                        MenuEntry("Initialize Repository…", enabled = !gitState.isBusy) {
                            session.repositorySetup.dispatch(RepositorySetupIntent.Show(session.projectPath))
                        },
                    )
                    add(null)
                    if (review is GitViewModel && gitState.isRepository) {
                        add(
                            MenuEntry("Commit...", keymapShortcut(VcsActions.COMMIT)) {
                                onSelectedActivityItemChange(ActivityBarItem.VCS)
                            },
                        )
                        add(
                            MenuEntry("Update Project", keymapShortcut(VcsActions.UPDATE), enabled = !gitState.isBusy) {
                                review.pull()
                            },
                        )
                        add(
                            MenuEntry("Push", keymapShortcut(VcsActions.PUSH), enabled = !gitState.isBusy) {
                                review.push()
                            },
                        )
                        add(null)
                    }
                    add(MenuEntry("Refresh", enabled = !gitState.isBusy) { review.refresh() })
                },
        )
        WindowMenu(
            window = window,
            canCloseTab = activeEditorIndex != null,
            onCloseTab = { activeEditorIndex?.let { session.editorViewModel.dispatch(EditorIntent.CloseTab(it)) } },
            onCloseProject = onCloseProject,
        )
        MenuBarItem(
            text = "Help",
            entries =
                listOf(
                    MenuEntry("About JetaProg") {
                        app.notificationCenter.info(
                            title = "JetaProg IDE",
                            message =
                                "Version ${AppVersion.current} — cross-platform IDE built with Kotlin and Compose Multiplatform.",
                        )
                    },
                ),
        )
    }
}

/** Expose hidden menus to pointer users, including on mice without a horizontal wheel. */
@Composable
internal fun MenuStrip(
    background: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Row(
        modifier = modifier.fillMaxWidth().height(Dimensions.menuBarHeight.dp).background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (scroll.maxValue > 0) {
            MenuScrollButton(
                back = true,
                enabled = scroll.canScrollBackward,
            ) { scope.launch { scroll.animateScrollTo(0) } }
        }
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(scroll).padding(horizontal = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
        if (scroll.maxValue > 0) {
            MenuScrollButton(back = false, enabled = scroll.canScrollForward) {
                scope.launch { scroll.animateScrollTo(scroll.maxValue) }
            }
        }
    }
}

@Composable
private fun MenuScrollButton(
    back: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Icon(
        imageVector = if (back) Icons.Filled.ChevronLeft else Icons.Filled.ChevronRight,
        contentDescription = if (back) "Show earlier menus" else "Show more menus",
        tint = if (enabled) LocalIntelliJColors.current.textPrimary else LocalIntelliJColors.current.textDisabled,
        modifier =
            Modifier
                .size(Dimensions.compactActionSize.dp)
                .focusOutline()
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(Spacing.xs.dp),
    )
}

/**
 * Main toolbar row beneath the menu bar.
 *
 * Hosts the high-frequency global actions per the UI/UX guide: back/forward
 * navigation, the project chip, VCS controls, the Search Everywhere trigger
 * and the run-configuration selector.
 */
@Composable
@Suppress("LongParameterList")
internal fun MainToolbar(
    projectName: String,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onNavigateBack: () -> Unit,
    onNavigateForward: () -> Unit,
    onSearchEverywhere: () -> Unit,
    branchName: String?,
    branches: List<su.kidoz.jetaprog.vcs.GitBranch>,
    ahead: Int,
    behind: Int = 0,
    isGitBusy: Boolean = false,
    onUpdate: () -> Unit,
    onPush: () -> Unit,
    onCheckoutBranch: (String) -> Unit,
    onCheckoutRemote: (su.kidoz.jetaprog.vcs.GitBranch, String) -> Unit,
    onCreateBranch: (String) -> Unit,
    onOverwriteBranch: (su.kidoz.jetaprog.vcs.GitBranch) -> Unit,
    onDeleteBranch: (String) -> Unit,
    onRenameBranch: (oldName: String, newName: String) -> Unit,
    configurationState: su.kidoz.jetaprog.configuration.ConfigurationState,
    onSelectConfiguration: (su.kidoz.jetaprog.configuration.ConfigurationId) -> Unit,
    onRunConfiguration: () -> Unit,
    onDebugConfiguration: () -> Unit,
    onStopConfiguration: () -> Unit,
    onEditConfigurations: () -> Unit,
    onCreateRecommended: () -> Unit,
    onBranchSpaceChange: (Boolean) -> Unit = {},
    shortcut: (String) -> String? = { null },
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compact = maxWidth < Dimensions.compactToolbarBreakpoint.dp
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(
                            if (LocalAppearance.current.compactMode) {
                                Dimensions.mainToolbarHeight.dp
                            } else {
                                Dimensions.mainToolbarHeightFilled.dp
                            },
                        ).background(LocalIntelliJColors.current.background)
                        .padding(horizontal = Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                BoxWithConstraints(Modifier.weight(1f)) {
                    val showBranch = maxWidth >= Dimensions.toolbarBranchWidth.dp + Dimensions.toolbarHistoryWidth.dp
                    val showActions = maxWidth >= Dimensions.toolbarGitActionsWidth.dp
                    SideEffect { onBranchSpaceChange(showBranch) }
                    val showNavigation = maxWidth >= (Dimensions.compactActionSize * 2 + Spacing.xs).dp
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    ) {
                        if (showNavigation) {
                            Icon(
                                imageVector = Icons.Filled.ChevronLeft,
                                contentDescription = "Navigate back",
                                tint =
                                    if (canGoBack) {
                                        LocalIntelliJColors.current.iconDefault
                                    } else {
                                        LocalIntelliJColors.current.textDisabled
                                    },
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                                        .focusOutline()
                                        .clickable(enabled = canGoBack, onClick = onNavigateBack)
                                        .size(Dimensions.compactActionSize.dp)
                                        .padding(Spacing.xs.dp),
                            )
                            Icon(
                                imageVector = Icons.Filled.ChevronRight,
                                contentDescription = "Navigate forward",
                                tint =
                                    if (canGoForward) {
                                        LocalIntelliJColors.current.iconDefault
                                    } else {
                                        LocalIntelliJColors.current.textDisabled
                                    },
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                                        .focusOutline()
                                        .clickable(enabled = canGoForward, onClick = onNavigateForward)
                                        .size(Dimensions.compactActionSize.dp)
                                        .padding(Spacing.xs.dp),
                            )
                        }
                        if (!compact || (showBranch && !branchName.isNullOrBlank())) ToolbarDivider()
                        if (!compact) {
                            ToolbarChip(
                                icon = Icons.Filled.Folder,
                                iconTint = LocalIntelliJColors.current.iconFolder,
                                label = projectName,
                            )
                        }
                        if (showBranch && !branchName.isNullOrBlank()) {
                            BranchSelector(
                                modifier = Modifier.widthIn(max = Dimensions.toolbarBranchWidth.dp),
                                branchName = branchName,
                                branches = branches,
                                onCheckoutBranch = onCheckoutBranch,
                                onCheckoutRemote = onCheckoutRemote,
                                onCreateBranch = onCreateBranch,
                                onOverwriteBranch = onOverwriteBranch,
                                onDeleteBranch = onDeleteBranch,
                                onRenameBranch = onRenameBranch,
                                enabled = !isGitBusy,
                            )
                            if (showActions) {
                                ToolbarDivider()
                                ToolbarAction(
                                    icon = Icons.Filled.South,
                                    label = "Update",
                                    shortcut = shortcut(VcsActions.UPDATE),
                                    branch = branchName,
                                    badge = behind,
                                    onClick = onUpdate,
                                    showLabel = !compact && LocalAppearance.current.showToolbarLabels,
                                    enabled = !isGitBusy,
                                )
                                ToolbarAction(
                                    icon = Icons.Filled.North,
                                    label = "Push",
                                    shortcut = shortcut(VcsActions.PUSH),
                                    branch = branchName,
                                    badge = ahead,
                                    onClick = onPush,
                                    showLabel = !compact && LocalAppearance.current.showToolbarLabels,
                                    enabled = !isGitBusy,
                                )
                            }
                        }
                    }
                }
                SearchEverywhereField(onClick = onSearchEverywhere, compact = compact)
                ToolbarDivider()
                RunConfigurationSelector(
                    shortcut = shortcut,
                    state = configurationState,
                    compact = this@BoxWithConstraints.maxWidth < Dimensions.settingsTreeBreakpoint.dp,
                    onSelect = onSelectConfiguration,
                    onRun = onRunConfiguration,
                    onDebug = onDebugConfiguration,
                    onStop = onStopConfiguration,
                    onEditConfigurations = onEditConfigurations,
                    onCreateRecommended = onCreateRecommended,
                )
            }
            // 1 dp bottom border to separate the toolbar from the editor area.
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(Dimensions.splitterThickness.dp)
                        .background(LocalIntelliJColors.current.divider),
            )
        }
    }
}

/** A 1dp × 16dp vertical separator used between toolbar clusters. */
@Composable
private fun ToolbarDivider() {
    Box(
        modifier =
            Modifier
                .padding(horizontal = Spacing.xs.dp)
                .width(Dimensions.splitterThickness.dp)
                .height(Dimensions.toolbarIcon.dp)
                .background(LocalIntelliJColors.current.divider),
    )
}

/** A rounded toolbar chip: leading icon + label, optional trailing chevron. */
@Composable
private fun ToolbarChip(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    trailingIcon: ImageVector? = null,
) {
    Row(
        modifier =
            Modifier
                .height(Dimensions.chipHeight.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                .background(LocalIntelliJColors.current.surfaceElevated)
                .padding(horizontal = Dimensions.toolbarChipHorizontalPadding.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimensions.toolbarChipSpacing.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
        Text(
            text = label,
            color = LocalIntelliJColors.current.textPrimary,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = Dimensions.toolbarBranchWidth.dp),
        )
        trailingIcon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** A toolbar text action (icon + label), optionally with a count badge. */
@Composable
private fun ToolbarAction(
    branch: String,
    shortcut: String?,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    showLabel: Boolean = true,
    badge: Int = 0,
    enabled: Boolean = true,
) {
    val contentColor =
        if (enabled) LocalIntelliJColors.current.textPrimary else LocalIntelliJColors.current.textDisabled
    ToolWindowTooltip(listOfNotNull("$label · $branch", shortcut).joinToString("  ")) {
        Row(
            modifier =
                Modifier
                    .height(Dimensions.chipHeight.dp)
                    .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                    .focusOutline()
                    .clickable(enabled = enabled, onClick = onClick)
                    .padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = if (showLabel) null else label,
                tint = if (enabled) LocalIntelliJColors.current.textSecondary else contentColor,
                modifier = Modifier.size(16.dp),
            )
            if (showLabel) {
                Text(text = label, color = contentColor, style = MaterialTheme.typography.labelLarge)
            }
            if (badge > 0) {
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(LocalIntelliJColors.current.accent)
                            .padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badge.toString(),
                        color = LocalIntelliJColors.current.background,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** The "Search Everywhere" entry point shown on the right of the toolbar. */
@Composable
private fun SearchEverywhereField(
    onClick: () -> Unit,
    compact: Boolean = false,
) {
    Row(
        modifier =
            Modifier
                .height(Dimensions.chipHeight.dp)
                .widthIn(min = if (compact) Dimensions.chipHeight.dp else Dimensions.searchEverywhereWidth.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                .focusOutline()
                .clickable(onClick = onClick)
                .background(LocalIntelliJColors.current.inputBackground)
                .border(
                    width = 1.dp,
                    color = LocalIntelliJColors.current.divider,
                    shape = RoundedCornerShape(Dimensions.cornerRadius.dp),
                ).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = "Search Everywhere",
            tint = LocalIntelliJColors.current.textMuted,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
        if (!compact) {
            Text(
                text = "Search Everywhere",
                color = LocalIntelliJColors.current.textMuted,
                style = MaterialTheme.typography.labelLarge,
            )
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(LocalIntelliJColors.current.surfaceContainer)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(text = "⇧⇧", color = LocalIntelliJColors.current.iconDefault, fontSize = 10.sp)
            }
        }
    }
}
