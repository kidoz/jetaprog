package su.kidoz.jetaprog.plugins.just

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.DisposableCollection
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintFix
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.model.LintSummary
import su.kidoz.jetaprog.lint.provider.LintProvider
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import su.kidoz.jetaprog.plugins.api.services.CommandService
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.DiagnosticCollection
import su.kidoz.jetaprog.plugins.api.services.EditorService
import su.kidoz.jetaprog.plugins.api.services.ExecuteInTerminalOptions
import su.kidoz.jetaprog.plugins.api.services.FormattingProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.InputBoxOptions
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.api.services.LanguageService
import su.kidoz.jetaprog.plugins.api.services.LintService
import su.kidoz.jetaprog.plugins.api.services.NotificationService
import su.kidoz.jetaprog.plugins.api.services.OpenOptions
import su.kidoz.jetaprog.plugins.api.services.Progress
import su.kidoz.jetaprog.plugins.api.services.QuickPickItem
import su.kidoz.jetaprog.plugins.api.services.QuickPickOptions
import su.kidoz.jetaprog.plugins.api.services.ReferencesProvider
import su.kidoz.jetaprog.plugins.api.services.RevealType
import su.kidoz.jetaprog.plugins.api.services.SettingsAccessService
import su.kidoz.jetaprog.plugins.api.services.ShowOptions
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpProvider
import su.kidoz.jetaprog.plugins.api.services.StorageService
import su.kidoz.jetaprog.plugins.api.services.Terminal
import su.kidoz.jetaprog.plugins.api.services.TerminalOptions
import su.kidoz.jetaprog.plugins.api.services.TerminalService
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextDocumentChangeEvent
import su.kidoz.jetaprog.plugins.api.services.TextEditor
import su.kidoz.jetaprog.plugins.api.services.TextEditorEdit
import su.kidoz.jetaprog.plugins.api.services.ViewColumn
import su.kidoz.jetaprog.plugins.api.services.WorkspaceFolder
import su.kidoz.jetaprog.plugins.api.services.WorkspaceService
import su.kidoz.jetaprog.plugins.support.formatters.FormatterHost
import su.kidoz.jetaprog.plugins.support.formatters.FormatterRegistry
import kotlin.reflect.KClass

/**
 * The services the just plugin uses, over [files]: what it registers and what it asks for is kept
 * for a test to read. A service it has no use for fails the test that reaches it.
 */
internal class FakePluginContext(
    private val files: MutableMap<String, String>,
    private val directory: String,
) : PluginContext,
    WorkspaceService,
    EditorService,
    LanguageService,
    FormatterHost,
    CommandService,
    NotificationService,
    TerminalService,
    LintService {
    override val extensionPath: String = "/plugins/just"
    override val subscriptions = DisposableCollection()
    override val formatters = FormatterRegistry()
    override val workspace: WorkspaceService get() = this
    override val editor: EditorService get() = this
    override val languages: LanguageService get() = this
    override val commands: CommandService get() = this
    override val notifications: NotificationService get() = this
    override val terminal: TerminalService get() = this
    override val lint: LintService get() = this
    override val storage: StorageService get() = unused()
    override val settings: SettingsAccessService get() = unused()
    override val build: BuildModelService get() = unused()
    override val globalStoragePath: String get() = "/storage/global"
    override val workspaceStoragePath: String get() = "/storage/workspace"

    val registeredLanguages = mutableListOf<LanguageConfiguration>()
    var completion: CompletionProvider? = null
    var completionTriggers: List<Char> = emptyList()
    var hover: HoverProvider? = null
    var definition: DefinitionProvider? = null
    var references: ReferencesProvider? = null
    var formatting: FormattingProvider? = null
    val lintProviders = mutableListOf<LintProvider>()
    val handlers = mutableMapOf<String, suspend (List<Any?>) -> Any?>()

    /** The messages shown, and the answers the user gives to an input box, in order. */
    val messages = mutableListOf<String>()
    val inputs = ArrayDeque<String?>()

    /** The item a quick pick answers with, or null when it is dismissed. */
    var pick: Int? = null
    var picks: List<QuickPickItem> = emptyList()

    /** Each command run in a terminal, with the directory it ran in. */
    val executed = mutableListOf<Pair<String, String?>>()
    val opened = mutableListOf<String>()
    var active: TextEditor? = null

    /** Runs a command of the plugin as its title in the command palette does. */
    suspend fun execute(
        id: String,
        vararg args: Any?,
    ) {
        handlers.getValue(id)(args.toList()).let { /* Command result is intentionally ignored. */ }
    }

    /** Shows the file at [path] as the editor does, with [text] in place of what is on disk. */
    fun show(
        path: String,
        text: String,
    ) {
        active = FakeEditor(FakeDocument(DocumentUri.file(path), text))
    }

    override suspend fun executeCommand(
        id: String,
        vararg args: Any?,
    ): Any? = handlers.getValue(id)(args.toList())

    override fun getCommands(filterInternal: Boolean): List<String> = handlers.keys.toList()

    override fun hasCommand(id: String): Boolean = id in handlers

    override fun registerCommand(
        id: String,
        handler: suspend (List<Any?>) -> Any?,
    ): Disposable = registering({ handlers[id] = handler }, { handlers -= id })

    override suspend fun <T : QuickPickItem> showQuickPick(
        items: List<T>,
        options: QuickPickOptions,
    ): T? {
        picks = items
        return pick?.let(items::get)
    }

    override suspend fun showInputBox(options: InputBoxOptions): String? = inputs.removeFirstOrNull()

    override suspend fun showInformationMessage(
        message: String,
        vararg items: String,
    ): String? = message.also(messages::add)

    override suspend fun showWarningMessage(
        message: String,
        vararg items: String,
    ): String? = message.also(messages::add)

    override suspend fun showErrorMessage(
        message: String,
        vararg items: String,
    ): String? = message.also(messages::add)

    override fun setStatusBarMessage(
        message: String,
        hideAfterMs: Long,
    ) {
        messages += message
    }

    override suspend fun openFile(
        path: String,
        options: OpenOptions,
    ): TextEditor {
        opened += path
        return FakeEditor(FakeDocument(DocumentUri.file(path), files[path].orEmpty())).also { active = it }
    }

    override fun registerLanguage(config: LanguageConfiguration): Disposable =
        registering({ registeredLanguages += config }, { registeredLanguages -= config })

    override fun registerCompletionProvider(
        selector: DocumentSelector,
        provider: CompletionProvider,
        triggerCharacters: List<Char>,
    ): Disposable {
        completionTriggers = triggerCharacters
        return registering({ completion = provider }, { completion = null })
    }

    override fun registerHoverProvider(
        selector: DocumentSelector,
        provider: HoverProvider,
    ): Disposable = registering({ hover = provider }, { hover = null })

    override fun registerDefinitionProvider(
        selector: DocumentSelector,
        provider: DefinitionProvider,
    ): Disposable = registering({ definition = provider }, { definition = null })

    override fun registerReferencesProvider(
        selector: DocumentSelector,
        provider: ReferencesProvider,
    ): Disposable = registering({ references = provider }, { references = null })

    override fun registerDocumentFormattingProvider(
        selector: DocumentSelector,
        provider: FormattingProvider,
    ): Disposable = registering({ formatting = provider }, { formatting = null })

    override fun registerProvider(provider: LintProvider): Disposable =
        registering({ lintProviders += provider }, { lintProviders -= provider })

    override suspend fun readFile(path: String): Result<String> =
        files[path]?.let { Result.success(it) } ?: Result.failure(IllegalStateException("No file at $path"))

    override suspend fun writeFile(
        path: String,
        content: String,
    ): Result<Unit> {
        files[path] = content
        return Result.success(Unit)
    }

    override val rootPath: String get() = directory
    override val name: String get() = directory
    override val activeEditor: TextEditor? get() = active

    override suspend fun executeCommand(
        command: String,
        options: ExecuteInTerminalOptions,
    ): Terminal {
        executed += command to options.cwd
        return UnusedTerminal
    }

    /** What a registration returns: it undoes [register] when it is disposed. */
    private fun registering(
        register: () -> Unit,
        unregister: () -> Unit,
    ): Disposable {
        register()
        return Disposable(unregister)
    }

    override suspend fun getWorkspaceFolders(): List<WorkspaceFolder> = unused()

    override suspend fun findFiles(
        pattern: String,
        exclude: String?,
        maxResults: Int,
    ): List<String> = unused()

    override suspend fun listDirectory(path: String): Result<List<FileEntry>> = unused()

    override suspend fun exists(path: String): Boolean = unused()

    override suspend fun createDirectory(path: String): Result<Unit> = unused()

    override suspend fun delete(path: String): Result<Unit> = unused()

    override fun watchFiles(pattern: String): Flow<FileSystemEvent> = unused()

    override fun onDidChangeWatchedFiles(
        pattern: String,
        handler: suspend (List<FileSystemEvent>) -> Unit,
    ): Disposable = unused()

    override fun getConfigurationValue(
        section: String,
        key: String,
        type: KClass<*>,
    ): Any? = unused()

    override suspend fun updateConfiguration(
        section: String,
        key: String,
        value: Any?,
        global: Boolean,
    ): Result<Unit> = unused()

    override val visibleEditors: List<TextEditor> get() = unused()

    override val onDidChangeActiveEditor: Flow<TextEditor?> get() = unused()

    override val onDidChangeVisibleEditors: Flow<List<TextEditor>> get() = unused()

    override suspend fun openDocument(
        uri: DocumentUri,
        options: OpenOptions,
    ): TextEditor = unused()

    override suspend fun showDocument(
        document: TextDocument,
        options: ShowOptions,
    ): TextEditor = unused()

    override fun onDidChangeTextDocument(handler: suspend (TextDocumentChangeEvent) -> Unit): Disposable = unused()

    override fun onDidOpenTextDocument(handler: suspend (TextDocument) -> Unit): Disposable = unused()

    override fun onDidCloseTextDocument(handler: suspend (TextDocument) -> Unit): Disposable = unused()

    override fun onDidSaveTextDocument(handler: suspend (TextDocument) -> Unit): Disposable = unused()

    override fun registerSignatureHelpProvider(
        selector: DocumentSelector,
        provider: SignatureHelpProvider,
        triggerCharacters: List<Char>,
        retriggerCharacters: List<Char>,
    ): Disposable = unused()

    override fun registerCodeActionProvider(
        selector: DocumentSelector,
        provider: su.kidoz.jetaprog.plugins.api.services.CodeActionProvider,
    ): Disposable = unused()

    override fun createDiagnosticCollection(name: String): DiagnosticCollection = unused()

    override suspend fun startLanguageServer(config: LanguageServerConfig): LanguageClient = unused()

    override fun registerTextEditorCommand(
        id: String,
        handler: suspend (TextEditor, TextEditorEdit, List<Any?>) -> Unit,
    ): Disposable = unused()

    override suspend fun <T : QuickPickItem> showQuickPickMulti(
        items: List<T>,
        options: QuickPickOptions,
    ): List<T>? = unused()

    override suspend fun <T> withProgress(
        title: String,
        cancellable: Boolean,
        task: suspend (Progress) -> T,
    ): T = unused()

    override val activeTerminal: Terminal? get() = unused()

    override val terminals: List<Terminal> get() = unused()

    override suspend fun createTerminal(options: TerminalOptions): Terminal = unused()

    override fun onDidOpenTerminal(handler: suspend (Terminal) -> Unit): Disposable = unused()

    override fun onDidCloseTerminal(handler: suspend (Terminal) -> Unit): Disposable = unused()

    override fun onDidChangeActiveTerminal(handler: suspend (Terminal?) -> Unit): Disposable = unused()

    override suspend fun lintFile(
        uri: String,
        languageId: String,
        content: String,
    ): List<LintResult> = unused()

    override fun getResults(uri: String): List<LintResult> = unused()

    override fun getAllResults(): Map<String, List<LintResult>> = unused()

    override fun getSummary(): LintSummary = unused()

    override fun observeResults(uri: String): Flow<List<LintResult>> = unused()

    override fun observeSummary(): Flow<LintSummary> = unused()

    override suspend fun getFix(
        uri: String,
        result: LintResult,
    ): LintFix? = unused()

    override suspend fun applyFix(
        uri: String,
        fix: LintFix,
    ): String = unused()

    override fun getConfiguration(): LintConfiguration = unused()

    override fun setConfiguration(configuration: LintConfiguration) = unused()

    override fun setCategorySeverity(
        category: LintCategory,
        severity: LintSeverity,
    ) = unused()

    override fun setRuleSeverity(
        ruleId: LintRuleId,
        severity: LintSeverity,
    ) = unused()

    override fun isLinting(): Boolean = unused()

    override fun cancelLint() = unused()
}

/** A document of the just language, as the editor holds one. */
internal class FakeDocument(
    override val uri: DocumentUri,
    private val text: String,
) : TextDocument {
    private val starts = mutableListOf<Int>()

    init {
        var offset = 0
        for (line in text.split('\n')) {
            starts += offset
            offset += line.length + 1
        }
    }

    override val fileName: String = uri.value.substringAfterLast('/')
    override val languageId: LanguageId = LanguageId.JUST
    override val version: Int = 1
    override val isDirty: Boolean = false
    override val isUntitled: Boolean = false
    override val lineCount: Int = starts.size

    override fun getText(): String = text

    override fun getText(range: TextRange): String = text.substring(offsetAt(range.start), offsetAt(range.end))

    override fun getLine(lineNumber: Int): String = text.split('\n')[lineNumber]

    override fun offsetAt(position: TextPosition): Int = starts[position.line] + position.column

    override fun positionAt(offset: Int): TextPosition {
        val line = starts.indexOfLast { it <= offset }
        return TextPosition(line, offset - starts[line])
    }

    override suspend fun save(): Boolean = true
}

/** An editor that shows [document] and can do nothing else. */
internal class FakeEditor(
    override val document: TextDocument,
) : TextEditor {
    override val cursorPosition: TextPosition get() = unused()

    override val selections: List<TextRange> get() = unused()

    override val visibleRange: TextRange get() = unused()

    override val viewColumn: ViewColumn get() = unused()

    override suspend fun edit(edit: TextEditorEdit.() -> Unit): Boolean = unused()

    override suspend fun setCursorPosition(position: TextPosition) = unused()

    override suspend fun setSelection(range: TextRange) = unused()

    override suspend fun setSelections(ranges: List<TextRange>) = unused()

    override suspend fun revealRange(
        range: TextRange,
        revealType: RevealType,
    ) = unused()
}

private object UnusedTerminal : Terminal {
    override val name: String = "unused"
    override val processId: Long? = null
    override val exitStatus: Int? = null
    override val output: Flow<String> = emptyFlow()

    override suspend fun sendText(
        text: String,
        addNewLine: Boolean,
    ) = unused()

    override fun show(preserveFocus: Boolean) = unused()

    override fun hide() = unused()

    override fun dispose() = unused()
}

private fun unused(): Nothing = error("The just plugin has no use for this")
