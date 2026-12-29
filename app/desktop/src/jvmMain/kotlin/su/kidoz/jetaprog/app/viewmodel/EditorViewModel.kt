package su.kidoz.jetaprog.app.viewmodel

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.app.debug.BreakpointHistory
import su.kidoz.jetaprog.app.dotnet.CSharpSmartCompletion
import su.kidoz.jetaprog.app.editorconfig.EditorConfigResolver
import su.kidoz.jetaprog.app.image.isImageFile
import su.kidoz.jetaprog.app.previewToReview
import su.kidoz.jetaprog.app.project.gitignorePathAt
import su.kidoz.jetaprog.app.refactoring.RenameOutcome
import su.kidoz.jetaprog.app.refactoring.RenamePlan
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.completion.CompletionSource
import su.kidoz.jetaprog.common.completion.CompletionStatistics
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.completion.usageKey
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.completion.CompletionController
import su.kidoz.jetaprog.editor.completion.SnippetExpander
import su.kidoz.jetaprog.editor.completion.smart.ExpectedTypeContext
import su.kidoz.jetaprog.editor.completion.smart.ExpectedTypeInference
import su.kidoz.jetaprog.editor.completion.smart.SmartCompletionFilter
import su.kidoz.jetaprog.editor.completion.smart.TypeContextKind
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.editing.SelectedLines
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.quickfix.AutoImportProvider
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.quickfix.QuickFixProvider
import su.kidoz.jetaprog.editor.quickfix.TextReplacement
import su.kidoz.jetaprog.editor.quickfix.applyReplacements
import su.kidoz.jetaprog.editor.search.FindMatcher
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.CompletionState
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.DiskChange
import su.kidoz.jetaprog.editor.state.EditorEffect
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.FindToggle
import su.kidoz.jetaprog.editor.state.HoverState
import su.kidoz.jetaprog.editor.state.LineChangeMarker
import su.kidoz.jetaprog.editor.state.NavigationHighlight
import su.kidoz.jetaprog.editor.state.NotificationType
import su.kidoz.jetaprog.editor.state.QuickFixState
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.editor.state.SignatureHelpState
import su.kidoz.jetaprog.editor.state.SignatureInfo
import su.kidoz.jetaprog.editor.state.SignatureParameter
import su.kidoz.jetaprog.editor.state.SvgViewMode
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerRegistry
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.highlighting.LayeredHighlighter
import su.kidoz.jetaprog.editor.undo.EditSnapshot
import su.kidoz.jetaprog.editor.undo.UndoManager
import su.kidoz.jetaprog.lint.integration.DiagnosticConverter
import su.kidoz.jetaprog.lsp.protocol.LspTextEdit
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.lsp.protocol.OptionalVersionedTextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentEdit
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.api.services.LanguageDiagnostic
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.api.services.LintService
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpContext
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpTriggerKind
import su.kidoz.jetaprog.plugins.api.services.TextDocumentChangeEvent
import su.kidoz.jetaprog.plugins.api.services.TextDocumentContentChange
import su.kidoz.jetaprog.plugins.infrastructure.preserveTerraformValue
import su.kidoz.jetaprog.plugins.java.JavaFeature
import su.kidoz.jetaprog.plugins.java.inspectJavaApis
import su.kidoz.jetaprog.plugins.java.javaCompletionFilter
import su.kidoz.jetaprog.plugins.java.unsupportedJavaFeatures
import su.kidoz.jetaprog.plugins.kotlin.KotlinFormatter
import su.kidoz.jetaprog.plugins.runtime.activation.ActivationEventService
import su.kidoz.jetaprog.plugins.runtime.services.EditorServiceImpl
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.formatters.DefaultFormatter
import su.kidoz.jetaprog.plugins.support.formatters.FormatterRegistry
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import su.kidoz.jetaprog.plugins.support.formatters.JsonFormatter
import su.kidoz.jetaprog.plugins.support.formatters.XmlFormatter
import su.kidoz.jetaprog.plugins.support.formatters.YamlFormatter
import su.kidoz.jetaprog.plugins.support.toLspTextEdit
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.io.File
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import su.kidoz.jetaprog.plugins.api.services.TextEdit as LanguageTextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit as LanguageWorkspaceEdit

private val logger = KotlinLogging.logger {}

/**
 * ViewModel for the code editor.
 *
 * @param fileSystem The file system for reading/writing files.
 * @param settingsService Service for accessing IDE settings.
 * @param navigationService Service for code navigation features.
 * @param languageRegistry Registry for language features (completion, hover, etc.).
 * @param activationEvents Service for firing activation triggers when documents open.
 * @param lintService Service running registered lint rules to produce editor diagnostics.
 * @param quickFixProvider Supplies quick fixes for the caret position (Alt+Enter).
 * @param formatters Registry shared with the plugins in this project.
 * @param beforeTabsClose Checks session-owned work before single and bulk tab removal.
 * @param javaLevel Resolves the effective language level for Java completion and quick fixes.
 * @param autoImportProvider Adds imports when an accepted completion needs one.
 * @param pluginEditorService Publishes editor lifecycle events to installed plugins.
 * @param breakpointModel Project debugger for a file edit or an undo that restores deleted markers.
 * @param workspacePath Root used to constrain file changes requested by language servers.
 * @param completionStatistics Shared history of accepted completion items, so that items the
 *   user chose before rank higher. Untracked when null; ranking still works without it.
 */
public class EditorViewModel(
    private val fileSystem: FileSystem,
    private val settingsService: SettingsService,
    private val navigationService: NavigationService? = null,
    private val languageRegistry: LanguageRegistry? = null,
    private val activationEvents: ActivationEventService? = null,
    private val lintService: LintService? = null,
    private val quickFixProvider: QuickFixProvider? = null,
    private val autoImportProvider: AutoImportProvider? = null,
    private val pluginEditorService: EditorServiceImpl? = null,
    private val workspacePath: String? = null,
    completionStatistics: CompletionStatistics? = null,
    private val formatters: FormatterRegistry = FormatterRegistry,
    private val breakpointModel: ((file: String, restoring: Boolean) -> DebugViewModel?)? = null,
    private val sessionActive: () -> Boolean = { true },
    private val beforeTabsClose: suspend (Set<String>) -> Boolean = { true },
    private val javaLevel: (String) -> LanguageLevel? = { null },
) : MviViewModel<EditorIntent, EditorState, EditorEffect>(EditorState()) {
    private val completionUsage = completionStatistics ?: CompletionStatistics()
    private val completionController = CompletionController(statistics = completionUsage)

    /** Live state retained for every open document, including dirty buffers. */
    private data class DocumentSession(
        val content: String,
        val languageId: LanguageId,
        val cursor: Cursor = Cursor.Zero,
        val scrollLine: Int = 0,
        val lineChangeMarkers: Map<Int, LineChangeMarker> = emptyMap(),
        val version: Int = 1,
        val diskContent: String = content,
        val saveFailed: Boolean = false,
        val linkTarget: Path? = null,
        val lintOnFirstActivation: Boolean = false,
    ) {
        // After a failed save the disk snapshot may be stale. Keep the warning
        // until a successful save or explicit reload establishes a new baseline.
        fun isDirty(text: String): Boolean = saveFailed || text != diskContent
    }

    /**
     * The compatible suggestions before prefix matching and smart ranking.
     *
     * Filtering narrows a copy: filtering the already-filtered list in place meant
     * backspacing could never widen the popup again.
     */
    private var unfilteredCompletionItems: List<CompletionItem> = emptyList()
    private var completionJavaLevel: LanguageLevel? = null
    private var suppliedJavaItems: List<CompletionItem>? = null
    internal var csharpSmartCompletion: CSharpSmartCompletion? = null
    private var smartCompletionRequested = false
    private var activeSmartExpectedType: ExpectedTypeContext? = null
    private var formattingJob: Job? = null
    private var completionJob: Job? = null
    private var resolveJob: Job? = null
    private var completionSelectionMoved = false
    private var hoverJob: Job? = null
    private var signatureHelpJob: Job? = null

    /** Use live .NET checks only in projects without an explicit lint configuration. */
    @Volatile internal var defaultDotNetLintOnType: Boolean = false

    /** Enable CSharpier/LSP formatting before saving C# documents. */
    @Volatile internal var csharpFormatOnSave: Boolean = false

    private val editorConfigResolver by lazy { workspacePath?.let { EditorConfigResolver(it) } }

    private val lintJobs = mutableMapOf<DocumentUri, Job>()
    private val autoSaveJobs = mutableMapOf<DocumentUri, Job>()

    private val lspOpenDocuments = mutableSetOf<String>()
    private val undoManagers = mutableMapOf<String, UndoManager>()
    private val documentTokens = DocumentTokens()

    /** LSP diagnostics keyed by document URI, then by the server that published them. */
    private val lspDiagnostics = mutableMapOf<String, MutableMap<String, List<Diagnostic>>>()
    private val lintDiagnostics = mutableMapOf<String, List<Diagnostic>>()
    private val diagnosticRows = sortedMapOf<String, List<WorkspaceDiagnostic>>()

    // Read by navigation from a background thread (see openDocumentContent).
    private val documentSessions = ConcurrentHashMap<String, DocumentSession>()

    private data class JavaAction(
        val fix: QuickFix,
        val suggestion: EditorEffect.SuggestJavaLevel? = null,
    )

    private var pendingJavaActions = emptyList<JavaAction>()
    private var pendingJavaLevel: LanguageLevel? = null

    private data class WorkspaceFix(
        val fix: QuickFix,
        val action: CodeAction,
        val source: DocumentUri,
        val content: String,
    )

    private var pendingWorkspaceQuickFixes = emptyList<WorkspaceFix>()
    private var semanticTokensJob: kotlinx.coroutines.Job? = null

    /**
     * Layered highlighter that combines multiple token sources.
     * Priority: LSP semantic tokens > Tree-sitter > Hand-written lexers
     */
    private val layeredHighlighter = LayeredHighlighter(viewModelScope)

    private val _settings = MutableStateFlow(settingsService.getCurrentSettings())
    public val settings: StateFlow<AllSettings> = _settings

    init {
        // Register lexers
        BuiltinLexers.registerAll()

        // Register formatters
        formatters.register(KotlinFormatter())
        formatters.register(JsonFormatter())
        formatters.register(XmlFormatter())
        formatters.register(YamlFormatter())
        formatters.setDefaultFormatter(DefaultFormatter())

        // Observe token changes from the layered highlighter
        viewModelScope.launch {
            layeredHighlighter.tokens.collect { tokens ->
                updateState { copy(tokens = tokens) }
            }
        }

        languageRegistry?.onDiagnostics { source, uri, diagnostics ->
            // Language servers can publish from a background thread. Merge on the editor dispatcher.
            viewModelScope.launch {
                lspDiagnostics.getOrPut(uri) { mutableMapOf() }[source] =
                    diagnostics.map { it.toEditorDiagnostic() }
                refreshDiagnosticsState(uri)
            }
        }
        languageRegistry?.let { registry ->
            viewModelScope.launch {
                combine(registry.inactiveRegions, state.map { it.activeDocumentUri }.distinctUntilChanged(), ::Pair)
                    .collect { (byUri, activeUri) ->
                        val textRanges =
                            activeUri?.value?.let { uri -> byUri[uri] }.orEmpty().map { range ->
                                TextRange(
                                    TextPosition(range.start.line, range.start.character),
                                    TextPosition(range.end.line, range.end.character),
                                )
                            }
                        updateState { copy(inactiveRegions = textRanges) }
                    }
            }
            viewModelScope.launch {
                combine(registry.fileStatuses, state.map { it.activeDocumentUri }.distinctUntilChanged(), ::Pair)
                    .collect { (byUri, activeUri) ->
                        val activity =
                            activeUri
                                ?.value
                                ?.let { uri ->
                                    byUri[uri]
                                }?.let { stateText -> "clangd: $stateText" }
                        updateState { copy(languageServerActivity = activity) }
                    }
            }
        }
        languageRegistry?.onProjectReady { language ->
            if (language == "csharp") {
                viewModelScope.launch {
                    val state = currentState
                    val popup = state.completionState
                    if (state.languageId == LanguageId.CSHARP && popup.triggerPosition == state.cursor.position &&
                        (popup.isVisible || popup.filterText.isNotEmpty() || popup.triggerCharacter == '.')
                    ) {
                        requestCompletion(
                            CompletionTriggerKind.Invoked,
                            null,
                            popup.filterText,
                            smartCompletionRequested,
                        )
                    }
                }
            }
        }
        languageRegistry?.onWorkspaceEdit { label, edit ->
            withContext(Dispatchers.Main) {
                withIntentLock { applyWorkspaceEdit(label, edit) }
            }
        }

        // Plugins activate lazily when their language is first opened, so the
        // initial lint pass can run before their rules exist. Re-lint whenever
        // the rule set changes so the first file opened still gets diagnostics.
        lintService?.let { service ->
            viewModelScope.launch {
                service.observeProviderChanges().collect { relintActiveDocument() }
            }
        }

        // Observe settings changes
        viewModelScope.launch {
            settingsService.settings.collect { newSettings ->
                val previous = _settings.value.editor
                _settings.value = newSettings
                val editor = newSettings.editor
                if (previous.delayedSaveEnabled != editor.delayedSaveEnabled ||
                    previous.autoSaveDelayMs != editor.autoSaveDelayMs
                ) {
                    withIntentLock {
                        autoSaveJobs.values.forEach { it.cancel() }
                        autoSaveJobs.clear()
                        currentState.tabs.filter { it.canAutoSave() }.forEach { scheduleAutoSave(it.uri) }
                    }
                }
                updateState {
                    copy(
                        showLineNumbers = newSettings.editor.showLineNumbers,
                        wordWrap = newSettings.editor.wordWrap,
                    )
                }
            }
        }
    }

    // Keep tab management and background saves available while the viewer owns keyboard focus.
    private fun EditorIntent.allowedInImageViewer(): Boolean =
        when (this) {
            is EditorIntent.OpenFile,
            is EditorIntent.OpenVirtualDocument,
            is EditorIntent.RestoreSession,
            is EditorIntent.AutoSave,
            EditorIntent.SaveAll,
            is EditorIntent.ReloadFile,
            is EditorIntent.RecheckPath,
            is EditorIntent.ReloadComparedFile,
            is EditorIntent.CloseTab,
            is EditorIntent.SaveAndCloseTab,
            is EditorIntent.CloseAllTabs,
            is EditorIntent.CloseOtherTabs,
            is EditorIntent.SwitchTab,
            is EditorIntent.MoveTab,
            is EditorIntent.NavigateTo,
            is EditorIntent.SetReplacementPreview,
            EditorIntent.OpenSymbolSearch,
            EditorIntent.ToggleLineNumbers,
            EditorIntent.ToggleWordWrap,
            -> true

            else -> false
        }

    private fun setSvgMode(mode: SvgViewMode) {
        val tab = currentState.activeTab ?: return
        if (tab.svgMode == null || tab.svgMode == mode) return
        if (mode == SvgViewMode.IMAGE) {
            dismissCompletion()
            dismissHover()
            dismissSignatureHelp()
            closeFindBar()
        }
        updateState {
            copy(tabs = tabs.map { if (it.uri == tab.uri) it.copy(svgMode = mode) else it })
        }
    }

    // Image mode still owns an editable document. Keep saves and background updates, but
    // prevent commands such as Paste, Undo or Delete Line from changing hidden source.
    private fun handleSvgImageIntent(intent: EditorIntent): Boolean =
        when (intent) {
            is EditorIntent.OpenFindBar,
            is EditorIntent.GoToLine,
            EditorIntent.GoToNextDiagnostic,
            EditorIntent.GoToPreviousDiagnostic,
            is EditorIntent.Select,
            -> {
                setSvgMode(SvgViewMode.CODE)
                true
            }

            is EditorIntent.SetSvgViewMode,
            EditorIntent.Save,
            is EditorIntent.SaveAs,
            is EditorIntent.SetTokens,
            is EditorIntent.ApplySemanticTokens,
            is EditorIntent.SetLineChangeMarkers,
            -> {
                true
            }

            else -> {
                intent.allowedInImageViewer()
            }
        }

    private var libraryLoad: Job? = null

    override suspend fun handleIntent(intent: EditorIntent) {
        if (intent.changesDocument()) libraryLoad?.cancel()
        val active = currentState.activeTab
        if (active?.imageRevision != null && !intent.allowedInImageViewer()) return
        if (active?.library != null && !intent.allowedInImageViewer() && !intent.allowedInLibrary()) return
        if (active?.svgMode == SvgViewMode.IMAGE && !handleSvgImageIntent(intent)) return
        when (intent) {
            is EditorIntent.SetSvgViewMode -> {
                if (active?.uri != intent.uri || active.svgMode == null) return
                if (intent.mode == SvgViewMode.IMAGE && reviewPreview(active, "previewing the image")) return
                setSvgMode(intent.mode)
                emitEffect(EditorEffect.RevealEditor(requestFocus = true))
            }

            is EditorIntent.SetReplacementPreview -> {
                setReplacementPreview(intent)
            }

            is EditorIntent.OpenFile -> {
                openFile(intent.path)
                revealEditor(intent.path, intent.requestFocus)
            }

            is EditorIntent.OpenVirtualDocument -> {
                openVirtualDocument(intent)
            }

            is EditorIntent.SetActiveLanguage -> {
                setActiveLanguage(intent.languageId)
            }

            is EditorIntent.RestoreSession -> {
                restoreSession(intent)
            }

            is EditorIntent.Save -> {
                if (!reviewPreview(currentState.activeTab)) saveCurrentFile()
            }

            is EditorIntent.AutoSave -> {
                if (sessionActive() && _settings.value.editor.delayedSaveEnabled &&
                    documentSessions[intent.uri.value]?.version == intent.expectedVersion &&
                    currentState.tabs.any { it.uri == intent.uri && it.canAutoSave() }
                ) {
                    saveDocument(intent.uri, automatic = true)
                }
            }

            is EditorIntent.SaveAll -> {
                saveAllFiles()
            }

            is EditorIntent.ReloadFile -> {
                reloadFile(intent.path, intent.discardChanges)
            }

            is EditorIntent.RecheckPath -> {
                recheckPath(intent.path)
                if (intent.announce) {
                    val tab = currentState.tabs.firstOrNull { it.uri == DocumentUri.file(intent.path) } ?: return
                    val message =
                        when {
                            tab.isMissing -> "${tab.name} is still missing. Use Save As to keep a copy."
                            tab.diskChange != null -> "${tab.name} is back with changes. Compare both versions."
                            else -> "${tab.name} is back on disk."
                        }
                    emitEffect(EditorEffect.ShowNotification(message, NotificationType.INFO))
                }
            }

            is EditorIntent.ReloadComparedFile -> {
                intent.uri.toPath()?.let { reloadFile(it, discardChanges = true, comparison = intent) }
            }

            is EditorIntent.SaveAs -> {
                val recovery = intent.recovery
                if (recovery != null) {
                    if (recovery.tab !== currentState.activeTab || recovery.version != currentState.documentVersion ||
                        !validateRecovery(recovery, null)
                    ) {
                        emitEffect(EditorEffect.ShowError("The file changed. Review it and choose Save As again."))
                    } else {
                        saveAs(intent.path)
                    }
                } else if (!reviewPreview(currentState.activeTab)) {
                    saveAs(intent.path)
                }
            }

            is EditorIntent.CloseTab -> {
                val tab = currentState.tabs.getOrNull(intent.index) ?: return
                requestClose(TabCloseRequest(setOf(tab.uri), single = true), intent.discardChanges)
            }

            is EditorIntent.SaveAndCloseTab -> {
                val tab = currentState.tabs.getOrNull(intent.index) ?: return
                requestClose(TabCloseRequest(setOf(tab.uri), single = true), save = true)
            }

            is EditorIntent.CloseAllTabs -> {
                requestClose(TabCloseRequest(currentState.tabs.map { it.uri }.toSet()), intent.discardChanges)
            }

            is EditorIntent.CloseOtherTabs -> {
                val kept = currentState.tabs.getOrNull(intent.keepIndex) ?: return
                val others = currentState.tabs.map { it.uri }.toSet() - kept.uri
                requestClose(TabCloseRequest(others, keep = kept.uri), intent.discardChanges)
            }

            is EditorIntent.MoveTab -> {
                updateState {
                    val from = tabs.indexOfFirst { it.uri == intent.source }
                    val to = tabs.indexOfFirst { it.uri == intent.target }
                    if (from < 0 || to < 0 || from == to) return@updateState this
                    val moved = tabs.toMutableList().apply { add(to, removeAt(from)) }
                    val active = tabs.getOrNull(activeTabIndex)
                    copy(tabs = moved, activeTabIndex = moved.indexOfFirst { it.uri == active?.uri })
                }
            }

            is EditorIntent.SwitchTab -> {
                val previous = currentState.activeTabIndex
                switchTab(intent.index)
                if (currentState.activeTabIndex != previous) recordActiveDocument()
                if (intent.requestFocus && currentState.tabs.getOrNull(intent.index) != null) {
                    emitEffect(EditorEffect.RevealEditor(requestFocus = true))
                }
            }

            is EditorIntent.UpdateContent -> {
                updateContent(intent.content, coalesceUndo = intent.coalesceUndo)
            }

            is EditorIntent.SetTokens -> {
                setTokens(intent.tokens)
            }

            is EditorIntent.ApplySemanticTokens -> {
                applySemanticTokens(intent.data, intent.tokenTypes)
            }

            is EditorIntent.SetLineChangeMarkers -> {
                updateState { copy(lineChangeMarkers = intent.markers) }
                updateActiveDocumentSession { copy(lineChangeMarkers = intent.markers) }
            }

            is EditorIntent.InsertText -> {
                insertText(intent.text)
            }

            is EditorIntent.DeleteRange -> {
                replaceRange(intent.range, "")
            }

            is EditorIntent.Backspace -> {
                backspace()
            }

            is EditorIntent.Delete -> {
                deleteForward()
            }

            is EditorIntent.GoToLine -> {
                goToLine(intent.lineNumber)
            }

            is EditorIntent.ToggleLineNumbers -> {
                toggleLineNumbers()
            }

            is EditorIntent.ToggleWordWrap -> {
                toggleWordWrap()
            }

            // Navigation intents (will be implemented later)
            is EditorIntent.RequestQuickFixes -> {
                if (!reviewPreview(currentState.activeTab, "requesting quick fixes")) requestQuickFixes()
            }

            is EditorIntent.ApplyQuickFix -> {
                if (!reviewPreview(currentState.activeTab, "applying a quick fix")) applyQuickFix(intent.index)
            }

            is EditorIntent.MoveQuickFixSelection -> {
                moveQuickFixSelection(intent.delta)
            }

            is EditorIntent.DismissQuickFixes -> {
                pendingWorkspaceQuickFixes = emptyList()
                updateState { copy(quickFixState = QuickFixState()) }
            }

            is EditorIntent.GoToDefinition -> {
                if (!reviewPreview(currentState.activeTab, "going to a definition")) handleGoToDefinition()
            }

            is EditorIntent.FindReferences -> {
                handleFindReferences()
            }

            is EditorIntent.OpenSymbolSearch -> {
                handleOpenSymbolSearch()
            }

            is EditorIntent.NavigateTo -> {
                val library = intent.library
                if (library != null) {
                    navigateToLibrary(intent, library)
                    return
                }
                val target = DocumentUri.file(intent.path)
                if (reviewPreview(currentState.tabs.firstOrNull { it.uri == target }, "jumping to a location")) return
                navigateTo(intent)
                revealEditor(intent.path)
            }

            EditorIntent.DismissNavigationHighlight -> {
                clearNavigationHighlight()
            }

            // Completion intents
            is EditorIntent.GoToNextDiagnostic -> {
                goToDiagnostic(forward = true)
            }

            is EditorIntent.GoToPreviousDiagnostic -> {
                goToDiagnostic(forward = false)
            }

            is EditorIntent.CharacterTyped -> {
                characterTyped(intent.character, intent.prefix)
            }

            is EditorIntent.RequestCompletion -> {
                requestCompletion(
                    intent.triggerKind,
                    intent.triggerCharacter,
                    intent.filterText,
                    smart = intent.smart,
                    automatic = intent.automatic,
                )
            }

            is EditorIntent.ApplyCompletion -> {
                applyCompletion(intent.item, intent.replaceSuffix)
            }

            is EditorIntent.DismissCompletion -> {
                dismissCompletion()
            }

            is EditorIntent.CompletionMoveUp -> {
                completionMoveUp()
            }

            is EditorIntent.CompletionMoveDown -> {
                completionMoveDown()
            }

            is EditorIntent.SelectCompletionItem -> {
                selectCompletionItem(intent.index)
            }

            is EditorIntent.UpdateCompletionFilter -> {
                updateCompletionFilter(intent.filterText)
            }

            is EditorIntent.SetCompletionItems -> {
                setCompletionItems(intent.items, intent.isIncomplete)
            }

            is EditorIntent.MoveCursor -> {
                moveCursor(intent.position)
            }

            is EditorIntent.MoveUp -> {
                moveCursorVertically(-1)
            }

            is EditorIntent.MoveDown -> {
                moveCursorVertically(1)
            }

            is EditorIntent.MoveLeft -> {
                moveCursorByOffset(-1)
            }

            is EditorIntent.MoveRight -> {
                moveCursorByOffset(1)
            }

            is EditorIntent.MoveToLineStart -> {
                moveCursorToLineBoundary(end = false)
            }

            is EditorIntent.MoveToLineEnd -> {
                moveCursorToLineBoundary(end = true)
            }

            is EditorIntent.MoveToDocumentStart -> {
                moveCursor(TextPosition.Zero, synchronizeUi = true)
            }

            is EditorIntent.MoveToDocumentEnd -> {
                moveCursorToOffset(currentState.content, currentState.content.length)
            }

            is EditorIntent.Select -> {
                select(intent.range, intent.reversed, intent.scroll)
            }

            is EditorIntent.SelectionChanged -> {
                recordSelection(intent.range, intent.reversed)
            }

            is EditorIntent.SelectAll -> {
                selectAll()
            }

            is EditorIntent.ClearSelection -> {
                clearSelection()
            }

            is EditorIntent.SelectUp -> {
                extendSelectionVertically(-1)
            }

            is EditorIntent.SelectDown -> {
                extendSelectionVertically(1)
            }

            is EditorIntent.SelectLeft -> {
                extendSelectionByOffset(-1)
            }

            is EditorIntent.SelectRight -> {
                extendSelectionByOffset(1)
            }

            is EditorIntent.Copy -> {
                copySelection()
            }

            is EditorIntent.Cut -> {
                cutSelection()
            }

            is EditorIntent.Paste -> {
                insertText(intent.text)
            }

            is EditorIntent.ScrollToLine -> {
                goToLine(intent.lineNumber)
            }

            // Formatting intents
            is EditorIntent.FormatDocument -> {
                startFormatting()
            }

            is EditorIntent.FormatSelection -> {
                startFormatting(intent.range)
            }

            // Hover intents
            is EditorIntent.RequestHover -> {
                requestHover(intent.position)
            }

            is EditorIntent.SetHoverContent -> {
                setHoverContent(intent.contents, intent.range)
            }

            is EditorIntent.DismissHover -> {
                dismissHover()
            }

            // Signature Help intents
            is EditorIntent.RequestSignatureHelp -> {
                requestSignatureHelp(intent.triggerCharacter, intent.isRetrigger)
            }

            is EditorIntent.SetSignatureHelp -> {
                setSignatureHelp(
                    intent.signatures,
                    intent.activeSignature,
                    intent.activeParameter,
                )
            }

            is EditorIntent.UpdateActiveParameter -> {
                updateActiveParameter(intent.index)
            }

            is EditorIntent.NextSignature -> {
                nextSignature()
            }

            is EditorIntent.PreviousSignature -> {
                previousSignature()
            }

            is EditorIntent.DismissSignatureHelp -> {
                dismissSignatureHelp()
            }

            // Undo/redo intents
            is EditorIntent.Undo -> {
                undo()
            }

            is EditorIntent.Redo -> {
                redo()
            }

            // Line operation intents
            is EditorIntent.DeleteLine -> {
                editLines(duplicate = false)
            }

            is EditorIntent.DuplicateLine -> {
                editLines(duplicate = true)
            }

            // Find/replace intents
            is EditorIntent.OpenFindBar -> {
                if (!reviewFindPreview()) openFindBar(intent.withReplace && active?.library == null)
            }

            is EditorIntent.CloseFindBar -> {
                closeFindBar()
            }

            is EditorIntent.UpdateFindQuery -> {
                if (!reviewFindPreview()) updateFindQuery(intent.query)
            }

            is EditorIntent.UpdateReplaceText -> {
                if (!reviewFindPreview()) updateReplaceText(intent.text)
            }

            is EditorIntent.ToggleFindOption -> {
                if (!reviewFindPreview()) toggleFindOption(intent.option)
            }

            is EditorIntent.FindNext -> {
                if (!reviewFindPreview()) findNext()
            }

            is EditorIntent.FindPrevious -> {
                if (!reviewFindPreview()) findPrevious()
            }

            is EditorIntent.ReplaceCurrent -> {
                if (!reviewFindPreview()) replaceCurrent()
            }

            is EditorIntent.ReplaceAll -> {
                if (!reviewFindPreview()) replaceAll()
            }

            is EditorIntent.Find -> {
                if (!reviewFindPreview()) handleLegacyFind(intent)
            }

            is EditorIntent.Replace -> {
                if (!reviewFindPreview()) handleLegacyReplace(intent)
            }
        }
    }

    /**
     * Current text of [path] when it is open in a tab, unsaved edits included; null
     * otherwise. Navigation reads through this so results line up with what the user
     * sees rather than with the file on disk.
     */
    public fun openDocumentContent(path: String): String? {
        val uri = DocumentUri.file(path).value
        if (currentState.activeDocumentUri?.value == uri) return currentState.content
        return documentSessions[uri]?.content
    }

    /** Current cursor for an open document, including inactive tabs. */
    public fun openDocumentCursor(uri: DocumentUri): TextPosition? =
        if (currentState.activeDocumentUri ==
            uri
        ) {
            currentState.cursor.position
        } else {
            documentSessions[uri.value]?.cursor?.position
        }

    /**
     * Opens [path] in a tab, or switches to it if already open.
     *
     * @param recordInHistory whether the visit enters navigation history (Recent Files,
     * Back). [navigateTo] records its precise target itself and passes false.
     */
    private suspend fun openFile(
        path: String,
        recordInHistory: Boolean = true,
    ) {
        val fileName = File(path).name
        val uri = DocumentUri.file(path)
        val existingIndex = currentState.tabs.indexOfFirst { it.uri == uri }
        if (existingIndex >= 0) {
            switchTab(existingIndex)
            if (recordInHistory) recordActiveDocument()
            return
        }

        if (isImageFile(fileName)) {
            snapshotActiveDocument()
            val tabs = currentState.tabs + EditorTab(uri, fileName, imageRevision = 0)
            activateTab(tabs, tabs.lastIndex)
            if (recordInHistory) recordActiveDocument()
            emitEffect(EditorEffect.FileOpened(path))
            return
        }

        updateState { copy(isLoading = true, error = null) }

        try {
            val (content, linkTarget) = readDocument(path)

            val languageId = detectLanguage(fileName, content)

            // Tokenize the content
            resetDocumentContext()
            val tokens = tokenize(content, languageId, documentKey = uri.value)

            val newTab =
                EditorTab(
                    uri = uri,
                    name = fileName,
                    svgMode = initialSvgMode(fileName),
                )

            documentSessions[uri.value] =
                DocumentSession(
                    content = content,
                    languageId = languageId,
                    linkTarget = linkTarget,
                )

            updateState {
                val newTabs = tabs + newTab
                copy(
                    tabs = newTabs,
                    activeTabIndex = newTabs.size - 1,
                    activeDocumentUri = uri,
                    content = content,
                    documentVersion = 1,
                    languageId = languageId,
                    tokens = tokens,
                    diagnostics = diagnosticsFor(uri),
                    cursor = Cursor.Zero,
                    scrollLine = 0,
                    lineChangeMarkers = emptyMap(),
                    isLoading = false,
                )
            }

            refreshFindMatches()
            syncDocumentOpened(uri, languageId, content)
            scheduleLint(uri, languageId, content, LintTrigger.OPEN)
            if (recordInHistory) recordActiveDocument()
            emitEffect(EditorEffect.FileOpened(path))
        } catch (e: Exception) {
            updateState {
                copy(
                    isLoading = false,
                    error = "Failed to open file: ${e.message}",
                )
            }
            emitEffect(EditorEffect.ShowError("Failed to open file: ${e.message}"))
        }
    }

    private suspend fun openVirtualDocument(intent: EditorIntent.OpenVirtualDocument) {
        if (intent.uri.value.startsWith("library:")) return
        val existingIndex = currentState.tabs.indexOfFirst { it.uri == intent.uri }
        if (existingIndex >= 0) {
            switchTab(existingIndex)
            if (currentState.activeDocumentUri != intent.uri) return
            if (currentState.languageId != intent.languageId) {
                setActiveLanguage(intent.languageId)
            }
            if (intent.replaceContent && currentState.content != intent.content) {
                applyContent(intent.content, newCursor = Cursor.Zero)
            }
            revealVirtualDocument(intent)
            return
        }

        resetDocumentContext()
        val tokens = tokenize(intent.content, intent.languageId, documentKey = intent.uri.value)
        val newTab =
            EditorTab(
                uri = intent.uri,
                name = intent.name,
                isDirty = false,
            )
        documentSessions[intent.uri.value] =
            DocumentSession(
                content = intent.content,
                languageId = intent.languageId,
            )

        updateState {
            val newTabs = tabs + newTab
            copy(
                tabs = newTabs,
                activeTabIndex = newTabs.size - 1,
                activeDocumentUri = intent.uri,
                content = intent.content,
                documentVersion = 1,
                languageId = intent.languageId,
                tokens = tokens,
                diagnostics = diagnosticsFor(intent.uri),
                cursor = Cursor.Zero,
                scrollLine = 0,
                lineChangeMarkers = emptyMap(),
                isLoading = false,
                error = null,
            )
        }
        refreshFindMatches()
        revealVirtualDocument(intent)
    }

    private suspend fun revealVirtualDocument(intent: EditorIntent.OpenVirtualDocument) {
        emitEffect(EditorEffect.RevealEditor(intent.requestFocus))
        val position = intent.position ?: return
        if (currentState.activeDocumentUri != intent.uri) return
        if (currentState.content != intent.content) {
            emitEffect(EditorEffect.ShowError("This tab has changed. Close it to reopen the original preview."))
            return
        }
        showNavigationTarget(position, CaretScroll.Center, intent.highlight)
    }

    private fun setActiveLanguage(override: LanguageId?) {
        val tab = currentState.activeTab ?: return
        val uri = tab.uri
        val languageId = override ?: detectLanguage(tab.name, currentState.content)
        val previous = currentState.languageId
        if (tab.languageOverride != override) {
            updateState {
                copy(tabs = tabs.map { if (it.uri == uri) it.copy(languageOverride = override) else it })
            }
        }
        if (previous == languageId) return
        resetDocumentContext()
        val tokens = tokenize(currentState.content, languageId, documentKey = uri.value)
        updateState {
            copy(
                languageId = languageId,
                tokens = tokens,
            )
        }
        updateActiveDocumentSession { copy(languageId = languageId) }
        syncLanguageChange(uri, previous, languageId, currentState.content)
    }

    private fun syncLanguageChange(
        uri: DocumentUri,
        previous: LanguageId,
        languageId: LanguageId,
        content: String,
    ) {
        if (!uri.value.startsWith("file://")) return
        clearDiagnostics(uri)
        syncDocumentClosed(uri, previous)
        syncDocumentOpened(uri, languageId, content)
        scheduleLint(uri, languageId, content, LintTrigger.OPEN)
    }

    private suspend fun recheckPath(path: String) {
        val root = Path.of(path).normalize()
        for (tab in currentState.tabs) {
            val file = tab.uri.toPath() ?: continue
            val target = Path.of(file).normalize()
            if (!target.startsWith(root)) continue
            if (tab.imageRevision != null) {
                invalidateImage(tab)
                continue
            }
            // Atomic saves often remove and replace the old path before the event reaches the editor.
            if (withContext(Dispatchers.IO) { Files.notExists(target) }) {
                markMissing(tab.uri)
            } else {
                reloadFile(file, discardChanges = false)
            }
        }
    }

    private fun invalidateImage(tab: EditorTab) {
        val revision = tab.imageRevision ?: return
        updateState {
            copy(tabs = tabs.map { if (it.uri == tab.uri) it.copy(imageRevision = revision + 1) else it })
        }
    }

    private fun markMissing(uri: DocumentUri) {
        autoSaveJobs.remove(uri)?.cancel()
        updateState {
            copy(
                tabs =
                    tabs.map {
                        if (it.uri == uri && !it.isMissing) {
                            it.copy(isMissing = true, isDirty = true, diskChange = null)
                        } else {
                            it
                        }
                    },
            )
        }
    }

    /**
     * Re-reads an open document from disk after an external change (Replace in
     * Files, external editor). Dirty buffers require explicit discard confirmation,
     * drafts require confirmation against a specific disk snapshot, and
     * undo history is dropped for reloaded documents, since
     * undoing across an external rewrite would resurrect stale content.
     */
    private suspend fun reloadFile(
        path: String,
        discardChanges: Boolean,
        comparison: EditorIntent.ReloadComparedFile? = null,
        allowBackground: Boolean = false,
    ) {
        val uri = DocumentUri.file(path)
        val tab = currentState.tabs.firstOrNull { it.uri == uri } ?: return
        if (tab.imageRevision != null) return invalidateImage(tab)
        val previous = documentSessions[uri.value] ?: return
        val needsReview = tab.isMissing || tab.replacementPreview != null || tab.diskChange != null
        if (!needsReview && tab.isDirty && !discardChanges) return
        if (comparison != null) {
            if (!allowBackground && currentState.activeDocumentUri != uri) return
            if (comparison.expectedVersion != previous.version) return
            if (comparison.preview != tab.replacementPreview || comparison.change !== tab.diskChange) return
        }

        val (content, target) =
            try {
                readDocument(path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: NoSuchFileException) {
                markMissing(uri)
                return
            } catch (failure: Exception) {
                if (discardChanges || tab.isMissing) {
                    emitEffect(EditorEffect.ShowError("Could not reload file: ${failure.message}"))
                }
                return
            }
        val tabIndex = currentState.tabs.indexOfFirst { it.uri == uri }
        if (currentState.tabs.getOrNull(tabIndex) != tab || documentSessions[uri.value] != previous) return
        // An ordinary save-conflict prompt can predate the draft. Only a fresh comparison
        // authorizes discarding it, and the file may have changed again since that review.
        if (needsReview && comparison?.change?.content != content) {
            val changed = content != previous.diskContent || target != previous.linkTarget
            val change = if (changed) tab.diskChange?.takeIf { it.content == content } ?: DiskChange(content) else null
            updateState {
                val dirty = if (changed) tab.isDirty else previous.isDirty(previous.content)
                val restored = tab.copy(diskChange = change, isMissing = false, isDirty = dirty)
                copy(tabs = tabs.map { if (it.uri == uri) restored else it })
            }
            if (discardChanges) {
                emitEffect(
                    EditorEffect.ShowNotification(
                        "Kept the editor contents. Review the latest file.",
                        NotificationType.WARNING,
                    ),
                )
            }
            if (!changed && previous.isDirty(previous.content) && tab.replacementPreview == null) scheduleAutoSave(uri)
            return
        }
        if (content == previous.content && !discardChanges) return
        autoSaveJobs.remove(uri)?.cancel()
        updateState {
            copy(
                tabs =
                    tabs.map {
                        if (it.uri == uri) {
                            it.copy(isDirty = false, replacementPreview = null, diskChange = null)
                        } else {
                            it
                        }
                    },
                error = null,
            )
        }
        val languageId = tab.languageOverride ?: detectLanguage(tab.name, content)
        undoManagers.remove(uri.value)
        documentTokens.remove(uri.value)

        val active = tabIndex == currentState.activeTabIndex
        val cursor = if (active) currentState.cursor else previous.cursor
        val scroll = if (active) currentState.scrollLine else previous.scrollLine
        val refreshed =
            previous.copy(
                content = content,
                diskContent = content,
                saveFailed = false,
                languageId = languageId,
                version = previous.version + 1,
                linkTarget = target,
                cursor = clampCursorToContent(content, cursor),
                scrollLine = scroll.coerceIn(0, content.count { it == '\n' }),
                lineChangeMarkers = emptyMap(),
            )
        trackBreakpoints(uri, previous.content, content)
        documentSessions[uri.value] = refreshed
        if (active) reloadActiveDocument(uri, refreshed)
        if (previous.languageId != languageId) {
            syncLanguageChange(uri, previous.languageId, languageId, content)
        } else {
            syncDocumentChanged(uri, languageId, content)
            if (active) {
                syncDocumentSaved(uri, languageId, content)
                scheduleLint(uri, languageId, content, LintTrigger.OPEN)
            }
        }
    }

    private fun reloadActiveDocument(
        uri: DocumentUri,
        session: DocumentSession,
    ) {
        val content = session.content
        val languageId = session.languageId
        val cursor = session.cursor
        resetDocumentContext()
        val tokens = tokenize(content, languageId, documentKey = uri.value)
        updateState {
            copy(
                content = content,
                documentVersion = session.version,
                scrollLine = session.scrollLine,
                languageId = languageId,
                tokens = tokens,
                cursor = cursor,
                lineChangeMarkers = emptyMap(),
                diagnostics = diagnosticsFor(uri),
            )
        }
        refreshFindMatches()
    }

    /** [cursor] clamped into [content]'s bounds, selection dropped. */
    private fun clampCursorToContent(
        content: String,
        cursor: Cursor,
    ): Cursor {
        val lines = content.split('\n')
        val line = cursor.position.line.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val column = cursor.position.column.coerceAtMost(lines[line].length)
        return Cursor(TextPosition(line, column))
    }

    private fun clampFormattedCursor(
        content: String,
        cursor: Cursor,
    ): Cursor {
        fun clamp(position: TextPosition): TextPosition {
            val lines = content.split('\n')
            val line = position.line.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
            return TextPosition(line, position.column.coerceIn(0, lines[line].length))
        }

        val position = clamp(cursor.position)
        val anchor = cursor.anchor?.let(::clamp)?.takeUnless { it == position }
        return Cursor(position, anchor)
    }

    private fun applyFormattedContent(formattedText: String) {
        val cursor = clampFormattedCursor(formattedText, currentState.cursor)
        updateContent(formattedText)
        val anchor = cursor.anchor
        if (anchor == null) {
            moveCursor(cursor.position, synchronizeUi = true)
        } else if (anchor <= cursor.position) {
            select(TextRange(anchor, cursor.position))
        } else {
            select(TextRange(cursor.position, anchor), reversed = true)
        }
    }

    /**
     * Restore is serialized with editor input. Read the buffers together, then highlight
     * only the selected tab. Activating every file in turn also distorts Recent Files.
     */
    private suspend fun restoreSession(intent: EditorIntent.RestoreSession) {
        val activePath = intent.filePaths.getOrNull(intent.activeTabIndex)
        val activeUri = activePath?.let { runCatching { DocumentUri.file(it) }.getOrNull() }
        val failures = mutableListOf<String>()
        val restored =
            withContext(Dispatchers.IO) {
                val seen = currentState.tabs.mapTo(mutableSetOf()) { it.uri.value }
                intent.filePaths.mapNotNull { path ->
                    try {
                        if (!fileSystem.exists(path)) return@mapNotNull null
                        val uri = DocumentUri.file(path)
                        if (uri.value in seen) return@mapNotNull null
                        val saved = intent.cursors[path]
                        val position = if (uri == activeUri) intent.cursor ?: saved else saved
                        val tab = readRestoredTab(path, uri, position)
                        seen.add(uri.value)
                        tab
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        failures += "Failed to open file: " + failure.message
                        null
                    }
                }
            }

        if (restored.isNotEmpty()) {
            snapshotActiveDocument()
            for ((_, tab, session) in restored) {
                if (session != null) documentSessions[tab.uri.value] = session
            }
            val tabs = currentState.tabs + restored.map { it.tab }
            val index = tabs.indexOfFirst { it.uri == activeUri }.takeIf { it >= 0 } ?: tabs.lastIndex
            activateTab(tabs, index)
            if (currentState.activeDocumentUri != null) syncCursor(currentState.cursor, CaretScroll.Center)
            recordActiveDocument()

            for ((_, tab, session) in restored) {
                if (session != null) syncDocumentOpened(tab.uri, session.languageId, session.content)
            }
        }
        // The shell collects effects only after project initialization returns. A large
        // workspace can fill the channel before then, so let delivery finish independently.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            restored.forEach { emitEffect(EditorEffect.FileOpened(it.path)) }
            failures.forEach { emitEffect(EditorEffect.ShowError(it)) }
        }
    }

    private suspend fun readRestoredTab(
        path: String,
        uri: DocumentUri,
        position: TextPosition?,
    ): RestoredTab {
        val name = File(path).name
        if (isImageFile(name)) return RestoredTab(path, EditorTab(uri, name, imageRevision = 0), null)
        val (content, target) = readDocument(path)
        val cursor = position?.let { clampCursorToContent(content, Cursor(it)) } ?: Cursor.Zero
        val session =
            DocumentSession(
                content,
                detectLanguage(name, content),
                cursor,
                linkTarget = target,
                lintOnFirstActivation = true,
            )
        return RestoredTab(path, EditorTab(uri, name, svgMode = initialSvgMode(name)), session)
    }

    private data class RestoredTab(
        val path: String,
        val tab: EditorTab,
        val session: DocumentSession?,
    )

    private class ExternalFileChangeException : IllegalStateException("File changed on disk")

    private suspend fun readDocument(path: String): Pair<String, Path?> =
        withContext(Dispatchers.IO) {
            val target = linkedDestination(path)
            val text = fileSystem.readText(target?.toString() ?: path).getOrThrow()
            check(linkedDestination(path) == target) { "File link changed while reading" }
            text to target
        }

    private fun linkedDestination(path: String): Path? {
        val file = Path.of(path)
        return if (Files.isSymbolicLink(file)) file.toRealPath() else null
    }

    private fun saveDestination(
        path: String,
        session: DocumentSession,
    ): String {
        val target = linkedDestination(path)
        check(target == session.linkTarget) { "File link changed. Reopen the file or use Save As." }
        if (target == null) return path
        workspacePath?.let { root ->
            check(target.startsWith(Path.of(root).toRealPath())) { "Link points outside the project. Use Save As." }
        }
        return target.toString()
    }

    private fun setReplacementPreview(intent: EditorIntent.SetReplacementPreview) {
        val uri = intent.uri
        val session = documentSessions[uri.value] ?: return
        if (session.version != intent.expectedVersion) return
        val tab = currentState.tabs.firstOrNull { it.uri == uri } ?: return
        if (tab.library != null || tab.replacementPreview == intent.preview) return
        intent.preview?.let { preview ->
            val start = minOf(preview.sourceAnchor, preview.sourceCaret)
            val end = maxOf(preview.sourceAnchor, preview.sourceCaret)
            if (start < 0 || end > session.content.length || start == end || preview.insertion.isEmpty()) return
            val inserted = start..(start + preview.insertion.length)
            if (preview.anchor !in inserted || preview.caret !in inserted) return
        }
        updateState {
            copy(tabs = tabs.map { if (it.uri == uri) it.copy(replacementPreview = intent.preview) else it })
        }
        if (intent.preview != null) {
            if (uri == currentState.activeDocumentUri && tab.replacementPreview == null) {
                formattingJob?.cancel()
                if (currentState.findReplaceState.isVisible) closeFindBar()
                if (currentState.quickFixState.isVisible) updateState { copy(quickFixState = QuickFixState()) }
            }
            autoSaveJobs.remove(uri)?.cancel()
        } else if (tab.isDirty) {
            scheduleAutoSave(uri)
        }
    }

    /** Show the affected tab before asking the user to resolve its pending input. */
    private suspend fun reviewPreview(
        tab: EditorTab?,
        action: String = "saving or closing it",
    ): Boolean {
        if (tab?.replacementPreview == null) return false
        switchTab(currentState.tabs.indexOfFirst { it.uri == tab.uri })
        emitEffect(EditorEffect.RevealEditor(requestFocus = true))
        emitEffect(
            EditorEffect.ShowNotification(
                "Choose Replace or Cancel in ${tab.name} before $action.",
                NotificationType.WARNING,
            ),
        )
        return true
    }

    /** Wait for queued typing before deciding whether a window or project can close. */
    internal suspend fun stateForTransition(): EditorState = withIntentLock { currentState }

    private suspend fun detectMissing(tabs: List<EditorTab>) {
        val changed =
            withContext(Dispatchers.IO) {
                tabs.filter { tab ->
                    if (tab.imageRevision != null) return@filter false
                    val path = tab.uri.toPath() ?: return@filter false
                    Files.notExists(Path.of(path)) != tab.isMissing
                }
            }
        for (tab in changed) {
            if (tab.isMissing) {
                reloadFile(checkNotNull(tab.uri.toPath()), discardChanges = false)
            } else {
                markMissing(tab.uri)
            }
        }
    }

    /** A watcher message may still be in flight when the user answers an older prompt. */
    internal suspend fun canResolveTransition(
        discard: List<RecoverySource>? = null,
        requireClean: Boolean = false,
    ): Boolean =
        withIntentLock {
            detectMissing(currentState.tabs.filter { it.isDirty || it.replacementPreview != null })
            val tabs = currentState.tabs
            if (tabs.any { it.needsRecovery && it.diskChange != null }) return@withIntentLock false
            when {
                requireClean -> {
                    !currentState.hasUnsavedChanges
                }

                discard == null -> {
                    tabs.none { it.isMissing }
                }

                else -> {
                    val dirty = tabs.filter { it.isDirty }
                    dirty.size == discard.size &&
                        dirty.indices.all { index ->
                            val source = discard[index]
                            dirty[index] === source.tab && source.tab.replacementPreview == null &&
                                documentSessions[source.tab.uri.value]?.version == source.version
                        }
                }
            }
        }

    /** Bind recovery and discard to the displayed tabs, including edits that leave the dirty flag unchanged. */
    internal fun transitionFiles(editor: EditorState): List<RecoverySource> =
        editor.tabs.filter { it.isDirty || it.replacementPreview != null }.map { tab ->
            RecoverySource(tab, documentSessions[tab.uri.value]?.version ?: 0)
        }

    internal suspend fun recoverTransitionFile(
        source: RecoverySource,
        path: String,
        close: TabCloseRequest? = null,
    ): Boolean =
        withIntentLock {
            val tab = source.tab
            if (!validateRecovery(source, close)) return@withIntentLock false
            if (!saveAs(path, tab)) return@withIntentLock false
            if (close != null) pendingTabRecovery.compareAndSet(close, close.recovered(tab.uri, DocumentUri.file(path)))
            true
        }

    private fun currentRecovery(
        source: RecoverySource,
        close: TabCloseRequest?,
    ): Boolean {
        val tab = source.tab
        if (close != null &&
            (pendingTabRecovery.value !== close || !close.includes(tab) || !close.matches(currentState.tabs))
        ) {
            return false
        }
        return tab.needsRecovery && currentState.tabs.any { it === tab } &&
            documentSessions[tab.uri.value]?.version == source.version
    }

    /** The picker can outlive a deletion, restoration or second external edit. */
    private suspend fun validateRecovery(
        source: RecoverySource,
        close: TabCloseRequest?,
    ): Boolean {
        if (!currentRecovery(source, close)) return false
        val path = source.tab.uri.toPath() ?: return false
        if (!source.tab.isMissing || !withContext(Dispatchers.IO) { Files.notExists(Path.of(path)) }) {
            reloadFile(path, discardChanges = false)
            if (source.tab.isMissing) return false
        }
        return currentRecovery(source, close)
    }

    internal fun comparisonText(source: RecoverySource): String? {
        val session = documentSessions[source.tab.uri.value] ?: return null
        if (session.version != source.version || currentState.tabs.none { it === source.tab }) return null
        return source.tab.withDraft(session.content)
    }

    private fun EditorTab.withDraft(content: String): String {
        val draft = replacementPreview ?: return content
        val start = minOf(draft.sourceAnchor, draft.sourceCaret)
        val end = maxOf(draft.sourceAnchor, draft.sourceCaret)
        return content.replaceRange(start, end, draft.insertion)
    }

    internal suspend fun reloadTransitionFile(
        source: RecoverySource,
        close: TabCloseRequest? = null,
    ) {
        withIntentLock {
            if (!currentRecovery(source, close)) return@withIntentLock
            val tab = source.tab
            val change = tab.diskChange ?: return@withIntentLock
            reloadFile(
                path = tab.uri.toPath() ?: return@withIntentLock,
                discardChanges = true,
                comparison = EditorIntent.ReloadComparedFile(tab.uri, source.version, tab.replacementPreview, change),
                allowBackground = true,
            )
        }
    }

    internal suspend fun reviewTransitionPreview(): Boolean =
        withIntentLock { reviewPreview(currentState.previewToReview, "leaving this project") }

    /** Capture the source after earlier editor intents, before starting symbol analysis. */
    internal suspend fun renameSource(): EditorState? =
        withIntentLock {
            if (currentState.activeTab?.library != null || reviewPreview(currentState.activeTab, "renaming a symbol")) {
                null
            } else {
                currentState
            }
        }

    /** Serialize reviewed MCP writes with editor intents, then refresh clean open tabs. */
    internal suspend fun commitReviewedFiles(
        paths: Set<String>,
        commit: suspend () -> Unit,
    ) {
        withIntentLock {
            commit()
            withContext(NonCancellable) {
                for (path in paths) reloadFile(path, discardChanges = false)
            }
        }
    }

    internal suspend fun canShowRename(plan: RenamePlan): Boolean = withIntentLock { checkRenameTargets(plan) }

    private suspend fun checkRenameTargets(plan: RenamePlan): Boolean {
        val origin = DocumentUri.file(plan.originPath)
        val affected = plan.affectedFiles.mapTo(mutableSetOf(origin)) { DocumentUri.file(it) }
        val targets = currentState.tabs.filter { it.uri in affected }
        val pending = targets.firstOrNull { it.replacementPreview != null }
        if (reviewPreview(pending, "renaming a symbol")) return false
        if (currentState.activeDocumentUri != origin || currentState.content != plan.originContent) {
            val message = "The rename source changed. Start Rename again."
            emitEffect(EditorEffect.ShowNotification(message, NotificationType.WARNING))
            return false
        }
        val dirty = targets.filter { it.uri != origin && it.isDirty }
        if (dirty.isNotEmpty()) {
            val names = dirty.joinToString { it.name }
            emitEffect(EditorEffect.ShowNotification("Save $names before renaming.", NotificationType.WARNING))
            return false
        }
        return true
    }

    /** Apply only server edits for the files and contents reviewed in the dialog. */
    internal suspend fun applyServerRename(
        plan: RenamePlan,
        newName: String,
    ) {
        val rename = requireNotNull(plan.serverRename)
        withIntentLock {
            if (!checkRenameTargets(plan)) return@withIntentLock
            try {
                val edits = rename.request(newName)
                applyWorkspaceEdit("Renamed ${plan.symbolName} to $newName", edits, rename.sources)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                emitEffect(EditorEffect.ShowError("Could not rename symbol: ${failure.message}"))
            }
        }
    }

    /** Recheck the plan under the same lock as editor changes and publish the result to its own tabs. */
    internal suspend fun applyRename(
        plan: RenamePlan,
        rewrite: suspend () -> RenameOutcome,
    ): RenameOutcome? =
        withIntentLock {
            if (!checkRenameTargets(plan)) return@withIntentLock null
            val outcome = withContext(Dispatchers.Default) { rewrite() }
            if (outcome is RenameOutcome.Applied) {
                // The service already wrote the files. A second Save would see an external change.
                val uri = DocumentUri.file(plan.originPath)
                updateActiveDocumentSession { copy(diskContent = outcome.updatedOriginContent, saveFailed = false) }
                updateContent(outcome.updatedOriginContent, coalesceUndo = false)
                syncDocumentSaved(uri, currentState.languageId, outcome.updatedOriginContent)
                emitEffect(EditorEffect.FileSaved(plan.originPath))
                for (path in plan.affectedFiles - plan.originPath) reloadFile(path, discardChanges = false)
            }
            outcome
        }

    private suspend fun saveCurrentFile() {
        saveDocument(currentState.activeDocumentUri ?: return)
    }

    private suspend fun writeExistingDocument(
        path: String,
        session: DocumentSession,
        content: String,
    ) = withContext(Dispatchers.IO) {
        val destination = saveDestination(path, session)
        if (fileSystem is JvmFileSystem) {
            val saved = fileSystem.replaceExistingText(destination, content, session.diskContent).getOrThrow()
            if (!saved) throw ExternalFileChangeException()
        } else {
            val current = fileSystem.readText(destination).getOrThrow()
            if (current != session.diskContent) throw ExternalFileChangeException()
            fileSystem.writeText(destination, content).getOrThrow()
        }
    }

    /** Automatic saves preserve in-progress typing and omit the success notification. */
    private suspend fun saveDocument(
        uri: DocumentUri,
        automatic: Boolean = false,
    ) {
        val tab = currentState.tabs.firstOrNull { it.uri == uri } ?: return
        val path = uri.toPath() ?: return
        val session = documentSessions[uri.value] ?: return
        val languageId = session.languageId
        if (tab.isMissing) {
            emitEffect(
                EditorEffect.ShowNotification(
                    "Use Save As to recover ${tab.name} in a new file.",
                    NotificationType.WARNING,
                ),
            )
            return
        }
        if (tab.diskChange != null) {
            emitEffect(
                EditorEffect.ShowNotification(
                    "Compare ${tab.name} with the file on disk or use Save As to keep a separate copy.",
                    NotificationType.WARNING,
                ),
            )
            return
        }
        val caret =
            if (automatic && currentState.activeDocumentUri == uri) {
                positionToOffset(session.content, currentState.cursor.position)
            } else {
                null
            }
        val sourceForSave =
            if (languageId == LanguageId.CSHARP && csharpFormatOnSave) {
                val editorConfig = editorConfigResolver?.resolveForPath(path)
                val options =
                    FormattingOptions(
                        tabSize = (editorConfig?.indentSize ?: editorConfig?.tabWidth ?: 4).coerceIn(1, 32),
                        insertSpaces = editorConfig?.indentStyle?.lowercase() != "tab",
                        trimTrailingWhitespace = editorConfig?.trimTrailingWhitespace ?: true,
                        insertFinalNewline = editorConfig?.insertFinalNewline ?: true,
                        documentUri = uri.value,
                    )
                formatWithLanguageRegistry(session.content, options) ?: session.content
            } else {
                session.content
            }
        val contentToSave = prepareContentForSave(sourceForSave, automatic, caret, filePath = path)
        autoSaveJobs.remove(uri)?.cancel()

        updateState { copy(isSaving = true, error = null) }

        try {
            writeExistingDocument(path, session, contentToSave)
            // A failed save must leave even trailing spaces and the missing final newline recoverable.
            prepareDocumentForSave(uri, session, contentToSave)
            autoSaveJobs.remove(uri)?.cancel()
            documentSessions.computeIfPresent(uri.value) { _, session ->
                session.copy(diskContent = contentToSave, saveFailed = false)
            }
            undoManagers[uri.value]?.finishCoalescing()

            updateState {
                val updatedTabs =
                    tabs.map { tab ->
                        if (tab.uri == uri) {
                            tab.copy(isDirty = documentSessions[uri.value]?.content != contentToSave)
                        } else {
                            tab
                        }
                    }
                copy(tabs = updatedTabs, isSaving = false)
            }

            emitEffect(EditorEffect.FileSaved(path))
            syncDocumentSaved(uri, languageId, contentToSave)
            scheduleLint(uri, languageId, contentToSave, LintTrigger.SAVE)
            if (!automatic) emitEffect(EditorEffect.ShowNotification("File saved", NotificationType.SUCCESS))
        } catch (cancelled: CancellationException) {
            updateState { copy(isSaving = false) }
            throw cancelled
        } catch (error: ExternalFileChangeException) {
            markSaveFailed(uri, error)
            emitEffect(
                EditorEffect.ShowConfirmation(
                    title = "File changed on disk",
                    message =
                        "${tab.name} has external changes. Reload discards your editor changes. " +
                            "Cancel to keep editing, or use Save As to preserve a separate copy.",
                    confirmLabel = "Reload from disk",
                    onConfirm = { dispatch(EditorIntent.ReloadFile(path, discardChanges = true)) },
                    onCancel = {},
                ),
            )
        } catch (_: NoSuchFileException) {
            markMissing(uri)
            updateState { copy(isSaving = false) }
        } catch (error: Exception) {
            markSaveFailed(uri, error)
            emitEffect(EditorEffect.ShowError("Failed to save file: ${error.message}"))
        }
    }

    private fun prepareDocumentForSave(
        uri: DocumentUri,
        session: DocumentSession,
        content: String,
    ) {
        if (content == session.content) return
        if (currentState.activeDocumentUri == uri) {
            val popup = currentState.completionState
            val refresh =
                session.languageId == LanguageId.CSHARP && popup.isVisible &&
                    content.startsWith(session.content) && currentState.cursor.position == popup.triggerPosition
            updateContent(content, coalesceUndo = false)
            if (refresh) {
                requestCompletion(
                    CompletionTriggerKind.Invoked,
                    null,
                    popup.filterText,
                    smartCompletionRequested,
                    automatic = true,
                )
            }
            return
        }
        undoManagerFor(uri.value).recordBeforeEdit(
            before = snapshot(uri, session.content, session.cursor),
            nowMs = System.currentTimeMillis(),
            coalesce = false,
        )
        trackBreakpoints(uri, session.content, content)
        documentSessions[uri.value] = session.copy(content = content, version = session.version + 1)
        syncDocumentChanged(uri, session.languageId, content)
    }

    private fun markSaveFailed(
        uri: DocumentUri,
        error: Exception,
    ) {
        documentSessions.computeIfPresent(uri.value) { _, session -> session.copy(saveFailed = true) }
        updateState {
            copy(
                isSaving = false,
                error = "Failed to save: ${error.message}",
                tabs = tabs.map { if (it.uri == uri) it.copy(isDirty = true) else it },
            )
        }
    }

    private fun canSaveInSession(): Boolean = viewModelScope.isActive && sessionActive()

    private fun EditorTab.canAutoSave(): Boolean =
        isDirty && !isMissing && replacementPreview == null && diskChange == null && uri.toPath() != null

    /** Run the write in the editor scope so a subsequent input event cannot cancel a save in progress. */
    internal fun requestAutoSave(idle: Boolean = false) {
        viewModelScope.launch {
            withIntentLock {
                val options = settings.value.editor
                val enabled = if (idle) options.autoSaveOnIdle else options.saveOnFocusLoss
                if (options.autoSave && enabled) saveModifiedFiles()
            }
        }
    }

    /** Serialize with edits, but leave the editor unlocked while a manual-save user decides. */
    internal suspend fun saveBeforeLaunch(confirm: suspend () -> Boolean): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (!canSaveInSession()) return@withContext false
            val ask = withIntentLock { currentState.hasUnsavedChanges && !settings.value.editor.autoSave }
            if (ask && !confirm()) return@withContext false
            withIntentLock {
                if (!canSaveInSession()) return@withIntentLock false
                val allowed = ask || settings.value.editor.autoSave
                if (!allowed && currentState.hasUnsavedChanges) return@withIntentLock false
                saveModifiedFiles()
                if (!canSaveInSession()) return@withIntentLock false
                val remaining = currentState.tabs.filter { it.isDirty || it.replacementPreview != null }
                if (remaining.isNotEmpty()) {
                    val names = remaining.joinToString(limit = 5) { it.name }
                    emitEffect(EditorEffect.ShowError("Launch cancelled. Review unsaved changes in $names."))
                }
                remaining.isEmpty()
            }
        }

    private suspend fun saveModifiedFiles() {
        for (tab in currentState.tabs) {
            if (!canSaveInSession()) return
            if (tab.canAutoSave()) saveDocument(tab.uri, automatic = true)
        }
    }

    private suspend fun saveAllFiles() {
        currentState.tabs.filter { it.isDirty && it.replacementPreview == null }.forEach { saveDocument(it.uri) }
        if (currentState.tabs.any { it.replacementPreview != null }) {
            emitEffect(
                EditorEffect.ShowNotification(
                    "Files with replacement previews were skipped. Choose Replace or Cancel before saving them.",
                    NotificationType.WARNING,
                ),
            )
        }
    }

    private val pendingTabRecovery = MutableStateFlow<TabCloseRequest?>(null)
    internal val tabRecovery: StateFlow<TabCloseRequest?> = pendingTabRecovery

    private suspend fun requestClose(
        request: TabCloseRequest,
        discardChanges: Boolean = false,
        save: Boolean = false,
    ) {
        if (request.targets.isEmpty() || !request.matches(currentState.tabs)) return
        if (discardChanges) return finishClose(request)
        val files = checkedCloseFiles(request)
        if (files.any { it.tab.needsRecovery }) {
            pendingTabRecovery.value = request
            return
        }
        if (reviewPreview(files.firstOrNull { it.tab.replacementPreview != null }?.tab)) return
        if (files.isEmpty()) return finishClose(request)
        if (save) return saveCloseFiles(request, files)

        val message =
            when {
                request.single -> "Discard unsaved changes to ${files.single().tab.name}?"
                request.keep != null -> "Discard unsaved changes in the other open files?"
                else -> "Discard unsaved changes in all open files?"
            }

        fun respond(saveChanges: Boolean) {
            viewModelScope.launch {
                withIntentLock {
                    resolveClose(request, files, saveChanges, recovery = false)
                }
            }
        }
        emitEffect(
            EditorEffect.ShowConfirmation(
                message = message,
                onConfirm = { respond(false) },
                onCancel = {},
                onSave = { respond(true) },
            ),
        )
    }

    private suspend fun checkedCloseFiles(request: TabCloseRequest): List<RecoverySource> {
        if (fileSystem is JvmFileSystem) detectMissing(currentState.tabs.filter(request::includes))
        return closeFiles(request, currentState)
    }

    internal fun closeFiles(
        request: TabCloseRequest,
        editor: EditorState,
    ): List<RecoverySource> = transitionFiles(editor).filter { request.includes(it.tab) }

    internal suspend fun respondToTabRecovery(
        request: TabCloseRequest,
        files: List<RecoverySource>,
        save: Boolean,
    ) = withIntentLock {
        if (pendingTabRecovery.value === request) resolveClose(request, files, save, recovery = true)
    }

    private suspend fun resolveClose(
        request: TabCloseRequest,
        files: List<RecoverySource>,
        save: Boolean,
        recovery: Boolean,
    ) {
        if (!request.matches(currentState.tabs)) {
            pendingTabRecovery.compareAndSet(request, null)
            emitEffect(EditorEffect.ShowNotification("Open tabs changed. Try closing again.", NotificationType.WARNING))
            return
        }
        val latest = checkedCloseFiles(request)
        val conflict = latest.any { it.tab.diskChange != null }
        if (conflict || (latest.any { it.tab.isMissing } && (!recovery || save))) {
            pendingTabRecovery.value = request
            return
        }
        if (latest.size != files.size ||
            latest.indices.any { index ->
                latest[index].tab !== files[index].tab || latest[index].version != files[index].version
            }
        ) {
            if (!recovery) requestClose(request)
            return
        }
        if (recovery && !pendingTabRecovery.compareAndSet(request, null)) return
        if (reviewPreview(latest.firstOrNull { it.tab.replacementPreview != null }?.tab)) return
        if (save) saveCloseFiles(request, latest) else finishClose(request)
    }

    private suspend fun saveCloseFiles(
        request: TabCloseRequest,
        files: List<RecoverySource>,
    ) {
        for (file in files) {
            saveDocument(file.tab.uri)
            val tab = currentState.tabs.firstOrNull { it.uri == file.tab.uri } ?: return
            if (tab.needsRecovery) pendingTabRecovery.value = request
            if (tab.isDirty || tab.replacementPreview != null) return
        }
        finishClose(request)
    }

    internal fun cancelTabRecovery(request: TabCloseRequest) {
        pendingTabRecovery.compareAndSet(request, null)
    }

    internal suspend fun reviewTabRecovery(request: TabCloseRequest) {
        withIntentLock {
            if (!pendingTabRecovery.compareAndSet(request, null)) return@withIntentLock
            val tabs = currentState.tabs.filter(request::includes)
            val tab =
                tabs.firstOrNull { it.replacementPreview != null }
                    ?: tabs.firstOrNull { it.needsRecovery }
                    ?: tabs.firstOrNull { it.isDirty }
                    ?: return@withIntentLock
            switchTab(currentState.tabs.indexOf(tab))
            emitEffect(EditorEffect.RevealEditor(requestFocus = true))
        }
    }

    private suspend fun finishClose(request: TabCloseRequest) {
        if (!beforeTabsClose(request.targets.map { it.value }.toSet()) || !request.matches(currentState.tabs)) return
        when {
            request.single -> closeTab(currentState.tabs.indexOfFirst(request::includes))
            request.keep != null -> closeOtherTabs(currentState.tabs.indexOfFirst { it.uri == request.keep })
            else -> closeAllTabs()
        }
    }

    private suspend fun saveAs(
        path: String,
        tabToSave: EditorTab? = currentState.activeTab,
    ): Boolean {
        val sourceTab = tabToSave ?: return false
        val sourceUri = sourceTab.uri
        val active = sourceUri == currentState.activeDocumentUri
        val session = documentSessions[sourceUri.value] ?: return false
        val sourceLanguageId = session.languageId
        val sourceContent = session.content
        val sourceCursor = if (active) currentState.cursor else session.cursor
        val draft = sourceTab.replacementPreview
        val protectedCopy = sourceTab.isMissing || sourceTab.diskChange != null
        val contentToSave =
            if (protectedCopy) {
                sourceTab.withDraft(
                    sourceContent,
                )
            } else {
                prepareContentForSave(sourceContent)
            }
        if (!protectedCopy && contentToSave != sourceContent) {
            updateContent(contentToSave, coalesceUndo = false)
        }
        val fileName = File(path).name
        val uri = DocumentUri.file(path)
        if (uri == sourceUri) {
            if (!protectedCopy) saveCurrentFile()
            return false
        }
        if (currentState.tabs.any { it.uri == uri && it.uri != sourceUri }) {
            emitEffect(EditorEffect.ShowError("A tab for $fileName is already open"))
            return false
        }

        updateState { copy(isSaving = true) }

        try {
            withContext(Dispatchers.IO) {
                if (protectedCopy) {
                    // A file can appear between choosing the name and writing. Never replace it.
                    val oldPath = Path.of(checkNotNull(sourceUri.toPath())).toAbsolutePath().normalize()
                    val target = Path.of(path).toAbsolutePath().normalize()
                    require(target != oldPath) { "Choose a new file name." }
                    Files.writeString(target, contentToSave, StandardOpenOption.CREATE_NEW)
                } else {
                    fileSystem.writeText(path, contentToSave).getOrThrow()
                }
            }

            // Only a successful, explicit Save draft may consume the preview. Undo restores the full source.
            if (draft != null && contentToSave != sourceContent) {
                undoManagerFor(sourceUri.value).recordBeforeEdit(
                    before = EditSnapshot(sourceContent, sourceCursor.position, sourceCursor.anchor),
                    nowMs = System.currentTimeMillis(),
                    coalesce = false,
                )
            }
            val savedCursor =
                if (draft == null) {
                    sourceCursor
                } else {
                    val caret = offsetToPosition(contentToSave, draft.caret)
                    val anchor = offsetToPosition(contentToSave, draft.anchor)
                    Cursor(caret, anchor.takeUnless { it == caret })
                }
            val languageId = detectLanguage(fileName, contentToSave)
            autoSaveJobs.remove(sourceUri)?.cancel()
            val oldSession = documentSessions.remove(sourceUri.value) ?: session
            documentSessions[uri.value] =
                oldSession.copy(
                    cursor = savedCursor,
                    content = contentToSave,
                    diskContent = contentToSave,
                    saveFailed = false,
                    languageId = languageId,
                    version = 1,
                    linkTarget = null,
                )
            undoManagers.remove(sourceUri.value)?.let {
                it.finishCoalescing()
                undoManagers[uri.value] = it
            }
            documentTokens.remove(sourceUri.value)
            clearDiagnostics(sourceUri)
            syncDocumentClosed(sourceUri, sourceLanguageId)
            if (active) resetDocumentContext()
            val tokens = if (active) tokenize(contentToSave, languageId, documentKey = uri.value) else null

            updateState {
                val updatedTabs =
                    tabs.map { tab ->
                        if (tab.uri == sourceUri) {
                            tab.copy(
                                uri = uri,
                                name = fileName,
                                languageOverride = null,
                                svgMode = initialSvgMode(fileName)?.let { tab.svgMode ?: it },
                                isDirty = false,
                                diskChange = null,
                                isMissing = false,
                                replacementPreview = null,
                            )
                        } else {
                            tab
                        }
                    }
                if (tokens == null) return@updateState copy(tabs = updatedTabs, isSaving = false, error = null)
                copy(
                    tabs = updatedTabs,
                    activeDocumentUri = uri,
                    content = contentToSave,
                    cursor = savedCursor,
                    documentVersion = 1,
                    languageId = languageId,
                    tokens = tokens,
                    diagnostics = diagnosticsFor(uri),
                    error = null,
                    isSaving = false,
                )
            }

            syncDocumentOpened(uri, languageId, contentToSave)
            syncDocumentSaved(uri, languageId, contentToSave)
            scheduleLint(uri, languageId, contentToSave, LintTrigger.SAVE)
            emitEffect(EditorEffect.FileSaved(path))
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            updateState { copy(isSaving = false, error = "Failed to save as: ${e.message}") }
            emitEffect(EditorEffect.ShowError("Failed to save file: ${e.message}"))
            return false
        }
    }

    /** Resolve indices inside the editor queue since earlier deletions may have shifted tabs. */
    internal fun closeTabsForRemovedPath(path: String) {
        viewModelScope.launch {
            withIntentLock {
                val removed = Path.of(path)
                val tabs = currentState.tabs
                for (index in tabs.indices.reversed()) {
                    val tab = tabs[index]
                    val uri = tab.uri.value
                    if (uri.startsWith("file:") && Path.of(uri.filePath()).startsWith(removed)) {
                        autoSaveJobs.remove(tab.uri)?.cancel()
                        if (tab.isDirty || tab.replacementPreview != null) {
                            requestClose(TabCloseRequest(setOf(tab.uri), single = true))
                        } else {
                            closeTab(index)
                        }
                    }
                }
            }
        }
    }

    private fun closeTab(index: Int) {
        val tab = currentState.tabs.getOrNull(index) ?: return
        val oldActiveIndex = currentState.activeTabIndex
        val closingActiveTab = index == oldActiveIndex
        val newTabs = currentState.tabs.filterIndexed { i, _ -> i != index }
        val newActiveIndex =
            when {
                newTabs.isEmpty() -> -1
                index < oldActiveIndex -> oldActiveIndex - 1
                index == oldActiveIndex -> index.coerceAtMost(newTabs.lastIndex)
                else -> oldActiveIndex
            }

        if (newTabs.isEmpty()) {
            clearLastDocumentContext()
            updateState {
                copy(
                    tabs = emptyList(),
                    activeTabIndex = -1,
                    activeDocumentUri = null,
                    content = "",
                    tokens = TokenList(emptyList()),
                    diagnostics = emptyList(),
                    cursor = Cursor.Zero,
                    scrollLine = 0,
                    lineChangeMarkers = emptyMap(),
                )
            }
        } else if (closingActiveTab) {
            activateTab(newTabs, newActiveIndex)
        } else {
            updateState { copy(tabs = newTabs, activeTabIndex = newActiveIndex) }
        }

        syncTabClosed(tab)
        autoSaveJobs.remove(tab.uri)?.cancel()
        documentSessions.remove(tab.uri.value)
        undoManagers.remove(tab.uri.value)
        documentTokens.remove(tab.uri.value)
        clearDiagnostics(tab.uri)
        viewModelScope.launch {
            emitEffect(EditorEffect.FileClosed(tab.uri.value))
        }
    }

    private fun closeAllTabs() {
        currentState.tabs.forEach { tab ->
            syncTabClosed(tab)
        }
        undoManagers.clear()
        documentTokens.clear()
        documentSessions.clear()
        lintJobs.values.forEach { it.cancel() }
        lintJobs.clear()
        autoSaveJobs.values.forEach { it.cancel() }
        autoSaveJobs.clear()
        lspDiagnostics.clear()
        lintDiagnostics.clear()
        diagnosticRows.clear()
        clearLastDocumentContext()
        updateState {
            copy(
                tabs = emptyList(),
                activeTabIndex = -1,
                activeDocumentUri = null,
                workspaceDiagnostics = emptyList(),
                content = "",
                tokens = TokenList(emptyList()),
                diagnostics = emptyList(),
                cursor = Cursor.Zero,
                scrollLine = 0,
                lineChangeMarkers = emptyMap(),
            )
        }
    }

    /**
     * Closes every tab but the one at [keepIndex], which stays open and becomes the
     * active one. Dirty tabs ask first, with one confirmation for all of them, the
     * way [closeAllTabs] does.
     */
    private fun closeOtherTabs(keepIndex: Int) {
        val keptUri = currentState.tabs.getOrNull(keepIndex)?.uri ?: return
        val others = currentState.tabs.filterNot { it.uri == keptUri }
        // Sessions are still in place for the language servers' close notifications.
        others.forEach { tab -> syncTabClosed(tab) }
        others.forEach { tab ->
            autoSaveJobs.remove(tab.uri)?.cancel()
            documentSessions.remove(tab.uri.value)
            undoManagers.remove(tab.uri.value)
            documentTokens.remove(tab.uri.value)
            clearDiagnostics(tab.uri)
        }
        val kept = currentState.tabs.filter { it.uri == keptUri }
        if (keepIndex == currentState.activeTabIndex) {
            updateState { copy(tabs = kept, activeTabIndex = 0) }
        } else {
            activateTab(kept, 0)
        }
    }

    private suspend fun switchTab(index: Int) {
        if (index !in currentState.tabs.indices) return
        if (index == currentState.activeTabIndex) return

        snapshotActiveDocument()
        activateTab(currentState.tabs, index)
    }

    /** A new buffer or language invalidates both semantic tokens and pending completion results. */
    private fun resetDocumentContext() {
        semanticTokensJob?.cancel()
        clearNavigationHighlight()
        dismissCompletion()
        layeredHighlighter.clearSemanticTokens()
    }

    private fun clearLastDocumentContext() {
        resetDocumentContext()
        // The highlighter outlives the tab. A late semantic result must not merge with its old tokens.
        layeredHighlighter.setBaseTokens(TokenList(emptyList()))
    }

    private fun activateTab(
        updatedTabs: List<EditorTab>,
        index: Int,
    ) {
        val tab = updatedTabs.getOrNull(index) ?: return
        if (tab.imageRevision != null) {
            clearLastDocumentContext()
            updateState {
                EditorState(
                    tabs = updatedTabs,
                    activeTabIndex = index,
                    workspaceDiagnostics = workspaceDiagnostics,
                    showLineNumbers = showLineNumbers,
                    wordWrap = wordWrap,
                    caretSyncVersion = caretSyncVersion,
                )
            }
            return
        }
        val session = documentSessions[tab.uri.value] ?: return
        if (tab.library != null && currentState.findReplaceState.showReplace) {
            updateState { copy(findReplaceState = findReplaceState.copy(showReplace = false)) }
        }
        resetDocumentContext()
        val tokens = tokenize(session.content, session.languageId, documentKey = tab.uri.value)

        updateState {
            copy(
                tabs = updatedTabs,
                activeTabIndex = index,
                activeDocumentUri = tab.uri,
                content = session.content,
                documentVersion = session.version,
                languageId = session.languageId,
                cursor = session.cursor,
                scrollLine = session.scrollLine,
                lineChangeMarkers = session.lineChangeMarkers,
                tokens = tokens,
                diagnostics = diagnosticsFor(tab.uri),
                hoverState = HoverState(),
                quickFixState = QuickFixState(),
                signatureHelpState = SignatureHelpState(),
                isLoading = false,
                error = null,
            )
        }
        refreshFindMatches()
        // Defer each restored file until it becomes visible.
        if (session.lintOnFirstActivation) {
            documentSessions[tab.uri.value] = session.copy(lintOnFirstActivation = false)
            scheduleLint(tab.uri, session.languageId, session.content, LintTrigger.OPEN)
        }
    }

    private fun snapshotActiveDocument() {
        val uri = currentState.activeDocumentUri?.value ?: return
        val previous = documentSessions[uri] ?: return
        documentSessions[uri] =
            previous.copy(
                content = currentState.content,
                languageId = currentState.languageId,
                cursor = currentState.cursor,
                scrollLine = currentState.scrollLine,
                lineChangeMarkers = currentState.lineChangeMarkers,
            )
    }

    private fun updateActiveDocumentSession(update: DocumentSession.() -> DocumentSession) {
        val uri = currentState.activeDocumentUri?.value ?: return
        val session = documentSessions[uri] ?: return
        documentSessions[uri] = session.update()
    }

    private var editLocationJob: Job? = null

    /**
     * Records the edit location (IntelliJ's "change place") after typing pauses,
     * powering Jump-to-Last-Edit-Location and the Recent Locations popup.
     */
    private fun scheduleEditLocationRecord() {
        val service = navigationService ?: return
        val uri = currentState.activeDocumentUri ?: return
        val position = currentState.cursor.position
        editLocationJob?.cancel()
        editLocationJob =
            viewModelScope.launch {
                delay(EDIT_LOCATION_DEBOUNCE_MS)
                runCatching { service.recordEdit(uri.value, position) }
                    .onFailure {
                        // Navigation history is best effort.
                    }
            }
    }

    private fun updateContent(
        content: String,
        coalesceUndo: Boolean = true,
    ) {
        if (content == currentState.content) return

        scheduleEditLocationRecord()

        currentState.activeDocumentUri?.let { uri ->
            undoManagerFor(uri.value).recordBeforeEdit(
                before = currentSnapshot(),
                nowMs = System.currentTimeMillis(),
                coalesce = coalesceUndo,
            )
        }

        applyContent(content)
    }

    /**
     * Apply new content to the active document without touching undo history.
     */
    private fun applyContent(
        content: String,
        newCursor: Cursor? = null,
        restored: BreakpointHistory? = null,
    ) {
        if (currentState.activeTab?.library != null) return
        currentState.activeDocumentUri?.let { trackBreakpoints(it, currentState.content, content, restored) }
        // Provider edits and documentation belong to the previous buffer. Keep already
        // visible candidates for immediate local filtering on the next character.
        cancelCompletionRequests()
        val active = currentState.activeTab
        val previous = currentState.languageId
        val language = languageAfterEdit(active, previous, content)
        if (language != previous) resetDocumentContext()
        val tokens = tokenize(content, language, documentKey = currentState.activeDocumentUri?.value)

        val session = active?.let { documentSessions[it.uri.value] }
        val dirty =
            active != null && active.uri.value.startsWith("file://") &&
                (active.isMissing || session?.isDirty(content) != false)
        val updatedTabs =
            if (active == null || (active.isDirty == dirty && active.replacementPreview == null)) {
                currentState.tabs
            } else {
                currentState.tabs.map { tab ->
                    if (tab.uri == active.uri) tab.copy(isDirty = dirty, replacementPreview = null) else tab
                }
            }

        updateState {
            copy(
                content = content,
                documentVersion = documentVersion + 1,
                languageId = language,
                navigationHighlight = null,
                quickFixState = QuickFixState(),
                completionState =
                    if (completionState.isLoading) {
                        completionState.copy(isLoading = false, isVisible = false)
                    } else {
                        completionState
                    },
                tokens = tokens,
                tabs = updatedTabs,
                cursor = newCursor ?: cursor,
            )
        }

        updateActiveDocumentSession {
            copy(
                content = content,
                languageId = language,
                cursor = newCursor ?: cursor,
                version = version + 1,
            )
        }

        currentState.activeDocumentUri?.let { uri ->
            if (language != previous) {
                syncLanguageChange(uri, previous, language, content)
            } else {
                syncDocumentChanged(uri, language, content)
                scheduleLint(uri, language, content, LintTrigger.TYPE)
            }
            scheduleAutoSave(uri)
        }

        refreshFindMatches()
    }

    private fun scheduleAutoSave(uri: DocumentUri) {
        autoSaveJobs.remove(uri)?.cancel()
        if (uri.toPath() == null) return
        val editorSettings = _settings.value.editor
        if (!editorSettings.delayedSaveEnabled || !sessionActive()) return
        val expectedVersion = documentSessions[uri.value]?.version ?: return
        autoSaveJobs[uri] =
            viewModelScope.launch {
                delay(editorSettings.autoSaveDelayMs)
                autoSaveJobs.remove(uri)
                dispatch(EditorIntent.AutoSave(uri, expectedVersion))
            }
    }

    private fun prepareContentForSave(
        content: String,
        automatic: Boolean = false,
        caret: Int? = null,
        filePath: String? = null,
    ): String {
        val editorSettings = _settings.value.editor
        val editorConfig = if (filePath != null) editorConfigResolver?.resolveForPath(filePath) else null
        val trimEnabled = editorConfig?.trimTrailingWhitespace ?: editorSettings.trimTrailingWhitespace
        val finalNewline = editorConfig?.insertFinalNewline ?: editorSettings.insertFinalNewline
        var prepared = content
        // A pause while typing indentation or a raw string must not remove significant spaces.
        if (trimEnabled && !(automatic && content.contains("\"\"\""))) {
            prepared =
                TRAILING_WHITESPACE.replace(prepared) { match ->
                    val previous = content.getOrNull(match.range.first - 1)
                    val indentation = previous == null || previous == '\n' || previous == '\r'
                    val typing = caret != null && caret in match.range.first..(match.range.last + 1)
                    if (automatic && (indentation || typing)) match.value else ""
                }
        }
        if (finalNewline && prepared.isNotEmpty() && !prepared.endsWith('\n')) {
            val lineSeparator = if (prepared.contains("\r\n")) "\r\n" else "\n"
            prepared += lineSeparator
        }
        return prepared
    }

    private suspend fun formatWithLanguageRegistry(
        content: String,
        options: FormattingOptions,
    ): String? {
        val registry = languageRegistry ?: return null
        val document = TextDocumentAdapter(currentState)
        val edits =
            runCatching { registry.provideFormatting(document, options) }
                .getOrElse { error ->
                    if (error is CancellationException) throw error
                    return null
                }
        if (edits.isEmpty()) return null
        return applyLanguageTextEdits(content, edits)
    }

    private fun applyLanguageTextEdits(
        content: String,
        edits: List<LanguageTextEdit>,
    ): String {
        val sorted =
            edits
                .map { edit ->
                    Triple(
                        positionToOffset(content, edit.range.start),
                        positionToOffset(content, edit.range.end),
                        edit.newText,
                    )
                }.sortedByDescending { it.first }
        var result = content
        for ((start, end, replacement) in sorted) {
            if (start in 0..result.length && end in start..result.length) {
                result = result.replaceRange(start, end, replacement)
            }
        }
        return result
    }

    private fun undoManagerFor(uri: String): UndoManager = undoManagers.getOrPut(uri) { UndoManager() }

    private fun snapshot(
        uri: DocumentUri?,
        content: String,
        cursor: Cursor,
    ): EditSnapshot {
        val path = if (breakpointModel != null) uri?.toPath() else null
        val markers =
            path?.let { file ->
                val debug = breakpointModel?.invoke(file, false) ?: return@let null
                val lines = debug.state.value.breakpoints
                if (lines.none { it.file == file }) return@let null
                BreakpointHistory(file, lines.filter { it.file == file })
            }
        return EditSnapshot(content, cursor.position, cursor.anchor, markers)
    }

    private fun currentSnapshot(): EditSnapshot = with(currentState) { snapshot(activeDocumentUri, content, cursor) }

    private fun trackBreakpoints(
        uri: DocumentUri,
        before: String,
        after: String,
        restored: BreakpointHistory? = null,
    ) {
        val provider = breakpointModel ?: return
        val file = uri.toPath() ?: return
        val history = restored?.takeIf { it.file == file }
        provider(file, history != null)?.sourceEdited(file, before, after, history)
    }

    private fun undo() {
        val uri = currentState.activeDocumentUri?.value ?: return
        val restored = undoManagers[uri]?.undo(currentSnapshot()) ?: return
        applyContent(
            restored.content,
            newCursor = Cursor(restored.cursor, restored.anchor),
            restored = restored.metadata as? BreakpointHistory,
        )
    }

    private fun redo() {
        val uri = currentState.activeDocumentUri?.value ?: return
        val restored = undoManagers[uri]?.redo(currentSnapshot()) ?: return
        applyContent(
            restored.content,
            newCursor = Cursor(restored.cursor, restored.anchor),
            restored = restored.metadata as? BreakpointHistory,
        )
    }

    private fun editLines(duplicate: Boolean) {
        val content = currentState.content
        val cursor = currentState.cursor
        val caret = positionToOffset(content, cursor.position)
        val anchor = cursor.anchor?.let { positionToOffset(content, it) } ?: caret
        val lines = SelectedLines(content, anchor, caret)
        val result = if (duplicate) lines.duplicate() else lines.delete()
        updateContent(result.text, coalesceUndo = false)
        val position = offsetToPosition(result.text, result.selectionEnd)
        val fixed = offsetToPosition(result.text, result.selectionStart)
        syncCursor(Cursor(position, fixed.takeUnless { it == position }), CaretScroll.Keep)
    }

    // ========================================================================
    // Find/Replace Methods
    // ========================================================================

    private fun refreshFindMatches(anchorOffset: Int? = null) {
        val findState = currentState.findReplaceState
        if (!findState.isVisible) return
        // Returning to a preview from a tab with Find open must not select a source match in the draft.
        if (currentState.activeTab?.replacementPreview != null) return closeFindBar()

        val matches = FindMatcher.findMatches(currentState.content, findState.query, findState.options)
        val anchor =
            anchorOffset
                ?: findState.currentMatch?.start
                ?: positionToOffset(currentState.content, currentState.cursor.position)
        val index = FindMatcher.matchIndexAtOrAfter(matches, anchor)

        updateState {
            copy(findReplaceState = findReplaceState.copy(matches = matches, currentMatchIndex = index))
        }
    }

    private suspend fun reviewFindPreview(): Boolean = reviewPreview(currentState.activeTab, "using Find and Replace")

    private fun openFindBar(withReplace: Boolean) {
        updateState {
            copy(findReplaceState = findReplaceState.copy(isVisible = true, showReplace = withReplace))
        }
        refreshFindMatches(
            anchorOffset = positionToOffset(currentState.content, currentState.cursor.position),
        )
    }

    private fun closeFindBar() {
        updateState {
            copy(
                findReplaceState =
                    findReplaceState.copy(
                        isVisible = false,
                        matches = emptyList(),
                        currentMatchIndex = -1,
                    ),
            )
        }
    }

    private fun updateFindQuery(query: String) {
        updateState { copy(findReplaceState = findReplaceState.copy(query = query)) }
        refreshFindMatches(
            anchorOffset = positionToOffset(currentState.content, currentState.cursor.position),
        )
    }

    private fun updateReplaceText(text: String) {
        updateState { copy(findReplaceState = findReplaceState.copy(replaceText = text)) }
    }

    private fun toggleFindOption(option: FindToggle) {
        updateState {
            val options = findReplaceState.options
            val newOptions =
                when (option) {
                    FindToggle.CASE_SENSITIVE -> options.copy(caseSensitive = !options.caseSensitive)
                    FindToggle.WHOLE_WORD -> options.copy(wholeWord = !options.wholeWord)
                    FindToggle.REGEX -> options.copy(regex = !options.regex)
                }
            copy(findReplaceState = findReplaceState.copy(options = newOptions))
        }
        refreshFindMatches()
    }

    private fun findNext() {
        val findState = currentState.findReplaceState
        if (findState.matches.isEmpty()) return
        val next = (findState.currentMatchIndex + 1).mod(findState.matches.size)
        updateState { copy(findReplaceState = findReplaceState.copy(currentMatchIndex = next)) }
    }

    private fun findPrevious() {
        val findState = currentState.findReplaceState
        if (findState.matches.isEmpty()) return
        val previous =
            if (findState.currentMatchIndex < 0) {
                findState.matches.lastIndex
            } else {
                (findState.currentMatchIndex - 1).mod(findState.matches.size)
            }
        updateState { copy(findReplaceState = findReplaceState.copy(currentMatchIndex = previous)) }
    }

    private suspend fun replacementTexts(): Map<su.kidoz.jetaprog.editor.search.FindMatch, String>? {
        val find = currentState.findReplaceState
        return try {
            if (find.options.regex) {
                regexReplacementTexts(currentState.content, find.query, find.options, find.replaceText)
            } else {
                find.matches.associateWith { find.replaceText }
            }
        } catch (error: IllegalArgumentException) {
            emitEffect(EditorEffect.ShowError("Invalid replacement: ${error.message}"))
            null
        } catch (error: IndexOutOfBoundsException) {
            emitEffect(EditorEffect.ShowError("Invalid replacement: ${error.message}"))
            null
        }
    }

    private suspend fun replaceCurrent() {
        val match = currentState.findReplaceState.currentMatch ?: return
        val replacement = replacementTexts()?.get(match) ?: return
        val newContent = currentState.content.replaceRange(match.start, match.end, replacement)
        updateContent(newContent, coalesceUndo = false)
        refreshFindMatches(anchorOffset = match.start + replacement.length)
    }

    private suspend fun replaceAll() {
        val findState = currentState.findReplaceState
        if (findState.matches.isEmpty()) return
        val replacements = replacementTexts() ?: return
        var content = currentState.content
        findState.matches.asReversed().forEach { match ->
            content = content.replaceRange(match.start, match.end, replacements.getValue(match))
        }
        val count = findState.matches.size
        updateContent(content, coalesceUndo = false)
        emitEffect(
            EditorEffect.ShowNotification(
                "Replaced $count occurrence${if (count == 1) "" else "s"}",
                NotificationType.INFO,
            ),
        )
    }

    private fun handleLegacyFind(intent: EditorIntent.Find) {
        updateState {
            copy(
                findReplaceState =
                    findReplaceState.copy(
                        isVisible = true,
                        query = intent.query,
                        options = findReplaceState.options.copy(caseSensitive = intent.caseSensitive),
                    ),
            )
        }
        refreshFindMatches(
            anchorOffset = positionToOffset(currentState.content, currentState.cursor.position),
        )
    }

    private suspend fun handleLegacyReplace(intent: EditorIntent.Replace) {
        updateState {
            copy(
                findReplaceState =
                    findReplaceState.copy(
                        isVisible = true,
                        showReplace = true,
                        query = intent.find,
                        replaceText = intent.replaceWith,
                    ),
            )
        }
        refreshFindMatches(
            anchorOffset = positionToOffset(currentState.content, currentState.cursor.position),
        )
        if (intent.all) {
            replaceAll()
        } else {
            replaceCurrent()
        }
    }

    /**
     * Convert a line/column position to a character offset in [content].
     */
    private fun positionToOffset(
        content: String,
        position: TextPosition,
    ): Int {
        var index = 0
        var line = 0
        while (index < content.length && line < position.line) {
            if (content[index] == '\n') {
                line++
            }
            index++
        }
        var lineEnd = index
        while (lineEnd < content.length && content[lineEnd] != '\r' && content[lineEnd] != '\n') {
            lineEnd++
        }
        return (index + position.column).coerceIn(index, lineEnd)
    }

    private fun offsetToPosition(
        content: String,
        offset: Int,
    ): TextPosition {
        val safeOffset = offset.coerceIn(0, content.length)
        var line = 0
        var column = 0
        for (index in 0 until safeOffset) {
            when (content[index]) {
                '\n' -> {
                    line++
                    column = 0
                }

                '\r' -> {}

                else -> {
                    column++
                }
            }
        }
        return TextPosition(line, column)
    }

    private fun setTokens(tokens: List<su.kidoz.jetaprog.editor.syntax.Token>) {
        updateState { copy(tokens = TokenList(tokens)) }
    }

    /**
     * Apply semantic tokens from LSP to enhance syntax highlighting.
     * These tokens are merged with base tokens using the layered highlighter.
     */
    private fun applySemanticTokens(
        data: List<Int>,
        tokenTypes: List<String>,
    ) {
        if (currentState.activeDocumentUri == null) return
        layeredHighlighter.applySemanticTokens(data, tokenTypes)
    }

    private fun insertText(text: String) {
        val content = currentState.content
        val start = positionToOffset(content, currentState.cursor.selectionStart)
        val end = positionToOffset(content, currentState.cursor.selectionEnd)
        replaceOffsets(start, end, text)
    }

    private fun replaceRange(
        range: TextRange,
        replacement: String,
    ) {
        replaceOffsets(
            positionToOffset(currentState.content, range.start),
            positionToOffset(currentState.content, range.end),
            replacement,
        )
    }

    private fun replaceOffsets(
        start: Int,
        end: Int,
        replacement: String,
    ) {
        val safeStart = minOf(start, end).coerceIn(0, currentState.content.length)
        val safeEnd = maxOf(start, end).coerceIn(safeStart, currentState.content.length)
        val updated = currentState.content.replaceRange(safeStart, safeEnd, replacement)
        updateContent(updated, coalesceUndo = false)
        moveCursorToOffset(updated, safeStart + replacement.length)
    }

    private fun backspace() {
        val cursor = currentState.cursor
        if (cursor.hasSelection) {
            replaceOffsets(
                positionToOffset(currentState.content, cursor.selectionStart),
                positionToOffset(currentState.content, cursor.selectionEnd),
                "",
            )
            return
        }
        val offset = positionToOffset(currentState.content, cursor.position)
        if (offset > 0) replaceOffsets(offset - 1, offset, "")
    }

    private fun deleteForward() {
        val cursor = currentState.cursor
        if (cursor.hasSelection) {
            replaceOffsets(
                positionToOffset(currentState.content, cursor.selectionStart),
                positionToOffset(currentState.content, cursor.selectionEnd),
                "",
            )
            return
        }
        val offset = positionToOffset(currentState.content, cursor.position)
        if (offset < currentState.content.length) replaceOffsets(offset, offset + 1, "")
    }

    private fun moveCursorByOffset(delta: Int) {
        val currentOffset = positionToOffset(currentState.content, currentState.cursor.position)
        moveCursorToOffset(currentState.content, currentOffset + delta)
    }

    private fun moveCursorVertically(delta: Int) {
        val lines = currentState.content.lines()
        val position = currentState.cursor.position
        val line = (position.line + delta).coerceIn(0, lines.lastIndex.coerceAtLeast(0))
        moveCursor(TextPosition(line, position.column.coerceAtMost(lines.getOrElse(line) { "" }.length)), true)
    }

    private fun moveCursorToLineBoundary(end: Boolean) {
        val lines = currentState.content.lines()
        val line =
            currentState.cursor.position.line
                .coerceIn(0, lines.lastIndex.coerceAtLeast(0))
        moveCursor(TextPosition(line, if (end) lines.getOrElse(line) { "" }.length else 0), true)
    }

    /** The cursor holding [range], its caret at [range.start] when the selection is [reversed]. */
    private fun cursorSelecting(
        range: TextRange,
        reversed: Boolean,
    ): Cursor {
        val position = if (reversed) range.start else range.end
        val anchor = if (reversed) range.end else range.start
        return Cursor(position = position, anchor = anchor.takeUnless { it == position })
    }

    private fun select(
        range: TextRange,
        reversed: Boolean = false,
        scroll: CaretScroll = CaretScroll.Keep,
    ) {
        syncCursor(cursorSelecting(range, reversed), scroll)
    }

    /** Records a selection the text field made itself: it is showing already, so the field is not synced. */
    private fun recordSelection(
        range: TextRange,
        reversed: Boolean,
    ) {
        recordCursor(cursorSelecting(range, reversed))
    }

    private fun selectAll() {
        select(TextRange(TextPosition.Zero, offsetToPosition(currentState.content, currentState.content.length)))
    }

    private fun clearSelection() {
        syncCursor(currentState.cursor.clearSelection(), CaretScroll.Keep)
    }

    private fun extendSelectionByOffset(delta: Int) {
        val offset = positionToOffset(currentState.content, currentState.cursor.position)
        extendSelectionTo(offsetToPosition(currentState.content, offset + delta))
    }

    private fun extendSelectionVertically(delta: Int) {
        val lines = currentState.content.lines()
        val position = currentState.cursor.position
        val line = (position.line + delta).coerceIn(0, lines.lastIndex.coerceAtLeast(0))
        extendSelectionTo(TextPosition(line, position.column.coerceAtMost(lines.getOrElse(line) { "" }.length)))
    }

    private fun extendSelectionTo(position: TextPosition) {
        syncCursor(currentState.cursor.selectTo(position), CaretScroll.Keep)
    }

    private suspend fun copySelection() {
        val cursor = currentState.cursor
        if (!cursor.hasSelection) return
        val start = positionToOffset(currentState.content, cursor.selectionStart)
        val end = positionToOffset(currentState.content, cursor.selectionEnd)
        emitEffect(EditorEffect.CopyToClipboard(currentState.content.substring(start, end)))
    }

    private suspend fun cutSelection() {
        val cursor = currentState.cursor
        if (!cursor.hasSelection) return
        copySelection()
        replaceOffsets(
            positionToOffset(currentState.content, cursor.selectionStart),
            positionToOffset(currentState.content, cursor.selectionEnd),
            "",
        )
    }

    private fun goToLine(
        lineNumber: Int,
        scroll: CaretScroll = CaretScroll.Center,
    ) {
        val targetLine = lineNumber.coerceIn(1, currentState.lineCount)
        updateState {
            copy(
                scrollLine = targetLine,
                caretSyncVersion = caretSyncVersion + 1,
                caretSyncScroll = scroll,
            )
        }
        updateActiveDocumentSession { copy(scrollLine = currentState.scrollLine) }
    }

    private fun toggleLineNumbers() {
        updateState { copy(showLineNumbers = !showLineNumbers) }
    }

    private fun toggleWordWrap() {
        updateState { copy(wordWrap = !wordWrap) }
    }

    /**
     * Computes fixes for the caret position and opens the popup.
     *
     * A notification is shown when nothing applies, so Alt+Enter always gives
     * feedback rather than appearing to do nothing.
     */
    private suspend fun requestQuickFixes() {
        val path = currentState.activeTab?.uri?.toPath() ?: return
        val position = currentState.cursor.position
        val level = if (currentState.languageId == LanguageId.JAVA) javaLevel(path) else null
        val source = currentState.content
        val actions = level?.let { javaActions(path, position, it) }.orEmpty()
        val fixes =
            actions.map { it.fix } +
                quickFixProvider?.quickFixes(path, currentState.content, position).orEmpty() +
                languageCodeActions()
        if (level != null) {
            if (level != currentJavaLevel() || currentState.activeTab?.uri?.toPath() != path) return
            if (currentState.content != source || currentState.cursor.position != position) return
        }
        pendingJavaLevel = level
        pendingJavaActions = actions
        if (fixes.isEmpty()) {
            updateState { copy(quickFixState = QuickFixState()) }
            emitEffect(EditorEffect.ShowNotification("No quick fixes here", NotificationType.INFO))
            return
        }
        updateState {
            copy(
                quickFixState =
                    QuickFixState(
                        isVisible = true,
                        fixes = fixes,
                        selectedIndex = 0,
                        position = position,
                    ),
            )
        }
    }

    private suspend fun javaActions(
        path: String,
        position: TextPosition,
        level: LanguageLevel,
    ): List<JavaAction> {
        val source = currentState.content
        val offset = positionToOffset(source, position)
        val descriptor = File(path).name == "module-info.java"
        val issue =
            withContext(Dispatchers.Default) {
                unsupportedJavaFeatures(source, level, descriptor)
                    .firstOrNull { offset in it.range.startOffset..it.range.endOffset }
            }
        if (issue == null) {
            if (descriptor || level.platformApi == null) return emptyList()
            return inspectJavaApis(source, level, fixOffset = offset).issues.mapNotNull { finding ->
                finding.fix?.let { JavaAction(it) }
            }
        }
        val version = level.version.toInt()
        return buildList {
            issue.fix?.let { add(JavaAction(it)) }
            add(
                JavaAction(
                    QuickFix("Set module editor level to Java ${issue.feature.since}…", emptyList()),
                    EditorEffect.SuggestJavaLevel(level.module, issue.feature.since),
                ),
            )
            if (issue.feature.available(version, true)) {
                add(
                    JavaAction(
                        QuickFix("Enable Java $version preview in editor…", emptyList()),
                        EditorEffect.SuggestJavaLevel(level.module, version, preview = true),
                    ),
                )
            }
        }
    }

    /**
     * Code actions offered by the language provider (an LSP server, when one is
     * configured) for the caret position.
     *
     * Multi-file actions are retained as workspace edits and applied atomically
     * when the user selects the corresponding quick fix.
     */
    private suspend fun languageCodeActions(): List<QuickFix> {
        val registry = languageRegistry ?: return emptyList()
        val document = TextDocumentAdapter(currentState)
        if (currentState.activeDocumentUri == null) return emptyList()
        val caretRange = TextRange(currentState.cursor.selectionStart, currentState.cursor.selectionEnd)

        val actions =
            runCatching {
                registry.provideCodeActions(
                    document = document,
                    range = caretRange,
                    context = CodeActionContext(diagnostics = emptyList()),
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                logger.warn(error) { "Could not request code actions" }
                return emptyList()
            }

        pendingWorkspaceQuickFixes =
            actions.mapNotNull { action ->
                val changes = action.edit?.changes.orEmpty()
                if (action.resolveEdit == null && changes.values.all { it.isEmpty() }) return@mapNotNull null
                WorkspaceFix(QuickFix(action.title, emptyList()), action, document.uri, document.getText())
            }
        return pendingWorkspaceQuickFixes.map { it.fix }
    }

    private suspend fun applyWorkspaceFix(pending: WorkspaceFix) {
        try {
            check(currentState.activeDocumentUri == pending.source && currentState.content == pending.content) {
                "The source changed. Request quick fixes again."
            }
            val action = pending.action
            val edit = action.edit ?: action.resolveEdit?.invoke()
            check(edit != null && edit.changes.values.any { it.isNotEmpty() }) {
                "The server did not return a supported text edit."
            }
            applyWorkspaceEdit(action.title, edit.toLspWorkspaceEdit())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            emitEffect(EditorEffect.ShowError("Could not apply quick fix: ${failure.message}"))
        }
    }

    /** Applies an LSP-requested multi-document edit to live buffers and files. */
    private suspend fun applyWorkspaceEdit(
        label: String?,
        edit: LspWorkspaceEdit,
        expected: Map<String, String>? = null,
    ): Boolean =
        runCatching {
            val editsByUri = mutableMapOf<String, MutableList<LspTextEdit>>()
            edit.changes.orEmpty().forEach { (uri, edits) ->
                editsByUri.getOrPut(workspaceEditUri(uri), ::mutableListOf).addAll(edits)
            }
            edit.documentChanges.orEmpty().forEach { documentEdit ->
                val document = documentEdit.textDocument
                val uri = workspaceEditUri(document.uri)
                require(document.version == null || documentSessions[uri]?.version == document.version) {
                    "Stale workspace edit for $uri"
                }
                editsByUri.getOrPut(uri, ::mutableListOf).addAll(documentEdit.edits)
            }
            editsByUri.entries.removeIf { it.value.isEmpty() }
            if (expected != null) {
                require(editsByUri.isNotEmpty() && editsByUri.keys.map(::workspaceEditPath).toSet() == expected.keys) {
                    "Rename targets changed. Start Rename again."
                }
            }
            if (editsByUri.isEmpty()) return@runCatching true
            // Check every target before the first write, including a preview in a background tab.
            val pending =
                currentState.tabs.firstOrNull { it.replacementPreview != null && it.uri.value in editsByUri }
            if (reviewPreview(pending, "applying the workspace edit")) return@runCatching false

            val prepared =
                editsByUri.map { (uri, edits) ->
                    val path = workspaceEditPath(uri)
                    val session = documentSessions[uri]
                    val content = session?.content ?: fileSystem.readText(path).getOrThrow()
                    require(expected == null || expected[path] == content) {
                        "The contents of $path changed. Start Rename again."
                    }
                    PreparedWorkspaceEdit(
                        uri = DocumentUri(uri),
                        path = path,
                        originalContent = content,
                        updatedContent = applyLspTextEdits(content, edits),
                        openSession = session,
                    )
                }
            require(prepared.distinctBy { it.path }.size == prepared.size) { "Duplicate workspace file" }
            applyPreparedEdits(prepared)
            prepared.forEach { clearDiagnostics(it.uri) }
            emitEffect(
                EditorEffect.ShowNotification(
                    label ?: "Applied workspace edit to ${prepared.size} file(s)",
                    NotificationType.SUCCESS,
                ),
            )
            true
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            logger.warn(error) { "Failed to apply LSP workspace edit" }
            emitEffect(EditorEffect.ShowError("Could not apply workspace edit: ${error.message}"))
            false
        }

    private fun workspaceEditUri(uri: String): String {
        val path = workspaceEditPath(uri)
        val requested = DocumentUri.file(uri.filePath()).value
        if (requested in documentSessions.keys) return requested
        return documentSessions.keys.firstOrNull {
            it.startsWith("file:") && File(it.filePath()).canonicalPath == path
        } ?: DocumentUri.file(path).value
    }

    private suspend fun applyPreparedEdits(prepared: List<PreparedWorkspaceEdit>) {
        val written = mutableListOf<PreparedWorkspaceEdit>()
        try {
            for (change in prepared.filter { it.openSession == null }) {
                check(workspaceEditPath(change.uri.value) == change.path) { "Workspace edit target changed" }
                check(fileSystem.readText(change.path).getOrThrow() == change.originalContent) {
                    "File changed on disk: ${change.path}"
                }
                // Record a successful write even if cancellation arrives while IO is returning.
                withContext(NonCancellable) {
                    fileSystem.writeText(change.path, change.updatedContent).getOrThrow()
                    written.add(change)
                }
            }
            prepared.filter { it.openSession != null }.forEach(::applyOpenWorkspaceEdit)
        } catch (cancelled: CancellationException) {
            rollbackEdits(written)
            throw cancelled
        } catch (failure: Exception) {
            val incomplete = rollbackEdits(written)
            if (incomplete.isNotEmpty()) {
                error("Could not roll back changes to ${incomplete.joinToString { it.path }}")
            }
            throw failure
        }
    }

    private suspend fun rollbackEdits(written: List<PreparedWorkspaceEdit>): List<PreparedWorkspaceEdit> =
        withContext(NonCancellable) {
            written.asReversed().filterNot { change ->
                fileSystem.readText(change.path).getOrNull() == change.updatedContent &&
                    fileSystem.writeText(change.path, change.originalContent).isSuccess
            }
        }

    private fun workspaceEditPath(uri: String): String {
        require(uri.startsWith("file:")) { "Only file workspace edits are supported" }
        val target = File(uri.filePath()).canonicalFile
        workspacePath?.let { rootPath ->
            val root = File(rootPath).canonicalFile
            require(target.toPath().startsWith(root.toPath())) {
                "Workspace edit targets a file outside the project"
            }
        }
        return target.path
    }

    private fun applyOpenWorkspaceEdit(change: PreparedWorkspaceEdit) {
        val session = change.openSession ?: return
        undoManagerFor(change.uri.value).recordBeforeEdit(
            before = snapshot(change.uri, change.originalContent, session.cursor),
            nowMs = System.currentTimeMillis(),
            coalesce = false,
        )
        if (currentState.activeDocumentUri == change.uri) {
            applyContent(change.updatedContent)
            return
        }
        trackBreakpoints(change.uri, change.originalContent, change.updatedContent)
        val target = currentState.tabs.firstOrNull { it.uri == change.uri }
        val language = languageAfterEdit(target, session.languageId, change.updatedContent)
        documentSessions[change.uri.value] =
            session.copy(content = change.updatedContent, languageId = language, version = session.version + 1)
        updateState {
            copy(
                tabs =
                    tabs.map { tab ->
                        if (tab.uri == change.uri) {
                            tab.copy(
                                isDirty = tab.isMissing || session.isDirty(change.updatedContent),
                                replacementPreview = null,
                            )
                        } else {
                            tab
                        }
                    },
            )
        }
        if (language == session.languageId) {
            syncDocumentChanged(change.uri, language, change.updatedContent)
        } else {
            syncLanguageChange(change.uri, session.languageId, language, change.updatedContent)
        }
    }

    private fun applyLspTextEdits(
        content: String,
        edits: List<LspTextEdit>,
    ): String {
        val replacements =
            edits.map { edit ->
                val start = lspOffset(content, edit.range.start.line, edit.range.start.character)
                val end = lspOffset(content, edit.range.end.line, edit.range.end.character)
                require(start <= end) { "Workspace edit has an inverted range" }
                TextReplacement(start, end, edit.newText)
            }
        val ordered = replacements.sortedBy(TextReplacement::startOffset)
        ordered.zipWithNext().forEach { (first, second) ->
            require(first.endOffset <= second.startOffset) { "Workspace edit contains overlapping ranges" }
        }
        return applyReplacements(content, replacements)
    }

    private fun lspOffset(
        content: String,
        line: Int,
        character: Int,
    ): Int {
        require(line >= 0 && character >= 0) { "Workspace edit has a negative position" }
        var currentLine = 0
        var lineStart = 0
        while (currentLine < line) {
            val newline = content.indexOf('\n', lineStart)
            require(newline >= 0) { "Workspace edit line is outside the document" }
            lineStart = newline + 1
            currentLine++
        }
        val newline = content.indexOf('\n', lineStart).let { if (it < 0) content.length else it }
        val lineEnd = if (newline > lineStart && content[newline - 1] == '\r') newline - 1 else newline
        require(character <= lineEnd - lineStart) { "Workspace edit character is outside the line" }
        return lineStart + character
    }

    private data class PreparedWorkspaceEdit(
        val uri: DocumentUri,
        val path: String,
        val originalContent: String,
        val updatedContent: String,
        val openSession: DocumentSession?,
    )

    private fun moveQuickFixSelection(delta: Int) {
        val state = currentState.quickFixState
        if (!state.isVisible || state.fixes.isEmpty()) return
        val next = (state.selectedIndex + delta).coerceIn(0, state.fixes.lastIndex)
        updateState { copy(quickFixState = state.copy(selectedIndex = next)) }
    }

    /**
     * Applies a fix by rewriting the document through the normal content update,
     * so the change lands on the undo stack like a manual edit.
     */
    private suspend fun applyQuickFix(index: Int) {
        val fix = currentState.quickFixState.fixes.getOrNull(index) ?: return
        val action = pendingJavaActions.firstOrNull { it.fix === fix }
        if (action != null) {
            updateState { copy(quickFixState = QuickFixState()) }
            if (pendingJavaLevel != currentJavaLevel()) return
            if (action.suggestion != null) {
                emitEffect(action.suggestion)
            } else {
                updateContent(applyReplacements(currentState.content, fix.edits), coalesceUndo = false)
            }
            return
        }
        val pending = pendingWorkspaceQuickFixes.firstOrNull { it.fix === fix }
        if (pending != null) {
            pendingWorkspaceQuickFixes = emptyList()
            updateState { copy(quickFixState = QuickFixState()) }
            applyWorkspaceFix(pending)
            return
        }
        val updated = applyReplacements(currentState.content, fix.edits)
        updateState { copy(quickFixState = QuickFixState()) }
        updateContent(updated)
    }

    private fun LanguageWorkspaceEdit.toLspWorkspaceEdit(): LspWorkspaceEdit =
        LspWorkspaceEdit(
            documentChanges =
                changes.map { (uri, edits) ->
                    TextDocumentEdit(
                        OptionalVersionedTextDocumentIdentifier(uri, versions[uri]),
                        edits.map { it.toLspTextEdit() },
                    )
                },
        )

    private suspend fun handleGoToDefinition() {
        val service = navigationService
        if (service == null) {
            emitEffect(EditorEffect.ShowNotification("Navigation not available", NotificationType.INFO))
            return
        }

        val active = currentState.activeTab
        val path = active?.uri?.toPath()
        val library = active?.library
        if (path == null && library == null) {
            emitEffect(EditorEffect.ShowNotification("No active file", NotificationType.INFO))
            return
        }

        val position = currentState.cursor.position
        val target =
            if (library == null) {
                service.getDefinition(checkNotNull(path), position)
            } else {
                try {
                    service.libraryDefinitions(library, position).firstOrNull()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }

        if (target != null) {
            emitEffect(EditorEffect.NavigateTo(target.filePath, target.position, target.library))
        } else {
            emitEffect(EditorEffect.ShowNotification("No definition found", NotificationType.INFO))
        }
    }

    private suspend fun handleFindReferences() {
        val service = navigationService
        if (service == null) {
            emitEffect(EditorEffect.ShowNotification("Navigation not available", NotificationType.INFO))
            return
        }

        val path = currentState.activeTab?.uri?.toPath()
        if (path == null) {
            emitEffect(EditorEffect.ShowNotification("No active file", NotificationType.INFO))
            return
        }

        val position = currentState.cursor.position
        val result = service.findUsages(path, position, SearchScope.PROJECT)

        if (result != null && result.totalCount > 0) {
            emitEffect(EditorEffect.ShowUsages(result))
        } else {
            emitEffect(EditorEffect.ShowNotification("No references found", NotificationType.INFO))
        }
    }

    private suspend fun handleOpenSymbolSearch() {
        if (navigationService == null) {
            emitEffect(EditorEffect.ShowNotification("Navigation not available", NotificationType.INFO))
            return
        }
        emitEffect(EditorEffect.ShowSymbolSearch)
    }

    private suspend fun navigateToLibrary(
        intent: EditorIntent.NavigateTo,
        document: LibraryDocument,
    ) {
        if (documentSessions.containsKey(document.tabUri.value)) {
            showLibrary(intent, document, null)
            return
        }
        val origin = currentState
        libraryLoad =
            viewModelScope.launch {
                val content =
                    try {
                        languageRegistry?.libraryContent(document)?.takeIf {
                            it.isNotBlank() &&
                                it.length <= MAX_LIBRARY_CHARS
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        logger.debug(error) { "Library source request failed" }
                        null
                    }
                withIntentLock {
                    currentCoroutineContext().ensureActive()
                    if (currentState.activeDocumentUri != origin.activeDocumentUri ||
                        currentState.documentVersion != origin.documentVersion ||
                        currentState.cursor != origin.cursor
                    ) {
                        return@withIntentLock
                    }
                    if (content == null) {
                        val message = "Library source unavailable. Attach sources or retry from the project."
                        emitEffect(EditorEffect.ShowError(message))
                    } else {
                        showLibrary(intent, document, content)
                    }
                }
            }
    }

    private suspend fun showLibrary(
        intent: EditorIntent.NavigateTo,
        document: LibraryDocument,
        content: String?,
    ) {
        val uri = document.tabUri
        val origin = currentState.activeTab
        val caret = currentState.cursor.position
        val tabs = currentState.tabs
        val existing = tabs.indexOfFirst { it.uri == uri }
        if (existing >= 0) {
            switchTab(existing)
        } else {
            snapshotActiveDocument()
            val tab = EditorTab(uri, document.displayPath.substringAfterLast('/'), library = document)
            val source = checkNotNull(content)
            if (document.languageId == "csharp") languageRegistry?.openLibrary(document, source)
            documentSessions[uri.value] = DocumentSession(source, LanguageId(document.languageId))
            activateTab(tabs + tab, tabs.size)
        }
        val position =
            if (intent.fromHistory) intent.position else document.libraryPosition(currentState.content, intent.position)
        if (!intent.fromHistory) {
            origin?.library?.let { navigationService?.recordLibraryNavigation(it, caret) }
            origin?.uri?.toPath()?.let { navigationService?.recordNavigation(it, caret) }
            navigationService?.recordLibraryNavigation(document, position)
        }
        showNavigationTarget(position, intent.scroll, intent.highlight)
        emitEffect(EditorEffect.RevealEditor(requestFocus = true))
    }

    private suspend fun navigateTo(intent: EditorIntent.NavigateTo) {
        val path = intent.path
        val position = intent.position
        val originTab = currentState.activeTab
        val origin = originTab?.uri?.toPath()
        val caret = currentState.cursor.position
        openFile(path, recordInHistory = false)
        if (currentState.activeTab?.uri != DocumentUri.file(path)) return

        setSvgMode(SvgViewMode.CODE)
        if (!intent.fromHistory) {
            originTab?.library?.let { navigationService?.recordLibraryNavigation(it, caret) }
            if (origin != null && (origin != path || caret != position)) {
                navigationService?.recordNavigation(origin, caret)
            }
            navigationService?.recordNavigation(path, position)
        }
        if (currentState.activeDocumentUri != null) showNavigationTarget(position, intent.scroll, intent.highlight)
    }

    private fun showNavigationTarget(
        position: TextPosition,
        scroll: CaretScroll,
        highlight: NavigationHighlight?,
    ) {
        val content = currentState.content
        val valid =
            highlight?.takeIf {
                it.range.endOffset <= content.length && positionToOffset(content, position) in it.range
            }
        syncCursor(currentState.cursor.moveTo(position), scroll, valid)
    }

    private fun clearNavigationHighlight() {
        if (currentState.navigationHighlight != null) updateState { copy(navigationHighlight = null) }
    }

    /**
     * Asks the shell to show the editor after [path] was opened or navigated to on
     * request. Workspace restoration leaves focus and panel visibility alone.
     *
     * [requestFocus] is passed through from the open: navigation asks for the
     * keyboard, a click in the Project tree does not.
     */
    private suspend fun revealEditor(
        path: String,
        requestFocus: Boolean = true,
    ) {
        if (currentState.activeTab?.uri == DocumentUri.file(path)) {
            emitEffect(EditorEffect.RevealEditor(requestFocus))
        }
    }

    /**
     * Enters the active document and caret into navigation history. Only jumps used to
     * be recorded, so files opened from the tree or the tab bar never showed up in
     * Recent Files and Back could not return to them.
     */
    private suspend fun recordActiveDocument() {
        currentState.activeTab?.library?.let {
            navigationService?.recordLibraryNavigation(it, currentState.cursor.position)
            return
        }
        val path = currentState.activeTab?.uri?.toPath() ?: return
        navigationService?.recordNavigation(path, currentState.cursor.position)
    }

    private fun tokenize(
        content: String,
        languageId: LanguageId,
        documentKey: String? = null,
    ): TokenList {
        // Highlighting a very large document blocks the UI on every edit
        if (content.length > MAX_HIGHLIGHT_CONTENT_LENGTH) {
            layeredHighlighter.setBaseTokens(TokenList(emptyList()))
            return TokenList(emptyList())
        }

        val lexer = getLexerForLanguage(languageId)
        if (lexer == null) {
            layeredHighlighter.setBaseTokens(TokenList(emptyList()))
            return TokenList(emptyList())
        }

        // Lex once — incrementally when the document is known — and feed the
        // result to the layered highlighter, which overlays LSP semantic
        // tokens when they arrive.
        val tokens =
            if (documentKey != null) {
                documentTokens.tokenize(documentKey, lexer, content)
            } else {
                lexer.tokenize(content)
            }
        val offsets =
            buildList {
                add(0)
                content.forEachIndexed { index, char -> if (char == '\n') add(index + 1) }
            }
        layeredHighlighter.setBaseTokens(tokens, offsets)
        scheduleSemanticTokens(languageId, documentKey, content)
        return tokens
    }

    private fun scheduleSemanticTokens(
        languageId: LanguageId,
        documentKey: String?,
        content: String,
    ) {
        val registry = languageRegistry ?: return
        if (documentKey == null || content.length > MAX_HIGHLIGHT_CONTENT_LENGTH) return
        if (languageId.value !in SEMANTIC_TOKEN_LANGUAGES) return
        semanticTokensJob?.cancel()
        semanticTokensJob =
            viewModelScope.launch {
                kotlinx.coroutines.delay(SEMANTIC_TOKENS_DEBOUNCE_MS)
                try {
                    val result = registry.semanticTokens(documentKey, languageId.value)
                    if (result != null &&
                        currentState.activeDocumentUri?.value == documentKey &&
                        currentState.content == content
                    ) {
                        layeredHighlighter.applySemanticTokens(result.first, result.second)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Semantic highlighting is best-effort over base lexer tokens.
                }
            }
    }

    private fun getLexerForLanguage(languageId: LanguageId): Lexer? =
        LanguageDefinitionRegistry.lexerIdFor(languageId)?.let { LexerRegistry.get(it) }

    // ========================================================================
    // Completion Methods
    // ========================================================================

    /** Moves the caret to the next (or previous) diagnostic, wrapping around the document. */
    private suspend fun goToDiagnostic(forward: Boolean) {
        val starts =
            currentState.diagnostics
                .map { it.range.start }
                .distinct()
                .sortedWith(compareBy({ it.line }, { it.column }))
        if (starts.isEmpty()) {
            emitEffect(EditorEffect.ShowNotification("No problems in this file", NotificationType.INFO))
            return
        }
        val caret = currentState.cursor.position
        val target =
            if (forward) {
                starts.firstOrNull { it.line > caret.line || (it.line == caret.line && it.column > caret.column) }
                    ?: starts.first()
            } else {
                starts.lastOrNull { it.line < caret.line || (it.line == caret.line && it.column < caret.column) }
                    ?: starts.last()
            }
        // As F2 in IntelliJ IDEA, the step is placed in the direction it takes: a target reached by
        // wrapping around the document lies the other way from the caret.
        val scroll = if (target > caret) CaretScroll.Forward else CaretScroll.Backward
        moveCursor(target, synchronizeUi = true, scroll = scroll)
    }

    /**
     * Routes a typed character to completion and signature help. Trigger characters
     * come from the language servers' capabilities and the plugins' registrations on
     * top of the editor defaults, so C++ `->`, Go and Rust `::` or a path separator
     * can start completion.
     */
    private fun characterTyped(
        character: Char,
        prefix: String,
    ) {
        val languageId = currentState.languageId.value
        when {
            character in completionTriggerCharacters(languageId) -> {
                requestCompletion(CompletionTriggerKind.TriggerCharacter, character, prefix)
            }

            currentState.languageId == LanguageId.GITIGNORE && !character.isISOControl() -> {
                requestCompletion(CompletionTriggerKind.Invoked, null, null, automatic = true)
            }

            character.isLetterOrDigit() || character == '_' -> {
                val previous = currentState.completionState
                // requestCompletion already narrows the visible list. Filtering here too ranked
                // every candidate twice and replaced an incomplete-list retry with a basic request.
                val pendingTrigger =
                    previous.triggerKind == CompletionTriggerKind.TriggerCharacter && previous.items.isEmpty()
                if ((prefix.length >= AUTO_COMPLETION_MIN_PREFIX || pendingTrigger) && !previous.isIncomplete) {
                    requestCompletion(
                        CompletionTriggerKind.Invoked,
                        null,
                        prefix,
                        smart = previous.isVisible && continueSmartCompletion(),
                        automatic = true,
                    )
                } else {
                    updateCompletionFilter(prefix)
                }
            }

            else -> {
                dismissCompletion()
            }
        }
        val signatureHelpVisible = currentState.signatureHelpState.isVisible
        if (character in signatureHelpTriggerCharacters(languageId)) {
            requestSignatureHelp(character, isRetrigger = signatureHelpVisible)
        } else if (character == ')' && signatureHelpVisible) {
            dismissSignatureHelp()
        }
    }

    private fun continueSmartCompletion(): Boolean =
        activeSmartExpectedType != null || (currentState.languageId == LanguageId.CSHARP && smartCompletionRequested)

    private fun completionTriggerCharacters(languageId: String): Set<Char> =
        DEFAULT_COMPLETION_TRIGGERS + languageRegistry?.completionTriggerCharacters(languageId).orEmpty()

    private fun signatureHelpTriggerCharacters(languageId: String): Set<Char> =
        DEFAULT_SIGNATURE_HELP_TRIGGERS + languageRegistry?.signatureHelpTriggerCharacters(languageId).orEmpty()

    private fun requestCompletion(
        triggerKind: CompletionTriggerKind,
        triggerCharacter: Char?,
        filterTextOverride: String?,
        smart: Boolean = false,
        automatic: Boolean = false,
    ) {
        cancelCompletionRequests()
        val level = currentJavaLevel()
        if (triggerKind == CompletionTriggerKind.TriggerCharacter || completionJavaLevel != level) {
            unfilteredCompletionItems = emptyList()
        }
        completionJavaLevel = level
        suppliedJavaItems = null
        smartCompletionRequested = smart
        if (!smart) {
            activeSmartExpectedType = null
        }

        // The text field supplies an identifier prefix, which stops at dots and hyphens.
        val filterText =
            if (currentState.languageId == LanguageId.GITIGNORE) {
                val offset = positionToOffset(currentState.content, currentState.cursor.position)
                val path = gitignorePathAt(currentState.content, offset) ?: return dismissCompletion()
                if (automatic && path.prefix.isEmpty()) return dismissCompletion()
                path.prefix
            } else {
                filterTextOverride
                    ?: currentState.completionState.filterText.ifEmpty {
                        extractCurrentIdentifierPrefix()
                    }
            }

        // Typing is debounced so a burst of keystrokes costs one provider round trip;
        // an explicit request (Ctrl+Space) goes out at once.
        val debounced = automatic || triggerKind != CompletionTriggerKind.Invoked
        // Items already on screen are narrowed locally right away and stay up until the
        // provider answers. A trigger character starts a new context, so nothing carries
        // over; otherwise a popup that empties on every keystroke is unreadable.
        val previous = currentState.completionState
        val reusableSmartType =
            if (smart && (automatic || triggerKind == CompletionTriggerKind.TriggerForIncompleteCompletions)) {
                activeSmartExpectedType
            } else {
                null
            }
        val provisionalFiltered =
            if (previous.isVisible && triggerKind != CompletionTriggerKind.TriggerCharacter) {
                completionController.filterItems(unfilteredCompletionItems, filterText)
            } else {
                emptyList()
            }
        val provisionalSmart =
            reusableSmartType?.let { expected ->
                SmartCompletionFilter.apply(
                    provisionalFiltered,
                    expected,
                    prefix = filterText,
                    statistics = completionUsage,
                )
            }
        val provisional = provisionalSmart?.items ?: provisionalFiltered

        updateState {
            copy(
                completionState =
                    CompletionState(
                        // A debounced request with nothing to show yet stays hidden so a
                        // keystroke does not flash an empty popup before the delay elapses.
                        isVisible = provisional.isNotEmpty() || !debounced,
                        isLoading = provisional.isEmpty() && !debounced,
                        items = provisional,
                        isIncomplete = previous.isIncomplete && triggerKind != CompletionTriggerKind.TriggerCharacter,
                        smartTypeName = provisionalSmart?.takeIf { it.narrowed }?.expectedTypeName,
                        triggerPosition = cursor.position,
                        triggerKind = triggerKind,
                        triggerCharacter = triggerCharacter,
                        filterText = filterText,
                    ),
            )
        }

        val origin = currentState
        val csharp = origin.languageId == LanguageId.CSHARP
        completionJob =
            viewModelScope.launch {
                if (debounced) {
                    delay(COMPLETION_DEBOUNCE_MS)
                    // Raise the spinner only when there is nothing to show meanwhile.
                    updateState {
                        copy(
                            completionState =
                                completionState.copy(
                                    isVisible = true,
                                    isLoading = completionState.items.isEmpty(),
                                ),
                        )
                    }
                }
                // A fresh smart request infers the expected type alongside the provider
                // round trip; a follow-up request in the same popup reuses what was inferred.
                val (completionList, expectedType) =
                    when {
                        !smart || (csharp && csharpSmartCompletion != null) -> {
                            getCompletionItems() to null
                        }

                        reusableSmartType != null -> {
                            getCompletionItems() to reusableSmartType
                        }

                        else -> {
                            coroutineScope {
                                val completionsDeferred = async { getCompletionItems() }
                                val expectedTypeDeferred = async { inferExpectedType() }
                                completionsDeferred.await() to expectedTypeDeferred.await()
                            }
                        }
                    }
                ensureActive()
                if (csharp && !sameCompletionPosition(origin)) return@launch
                // Roslyn populates its import index after the first request. Give an
                // otherwise empty type prefix one cancellable retry on the same buffer.
                val ready =
                    if (csharp && filterText.length >= 2 && filterText.first().isUpperCase() &&
                        completionList.items.none { it.filterText.startsWith(filterText, true) }
                    ) {
                        delay(350)
                        if (!sameCompletionPosition(origin)) return@launch
                        getCompletionItems().takeIf { it.items.isNotEmpty() } ?: completionList
                    } else {
                        completionList
                    }
                ensureActive()
                if (csharp && !sameCompletionPosition(origin)) return@launch
                val completionItems = ready.items
                unfilteredCompletionItems = completionItems
                // Apply latest filter to the items (may have updated while request was in flight)
                val activeFilter = currentState.completionState.filterText
                val filteredItems =
                    if (activeFilter.isNotEmpty() || currentState.languageId == LanguageId.GITIGNORE) {
                        completionController.filterItems(completionItems, activeFilter)
                    } else {
                        // Nothing typed: every item stays available, only ranked.
                        completionController.rankItems(completionItems, activeFilter)
                    }

                // Smart mode narrows what the provider already ranked, rather than
                // sourcing separately, so the server's semantic ordering is preserved.
                val smartResult =
                    if (smart && expectedType != null) {
                        SmartCompletionFilter.apply(
                            filteredItems,
                            expectedType,
                            prefix = activeFilter,
                            statistics = completionUsage,
                        )
                    } else {
                        null
                    }
                activeSmartExpectedType =
                    if (smart && smartResult?.narrowed == true) {
                        expectedType
                    } else {
                        null
                    }
                val itemsToShow = smartResult?.items ?: filteredItems
                // A user may already be navigating the provisional matches while
                // a debounced provider request is in flight.
                val selected = if (completionSelectionMoved) currentState.completionState.selectedItem else null
                val selectedIndex =
                    if (selected == null) {
                        0
                    } else {
                        itemsToShow
                            .indexOfFirst {
                                it.label == selected.label && it.kind == selected.kind &&
                                    it.insertText == selected.insertText && it.providerId == selected.providerId &&
                                    it.containerTypeName == selected.containerTypeName
                            }.coerceAtLeast(0)
                    }

                updateState {
                    copy(
                        completionState =
                            completionState.copy(
                                items = itemsToShow,
                                // Kept so a longer prefix asks the server again instead of
                                // filtering a truncated list locally.
                                isIncomplete = ready.isIncomplete,
                                isLoading = false,
                                selectedIndex = selectedIndex,
                                isVisible = itemsToShow.isNotEmpty(),
                                smartTypeName = smartResult?.takeIf { it.narrowed }?.expectedTypeName,
                            ),
                    )
                }
                resolveSelectedCompletion()
                if (csharp && (smart || debounced) && itemsToShow.isNotEmpty()) {
                    rankCSharpCompletion(origin, itemsToShow, smart)
                }
            }
    }

    private fun sameCompletionPosition(origin: EditorState): Boolean =
        currentState.activeDocumentUri == origin.activeDocumentUri &&
            currentState.documentVersion == origin.documentVersion &&
            currentState.cursor.position == origin.cursor.position

    /** Keep the first results usable while the SDK binds the current project and unsaved buffers. */
    private suspend fun rankCSharpCompletion(
        origin: EditorState,
        items: List<CompletionItem>,
        smart: Boolean,
    ) {
        if (!smart) delay(200)
        if (!sameCompletionPosition(origin) || completionSelectionMoved) return
        val offset = positionToOffset(origin.content, origin.cursor.position)
        val result = csharpSmartCompletion?.rank(origin, offset, items) ?: return
        currentCoroutineContext().ensureActive()
        if (!sameCompletionPosition(origin) || completionSelectionMoved) return
        val popup = currentState.completionState
        if (!popup.isVisible || popup.filterText != origin.completionState.filterText) return
        // Preserve edits and documentation resolved while the compiler was running.
        val promoted = result.items.toSet()
        val ordered = if (smart) result.items else result.items + items.filterNot { it in promoted }
        val selected = popup.selectedItem
        val ranked =
            if (selected == null || selected === items.first()) {
                ordered
            } else {
                ordered.map { if (it === items.first()) selected else it }
            }
        updateState {
            copy(
                completionState =
                    popup.copy(
                        items = ranked,
                        selectedIndex = 0,
                        smartTypeName = result.expectedTypeName,
                    ),
            )
        }
        if (ranked.first() !== selected) resolveSelectedCompletion()
    }

    /**
     * Infers the type expected at the caret for smart completion, combining fast
     * syntactic inference with semantic lookups where the source alone does not say:
     * a call argument is resolved through signature help or the callee's declaration,
     * a bare assignment through hover or the target's declaration.
     */
    private suspend fun inferExpectedType(): ExpectedTypeContext {
        val state = currentState
        val content = state.content
        val position = state.cursor.position
        val offset = positionToOffset(content, position.line, position.column)
        val syntactic = ExpectedTypeInference.inferAt(content, offset)
        if (syntactic.expectedType != null) return syntactic

        val registry = languageRegistry ?: return syntactic
        val document = TextDocumentAdapter(state)

        if (syntactic.contextKind == TypeContextKind.Assignment) {
            inferAssignmentExpectedType(registry, document, content, offset)?.let { return it }
        }

        val call = ExpectedTypeInference.findCallSite(content, offset)
        if (call != null) {
            inferArgumentExpectedType(registry, document, content, position, call)?.let { return it }
        }

        return syntactic
    }

    /**
     * Resolves what a bare assignment assigns to. Servers that describe a symbol in
     * hover answer there; the embedded Kotlin server declares nothing in hover, so its
     * target is followed to the declaration line go-to-definition lands on.
     */
    private suspend fun inferAssignmentExpectedType(
        registry: LanguageRegistry,
        document: TextDocumentAdapter,
        content: String,
        offset: Int,
    ): ExpectedTypeContext? {
        val target = ExpectedTypeInference.findAssignmentTarget(content, offset) ?: return null
        val targetPosition = offsetToPosition(content, target.offset)

        val hover =
            try {
                withTimeoutOrNull(SMART_TYPE_INFERENCE_TIMEOUT_MS) {
                    registry.provideHover(document, targetPosition)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.debug { "Smart completion hover lookup failed: ${e.message}" }
                null
            }
        if (hover != null) {
            val hoverText =
                hover.contents.joinToString("\n") { entry ->
                    when (entry) {
                        is MarkedString.Code -> entry.value
                        is MarkedString.Markdown -> entry.value
                    }
                }
            val context = ExpectedTypeInference.fromHover(hoverText, target.name)
            if (context.expectedType != null) return context
        }

        val declaration = definitionsInDocument(registry, document, targetPosition).firstOrNull() ?: return null
        val declarationLine = content.lines().getOrNull(declaration.line) ?: return null
        return ExpectedTypeInference
            .fromDeclarationLine(declarationLine, target.name)
            .takeIf { it.expectedType != null }
    }

    /**
     * Where go-to-definition lands for the symbol at [position], keeping only the declarations
     * in this document: the source of another file is not at hand here.
     */
    private suspend fun definitionsInDocument(
        registry: LanguageRegistry,
        document: TextDocumentAdapter,
        position: TextPosition,
    ): List<TextPosition> {
        val definitions =
            try {
                withTimeoutOrNull(SMART_TYPE_INFERENCE_TIMEOUT_MS) {
                    registry.provideDefinition(document, position)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.debug { "Smart completion definition lookup failed: ${e.message}" }
                null
            } ?: return emptyList()

        return definitions
            .filter { it.uri == document.uri.value }
            .map { it.range.start }
            .distinct()
    }

    /**
     * Resolves the parameter a call argument is passed to. Servers with signature help name
     * it; the embedded Kotlin server has none, so the callee is followed to the declaration
     * go-to-definition lands on, and the parameter is read off that.
     */
    private suspend fun inferArgumentExpectedType(
        registry: LanguageRegistry,
        document: TextDocumentAdapter,
        content: String,
        position: TextPosition,
        call: ExpectedTypeInference.CallSite,
    ): ExpectedTypeContext? {
        parameterTypeFromSignatureHelp(registry, document, position)?.let { return it }

        val calleePosition = offsetToPosition(content, call.calleeOffset)
        val declarations =
            definitionsInDocument(registry, document, calleePosition).map { declaration ->
                positionToOffset(content, declaration)
            }
        if (declarations.isEmpty()) return null

        val context = ExpectedTypeInference.fromCalleeDeclarations(content, declarations, call)
        return context.takeIf { it.expectedType != null }
    }

    /**
     * The expected argument type as the server's signature help reports it, or null when the
     * server offers none for this call.
     */
    private suspend fun parameterTypeFromSignatureHelp(
        registry: LanguageRegistry,
        document: TextDocumentAdapter,
        position: TextPosition,
    ): ExpectedTypeContext? {
        val signatureHelp =
            try {
                withTimeoutOrNull(SMART_TYPE_INFERENCE_TIMEOUT_MS) {
                    registry.provideSignatureHelp(
                        document,
                        position,
                        SignatureHelpContext(triggerKind = SignatureHelpTriggerKind.Invoked),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.debug { "Smart completion signature-help lookup failed: ${e.message}" }
                null
            } ?: return null

        if (signatureHelp.signatures.isEmpty()) return null
        val activeIndex = signatureHelp.activeSignature.coerceIn(0, signatureHelp.signatures.lastIndex)
        val paramIndex = signatureHelp.activeParameter.coerceAtLeast(0)
        val activeSignature = signatureHelp.signatures[activeIndex]
        val activeParamLabel = activeSignature.parameters.getOrNull(paramIndex)?.label
        val alternativeLabels =
            signatureHelp.signatures
                .filterIndexed { index, _ -> index != activeIndex }
                .mapNotNull { sig -> sig.parameters.getOrNull(paramIndex)?.label }

        return ExpectedTypeInference.fromSignatureHelp(
            activeParameterLabel = activeParamLabel,
            alternativeParameterLabels = alternativeLabels,
            parameterIndex = paramIndex,
        )
    }

    /**
     * Extract the identifier prefix at the current cursor position.
     */
    private fun extractCurrentIdentifierPrefix(): String {
        val content = currentState.content
        val position = currentState.cursor.position
        val lines = content.lines()

        if (position.line >= lines.size) return ""

        val line = lines[position.line]
        if (position.column > line.length) return ""

        // Find the start of the identifier
        var start = position.column - 1
        while (start >= 0 && (line[start].isLetterOrDigit() || line[start] == '_')) {
            start--
        }

        return line.substring(start + 1, position.column)
    }

    private fun currentJavaLevel(): LanguageLevel? {
        if (currentState.languageId != LanguageId.JAVA) return null
        return currentState.activeDocumentUri?.toPath()?.let(javaLevel)
    }

    private fun completionFilter(
        state: EditorState,
        level: LanguageLevel?,
    ): ((CompletionItem) -> Boolean)? {
        if (level == null) return null
        val descriptor = state.activeTab?.name == "module-info.java"
        // A bare module keyword can also follow import in an ordinary compilation unit.
        val afterImport =
            if (level.version.toIntOrNull()?.let { JavaFeature.MODULE_IMPORTS.available(it, level.preview) } == true) {
                val end = positionToOffset(state.content, state.cursor.position)
                val start = state.content.lastIndexOf('\n', end - 1) + 1
                val prefix = state.content.substring(start, end).dropLastWhile { it.isJavaIdentifierPart() }
                prefix.trim() == "import"
            } else {
                false
            }
        return javaCompletionFilter(level, descriptor, afterImport)
    }

    private suspend fun getCompletionItems(): CompletionList {
        val registry = languageRegistry ?: return CompletionList(emptyList(), isIncomplete = false)
        val state = currentState
        val level = completionJavaLevel
        return withContext(Dispatchers.Default) {
            val document = TextDocumentAdapter(state)
            val context =
                CompletionContext(
                    triggerKind = state.completionState.triggerKind,
                    triggerCharacter = state.completionState.triggerCharacter,
                )

            registry.provideCompletions(document, state.cursor.position, context, completionFilter(state, level))
        }
    }

    private suspend fun applyCompletion(
        selected: CompletionItem,
        replaceSuffix: Boolean,
    ) {
        // The acceptance request now owns resolution, including any import edits.
        // Do not let a queued keyboard preview start a second request.
        cancelCompletionRequests()
        // Servers such as jdtls and rust-analyzer deliver import edits only on resolve.
        val resolved = resolveCompletionItem(selected) ?: selected
        val item =
            if (currentState.languageId == LanguageId.TERRAFORM ||
                currentState.languageId == LanguageId.TERRAFORM_VARS
            ) {
                val cursor = currentState.cursor.position
                preserveTerraformValue(resolved, TextDocumentAdapter(currentState).getLine(cursor.line), cursor)
            } else {
                resolved
            }
        // The build may have changed while the provider resolved the selected item.
        if (completionFilter(currentState, currentJavaLevel())?.invoke(item) == false) {
            dismissCompletion()
            return
        }
        val content = currentState.content
        val cursorPosition = currentState.cursor.position

        // Calculate offset from current cursor position
        val cursorOffset = positionToOffset(content, cursorPosition.line, cursorPosition.column)

        // Prefer the range the language server supplied. Its edit is authoritative and
        // covers spans an identifier scan cannot, such as an include path or a qualified
        // name; the local scan is only a fallback for providers that send no range.
        val serverRange = if (replaceSuffix) item.replaceRange ?: item.range else item.range
        val (replaceStart, replaceEnd) =
            serverRange?.let { range ->
                positionToOffset(content, range.start.line, range.start.column) to
                    positionToOffset(content, range.end.line, range.end.column)
            } ?: if (currentState.languageId == LanguageId.GITIGNORE && item.source == CompletionSource.FilePaths) {
                // A locally filtered match may have been produced before the latest keystroke.
                val path = gitignorePathAt(content, cursorOffset) ?: return dismissCompletion()
                var end = cursorOffset
                while (replaceSuffix && end < content.length && content[end] !in "/\r\n") end++
                if (item.insertText.endsWith('/') && content.getOrNull(end) == '/') end++
                cursorOffset - path.prefix.length to end
            } else {
                completionController.getReplacementRange(content, cursorOffset, includeSuffix = replaceSuffix)
            }

        // Get current line's indentation
        val currentLineStart = content.lastIndexOf('\n', replaceStart - 1) + 1
        val lineContent = content.substring(currentLineStart, replaceStart)
        val indentation = lineContent.takeWhile { it == ' ' || it == '\t' }

        // Get the text to insert
        val insertText = item.insertText

        // Expand snippet placeholders and apply indentation to multi-line text.
        val expanded = if (item.insertTextIsSnippet) SnippetExpander.expand(insertText) else null
        val textToInsert = applyIndentation(expanded?.text ?: insertText, indentation)

        // Build new content: before replacement + completion text + after replacement
        val newContent =
            buildString {
                append(content.substring(0, replaceStart))
                append(textToInsert)
                append(content.substring(replaceEnd))
            }

        // Move the caret first: the editor syncs its text field when the content
        // changes and reads the caret from state, so updating content first would
        // leave the caret at its pre-completion offset.
        // Snippets ask for a caret inside the inserted text (between a call's
        // parentheses); everything else lands after it.
        val caretOffset = replaceStart + (expanded?.caretOffset ?: textToInsert.length)
        moveCursorToOffset(newContent, caretOffset)
        updateContent(newContent)

        // Remember the choice, so that the item ranks higher next time.
        completionUsage.recordSelection(item.usageKey())

        // Dismiss completion popup
        dismissCompletion()

        applyCompletionImports(item, newContent)
    }

    /**
     * Adds any imports the accepted completion needs.
     *
     * Edits supplied by the language server are applied as given; otherwise the
     * auto-import provider resolves the symbol against the project. Running
     * after the insertion keeps both changes on the undo stack.
     */
    private fun applyCompletionImports(
        item: su.kidoz.jetaprog.common.completion.CompletionItem,
        contentAfterInsert: String,
    ) {
        val serverEdits = item.additionalTextEdits
        if (serverEdits.isNotEmpty()) {
            val replacements =
                serverEdits.map { edit ->
                    TextReplacement(
                        startOffset = positionToOffset(contentAfterInsert, edit.range.start),
                        endOffset = positionToOffset(contentAfterInsert, edit.range.end),
                        newText = edit.newText,
                    )
                }
            applyEditsKeepingCaret(contentAfterInsert, replacements)
            return
        }

        val provider = autoImportProvider ?: return
        val path = currentState.activeTab?.uri?.toPath() ?: return
        viewModelScope.launch {
            val edit = provider.importEditFor(path, contentAfterInsert, item.label) ?: return@launch
            // The document may have moved on while resolving; only apply to what we measured.
            if (currentState.content != contentAfterInsert) return@launch
            applyEditsKeepingCaret(contentAfterInsert, listOf(edit))
        }
    }

    /**
     * Applies [edits] and shifts the caret so it stays on the same text.
     *
     * An inserted import sits above the caret and pushes everything below it
     * down; without this the caret would keep its old offset and end up a line
     * off from where the user was typing.
     */
    private fun applyEditsKeepingCaret(
        content: String,
        edits: List<TextReplacement>,
    ) {
        val updated = applyReplacements(content, edits)
        val position = currentState.cursor.position
        val caret = positionToOffset(content, position.line, position.column)
        val shift =
            edits
                .filter { it.endOffset <= caret }
                .sumOf { it.newText.length - (it.endOffset - it.startOffset) }
        moveCursorToOffset(updated, caret + shift)
        updateContent(updated)
    }

    /**
     * Apply indentation to multi-line text.
     * The first line keeps its original form, subsequent lines get the indentation prepended.
     */
    private fun applyIndentation(
        text: String,
        indentation: String,
    ): String {
        if (!text.contains('\n') || indentation.isEmpty()) {
            return text
        }

        val lines = text.split('\n')
        return lines
            .mapIndexed { index, line ->
                if (index == 0) line else indentation + line
            }.joinToString("\n")
    }

    /**
     * Convert line/column position to character offset.
     */
    private fun positionToOffset(
        content: String,
        line: Int,
        column: Int,
    ): Int = positionToOffset(content, TextPosition(line, column))

    private fun cancelCompletionRequests() {
        completionSelectionMoved = false
        completionJob?.cancel()
        completionJob = null
        resolveJob?.cancel()
        resolveJob = null
    }

    private fun dismissCompletion() {
        cancelCompletionRequests()
        unfilteredCompletionItems = emptyList()
        completionJavaLevel = null
        suppliedJavaItems = null
        smartCompletionRequested = false
        activeSmartExpectedType = null
        updateState {
            copy(completionState = CompletionState())
        }
    }

    private fun completionMoveUp() {
        selectCompletionItem(currentState.completionState.selectedIndex - 1)
    }

    private fun completionMoveDown() {
        selectCompletionItem(currentState.completionState.selectedIndex + 1)
    }

    private fun selectCompletionItem(index: Int) {
        val popup = currentState.completionState
        if (popup.items.isEmpty()) return
        val validIndex = index.coerceIn(popup.items.indices)
        if (validIndex == popup.selectedIndex) return
        completionSelectionMoved = true
        updateState { copy(completionState = completionState.copy(selectedIndex = validIndex)) }
        resolveSelectedCompletion(afterNavigation = true)
    }

    /** Keep resolved edits and documentation in the source list for later filtering. */
    private fun resolveSelectedCompletion(afterNavigation: Boolean = false) {
        resolveJob?.cancel()
        val item = currentState.completionState.selectedItem ?: return
        if (item.resolveData == null) return
        resolveJob =
            viewModelScope.launch {
                if (afterNavigation) delay(COMPLETION_PREVIEW_DELAY_MS)
                val resolved = resolveCompletionItem(item) ?: return@launch
                ensureActive()
                val popup = currentState.completionState
                if (popup.selectedItem !== item || resolved === item) return@launch
                val visible = popup.items.toMutableList().apply { this[popup.selectedIndex] = resolved }
                if (unfilteredCompletionItems === popup.items) {
                    unfilteredCompletionItems = visible
                } else {
                    val index = unfilteredCompletionItems.indexOfFirst { it === item }
                    if (index >= 0) {
                        unfilteredCompletionItems =
                            unfilteredCompletionItems.toMutableList().apply { this[index] = resolved }
                    }
                }
                updateState { copy(completionState = completionState.copy(items = visible)) }
            }
    }

    /** [item] with its lazy parts filled in, or null when nothing was fetched in time. */
    private suspend fun resolveCompletionItem(item: CompletionItem): CompletionItem? {
        if (item.resolveData == null) return null
        val registry = languageRegistry ?: return null
        return withTimeoutOrNull(COMPLETION_RESOLVE_TIMEOUT_MS) { registry.resolveCompletion(item) }
    }

    private fun updateCompletionFilter(filterText: String) {
        if (currentState.languageId == LanguageId.GITIGNORE) {
            // Backspace can cross a directory separator, invalidating the old list.
            val popup = currentState.completionState
            if (popup.isVisible || popup.filterText.isNotEmpty()) {
                dismissCompletion()
                requestCompletion(CompletionTriggerKind.Invoked, null, null, automatic = true)
            }
            return
        }
        completionSelectionMoved = false
        val smartExpected = activeSmartExpectedType
        // The server truncated its answer, so the items it withheld can only be obtained by
        // asking again with the longer prefix - filtering locally would hide them forever.
        if (currentState.completionState.isIncomplete) {
            requestCompletion(
                CompletionTriggerKind.TriggerForIncompleteCompletions,
                null,
                filterText,
                smart = continueSmartCompletion(),
            )
            return
        }

        val filtered = completionController.filterItems(unfilteredCompletionItems, filterText)
        val smartResult =
            smartExpected?.let {
                SmartCompletionFilter.apply(filtered, it, prefix = filterText, statistics = completionUsage)
            }
        val itemsToShow = smartResult?.items ?: filtered
        updateState {
            copy(
                completionState =
                    completionState.copy(
                        filterText = filterText,
                        items = itemsToShow,
                        selectedIndex = 0,
                        smartTypeName = smartResult?.takeIf { it.narrowed }?.expectedTypeName,
                    ),
            )
        }
        resolveSelectedCompletion(afterNavigation = true)
    }

    /**
     * Moves the caret to a character offset in [content].
     */
    private fun moveCursorToOffset(
        content: String,
        offset: Int,
    ) {
        moveCursor(offsetToPosition(content, offset), synchronizeUi = true)
    }

    private fun moveCursor(
        position: TextPosition,
        synchronizeUi: Boolean = false,
        scroll: CaretScroll = CaretScroll.Keep,
    ) {
        val moved = currentState.cursor.moveTo(position)
        if (synchronizeUi) syncCursor(moved, scroll) else recordCursor(moved)
    }

    /** Records a caret without asking the text field to follow it. */
    private fun recordCursor(next: Cursor) {
        updateState { copy(cursor = next, navigationHighlight = navigationHighlight.takeIf { cursor == next }) }
        updateActiveDocumentSession { copy(cursor = currentState.cursor) }
    }

    /** Asks the text field to follow a caret; [scroll] says how the viewport receives it. */
    private fun syncCursor(
        next: Cursor,
        scroll: CaretScroll,
        highlight: NavigationHighlight? = null,
    ) {
        // A pending replacement owns the directed selection until it is resolved.
        if (currentState.activeTab?.replacementPreview != null) return
        updateState {
            copy(
                cursor = next,
                caretSyncVersion = caretSyncVersion + 1,
                caretSyncScroll = scroll,
                navigationHighlight = highlight,
            )
        }
        updateActiveDocumentSession { copy(cursor = currentState.cursor) }
    }

    private fun setCompletionItems(
        items: List<CompletionItem>,
        isIncomplete: Boolean,
    ) {
        cancelCompletionRequests()
        completionJavaLevel = currentJavaLevel()
        suppliedJavaItems = items.takeIf { currentState.languageId == LanguageId.JAVA }
        smartCompletionRequested = false
        val accept = completionFilter(currentState, completionJavaLevel)
        unfilteredCompletionItems = if (accept == null) items else items.filter(accept)
        val prefix = currentState.completionState.filterText
        val compatible =
            if (suppliedJavaItems != null && prefix.isNotEmpty()) {
                completionController.filterItems(unfilteredCompletionItems, prefix)
            } else {
                unfilteredCompletionItems
            }
        activeSmartExpectedType = null
        updateState {
            copy(
                completionState =
                    completionState.copy(
                        items = compatible,
                        isIncomplete = isIncomplete,
                        isLoading = false,
                        selectedIndex = 0,
                        isVisible = compatible.isNotEmpty(),
                    ),
            )
        }
        resolveSelectedCompletion()
    }

    // ========================================================================
    // Hover Methods
    // ========================================================================

    private fun requestHover(position: su.kidoz.jetaprog.common.text.TextPosition) {
        // Cancel any pending hover request
        hoverJob?.cancel()

        // A popup anchored to a different position is stale the moment the pointer
        // moves, so drop it rather than letting it trail the cursor.
        if (currentState.hoverState.position != position) {
            clearHoverState()
        }

        hoverJob =
            viewModelScope.launch {
                // Wait for the pointer to settle before doing anything visible. Showing a
                // "Loading..." popup up front meant every pointer move over code produced
                // one, and a moving pointer restarted it before it could ever resolve.
                delay(HOVER_DEBOUNCE_MS)

                // Only advertise loading once the request is genuinely slow; a fast reply
                // would otherwise flash a spinner for a few milliseconds.
                val loadingIndicator =
                    launch {
                        delay(HOVER_LOADING_INDICATOR_MS)
                        updateState {
                            copy(hoverState = HoverState(isLoading = true, position = position))
                        }
                    }

                val hover =
                    try {
                        languageRegistry?.provideHover(TextDocumentAdapter(currentState), position)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // A failed provider must not strand the popup on "Loading...".
                        logger.debug { "Hover request failed: ${e.message}" }
                        null
                    } finally {
                        loadingIndicator.cancel()
                    }

                val contents = diagnosticsAt(position) + hover?.contents.orEmpty()
                if (contents.isEmpty()) {
                    clearHoverState()
                } else {
                    updateState {
                        copy(
                            hoverState =
                                HoverState(
                                    isVisible = true,
                                    contents = contents,
                                    position = position,
                                    range = hover?.range,
                                    isLoading = false,
                                ),
                        )
                    }
                    emitEffect(EditorEffect.HoverLoaded(position))
                }
            }
    }

    /**
     * Diagnostic messages at the given position, rendered as hover content.
     */
    private fun diagnosticsAt(position: TextPosition): List<MarkedString> =
        currentState.diagnostics
            .filter { position in it.range }
            .map { diagnostic ->
                val label =
                    when (diagnostic.severity) {
                        DiagnosticSeverity.ERROR -> "Error"
                        DiagnosticSeverity.WARNING -> "Warning"
                        DiagnosticSeverity.INFORMATION -> "Info"
                        DiagnosticSeverity.HINT -> "Hint"
                    }
                val source = diagnostic.source?.let { " ($it)" } ?: ""
                MarkedString.Markdown("**$label**$source: ${diagnostic.message}")
            }

    private fun setHoverContent(
        contents: List<su.kidoz.jetaprog.plugins.api.language.MarkedString>,
        range: su.kidoz.jetaprog.common.text.TextRange?,
    ) {
        updateState {
            copy(
                hoverState =
                    hoverState.copy(
                        isVisible = true,
                        contents = contents,
                        range = range,
                        isLoading = false,
                    ),
            )
        }
    }

    /**
     * Resets the hover popup without touching [hoverJob], so it is safe to call from
     * inside the hover coroutine itself.
     */
    private fun clearHoverState() {
        updateState {
            copy(hoverState = HoverState())
        }
    }

    private fun dismissHover() {
        hoverJob?.cancel()
        hoverJob = null
        clearHoverState()
    }

    // ========================================================================
    // Signature Help Methods
    // ========================================================================

    private fun requestSignatureHelp(
        triggerCharacter: Char?,
        isRetrigger: Boolean,
    ) {
        // Cancel any pending signature help request
        signatureHelpJob?.cancel()

        // Show loading state
        updateState {
            copy(
                signatureHelpState =
                    SignatureHelpState(
                        isLoading = true,
                        position = cursor.position,
                    ),
            )
        }

        // Launch signature help request
        signatureHelpJob =
            viewModelScope.launch {
                val registry = languageRegistry
                if (registry != null) {
                    val document = TextDocumentAdapter(currentState)
                    val context =
                        SignatureHelpContext(
                            triggerKind =
                                when {
                                    triggerCharacter != null -> SignatureHelpTriggerKind.TriggerCharacter
                                    isRetrigger -> SignatureHelpTriggerKind.ContentChange
                                    else -> SignatureHelpTriggerKind.Invoked
                                },
                            triggerCharacter = triggerCharacter,
                            isRetrigger = isRetrigger,
                        )
                    val signatureHelp = registry.provideSignatureHelp(document, currentState.cursor.position, context)
                    if (signatureHelp != null && signatureHelp.signatures.isNotEmpty()) {
                        val signatures =
                            signatureHelp.signatures.map { sig ->
                                SignatureInfo(
                                    label = sig.label,
                                    documentation = sig.documentation,
                                    parameters =
                                        sig.parameters.map { param ->
                                            SignatureParameter(
                                                label = param.label,
                                                documentation = param.documentation,
                                            )
                                        },
                                )
                            }
                        updateState {
                            copy(
                                signatureHelpState =
                                    SignatureHelpState(
                                        isVisible = true,
                                        signatures = signatures,
                                        activeSignature = signatureHelp.activeSignature,
                                        activeParameter = signatureHelp.activeParameter,
                                        position = cursor.position,
                                        isLoading = false,
                                    ),
                            )
                        }
                        emitEffect(EditorEffect.SignatureHelpLoaded(currentState.cursor.position))
                    } else {
                        dismissSignatureHelp()
                    }
                } else {
                    dismissSignatureHelp()
                }
            }
    }

    private fun setSignatureHelp(
        signatures: List<SignatureInfo>,
        activeSignature: Int,
        activeParameter: Int,
    ) {
        updateState {
            copy(
                signatureHelpState =
                    signatureHelpState.copy(
                        isVisible = signatures.isNotEmpty(),
                        signatures = signatures,
                        activeSignature = activeSignature,
                        activeParameter = activeParameter,
                        isLoading = false,
                    ),
            )
        }
    }

    private fun updateActiveParameter(index: Int) {
        updateState {
            copy(
                signatureHelpState =
                    signatureHelpState.copy(
                        activeParameter = index.coerceAtLeast(0),
                    ),
            )
        }
    }

    private fun nextSignature() {
        updateState {
            val newIndex =
                (signatureHelpState.activeSignature + 1)
                    .coerceAtMost((signatureHelpState.signatures.size - 1).coerceAtLeast(0))
            copy(signatureHelpState = signatureHelpState.copy(activeSignature = newIndex))
        }
    }

    private fun previousSignature() {
        updateState {
            val newIndex = (signatureHelpState.activeSignature - 1).coerceAtLeast(0)
            copy(signatureHelpState = signatureHelpState.copy(activeSignature = newIndex))
        }
    }

    private fun dismissSignatureHelp() {
        signatureHelpJob?.cancel()
        signatureHelpJob = null
        updateState {
            copy(signatureHelpState = SignatureHelpState())
        }
    }

    // ========================================================================
    // Formatting Methods
    // ========================================================================

    private suspend fun startFormatting(range: TextRange? = null) {
        val uri = currentState.activeDocumentUri ?: return
        if (reviewPreview(currentState.activeTab, "formatting")) return
        val version = currentState.documentVersion
        val content = currentState.content
        val language = currentState.languageId
        val formatter = formatters.getFormatter(language)
        if (formatter == null) {
            emitEffect(EditorEffect.FormattingFailed("No formatter available for ${language.displayName}"))
            return
        }
        val filePath = uri.toPath()
        val editorConfig =
            if (filePath !=
                null
            ) {
                editorConfigResolver?.resolveForPath(filePath)
            } else {
                null
            }
        val options =
            FormattingOptions(
                tabSize = (editorConfig?.indentSize ?: editorConfig?.tabWidth ?: 4).coerceIn(1, 32),
                insertSpaces = editorConfig?.indentStyle?.lowercase() != "tab",
                trimTrailingWhitespace = editorConfig?.trimTrailingWhitespace ?: true,
                insertFinalNewline = (editorConfig?.insertFinalNewline ?: true) && range == null,
                documentUri = uri.value,
            )
        formattingJob?.cancel()
        formattingJob =
            viewModelScope.launch {
                val result =
                    withContext(Dispatchers.Default) {
                        val viaRegistry =
                            if (range == null && (language.value == "csharp" || language.value == "razor")) {
                                formatWithLanguageRegistry(content, options)
                            } else {
                                null
                            }
                        when {
                            viaRegistry != null -> FormattingResult.Success(viaRegistry, emptyList())
                            range == null -> formatter.formatDocument(content, options)
                            else -> formatter.formatRange(content, range, options)
                        }
                    }
                withIntentLock {
                    if (currentState.activeDocumentUri != uri || currentState.documentVersion != version ||
                        currentState.activeTab?.replacementPreview != null || currentState.content != content
                    ) {
                        return@withIntentLock
                    }
                    finishFormatting(result, if (range == null) "Document" else "Selection")
                }
            }
    }

    private suspend fun finishFormatting(
        result: FormattingResult,
        subject: String,
    ) {
        when (result) {
            is FormattingResult.Success -> {
                val content = currentState.content
                if (result.formattedText == content) {
                    emitEffect(EditorEffect.ShowNotification("$subject already formatted", NotificationType.INFO))
                    return
                }
                applyFormattedContent(result.formattedText)
                emitEffect(EditorEffect.FormattingApplied(content.length, result.formattedText.length))
                emitEffect(EditorEffect.ShowNotification("$subject formatted", NotificationType.SUCCESS))
            }

            is FormattingResult.Failure -> {
                emitEffect(EditorEffect.FormattingFailed(result.error))
                emitEffect(EditorEffect.ShowError("Formatting failed: ${result.error}"))
            }
        }
    }

    // ========================================================================
    // Language Detection
    // ========================================================================

    private fun initialSvgMode(name: String): SvgViewMode? =
        if (name.endsWith(".svg", ignoreCase = true)) SvgViewMode.IMAGE else null

    private fun detectLanguage(
        fileName: String,
        content: String,
    ): LanguageId = LanguageDefinitionRegistry.detect(fileName, content) ?: LanguageId.PLAIN_TEXT

    private fun languageAfterEdit(
        tab: EditorTab?,
        previous: LanguageId,
        content: String,
    ): LanguageId =
        if (tab != null && tab.isPlSource && tab.languageOverride == null) {
            detectLanguage(tab.name, content)
        } else {
            previous
        }

    private fun DocumentUri.toPath(): String? =
        if (value.startsWith("file://")) {
            value.filePath()
        } else {
            null
        }

    private fun syncDocumentOpened(
        uri: DocumentUri,
        languageId: LanguageId,
        content: String,
    ) {
        val registry = languageRegistry
        if (registry == null && pluginEditorService == null) return
        val uriValue = uri.value
        if (!uriValue.startsWith("file://")) return
        if (!lspOpenDocuments.add(uriValue)) return

        viewModelScope.launch {
            // Fire language opened trigger (may activate pending plugins)
            activationEvents?.fireLanguageOpened(languageId.value, File(uriValue.filePath()).name)

            // Activation can suspend while a tab is closed or changes language.
            if (documentSessions[uriValue]?.languageId != languageId) return@launch
            registry?.notifyDocumentOpened(uriValue, languageId.value, content)
            pluginDocument(uri, languageId, content).let { document ->
                pluginEditorService?.notifyDocumentOpened(document)
            }
        }
    }

    private fun syncDocumentChanged(
        uri: DocumentUri,
        languageId: LanguageId,
        content: String,
    ) {
        val registry = languageRegistry
        if (registry == null && pluginEditorService == null) return
        val uriValue = uri.value
        if (!uriValue.startsWith("file://")) return

        viewModelScope.launch {
            if (!lspOpenDocuments.contains(uriValue)) {
                registry?.notifyDocumentOpened(uriValue, languageId.value, content)
                lspOpenDocuments.add(uriValue)
            } else {
                registry?.notifyDocumentChanged(uriValue, languageId.value, content)
            }
            pluginEditorService?.notifyDocumentChanged {
                val change =
                    TextDocumentContentChange(
                        range = TextRange(TextPosition.Zero, offsetToPosition(content, content.length)),
                        text = content,
                    )
                TextDocumentChangeEvent(pluginDocument(uri, languageId, content), listOf(change))
            }
        }
    }

    private fun syncDocumentSaved(
        uri: DocumentUri,
        languageId: LanguageId,
        content: String?,
    ) {
        val registry = languageRegistry
        if (registry == null && pluginEditorService == null) return
        val uriValue = uri.value
        if (!uriValue.startsWith("file://")) return

        viewModelScope.launch {
            registry?.notifyDocumentSaved(uriValue, languageId.value, content)
            val savedContent = content ?: documentSessions[uriValue]?.content.orEmpty()
            pluginDocument(uri, languageId, savedContent).let { document ->
                pluginEditorService?.notifyDocumentSaved(document)
            }
        }
    }

    private fun syncTabClosed(tab: EditorTab) {
        val library = tab.library
        if (library != null) {
            if (library.languageId == "csharp") viewModelScope.launch { languageRegistry?.closeLibrary(library) }
        } else if (tab.imageRevision == null) {
            syncDocumentClosed(tab.uri, documentSessions[tab.uri.value]?.languageId ?: return)
        }
    }

    private fun syncDocumentClosed(
        uri: DocumentUri,
        languageId: LanguageId,
    ) {
        val registry = languageRegistry
        if (registry == null && pluginEditorService == null) return
        val uriValue = uri.value
        if (!uriValue.startsWith("file://")) return

        val document = pluginDocument(uri, languageId, documentSessions[uriValue]?.content.orEmpty())
        lspOpenDocuments.remove(uriValue)
        viewModelScope.launch {
            registry?.notifyDocumentClosed(uriValue, languageId.value)
            pluginEditorService?.notifyDocumentClosed(document)
        }
    }

    private fun pluginDocument(
        uri: DocumentUri,
        languageId: LanguageId,
        content: String,
    ): TextDocumentAdapter {
        val tab =
            currentState.tabs.firstOrNull { it.uri == uri }
                ?: EditorTab(uri = uri, name = uri.value.substringAfterLast('/'))
        val version = documentSessions[uri.value]?.version ?: 1
        return TextDocumentAdapter(
            EditorState(
                tabs = listOf(tab),
                activeTabIndex = 0,
                activeDocumentUri = uri,
                content = content,
                documentVersion = version,
                languageId = languageId,
            ),
        )
    }

    // ========================================================================
    // Lint Diagnostics
    // ========================================================================

    /**
     * What caused a lint pass to be requested, gating it on the matching
     * configuration flag.
     */
    private enum class LintTrigger {
        OPEN,
        TYPE,
        SAVE,
    }

    /** Rebuild rows only for the document that changed, preserving URI order in Problems. */
    private fun refreshDiagnosticsState(uri: String) {
        val document = DocumentUri(uri)
        val merged = mergedDiagnostics(uri)
        val rows = merged.map { WorkspaceDiagnostic(document, it) }
        if (rows == diagnosticRows[uri].orEmpty()) return
        if (rows.isEmpty()) diagnosticRows.remove(uri) else diagnosticRows[uri] = rows
        val workspace = diagnosticRows.values.flatten()
        updateState {
            copy(
                diagnostics = if (activeDocumentUri == document) merged else diagnostics,
                workspaceDiagnostics = workspace,
            )
        }
    }

    /**
     * Merges LSP and lint diagnostics for one document.
     *
     * Both sources always run; a diagnostic reported identically by both (same range,
     * severity, and message) is shown once.
     */
    private fun mergedDiagnostics(uri: String): List<Diagnostic> {
        val server = lspDiagnostics[uri]?.values?.flatten().orEmpty()
        val lint =
            lintDiagnostics[uri].orEmpty().filterNot { issue ->
                issue.code == "java/language-level" &&
                    server.any {
                        it.severity == DiagnosticSeverity.ERROR && it.range.overlaps(issue.range) &&
                            it.message.contains("source level", ignoreCase = true)
                    }
            }
        return (server + lint).distinctBy { Triple(it.range, it.severity, it.message) }
    }

    private fun diagnosticsFor(uri: DocumentUri): List<Diagnostic> = mergedDiagnostics(uri.value)

    /**
     * Run the lint engine against the document and surface results as diagnostics.
     *
     * Lint always runs, even when an LSP server also reports diagnostics for the
     * language; the two sources are merged and deduplicated when published.
     */
    private fun scheduleLint(
        uri: DocumentUri,
        languageId: LanguageId,
        content: String,
        trigger: LintTrigger,
    ) {
        val service = lintService ?: return
        val configuration = service.getConfiguration()
        if (!configuration.enabled) return
        val triggerEnabled =
            when (trigger) {
                LintTrigger.OPEN -> true
                LintTrigger.TYPE -> configuration.lintOnType || (defaultDotNetLintOnType && languageId in DOTNET_FILES)
                LintTrigger.SAVE -> configuration.lintOnSave
            }
        if (!triggerEnabled) return
        val path = uri.toPath() ?: return
        if (configuration.isExcluded(path)) return

        lintJobs.remove(uri)?.cancel()
        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                // Debounce while typing so analysis runs on settled content
                if (trigger == LintTrigger.TYPE) {
                    delay(configuration.lintOnTypeDelayMs)
                }
                val results =
                    withContext(Dispatchers.Default) {
                        service.lintFile(uri.value, languageId.value, content)
                    }
                if (lintJobs[uri] !== coroutineContext[Job]) return@launch
                lintJobs.remove(uri)
                val session = documentSessions[uri.value] ?: return@launch
                if (session.content != content || session.languageId != languageId) return@launch
                lintDiagnostics[uri.value] = DiagnosticConverter.toDiagnostics(results)
                refreshDiagnosticsState(uri.value)
            }
        lintJobs[uri] = job
        job.start()
    }

    /**
     * Re-runs lint for the document currently in the editor, if any.
     *
     * Used when the available rules change under an already-open document.
     */
    internal fun relintActiveDocument() {
        val uri = currentState.activeDocumentUri ?: return
        scheduleLint(uri, currentState.languageId, currentState.content, LintTrigger.OPEN)
    }

    private fun refreshJavaCompletion() {
        val popup = currentState.completionState
        if (completionJavaLevel == currentJavaLevel()) return
        val supplied = suppliedJavaItems
        if (supplied != null) {
            setCompletionItems(supplied, popup.isIncomplete)
            return
        }
        val pending = completionJob?.isActive == true
        val smart = smartCompletionRequested
        dismissCompletion()
        if (popup.isVisible || pending) {
            // A higher level can enable templates omitted entirely from the previous request.
            requestCompletion(popup.triggerKind, popup.triggerCharacter, popup.filterText, smart)
        }
    }

    /** Level changes also affect previously visited tabs and their entries in Problems. */
    internal fun refreshJavaLanguageLevel() {
        if (currentState.languageId == LanguageId.JAVA) {
            refreshJavaCompletion()
            if (pendingJavaActions.isNotEmpty()) {
                pendingJavaActions = emptyList()
                updateState { copy(quickFixState = QuickFixState()) }
            }
        }
        for (tab in currentState.tabs) {
            val session = documentSessions[tab.uri.value] ?: continue
            if (session.languageId == LanguageId.JAVA && !session.lintOnFirstActivation) {
                scheduleLint(tab.uri, session.languageId, session.content, LintTrigger.OPEN)
            }
        }
    }

    internal fun refreshDotNetDiagnostics() {
        viewModelScope.launch {
            for (tab in currentState.tabs) {
                val session = documentSessions[tab.uri.value] ?: continue
                if (session.languageId in DOTNET_FILES && !session.lintOnFirstActivation) {
                    scheduleLint(tab.uri, session.languageId, session.content, LintTrigger.OPEN)
                }
            }
        }
    }

    private fun clearDiagnostics(uri: DocumentUri) {
        lintJobs.remove(uri)?.cancel()
        lspDiagnostics.remove(uri.value)
        lintDiagnostics.remove(uri.value)
        refreshDiagnosticsState(uri.value)
    }

    private fun LanguageDiagnostic.toEditorDiagnostic(): Diagnostic =
        Diagnostic(
            range = range,
            message = message,
            severity = severity,
            source = source,
            code = code,
        )

    internal companion object {
        private val DOTNET_FILES = setOf(LanguageId.MSBUILD, LanguageId.SLN, LanguageId.SLNX, LanguageId.SLNF)

        /** Typing pause before an edit location is recorded. */
        const val EDIT_LOCATION_DEBOUNCE_MS = 800L

        /**
         * Debounce delay for hover requests in milliseconds.
         */
        const val HOVER_DEBOUNCE_MS = 400L

        /**
         * How long a settled hover request may run before a loading indicator appears.
         */
        const val HOVER_LOADING_INDICATOR_MS = 150L

        /**
         * Debounce delay for auto-triggered completion requests in milliseconds.
         * Manual invocations (Ctrl+Space) are not debounced.
         */
        const val COMPLETION_DEBOUNCE_MS = 150L

        /** Identifier length from which typing starts completion on its own. */
        const val AUTO_COMPLETION_MIN_PREFIX = 2

        /** Trigger characters every language gets, whatever its providers say. */
        val DEFAULT_COMPLETION_TRIGGERS: Set<Char> = setOf('.', ':', '@')
        val DEFAULT_SIGNATURE_HELP_TRIGGERS: Set<Char> = setOf('(', ',')

        /** Upper bound on waiting for `completionItem/resolve` before accepting an item as is. */
        const val COMPLETION_RESOLVE_TIMEOUT_MS = 1_000L

        /** Only request documentation for the row where keyboard navigation settles. */
        const val COMPLETION_PREVIEW_DELAY_MS = 75L

        /** Upper bound on semantic hover/signature-help queries used by smart completion. */
        const val SMART_TYPE_INFERENCE_TIMEOUT_MS = 300L

        /**
         * Documents larger than this (in characters) are not syntax
         * highlighted to keep editing responsive.
         */
        const val MAX_HIGHLIGHT_CONTENT_LENGTH = 1_000_000
        const val SEMANTIC_TOKENS_DEBOUNCE_MS = 150L
        val SEMANTIC_TOKEN_LANGUAGES =
            setOf(
                "csharp",
                "razor",
                "vb",
                "python",
                "kotlin",
                "java",
                "rust",
                "go",
                "javascript",
                "typescript",
                "c",
                "cpp",
            )

        private val TRAILING_WHITESPACE = Regex("[\\t ]+(?=\\r?$)", RegexOption.MULTILINE)
    }
}

/** Virtual documents keep their provider's explicit language even when titled like a script. */
internal val EditorTab.isPlSource: Boolean
    get() = name.endsWith(".pl", true) && uri.value.startsWith("file://") && library == null

/** A returned file with local work must be compared before any bulk close or discard. */
internal val EditorTab.needsRecovery: Boolean
    get() = isMissing || (diskChange != null && (isDirty || replacementPreview != null))
