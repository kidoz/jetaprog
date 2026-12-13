package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.vcs.DefaultGitService
import su.kidoz.jetaprog.vcs.GitBranch
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import su.kidoz.jetaprog.vcs.GitCommit
import su.kidoz.jetaprog.vcs.GitCommitDetails
import su.kidoz.jetaprog.vcs.GitCommitFile
import su.kidoz.jetaprog.vcs.GitLineChange
import su.kidoz.jetaprog.vcs.GitLocalInfo
import su.kidoz.jetaprog.vcs.GitRepoInfoReader
import su.kidoz.jetaprog.vcs.GitService
import java.io.File

/** Available layouts for changes in the Git panel. */
public enum class GitChangesViewMode {
    /** Shows every change in one flat list. */
    FLAT,

    /** Groups changes into expandable repository-relative directories. */
    DIRECTORY_TREE,
}

/** State of the Git panel. */
public data class GitState(
    /** Whether the project is a Git repository. */
    val isRepository: Boolean = true,
    /** The current branch name. */
    val branch: String? = null,
    /** The local branches. */
    val branches: List<GitBranch> = emptyList(),
    /** Commits ahead of upstream. */
    val ahead: Int = 0,
    /** Commits behind upstream. */
    val behind: Int = 0,
    /** Staged changes. */
    val staged: List<GitChange> = emptyList(),
    /** Unstaged changes. */
    val unstaged: List<GitChange> = emptyList(),
    /** The layout used to display staged and unstaged changes. */
    val changesViewMode: GitChangesViewMode = GitChangesViewMode.FLAT,
    /** The change whose diff is shown. */
    val selected: GitChange? = null,
    /** The unified diff of [selected]. */
    val diff: String = "",
    /** Whether the selected change's diff is being loaded or refreshed. */
    val isDiffLoading: Boolean = false,
    /** Whether the selected change has completed at least one diff load. */
    val isDiffLoaded: Boolean = false,
    /** Recent commit history, newest first. */
    val commitLog: List<GitCommit> = emptyList(),
    /** The commit currently selected in the Git log inspector, if any. */
    val selectedCommit: GitCommit? = null,
    /** Loaded commit message body and changed files for [selectedCommit]. */
    val commitDetails: GitCommitDetails? = null,
    /** Whether [commitDetails] is currently being loaded. */
    val isCommitDetailsLoading: Boolean = false,
    /** The historical file selected inside [selectedCommit], when previewing a commit diff. */
    val selectedCommitFile: GitCommitFile? = null,
    /** The pending commit message. */
    val commitMessage: String = "",
    /** Whether the next commit amends the previous one. */
    val amendMode: Boolean = false,
    /** Whether a git operation is in progress. */
    val isBusy: Boolean = false,
    /** The most recent error, if any. */
    val error: String? = null,
    /** Pending index operation until Git reports the refreshed status. */
    val stagingMessage: String? = null,
)

/**
 * Drives the in-IDE Git workflow: status, diff, stage/unstage and commit.
 *
 * @param processExecutor used to invoke the `git` CLI.
 * @param projectPath the repository working directory.
 * @param onError reports operation failures outside the Git tool window.
 * @param moveToTrash optional platform trash handler for safely removing untracked files;
 *   returns true when the file was moved to Trash, or false to fall back to `git clean`.
 */
public class GitViewModel(
    processExecutor: ProcessExecutor,
    private val projectPath: String,
    private val onError: (String) -> Unit = {},
    private val moveToTrash: ((String) -> Boolean)? = null,
) : Disposable {
    private val service: GitService = DefaultGitService(processExecutor, projectPath)

    /** Reads branch/HEAD state from the `.git` directory without a subprocess. */
    private val repoInfoReader = GitRepoInfoReader(projectPath)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _state = MutableStateFlow(GitState())

    private val refreshMutex = Mutex()
    private val operationMutex = Mutex()
    private var diffJob: Job? = null
    private var diffRequest = 0L
    private var commitDetailsJob: Job? = null
    private var commitDetailsRequest = 0L

    private var lastHeadSha: String? = null
    private var lastRefsKey: String = ""

    /** The observable panel state. */
    public val state: StateFlow<GitState> = _state.asStateFlow()

    private val _diffFocus = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /**
     * Emits a repository-relative path when the version-control diff should take the editor area.
     */
    public val diffFocus: SharedFlow<String> = _diffFocus.asSharedFlow()

    init {
        refresh()
    }

    /** Reloads repository status. */
    public fun refresh() {
        scope.launch { refreshStatus() }
    }

    private suspend fun refreshStatus(keepBusy: Boolean = false) =
        refreshMutex.withLock {
            // The `.git` reader doubles as the repository check: reading HEAD
            // is a couple of file reads, cheaper than `git rev-parse`.
            val localInfo = readLocalInfo()
            if (localInfo == null && !service.isRepository()) {
                _state.update { it.copy(isRepository = false) }
                clearSelection()
                return@withLock
            }
            _state.update { it.copy(error = null) }
            service
                .status()
                .onSuccess { status ->
                    _state.update {
                        it.copy(
                            isRepository = true,
                            isBusy = keepBusy,
                            branch = localInfo?.currentBranch ?: status.branch,
                            ahead = status.ahead,
                            behind = status.behind,
                            staged = status.staged,
                            unstaged = status.unstaged,
                        )
                    }
                    val selected = _state.value.selected
                    if (selected != null) {
                        val current =
                            status.changes.firstOrNull { it.path == selected.path && it.staged == selected.staged }
                                ?: status.changes.firstOrNull { it.path == selected.path }
                        if (current == null) clearSelection() else select(current)
                    }
                    refreshHistoryAndBranches(localInfo)
                }.onFailure { error -> fail(error) }
        }

    /**
     * Refreshes only when no git operation is in flight; used by the
     * file-watcher so external changes update the panel without ever
     * interleaving with a running operation (which refreshes on completion).
     */
    public fun refreshIfIdle() {
        if (!_state.value.isBusy) {
            refresh()
        }
    }

    private fun readLocalInfo(): GitLocalInfo? = runCatching { repoInfoReader.read() }.getOrNull()

    /**
     * Refreshes the commit log and branch list only when the underlying refs
     * changed: both come from the `.git` reader (no subprocess), so an
     * unchanged HEAD sha and an unchanged ref set skip the `git log` and
     * `git branch` calls entirely.
     */
    private suspend fun refreshHistoryAndBranches(localInfo: GitLocalInfo?) {
        val headSha = localInfo?.headSha
        val refsKey =
            localInfo?.branches?.joinToString(separator = ",") { "${it.name}:${it.sha}" }.orEmpty()
        val firstLoad = _state.value.commitLog.isEmpty() && _state.value.branches.isEmpty()
        val refsChanged = headSha != lastHeadSha || refsKey != lastRefsKey
        if (!firstLoad && !refsChanged) return
        if (headSha != null) lastHeadSha = headSha
        if (refsKey.isNotEmpty()) lastRefsKey = refsKey

        if (localInfo != null && localInfo.branches.isNotEmpty()) {
            _state.update { it.copy(branches = localInfo.branches) }
        } else {
            service
                .branches()
                .onSuccess { branches -> _state.update { it.copy(branches = branches) } }
        }
        service
            .log(LOG_LIMIT)
            .onSuccess { log -> _state.update { it.copy(commitLog = log) } }
    }

    /**
     * Shows the working-tree diff for [relativePath] in the version-control perspective.
     *
     * The unstaged change wins when the file is both staged and unstaged. When Git
     * has no change for the path, [GitState.error] names it and the diff stays unselected.
     */
    public fun openWorkingTreeDiff(relativePath: String) {
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        _diffFocus.tryEmit(normalized)
        scope.launch {
            service
                .status()
                .onSuccess { status ->
                    val match = matchingGitChange(status.changes, normalized)
                    _state.update {
                        it.copy(
                            isRepository = true,
                            isBusy = false,
                            branch = status.branch ?: it.branch,
                            ahead = status.ahead,
                            behind = status.behind,
                            staged = status.staged,
                            unstaged = status.unstaged,
                            error = if (match == null) "No Git diff for $normalized" else null,
                        )
                    }
                    if (match != null) select(match) else clearSelection()
                }.onFailure { error -> fail(error) }
        }
    }

    /** Selects a change and loads its diff without hiding the current preview during same-file refreshes. */
    public fun select(change: GitChange) {
        diffJob?.cancel()
        val request = ++diffRequest
        val preservePreview = _state.value.selected == change && _state.value.selectedCommitFile == null
        _state.update {
            it.copy(
                selected = change,
                selectedCommitFile = null,
                diff = if (preservePreview) it.diff else "",
                isDiffLoading = true,
                isDiffLoaded = preservePreview && it.isDiffLoaded,
                error = null,
            )
        }
        diffJob =
            scope.launch {
                service
                    .diff(change.path, change.staged)
                    .onSuccess { diff ->
                        if (request == diffRequest) {
                            _state.update { it.copy(diff = diff, isDiffLoading = false, isDiffLoaded = true) }
                        }
                    }.onFailure { error ->
                        if (request == diffRequest) {
                            _state.update { it.copy(isDiffLoading = false) }
                            fail(error)
                        }
                    }
            }
    }

    /** Selects a commit in the log and loads its full message and changed files. */
    public fun selectCommit(commit: GitCommit?) {
        commitDetailsJob?.cancel()
        val request = ++commitDetailsRequest
        val current = _state.value
        if (current.selectedCommitFile != null && current.selectedCommit?.hash != commit?.hash) {
            clearSelection()
        }
        if (commit == null) {
            _state.update {
                it.copy(
                    selectedCommit = null,
                    commitDetails = null,
                    isCommitDetailsLoading = false,
                    selectedCommitFile = null,
                )
            }
            return
        }
        val alreadyLoaded = _state.value.commitDetails?.hash == commit.hash
        _state.update {
            it.copy(
                selectedCommit = commit,
                commitDetails = if (alreadyLoaded) it.commitDetails else null,
                isCommitDetailsLoading = !alreadyLoaded,
                error = null,
            )
        }
        if (alreadyLoaded) return
        commitDetailsJob =
            scope.launch {
                service
                    .commitDetails(commit.hash)
                    .onSuccess { details ->
                        if (request == commitDetailsRequest) {
                            _state.update {
                                it.copy(commitDetails = details, isCommitDetailsLoading = false)
                            }
                        }
                    }.onFailure { error ->
                        if (request == commitDetailsRequest) {
                            _state.update { it.copy(isCommitDetailsLoading = false) }
                            fail(error)
                        }
                    }
            }
    }

    /** Loads the diff for [file] from historical commit [commit]. */
    public fun selectCommitFile(
        commit: GitCommit,
        file: GitCommitFile,
    ) {
        diffJob?.cancel()
        val request = ++diffRequest
        _state.update {
            it.copy(
                selected = null,
                selectedCommit = commit,
                selectedCommitFile = file,
                diff = "",
                isDiffLoading = true,
                isDiffLoaded = false,
                error = null,
            )
        }
        diffJob =
            scope.launch {
                service
                    .commitFileDiff(commit.hash, file.path)
                    .onSuccess { diff ->
                        if (request == diffRequest) {
                            _state.update { it.copy(diff = diff, isDiffLoading = false, isDiffLoaded = true) }
                        }
                    }.onFailure { error ->
                        if (request == diffRequest) {
                            _state.update { it.copy(isDiffLoading = false) }
                            fail(error)
                        }
                    }
            }
    }

    private fun clearSelection() {
        diffJob?.cancel()
        diffRequest++
        _state.update {
            it.copy(
                selected = null,
                selectedCommitFile = null,
                diff = "",
                isDiffLoading = false,
                isDiffLoaded = false,
            )
        }
    }

    /** Stages [change]. */
    public fun stage(change: GitChange) {
        updateIndex(listOf(change.path), staged = true)
    }

    /** Stages repository-relative [paths] (`git add`), supporting both files and directories. */
    public fun stagePaths(paths: List<String>) {
        val normalized =
            paths
                .map { it.replace('\\', '/').trim('/') }
                .filter { it.isNotEmpty() }
                .distinct()
        if (normalized.isEmpty()) return
        updateIndex(normalized, staged = true)
    }

    /**
     * Appends repository-relative [paths] (files or directories) as anchored ignore rules
     * in `.gitignore` (with a trailing `/` for directories), avoiding duplicates, and
     * refreshes repository status.
     */
    public fun addToGitignore(
        paths: List<String>,
        onUpdated: () -> Unit = {},
    ) {
        val normalizedInputs =
            paths
                .map { it.replace('\\', '/').trim() }
                .filter { it.trim('/').isNotEmpty() }
                .distinct()
        if (normalizedInputs.isEmpty()) return
        runOperation {
            val result =
                runCatching {
                    withContext(Dispatchers.IO) {
                        val entries =
                            normalizedInputs
                                .mapNotNull { gitignoreRuleFor(projectPath, it) }
                                .distinct()
                        val gitignore = File(projectPath, ".gitignore")
                        val existing = if (gitignore.exists()) gitignore.readText() else ""
                        val existingLines = existing.lineSequence().map { it.trim() }.toSet()
                        val toAppend =
                            entries.filterNot { rule ->
                                val bare = rule.trimStart('/')
                                rule in existingLines ||
                                    bare in existingLines ||
                                    rule.trimEnd('/') in existingLines
                            }
                        if (toAppend.isNotEmpty()) {
                            val prefix =
                                when {
                                    existing.isEmpty() -> ""
                                    existing.endsWith('\n') -> ""
                                    else -> "\n"
                                }
                            gitignore.appendText(prefix + toAppend.joinToString("\n") + "\n")
                        }
                    }
                }
            result
                .onSuccess {
                    onUpdated()
                    refreshStatus(keepBusy = true)
                }.onFailure { error -> fail(error) }
        }
    }

    /** Unstages [change]. */
    public fun unstage(change: GitChange) {
        updateIndex(listOf(change.path), staged = false)
    }

    /** Stages [change] if unstaged, otherwise unstages it. */
    public fun toggleStage(change: GitChange) {
        if (change.staged) unstage(change) else stage(change)
    }

    /** Stages or unstages the applicable entries in [changes] as one Git operation. */
    public fun setStaged(
        changes: List<GitChange>,
        staged: Boolean,
    ) {
        val paths =
            changes
                .asSequence()
                .filter { it.staged != staged }
                .map { it.path }
                .distinct()
                .toList()
        if (paths.isEmpty()) return
        updateIndex(paths, staged)
    }

    /** Stages all changes when [staged], otherwise unstages all staged changes. */
    public fun setAllStaged(staged: Boolean) {
        setStaged(_state.value.staged + _state.value.unstaged, staged)
    }

    /** Changes how files are grouped in the Git panel. */
    public fun setChangesViewMode(mode: GitChangesViewMode) {
        _state.update { it.copy(changesViewMode = mode) }
    }

    /**
     * Toggles amend mode; enabling pre-fills the message from HEAD so the
     * user edits the previous commit's message instead of retyping it.
     */
    public fun setAmendMode(enabled: Boolean) {
        _state.update {
            if (it.amendMode == enabled) {
                it
            } else {
                it.copy(amendMode = enabled)
            }
        }
        if (enabled) {
            scope.launch {
                service
                    .headCommitMessage()
                    .onSuccess { message -> _state.update { it.copy(commitMessage = message) } }
            }
        }
    }

    /** Updates the commit message. */
    public fun setCommitMessage(message: String) {
        _state.update { it.copy(commitMessage = message) }
    }

    /**
     * Commits the staged changes with the current message after [prepare] succeeds.
     * The operation is canceled when [prepare] returns false.
     */
    public fun commit(prepare: suspend () -> Boolean = { true }) {
        commitOperation(pushAfterCommit = false, prepare = prepare)
    }

    /**
     * Commits the staged changes after [prepare] succeeds, then pushes to the upstream.
     * The operation is canceled when [prepare] returns false.
     */
    public fun commitAndPush(prepare: suspend () -> Boolean = { true }) {
        commitOperation(pushAfterCommit = true, prepare = prepare)
    }

    private fun commitOperation(
        pushAfterCommit: Boolean,
        prepare: suspend () -> Boolean,
    ) {
        val message = _state.value.commitMessage.trim()
        val amend = _state.value.amendMode
        if (message.isEmpty() || (_state.value.staged.isEmpty() && !amend)) return
        runOperation {
            if (!prepare()) {
                fail(IllegalStateException("Commit canceled because some documents could not be saved."))
                return@runOperation
            }
            service
                .commit(message, amend)
                .onSuccess {
                    clearSelection()
                    _state.update { it.copy(commitMessage = "", amendMode = false) }
                    refreshStatus(keepBusy = true)
                    if (pushAfterCommit) {
                        service
                            .push()
                            .onSuccess { refreshStatus(keepBusy = true) }
                            .onFailure { error ->
                                fail(
                                    IllegalStateException(
                                        "Committed locally, but push failed: " + error.message,
                                        error,
                                    ),
                                )
                            }
                    }
                }.onFailure { error -> fail(error) }
        }
    }

    /** Pushes the current branch to its upstream. */
    public fun push() {
        runOperation {
            service
                .push()
                .onSuccess { refreshStatus(keepBusy = true) }
                .onFailure { error -> fail(error) }
        }
    }

    /** Updates (fast-forwards) the current branch from its upstream. */
    public fun pull() {
        runOperation {
            service
                .pull()
                .onSuccess { refreshStatus(keepBusy = true) }
                .onFailure { error -> fail(error) }
        }
    }

    /** Checks out the branch [name]. */
    public fun checkoutBranch(name: String) {
        runOperation {
            service
                .checkout(name)
                .onSuccess { refreshStatus(keepBusy = true) }
                .onFailure { error -> fail(error) }
        }
    }

    /** Creates the branch [name] and checks it out. */
    public fun createBranch(name: String) {
        val branchName = name.trim()
        if (branchName.isEmpty()) return
        runOperation {
            service
                .createBranch(branchName)
                .onSuccess { refreshStatus(keepBusy = true) }
                .onFailure { error -> fail(error) }
        }
    }

    /** Deletes the local branch [name]; fails when it is not fully merged. */
    public fun deleteBranch(name: String) {
        runOperation {
            service
                .deleteBranch(name)
                .onSuccess { refreshStatus(keepBusy = true) }
                .onFailure { error -> fail(error) }
        }
    }

    /** Renames the branch [oldName] to [newName]. */
    public fun renameBranch(
        oldName: String,
        newName: String,
    ) {
        val branchName = newName.trim()
        if (branchName.isEmpty()) return
        runOperation {
            service
                .renameBranch(oldName, branchName)
                .onSuccess { refreshStatus(keepBusy = true) }
                .onFailure { error -> fail(error) }
        }
    }

    /**
     * Reverts the working tree of [changes] to HEAD: tracked modifications are
     * checked out and untracked files are moved to Trash when supported or deleted.
     * Intended for user-confirmed rollback/delete actions.
     */
    public fun discardChanges(changes: List<GitChange>) {
        if (changes.isEmpty()) return
        runOperation {
            val pureUntracked = changes.filter { it.type == GitChangeType.UNTRACKED && !it.staged }
            val trackedOrStaged = changes.filterNot { it.type == GitChangeType.UNTRACKED && !it.staged }
            val fallbackUntracked = mutableListOf<String>()
            val trash = moveToTrash
            if (trash != null && pureUntracked.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    for (entry in pureUntracked) {
                        val fullPath = File(projectPath, entry.path).path
                        val trashed = runCatching { trash(fullPath) }.getOrDefault(false)
                        if (!trashed) fallbackUntracked += entry.path
                    }
                }
            } else {
                fallbackUntracked += pureUntracked.map { it.path }
            }
            val cliPaths = (trackedOrStaged.map { it.path } + fallbackUntracked).distinct()
            val result = if (cliPaths.isEmpty()) Result.success(Unit) else service.discard(cliPaths)
            result
                .onSuccess { refreshStatus(keepBusy = true) }
                .onFailure { error -> fail(error) }
        }
    }

    /**
     * Returns the per-line working-tree changes of [path] relative to HEAD,
     * or an empty list when unavailable (e.g. untracked file, not a repository).
     */
    public suspend fun lineChanges(path: String): List<GitLineChange> =
        service.lineStatus(path).getOrDefault(emptyList())

    private fun updateIndex(
        paths: List<String>,
        staged: Boolean,
    ) {
        val verb = if (staged) "Staging" else "Unstaging"
        val target = if (paths.size == 1) paths.single().substringAfterLast('/') else "${paths.size} paths"
        runOperation(stagingMessage = "$verb $target…") {
            val result = if (staged) service.stage(paths) else service.unstage(paths)
            result
                .onSuccess { refreshStatus(keepBusy = true) }
                .onFailure { error -> fail(error) }
        }
    }

    private fun runOperation(
        stagingMessage: String? = null,
        action: suspend () -> Unit,
    ) {
        if (!operationMutex.tryLock()) return
        _state.update { it.copy(isBusy = true, error = null, stagingMessage = stagingMessage) }
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(error)
            } finally {
                _state.update { it.copy(isBusy = false, stagingMessage = null) }
                operationMutex.unlock()
            }
        }
    }

    private fun fail(error: Throwable) {
        val message = error.message ?: "Git operation failed"
        _state.update { it.copy(isBusy = false, stagingMessage = null, error = message) }
        onError(message)
    }

    override fun dispose() {
        scope.cancel()
    }

    private companion object {
        const val LOG_LIMIT = 50
    }
}

/**
 * Repository-relative path of [absolutePath] inside [projectPath].
 *
 * The Git diff viewer addresses files this way. A path outside the project is
 * returned unchanged.
 */
internal fun repositoryRelativePath(
    projectPath: String,
    absolutePath: String,
): String {
    val root = projectPath.trimEnd('/', '\\').replace('\\', '/')
    val full = absolutePath.replace('\\', '/')
    if (!full.startsWith("$root/")) return full.trimStart('/')
    return full.removePrefix("$root/")
}

/**
 * Prefers the unstaged working-tree change when a path is both staged and unstaged.
 */
internal fun matchingGitChange(
    changes: List<GitChange>,
    relativePath: String,
): GitChange? {
    val normalized = relativePath.replace('\\', '/').trimStart('/')
    val same = changes.filter { it.path.replace('\\', '/') == normalized }
    return same.firstOrNull { !it.staged } ?: same.firstOrNull()
}

/**
 * Formats a repository-relative file or directory path into an anchored `.gitignore` entry.
 * Directories receive a trailing `/` so Git matches only the directory.
 */
internal fun gitignoreRuleFor(
    projectPath: String,
    relativePath: String,
): String? {
    val normalized = relativePath.replace('\\', '/').trim()
    val explicitDir = normalized.endsWith('/')
    val cleaned = normalized.trim('/')
    if (cleaned.isEmpty()) return null
    val isDir = explicitDir || File(projectPath, cleaned).isDirectory
    return if (isDir) "/$cleaned/" else "/$cleaned"
}
