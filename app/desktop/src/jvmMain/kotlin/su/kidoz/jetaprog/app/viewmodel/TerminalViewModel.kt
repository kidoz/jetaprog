package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import su.kidoz.jetaprog.app.TerminalLocations
import su.kidoz.jetaprog.app.remote.SSH_PROFILE
import su.kidoz.jetaprog.app.terminal.PersistentShell
import su.kidoz.jetaprog.app.terminal.PtyTerminalBackend
import su.kidoz.jetaprog.app.terminal.TerminalBackend
import su.kidoz.jetaprog.app.terminal.TerminalBackendOutput
import su.kidoz.jetaprog.app.terminal.TerminalEmulator
import su.kidoz.jetaprog.app.terminal.TerminalPlacement
import su.kidoz.jetaprog.app.terminal.TerminalScreenSnapshot
import su.kidoz.jetaprog.app.terminal.TerminalStyledLine
import su.kidoz.jetaprog.app.terminal.terminalProgram
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.TerminalOptions
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import su.kidoz.jetaprog.settings.model.TerminalTabTitle
import java.io.File

private const val DEFAULT_TERMINAL_COLUMNS = 120
private const val DEFAULT_TERMINAL_ROWS = 30
private const val MIN_TERMINAL_COLUMNS = 1
private const val MIN_TERMINAL_ROWS = 5
private const val MIN_PANEL_HEIGHT = 100
private const val MAX_PANEL_HEIGHT = 600
private const val OUTPUT_SLICE_NANOS = 2_000_000L

/**
 * Represents a single terminal tab.
 *
 * [lines] holds the raw grid rows produced by the emulator; the UI renders them
 * directly and applies the cursor overlay lazily so no per-row wrapper objects are
 * allocated on the output hot path. [revision] increments on every content change so
 * observers can detect updates cheaply without comparing the whole [lines] list.
 */
public data class TerminalTab(
    val id: Int,
    val name: String,
    val workingDirectory: String,
    val lines: List<String> = emptyList(),
    val styledLines: List<TerminalStyledLine> = emptyList(),
    val cursorLineIndex: Int = 0,
    val cursorColumn: Int = 0,
    val isCursorVisible: Boolean = true,
    val errorMessages: List<String> = emptyList(),
    val isRunning: Boolean = false,
    val exitCode: Int? = null,
    val columns: Int = DEFAULT_TERMINAL_COLUMNS,
    val rows: Int = DEFAULT_TERMINAL_ROWS,
    val applicationCursorKeys: Boolean = false,
    val bracketedPaste: Boolean = false,
    val focusReporting: Boolean = false,
    val applicationKeypad: Boolean = false,
    val terminalTitle: String? = null,
    val revision: Long = 0,
    val reportWheel: Boolean = false,
    val reportDrag: Boolean = false,
    val shellName: String? = null,
    val options: TerminalOptions = TerminalOptions(),
    val editorAppearance: AppearanceSettings? = null,
    val reportedDirectory: String? = null,
    /** Original local path or OSC 7 URI, including its authority. */
    val directorySource: String? = null,
    /** A restored tab stays idle until an explicit start or reconnect. */
    val restored: Boolean = false,
    /** Local GNU Screen session explicitly created for this tab. */
    val persistentId: String? = null,
    /** Stable identity across tab moves, renames and project restarts. */
    val navigationId: String =
        java.util.UUID
            .randomUUID()
            .toString(),
    val lastCommandExit: Int? = null,
    val cursorRow: Int = 0,
    val runningProgram: String? = null,
    val customName: String? = null,
    /** Explicit SSH sessions must not be restored as local shells. */
    val remote: Boolean = false,
    /** Image placements use the original line IDs and are hidden during filtered search. */
    val images: List<TerminalPlacement> = emptyList(),
    // Keep the header steady while a program moves the hidden cursor to repaint its output.
    internal val lastVisibleCursorRow: Int = cursorRow,
    internal val lastVisibleCursorColumn: Int = cursorColumn,
    /** Agent chosen in Run over SSH. Never derive it from terminal output or titles. */
    val sshAgent: String? = null,
) {
    internal val displayName: String
        get() {
            customName?.let { return it }
            val label = if (shellName != null && name == "Terminal $id") "${shellName.programLabel()} $id" else name
            val folder = reportedDirectory?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')
            val fallback = if (folder.isNullOrBlank()) label else "$label · $folder"
            val program = runningProgram?.programLabel()
            val title = terminalTitle?.takeIf { it.isNotBlank() }
            return when (options.tabTitle) {
                TerminalTabTitle.SHELL_AND_DIRECTORY -> {
                    fallback
                }

                TerminalTabTitle.RUNNING_PROGRAM -> {
                    program ?: fallback
                }

                TerminalTabTitle.APPLICATION_TITLE -> {
                    title ?: fallback
                }

                TerminalTabTitle.AUTOMATIC -> {
                    when {
                        title == null -> program ?: fallback
                        program == null || title.contains(program, ignoreCase = true) -> title
                        else -> "$program · $title"
                    }
                }
            }
        }
}

private fun String.programLabel(): String =
    when (lowercase()) {
        "powershell.exe" -> "PowerShell"
        "pwsh.exe" -> "PowerShell 7"
        "cmd.exe" -> "Command Prompt"
        else -> (if (endsWith(".exe", ignoreCase = true)) dropLast(4) else this).replaceFirstChar(Char::uppercase)
    }

/**
 * State for the terminal panel.
 */
public data class TerminalState(
    val tabs: List<TerminalTab> = emptyList(),
    val activeTabIndex: Int = -1,
    val isVisible: Boolean = false,
    val searchQuery: String = "",
    val isSearchVisible: Boolean = false,
    val panelHeight: Int = 250,
) {
    public val activeTab: TerminalTab?
        get() = if (activeTabIndex in tabs.indices) tabs[activeTabIndex] else null

    /**
     * Visible grid lines for the active tab, filtered by [searchQuery] when a search is active.
     */
    public val filteredLines: List<String>
        get() {
            val tab = activeTab ?: return emptyList()
            return if (searchQuery.isEmpty()) {
                tab.lines
            } else {
                tab.lines.filter { it.contains(searchQuery, ignoreCase = true) }
            }
        }

    /** Terminal diagnostics follow the same output filter as grid rows. */
    internal val filteredErrors: List<String>
        get() {
            val messages = activeTab?.errorMessages.orEmpty()
            if (searchQuery.isEmpty()) return messages
            return messages.filter { it.contains(searchQuery, ignoreCase = true) }
        }

    /**
     * Styled grid rows filtered with the same rules as [filteredLines].
     */
    public val filteredStyledLines: List<TerminalStyledLine>
        get() {
            val tab = activeTab ?: return emptyList()
            return if (searchQuery.isEmpty()) {
                tab.styledLines
            } else {
                tab.styledLines.filter { it.plainText.contains(searchQuery, ignoreCase = true) }
            }
        }
}

/**
 * Intents for terminal actions.
 */
public sealed interface TerminalIntent {
    /** Open the first shell on explicit request, keeping any existing tabs. */
    public data object EnsureTerminal : TerminalIntent

    /** Start a shell that remains available after project and IDE shutdown. */
    public data object CreatePersistent : TerminalIntent

    /** Connect a persistent tab or start a fresh system shell for a regular restored tab. */
    public data class StartRestored(
        val id: Int,
    ) : TerminalIntent

    /** Track the embedded panel without starting or stopping a shell. */
    public data class SetVisibility(
        /** Whether the terminal panel is currently displayed. */
        val visible: Boolean,
    ) : TerminalIntent

    public data class CreateTerminal(
        val name: String = "Terminal",
        val workingDirectory: String? = null,
        val profile: TerminalProfile? = null,
        /** Agent label for an explicit remote CLI launch. */
        val sshAgent: String? = null,
    ) : TerminalIntent

    public data class CloseTerminal(
        val tabId: Int,
    ) : TerminalIntent

    /** Reorder tabs by stable IDs without replacing their processes or changing focus. */
    public data class MoveTab(
        val source: Int,
        val target: Int,
    ) : TerminalIntent

    public data class SwitchTerminal(
        val tabIndex: Int,
    ) : TerminalIntent

    public data class RenameTerminal(
        val tabId: Int,
        val newName: String,
    ) : TerminalIntent

    public data class SendInput(
        val text: String,
    ) : TerminalIntent

    public data class SendMouseInput(
        val tabId: Int,
        val text: String,
    ) : TerminalIntent

    public data object ClearOutput : TerminalIntent

    public data object ToggleVisibility : TerminalIntent

    public data object KillProcess : TerminalIntent

    // Search
    public data object ToggleSearch : TerminalIntent

    public data class SetSearchQuery(
        val query: String,
    ) : TerminalIntent

    // Resize
    public data class ResizePanel(
        val height: Int,
    ) : TerminalIntent

    public data class ResizeTerminal(
        val columns: Int,
        val rows: Int,
    ) : TerminalIntent
}

/**
 * ViewModel for the terminal panel.
 *
 * @param defaultWorkingDirectory The default working directory for new terminals.
 * @param backendFactory Creates terminal backends.
 */
public class TerminalViewModel(
    private val defaultWorkingDirectory: String = System.getProperty("user.dir"),
    private val backendFactory: ((String) -> Result<TerminalBackend>)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val settings: () -> TerminalSettings = { TerminalSettings() },
    private val editorAppearance: () -> AppearanceSettings = { AppearanceSettings.DEFAULT },
) : Disposable {
    private var nextTabId = 1
    private var disposed = false
    private val terminalBackends = mutableMapOf<Int, TerminalBackend>()
    private val inputQueues = mutableMapOf<Int, Channel<String>>()
    private val backendJobs = mutableMapOf<Int, Job>()
    private val terminalEmulators = mutableMapOf<Int, TerminalEmulator>()

    private val _state = MutableStateFlow(TerminalState())
    public val state: StateFlow<TerminalState> = _state.asStateFlow()

    internal fun terminalSettings(): TerminalSettings = settings()

    private val viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    public fun dispatch(intent: TerminalIntent) {
        viewModelScope.launch {
            handleIntent(intent)
        }
    }

    private suspend fun handleIntent(intent: TerminalIntent) {
        when (intent) {
            TerminalIntent.EnsureTerminal -> ensureTerminal()
            TerminalIntent.CreatePersistent -> createPersistent()
            is TerminalIntent.StartRestored -> startRestored(intent.id)
            is TerminalIntent.SetVisibility -> _state.update { it.copy(isVisible = intent.visible) }
            is TerminalIntent.CreateTerminal -> createTerminal(intent)
            is TerminalIntent.CloseTerminal -> closeTerminal(intent.tabId)
            is TerminalIntent.MoveTab -> moveTab(intent)
            is TerminalIntent.SwitchTerminal -> switchTerminal(intent.tabIndex)
            is TerminalIntent.RenameTerminal -> renameTerminal(intent.tabId, intent.newName)
            is TerminalIntent.SendInput -> _state.value.activeTab?.let { inputQueues[it.id]?.trySend(intent.text) }
            is TerminalIntent.SendMouseInput -> sendMouseInput(intent)
            is TerminalIntent.ClearOutput -> clearOutput()
            is TerminalIntent.ToggleVisibility -> toggleVisibility()
            is TerminalIntent.KillProcess -> killCurrentProcess()
            is TerminalIntent.ToggleSearch -> toggleSearch()
            is TerminalIntent.SetSearchQuery -> setSearchQuery(intent.query)
            is TerminalIntent.ResizePanel -> resizePanel(intent.height)
            is TerminalIntent.ResizeTerminal -> resizeTerminal(intent.columns, intent.rows)
        }
    }

    private suspend fun createPersistent() {
        val intent =
            TerminalIntent.CreateTerminal(
                workingDirectory = defaultWorkingDirectory,
                profile = TerminalProfile(),
            )
        createTerminal(intent, persistentId = PersistentShell.newId())
    }

    private suspend fun startRestored(id: Int) {
        val tab = _state.value.tabs.firstOrNull { it.id == id && it.restored } ?: return
        val directory =
            withContext(ioDispatcher) {
                tab.workingDirectory.takeIf { File(it).isDirectory } ?: defaultWorkingDirectory
            }
        if (_state.value.tabs.none { it.id == tab.id && it.restored } || disposed) return
        val fresh = TerminalIntent.CreateTerminal(workingDirectory = directory, profile = TerminalProfile())
        createTerminal(fresh, tab)
    }

    private fun sendMouseInput(intent: TerminalIntent.SendMouseInput) {
        // A cancelled drag can finish after a tab switch or after the CLI has returned to the shell.
        val tab = _state.value.tabs.firstOrNull { it.id == intent.tabId } ?: return
        if (tab.isRunning && tab.reportWheel) inputQueues[tab.id]?.trySend(intent.text)
    }

    private suspend fun ensureTerminal() {
        if (_state.value.tabs.isEmpty()) createTerminal(TerminalIntent.CreateTerminal())
    }

    internal fun restore(locations: TerminalLocations) {
        if (_state.value.tabs.isNotEmpty() || locations.tabs.isEmpty()) return
        val tabs =
            locations.tabs.map { location ->
                val id = nextTabId++
                TerminalTab(
                    id,
                    if (location.persistentId == null) "Terminal $id" else "Persistent $id",
                    location.directory,
                    customName = location.label,
                    restored = true,
                    persistentId = location.persistentId,
                    navigationId = location.navigationId,
                )
            }
        _state.value = TerminalState(tabs, locations.active.coerceIn(tabs.indices))
    }

    private suspend fun createTerminal(
        intent: TerminalIntent.CreateTerminal,
        previous: TerminalTab? = null,
        persistentId: String? = previous?.persistentId,
    ) {
        val id = previous?.id ?: nextTabId++
        val preferences = settings()
        val profile = intent.profile ?: preferences.defaultProfile()
        val cwd = intent.workingDirectory ?: profile.workingDirectory(defaultWorkingDirectory)
        val emulator =
            TerminalEmulator(
                columns = DEFAULT_TERMINAL_COLUMNS,
                rows = DEFAULT_TERMINAL_ROWS,
                maxScrollbackLines = preferences.options.scrollbackLines.coerceIn(0, 100_000),
            )
        terminalEmulators[id] = emulator
        // Accept keystrokes as soon as the tab is visible, even while the PTY is opening.
        inputQueues[id] = Channel(Channel.UNLIMITED)
        val name =
            if (intent.name == "Terminal" && profile.id != TerminalProfile.AUTOMATIC) profile.name else intent.name
        val tab =
            TerminalTab(
                id = id,
                name = if (persistentId == null) "$name $id" else "Persistent $id",
                persistentId = persistentId,
                navigationId =
                    previous?.navigationId ?: java.util.UUID
                        .randomUUID()
                        .toString(),
                remote = profile.id == SSH_PROFILE,
                sshAgent = intent.sshAgent.takeIf { profile.id == SSH_PROFILE },
                customName = previous?.customName ?: "$name $id".takeIf { intent.name != "Terminal" },
                workingDirectory = cwd,
                options = preferences.options,
                editorAppearance = if (preferences.options.useEditorFont) editorAppearance() else null,
                isRunning = true,
            ).applySnapshot(emulator.snapshot())

        _state.update { state ->
            val newTabs =
                if (previous == null) {
                    state.tabs + tab
                } else {
                    state.tabs.map { if (it.id == id) tab else it }
                }
            state.copy(
                tabs = newTabs,
                activeTabIndex = if (previous == null) newTabs.lastIndex else state.activeTabIndex,
                isVisible = true,
            )
        }

        startTerminalBackend(id, cwd, profile, preferences, persistentId, previous == null)
    }

    private fun TerminalProfile.workingDirectory(root: String): String {
        val path = directory.trim()
        return when {
            path.isBlank() -> root
            path == "~" -> System.getProperty("user.home")
            path.startsWith("~/") || path.startsWith("~\\") -> File(System.getProperty("user.home"), path.drop(2)).path
            else -> File(root).resolve(path).normalize().path
        }
    }

    private suspend fun endPersistent(tabId: Int): Boolean {
        val session =
            _state.value.tabs
                .firstOrNull { it.id == tabId }
                ?.persistentId ?: return true
        val stopped = withContext(ioDispatcher) { runCatching { PersistentShell.end(session) }.getOrDefault(false) }
        if (stopped) {
            updateTab(tabId) { it.copy(persistentId = null) }
        } else {
            appendError(tabId, "Could not end the persistent shell. Check GNU Screen.")
        }
        return stopped
    }

    private suspend fun closeTerminal(tabId: Int) {
        if (PersistentShell.available && !endPersistent(tabId)) return
        inputQueues.remove(tabId)?.cancel()
        terminalEmulators.remove(tabId)
        val backend = terminalBackends.remove(tabId)
        val backendJob = backendJobs.remove(tabId)
        backendJob?.cancel()
        backend?.dispose()

        _state.update { state ->
            val tabIndex = state.tabs.indexOfFirst { it.id == tabId }
            if (tabIndex < 0) return@update state

            val activeTabId = state.activeTab?.id
            val newTabs = state.tabs.filterNot { it.id == tabId }
            val newActiveIndex =
                when {
                    newTabs.isEmpty() -> -1
                    activeTabId != tabId -> newTabs.indexOfFirst { it.id == activeTabId }
                    tabIndex >= newTabs.size -> newTabs.size - 1
                    else -> tabIndex
                }

            state.copy(
                tabs = newTabs,
                activeTabIndex = newActiveIndex,
                isSearchVisible = newTabs.isNotEmpty() && state.isSearchVisible,
                searchQuery = if (newTabs.isEmpty()) "" else state.searchQuery,
            )
        }
    }

    private fun moveTab(intent: TerminalIntent.MoveTab) {
        _state.update { state ->
            val from = state.tabs.indexOfFirst { it.id == intent.source }
            val to = state.tabs.indexOfFirst { it.id == intent.target }
            if (from < 0 || to < 0 || from == to) return@update state
            val tabs = state.tabs.toMutableList().apply { add(to, removeAt(from)) }
            state.copy(tabs = tabs, activeTabIndex = tabs.indexOfFirst { it.id == state.activeTab?.id })
        }
    }

    private fun switchTerminal(tabIndex: Int) {
        if (tabIndex !in _state.value.tabs.indices) return
        _state.update { it.copy(activeTabIndex = tabIndex) }
    }

    private fun renameTerminal(
        tabId: Int,
        newName: String,
    ) {
        updateTab(tabId) { it.copy(customName = newName.trim().ifEmpty { null }) }
    }

    private suspend fun startTerminalBackend(
        tabId: Int,
        workingDirectory: String,
        profile: TerminalProfile,
        preferences: TerminalSettings,
        persistentId: String?,
        create: Boolean,
    ) {
        // Protect the return to Main too, so shutdown cannot discard a newly started backend
        // before the disposal check below takes ownership of it.
        val backendResult =
            withContext(NonCancellable) {
                withContext(ioDispatcher) backend@{
                    if (persistentId != null) {
                        return@backend PersistentShell.attach(persistentId, workingDirectory, create)
                    }
                    backendFactory?.invoke(workingDirectory)
                        ?: PtyTerminalBackend.start(
                            workingDirectory,
                            profile = profile,
                            useConPty = preferences.useConPty,
                            shellIntegration = preferences.options.shellIntegration,
                            avoidDaemons = preferences.options.avoidDaemons,
                        )
                }
            }
        val input = inputQueues[tabId]
        if (input == null) {
            backendResult.getOrNull()?.dispose()
            if (persistentId != null && create && !disposed) {
                withContext(ioDispatcher) { runCatching { PersistentShell.end(persistentId) } }
            }
            return
        }
        if (backendResult.isFailure) {
            inputQueues.remove(tabId)?.cancel()
            appendError(
                tabId = tabId,
                message = "Failed to start terminal: ${backendResult.exceptionOrNull()?.message}",
            )
            val expired = backendResult.exceptionOrNull() is PersistentShell.Ended
            updateTab(tabId) {
                it.copy(
                    isRunning = false,
                    restored = persistentId != null,
                    persistentId = persistentId.takeUnless { expired },
                )
            }
            return
        }

        val backend = backendResult.getOrThrow()
        terminalBackends[tabId] = backend
        updateTab(tabId) { it.copy(shellName = backend.shellName) }
        _state.value.tabs.firstOrNull { it.id == tabId }?.let { tab ->
            backend.resize(tab.columns, tab.rows)
        }

        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val shellPid =
                    backend.shellPid.takeUnless { preferences.options.tabTitle == TerminalTabTitle.SHELL_AND_DIRECTORY }
                var monitor: Job? = null
                // One writer per tab serializes user input and terminal protocol replies across IO suspensions.
                val writer =
                    launch {
                        for (text in input) {
                            if (!backend.isAlive) break
                            if (shellPid != null && ('\r' in text || '\n' in text) && monitor?.isActive != true) {
                                monitor = launch { trackProgram(tabId, shellPid) }
                            }
                            writeToBackend(tabId, backend, text.encodeToByteArray())
                        }
                    }
                try {
                    var sliceStart = System.nanoTime()
                    val exit =
                        backend.output.firstOrNull { output ->
                            when (output) {
                                is TerminalBackendOutput.Text -> {
                                    if (applyTerminalOutput(tabId, output.value)) monitor?.cancel()
                                }

                                is TerminalBackendOutput.Error -> {
                                    appendError(tabId, output.message)
                                }

                                is TerminalBackendOutput.Exited -> {
                                    return@firstOrNull true
                                }
                            }
                            // A continuously full channel never suspends the collector. Give input
                            // and painting in every window a turn on the shared UI thread.
                            if (System.nanoTime() - sliceStart >= OUTPUT_SLICE_NANOS) {
                                yield()
                                sliceStart = System.nanoTime()
                            }
                            false
                        }
                    if (exit is TerminalBackendOutput.Exited) {
                        val ended =
                            persistentId != null &&
                                withContext(ioDispatcher) {
                                    runCatching { !PersistentShell.exists(persistentId) }.getOrDefault(false)
                                }
                        updateTab(tabId) {
                            it.copy(
                                isRunning = false,
                                exitCode = exit.exitCode,
                                persistentId = it.persistentId.takeUnless { ended },
                            )
                        }
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    if (terminalBackends[tabId] === backend) {
                        appendError(tabId, "Terminal output failed: ${error.message ?: error.javaClass.simpleName}")
                    }
                } finally {
                    writer.cancel()
                    inputQueues.remove(tabId)?.cancel()
                    if (terminalBackends.remove(tabId) != null) {
                        backendJobs.remove(tabId)
                        terminalEmulators[tabId]?.clearTitle()
                        updateTab(tabId) {
                            it.copy(
                                isRunning = false,
                                runningProgram = null,
                                terminalTitle = null,
                                restored = persistentId != null,
                            )
                        }
                        backend.dispose()
                    }
                }
            }
        backendJobs[tabId] = job
        job.start()
    }

    private suspend fun trackProgram(
        tabId: Int,
        shellPid: Long,
    ) {
        terminalProgram(shellPid).collect { program ->
            if (program == null) terminalEmulators[tabId]?.clearTitle()
            updateTab(tabId) { tab ->
                tab.copy(runningProgram = program, terminalTitle = tab.terminalTitle.takeIf { program != null })
            }
        }
    }

    private fun clearOutput() {
        val activeTab = _state.value.activeTab ?: return
        val snapshot = terminalEmulators[activeTab.id]?.clear() ?: return
        updateTab(activeTab.id) { tab -> tab.copy(errorMessages = emptyList()).applySnapshot(snapshot) }
    }

    private fun toggleVisibility() {
        _state.update { it.copy(isVisible = !it.isVisible) }
    }

    private suspend fun killCurrentProcess() {
        val activeTab = _state.value.activeTab ?: return
        if (!endPersistent(activeTab.id)) return
        val backend = terminalBackends[activeTab.id]

        inputQueues.remove(activeTab.id)?.cancel()
        updateTab(activeTab.id) { it.copy(isRunning = false) }
        backend?.kill()
    }

    private fun toggleSearch() {
        _state.update {
            it.copy(
                isSearchVisible = !it.isSearchVisible,
                searchQuery = if (it.isSearchVisible) "" else it.searchQuery,
            )
        }
    }

    private fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    private fun resizePanel(height: Int) {
        // The panel only owns its height; the grid is resized from the measured viewport
        // (ResizeTerminal) so there is a single authoritative sizing path.
        _state.update { it.copy(panelHeight = height.coerceIn(MIN_PANEL_HEIGHT, MAX_PANEL_HEIGHT)) }
    }

    private fun resizeTerminal(
        columns: Int,
        rows: Int,
    ) {
        val activeTab = _state.value.activeTab ?: return
        val safeColumns = columns.coerceAtLeast(MIN_TERMINAL_COLUMNS)
        val safeRows = rows.coerceAtLeast(MIN_TERMINAL_ROWS)
        if (activeTab.columns == safeColumns && activeTab.rows == safeRows) return

        terminalBackends[activeTab.id]?.resize(safeColumns, safeRows)
        val snapshot = terminalEmulators[activeTab.id]?.resize(safeColumns, safeRows)
        updateTab(activeTab.id) { tab ->
            val resized = tab.copy(columns = safeColumns, rows = safeRows)
            if (snapshot != null) resized.applySnapshot(snapshot) else resized
        }
    }

    private fun applyTerminalOutput(
        tabId: Int,
        text: String,
    ): Boolean {
        val emulator = terminalEmulators[tabId] ?: return false
        val previousPrompt = emulator.promptRevision
        val snapshot = emulator.accept(text)
        val atPrompt = previousPrompt != emulator.promptRevision
        updateTab(tabId) { tab ->
            val next = tab.applySnapshot(snapshot)
            if (atPrompt) next.copy(runningProgram = null) else next
        }
        emulator.drainResponses().forEach { response -> inputQueues[tabId]?.trySend(response) }
        return atPrompt
    }

    private suspend fun writeToBackend(
        tabId: Int,
        backend: TerminalBackend,
        bytes: ByteArray,
    ) {
        try {
            backend.write(bytes)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            appendError(tabId, "Terminal write failed: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun appendError(
        tabId: Int,
        message: String,
    ) {
        updateTab(tabId) { tab ->
            tab.copy(
                errorMessages = tab.errorMessages + message,
                revision = tab.revision + 1,
            )
        }
    }

    private fun TerminalTab.applySnapshot(snapshot: TerminalScreenSnapshot): TerminalTab =
        copy(
            lines = snapshot.lines,
            styledLines = snapshot.styledLines,
            images = snapshot.images,
            cursorLineIndex = snapshot.cursorLineIndex,
            cursorRow = snapshot.cursorRow,
            cursorColumn = snapshot.cursorColumn,
            isCursorVisible = snapshot.isCursorVisible,
            lastVisibleCursorRow = if (snapshot.isCursorVisible) snapshot.cursorRow else lastVisibleCursorRow,
            lastVisibleCursorColumn = if (snapshot.isCursorVisible) snapshot.cursorColumn else lastVisibleCursorColumn,
            applicationCursorKeys = snapshot.inputMode.applicationCursorKeys,
            bracketedPaste = snapshot.inputMode.bracketedPaste,
            focusReporting = snapshot.inputMode.focusReporting,
            reportWheel = snapshot.inputMode.reportWheel,
            reportDrag = snapshot.inputMode.reportDrag,
            applicationKeypad = snapshot.inputMode.applicationKeypad,
            terminalTitle = snapshot.title?.takeUnless { it.isCommandPromptTitle() },
            reportedDirectory = snapshot.directory.takeIf { options.shellIntegration },
            directorySource = snapshot.directorySource.takeIf { options.shellIntegration },
            lastCommandExit = snapshot.lastCommandExit.takeIf { options.shellIntegration },
            revision = revision + 1,
        )

    // cmd.exe publishes its own path followed by the entire command line, including arguments.
    private fun String.isCommandPromptTitle(): Boolean {
        val prefix = substringBefore(" - ").substringAfterLast('\\')
        return prefix.equals("cmd.exe", ignoreCase = true) || prefix.equals("Command Prompt", ignoreCase = true)
    }

    private fun updateTab(
        tabId: Int,
        update: (TerminalTab) -> TerminalTab,
    ) {
        _state.update { state ->
            state.copy(
                tabs =
                    state.tabs.map { tab ->
                        if (tab.id == tabId) update(tab) else tab
                    },
            )
        }
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        val backends = terminalBackends.values.toList()
        val jobs = backendJobs.values.toList()
        terminalBackends.clear()
        inputQueues.values.forEach { it.cancel() }
        inputQueues.clear()
        backendJobs.clear()
        terminalEmulators.clear()
        jobs.forEach { it.cancel() }
        backends.forEach { it.dispose() }
        viewModelScope.cancel()
    }
}
