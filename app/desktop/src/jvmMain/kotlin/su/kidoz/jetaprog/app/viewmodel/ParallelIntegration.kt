package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.app.agent.AgentBroughtChange
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.bringableRelativePaths
import su.kidoz.jetaprog.app.ui.agent.relativeCheckoutPath

/** One explicit file decision. Neither the source nor destination text is serialized with the group. */
internal data class MainCopy(
    val worktree: String,
    val relative: String,
    val before: String?,
    val after: String,
    val mainGeneration: Int,
    val mainRecord: String?,
    val conflict: String? = null,
)

/** Only explicitly selected results are eligible for a write. */
internal data class CopyDecision(
    val preview: MainCopy,
    val text: String = preview.after,
)

internal fun AgentUiState.parallelFiles(): List<String> {
    val live = bringableRelativePaths(workspacePath, turns)
    val kept =
        reviewRevisions.mapNotNull { (path, revision) ->
            if (revision.kept == true) relativeCheckoutPath(workspacePath, path) else null
        }
    return (live + kept).distinct().sorted()
}

internal const val STALE_COPY = "The file or session changed. Refresh the preview."

internal suspend fun AgentSessionViewModel.applyReviewedCopy(
    plan: MainCopy,
    valid: () -> Boolean,
) {
    val change = AgentBroughtChange(plan.relative, true, plan.after)
    val outcome = importBroughtChanges(listOf(change), plan, valid)
    check(outcome.imported == 1) { outcome.refusal ?: STALE_COPY }
}
