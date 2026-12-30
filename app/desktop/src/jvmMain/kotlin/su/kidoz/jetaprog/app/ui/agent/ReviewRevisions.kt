package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.app.agent.AgentCheckpointFile
import su.kidoz.jetaprog.app.agent.AgentReviewBookmark
import su.kidoz.jetaprog.app.agent.AgentSessionRecord

/** A read-only comparison point. Never an input to Keep, Revert or checkpoint restoration. */
@Immutable
public data class ReviewVersion(
    /** Full text for an IDE write or the displayed text for a provider report. */
    val text: String,
    /** Provider-only reports can be incomplete and are kept in memory only. */
    val reported: Boolean = false,
)

/** Per-file progress for one conversation. Pending diffs always supersede a prior decision. */
@Immutable
public data class ReviewRevision(
    /** Most recent completed file decision. Null until Keep or Revert. */
    val kept: Boolean? = null,
    /** Contents after that decision. */
    val reviewed: ReviewVersion? = null,
    /** Contents when feedback on this file was submitted. */
    val feedback: ReviewVersion? = null,
    /** Last recorded version of a pending revision when reopening history. */
    val latest: ReviewVersion? = null,
    /** Prior version recovered from the same file's checkpoint history. */
    val previous: ReviewVersion? = null,
)

internal fun AgentUiState.reviewRows(): List<ReviewFile> {
    val live = reviewFiles(turns, reviewCounts, reviewConflicts)
    val paths = live.mapTo(mutableSetOf()) { it.key }
    return live +
        reviewRevisions.mapNotNull { (path, revision) ->
            if (path in paths || revision.kept == null) return@mapNotNull null
            val normalized = path.replace('\\', '/')
            ReviewFile(
                path,
                normalized.substringAfterLast('/'),
                normalized.substringBeforeLast('/', ""),
                null,
                null,
                emptyList(),
                if (revision.kept) "Kept" else "Reverted",
            )
        }
}

internal fun AgentUiState.latestDiffs(): Map<String, Block.Diff> =
    turns
        .asSequence()
        .filterIsInstance<Turn.Agent>()
        .flatMap { it.blocks }
        .filterIsInstance<Block.Diff>()
        .associateBy { it.absolutePath.ifBlank { it.fileName } }

internal fun AgentUiState.reviewVersion(
    path: String,
    diff: Block.Diff?,
): ReviewVersion? {
    if (diff != null && diff.previewAvailable && !diff.writeConfirmed && diff.decision != DiffDecision.REJECTED) {
        return diff.newText?.let { ReviewVersion(it, reported = true) }
    }
    val revision = reviewRevisions[path]
    if (path in reviewContents) return reviewContents[path]?.let { ReviewVersion(it) }
    return if (diff?.decision == DiffDecision.PROPOSED) revision?.latest else revision?.reviewed
}

internal fun AgentUiState.captureFeedback(text: String): Map<String, ReviewRevision> {
    val paths = reviewComments.filter { it.scope == ReviewScope.AGENT && it.inDraft(text) }.map { it.path }.toSet()
    if (paths.isEmpty()) return reviewRevisions
    val diffs = latestDiffs()
    return reviewRevisions +
        paths.associateWith { path ->
            val old = reviewRevisions[path] ?: ReviewRevision()
            old.copy(feedback = reviewVersion(path, diffs[path]))
        }
}

/** Link only to known text in this file's existing history. Never persist provider fragments. */
internal fun AgentUiState.savedRevisions(disk: List<AgentCheckpointFile>): Map<String, AgentReviewBookmark> {
    val diffs = latestDiffs()
    if (diffs.isEmpty() && reviewRevisions.isEmpty()) return emptyMap()
    val indices = disk.withIndex().associate { it.value to it.index }
    return buildMap {
        for (path in reviewRevisions.keys + diffs.keys) {
            fun index(text: String?): Int? = text?.let { indices[AgentCheckpointFile(path, true, it)] }

            fun save(version: ReviewVersion?): Int? = index(version?.takeUnless { it.reported }?.text)
            val revision = reviewRevisions[path]
            val diff = diffs[path]?.takeIf { it.decision == DiffDecision.PROPOSED }
            val latest = diff?.let { save(reviewVersion(path, it)) }
            val previous =
                when {
                    diff == null || latest == null -> null
                    diff.writeConfirmed -> index(diff.oldText)
                    !diff.previewAvailable -> save(revision?.previous)
                    else -> null
                }
            val bookmark =
                AgentReviewBookmark(
                    revision?.kept,
                    save(revision?.reviewed),
                    save(revision?.feedback),
                    latest,
                    previous,
                )
            if (bookmark != AgentReviewBookmark()) put(path, bookmark)
        }
    }
}

internal fun AgentSessionRecord.restoreRevisions(): Map<String, ReviewRevision> =
    reviewRevisions.mapValues { (path, entry) ->
        fun read(index: Int?): ReviewVersion? =
            index
                ?.let { checkpointDisk.getOrNull(it) }
                ?.takeIf { it.path == path && it.existed }
                ?.content
                ?.let { ReviewVersion(it) }
        ReviewRevision(entry.kept, read(entry.reviewed), read(entry.feedback), read(entry.latest), read(entry.previous))
    }

internal const val FEEDBACK_BASE = "Before feedback"

internal data class RevisionPair(
    val label: String,
    val before: ReviewVersion,
    val after: ReviewVersion,
)

internal fun AgentUiState.comparisons(
    path: String,
    diff: Block.Diff?,
): List<RevisionPair> {
    val revision = reviewRevisions[path]
    val current = reviewVersion(path, diff) ?: return emptyList()
    return buildList {
        revision?.feedback?.let { add(RevisionPair(FEEDBACK_BASE, it, current)) }
        if (diff?.decision == DiffDecision.PROPOSED) {
            revision?.reviewed?.let { add(RevisionPair("Last review", it, current)) }
            val previous =
                if (diff.previewAvailable) {
                    diff.oldText?.let {
                        ReviewVersion(it, reported = true)
                    }
                } else {
                    revision?.previous
                }
            val pending = reviewPending[path]?.takeUnless { current.reported }
            if (previous != null && previous.text != pending) add(RevisionPair("Previous edit", previous, current))
            if (pending != null) add(RevisionPair("Pending edits", ReviewVersion(pending), current))
        }
    }
}

internal fun List<RevisionPair>.changedAfterFeedback(): Boolean =
    any { it.label == FEEDBACK_BASE && it.before.text != it.after.text }
