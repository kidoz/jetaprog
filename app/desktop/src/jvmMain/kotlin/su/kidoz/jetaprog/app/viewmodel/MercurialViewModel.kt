package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.vcs.MercurialService
import su.kidoz.jetaprog.vcs.VcsBranch
import su.kidoz.jetaprog.vcs.VcsChange
import su.kidoz.jetaprog.vcs.VcsRevision
import su.kidoz.jetaprog.vcs.VcsRevisionFile
import su.kidoz.jetaprog.vcs.VcsSystem

private const val PAGE_SIZE = 250

internal class MercurialViewModel(
    private val service: MercurialService,
) : VcsReviewModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutable = MutableStateFlow(VcsState(system = VcsSystem.MERCURIAL, repositoryChecked = true))
    override val state = mutable.asStateFlow()
    private var reading: Job? = null
    private var preview: Job? = null
    private var details: Job? = null
    private var limit = PAGE_SIZE

    override fun refresh() {
        read(state.value.historyBranch, limit, refresh = true)
    }

    override fun showHistory(branch: VcsBranch?) {
        selectCommit(null)
        read(branch, PAGE_SIZE)
    }

    override fun loadMoreHistory() {
        read(state.value.historyBranch, limit + PAGE_SIZE)
    }

    override suspend fun historyPage(
        branch: VcsBranch?,
        offset: Int,
        limit: Int,
    ): Result<List<VcsRevision>> = service.history(limit, branch, offset)

    private fun read(
        branch: VcsBranch?,
        count: Int,
        refresh: Boolean = false,
    ) {
        reading?.cancel()
        mutable.update { it.copy(isBusy = true, error = null) }
        reading =
            scope.launch {
                if (refresh) {
                    val status = service.status().getOrElse { return@launch failed(it) }
                    val branches = service.scopes().getOrElse { return@launch failed(it) }
                    mutable.update { it.copy(branch = status.branch, unstaged = status.changes, branches = branches) }
                    state.value.selected?.let { selected ->
                        val change = status.changes.firstOrNull { it.path == selected.path }
                        if (change == null) clearDiff() else select(change)
                    }
                }
                val target = state.value.branches.find { it.fullRef == branch?.fullRef }
                val revisions = service.history(count + 1, target).getOrElse { return@launch failed(it) }
                limit = count
                mutable.update {
                    it.copy(
                        isBusy = false,
                        historyBranch = target,
                        commitLog = revisions.take(count),
                        hasMoreHistory = revisions.size > count,
                    )
                }
            }
    }

    private fun failed(error: Throwable) {
        mutable.update { it.copy(error = error.message ?: "Mercurial operation failed", isBusy = false) }
    }

    override fun select(change: VcsChange) {
        mutable.update { it.copy(selected = change, selectedCommitFile = null) }
        preview { service.diff(change.path, staged = false) }
    }

    override fun selectCommit(commit: VcsRevision?) {
        details?.cancel()
        if (state.value.selectedCommitFile != null) clearDiff()
        mutable.update {
            it.copy(
                selectedCommit = commit,
                commitDetails = null,
                isCommitDetailsLoading = commit != null,
            )
        }
        if (commit != null) {
            details =
                scope.launch {
                    val result = service.commitDetails(commit.hash)
                    mutable.update {
                        it.copy(
                            commitDetails = result.getOrNull(),
                            isCommitDetailsLoading = false,
                            error = result.exceptionOrNull()?.message,
                        )
                    }
                }
        }
    }

    override fun selectCommitFile(
        commit: VcsRevision,
        file: VcsRevisionFile,
    ) {
        mutable.update { it.copy(selected = null, selectedCommit = commit, selectedCommitFile = file) }
        preview { service.commitFileDiff(commit.hash, file.path) }
    }

    private fun preview(load: suspend () -> Result<String>) {
        preview?.cancel()
        mutable.update { it.copy(diff = "", isDiffLoading = true, isDiffLoaded = false) }
        preview =
            scope.launch {
                val result = load()
                mutable.update {
                    it.copy(
                        diff = result.getOrDefault(""),
                        isDiffLoading = false,
                        isDiffLoaded = result.isSuccess,
                        error = result.exceptionOrNull()?.message,
                    )
                }
            }
    }

    override fun clearDiff() {
        preview?.cancel()
        mutable.update {
            it.copy(
                selected = null,
                selectedCommitFile = null,
                diff = "",
                isDiffLoading = false,
                isDiffLoaded = false,
            )
        }
    }

    override fun dispose() {
        scope.cancel()
    }
}
