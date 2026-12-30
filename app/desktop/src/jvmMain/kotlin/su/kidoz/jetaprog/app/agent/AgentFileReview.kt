package su.kidoz.jetaprog.app.agent

/**
 * Full-file ownership for review. A decision applies to all pending writes to one file.
 * Agent-supplied diff fragments are never used as restoration contents.
 */
internal class AgentFileReview {
    private val files = linkedMapOf<String, ReviewSnapshot>()

    /** Records a successful IDE-observed write, preserving the session and pending baselines. */
    fun record(
        path: String,
        before: FileSnapshot,
        after: FileSnapshot,
    ) {
        val previous = files[path]
        val continuous = previous == null || previous.after == before
        files[path] =
            ReviewSnapshot(
                baseline = previous?.baseline ?: before,
                pending = previous?.pending ?: before,
                after = after,
                canRevert = previous?.pending == null || (previous.canRevert && continuous),
                netKnown = (previous?.netKnown ?: true) && continuous,
            )
    }

    /** Returns the pending baseline only for an uninterrupted chain ending in [current]. */
    fun revertTarget(
        path: String,
        current: FileSnapshot,
    ): FileSnapshot? = files[path]?.takeIf { it.canRevert && it.after == current }?.pending

    /** Whether an IDE-owned pending baseline exists for [path]. */
    fun hasPending(path: String): Boolean = files[path]?.pending != null

    /** Whether the recorded `after` snapshot for [path] equals [current], so hunk edits are safe. */
    fun matchesRecorded(
        path: String,
        current: FileSnapshot,
    ): Boolean = files[path]?.after == current

    /**
     * Hunks between the pending baseline and the current contents, for per-hunk review.
     *
     * Empty unless the file is an uninterrupted chain of existing text files, so a newly created,
     * deleted, or externally diverged file never offers partial decisions. The hunks are derived
     * only from IDE-observed snapshots, never from agent-supplied diff fragments.
     */
    fun hunks(path: String): List<ReviewHunk> {
        val file = files[path] ?: return emptyList()
        if (!file.canRevert) return emptyList()
        val pending = file.pending ?: return emptyList()
        val current = file.after
        if (!pending.existed || !current.existed) return emptyList()
        val pendingLines = snapshotLines(pending.content.orEmpty())
        val currentLines = snapshotLines(current.content.orEmpty())
        return computeReviewHunks(pendingLines, currentLines)
    }

    /**
     * Whether the file at [path] currently has any reviewable hunks.
     *
     * Used to decide whether per-hunk controls should be offered at all.
     */
    fun hasHunks(path: String): Boolean = hunks(path).isNotEmpty()

    /**
     * Accepts a single hunk by folding it into the pending baseline. No disk write happens.
     *
     * Returns false when the hunk is stale. Once the last hunk is kept the baseline equals the
     * current contents and [hasPending] becomes false, completing the file as kept.
     */
    fun keepHunk(
        path: String,
        hunkIndex: Int,
    ): Boolean {
        val file = files[path] ?: return false
        if (!file.canRevert) return false
        val pending = file.pending ?: return false
        if (!pending.existed || !file.after.existed) return false
        val hunk = hunks(path).getOrNull(hunkIndex) ?: return false
        val pendingLines = snapshotLines(pending.content.orEmpty())
        val folded =
            replaceHunkLines(pendingLines, hunk.oldStart - 1, hunk.oldCount, hunk.oldCount, hunk.newLines)
                ?: return false
        files[path] =
            file.copy(
                pending = FileSnapshot(existed = true, content = joinSnapshotLines(folded, pending.content.orEmpty())),
            )
        return true
    }

    /**
     * Reverts a single hunk. Returns the full file text to write, or null when the hunk is stale.
     *
     * The caller writes the result and reports it back through [revertedHunk] so the recorded
     * `after` snapshot stays in step with what is on disk.
     */
    fun revertedHunkText(
        path: String,
        hunkIndex: Int,
    ): String? {
        val file = files[path] ?: return null
        if (!file.canRevert) return null
        val pending = file.pending ?: return null
        if (!pending.existed || !file.after.existed) return null
        val hunk = hunks(path).getOrNull(hunkIndex) ?: return null
        val currentLines = snapshotLines(file.after.content.orEmpty())
        val replaced =
            replaceHunkLines(currentLines, hunk.newStart - 1, hunk.newCount, hunk.newCount, hunk.oldLines)
                ?: return null
        return joinSnapshotLines(replaced, file.after.content.orEmpty())
    }

    /** Records a successful single-hunk restoration, keeping the session baseline intact. */
    fun revertedHunk(
        path: String,
        restoredContent: String,
    ) {
        val file = files[path] ?: return
        files[path] =
            file.copy(
                after = FileSnapshot(existed = true, content = restoredContent),
                canRevert = true,
            )
    }

    /** Acknowledges pending writes without changing the file or the session baseline. */
    fun keep(path: String) {
        files[path]?.let { files[path] = it.copy(pending = null) }
    }

    /** Records a successful restoration without discarding the session baseline. */
    fun reverted(
        path: String,
        restored: FileSnapshot,
    ) {
        files[path]?.let { files[path] = it.copy(pending = null, after = restored, canRevert = true) }
    }

    /** Removes ownership after a checkpoint restoration or another baseline change. */
    fun drop(path: String) {
        files.remove(path)
    }

    /** Full before/after pairs whose session totals can be computed without attributing intervening edits. */
    fun netContents(): Map<String, Pair<String?, String?>> =
        files.filterValues { it.netKnown }.mapValues { (_, file) -> file.baseline.content to file.after.content }

    /** Paths currently offering per-hunk review, with their IDE-owned hunks. */
    fun reviewableHunks(): Map<String, List<ReviewHunk>> =
        files.keys.mapNotNull { path -> hunks(path).takeIf { it.isNotEmpty() }?.let { path to it } }.toMap()

    /** Full contents of pending Java writes, including newly created files. */
    fun pendingJavaSources(): Map<String, String> =
        files
            .mapNotNull { (path, file) ->
                if (file.pending == null || !path.endsWith(".java", ignoreCase = true)) return@mapNotNull null
                file.after.content?.let { path to it }
            }.toMap()

    /** The baseline advances on Keep hunk. A broken chain has no reliable pending comparison. */
    fun pendingContents(): Map<String, String> =
        files
            .mapNotNull { (path, file) ->
                val start = file.pending ?: return@mapNotNull null
                if (!file.canRevert || !file.after.existed) return@mapNotNull null
                val text = if (start.existed) start.content ?: return@mapNotNull null else ""
                path to text
            }.toMap()

    /** Observed text for read-only comparisons, independent of the pending revert baseline. */
    fun contents(): Map<String, String?> = files.mapValues { it.value.after.content }

    /** Clears all review data when the conversation changes. */
    fun clear() {
        files.clear()
    }

    private data class ReviewSnapshot(
        val baseline: FileSnapshot,
        val pending: FileSnapshot?,
        val after: FileSnapshot,
        val canRevert: Boolean,
        val netKnown: Boolean,
    )
}
