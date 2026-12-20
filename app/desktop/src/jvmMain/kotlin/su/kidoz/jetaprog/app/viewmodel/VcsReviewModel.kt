package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.flow.StateFlow
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.vcs.VcsBranch
import su.kidoz.jetaprog.vcs.VcsChange
import su.kidoz.jetaprog.vcs.VcsRevision
import su.kidoz.jetaprog.vcs.VcsRevisionFile

/** Root-scoped actions used by the shared history, inspector and diff views. */
public interface VcsReviewModel : Disposable {
    /** Latest snapshot for this repository. */
    public val state: StateFlow<VcsState>

    /** Synchronizes with local repository metadata. */
    public fun refresh()

    /** Shows all revisions or a specific branch or bookmark. */
    public fun showHistory(branch: VcsBranch?)

    /** Expands the current history query. */
    public fun loadMoreHistory()

    /** Reads a bounded page for background searches without changing the displayed history. */
    public suspend fun historyPage(
        branch: VcsBranch?,
        offset: Int,
        limit: Int,
    ): Result<List<VcsRevision>>

    /** Selects a working-copy file. */
    public fun select(change: VcsChange)

    /** Inspects a revision, or closes the inspector. */
    public fun selectCommit(commit: VcsRevision?)

    /** Shows the revision's changes to one file. */
    public fun selectCommitFile(
        commit: VcsRevision,
        file: VcsRevisionFile,
    )

    /** Closes the file preview. */
    public fun clearDiff()
}
