package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.ReviewAnchor

private const val MAX_ANCHOR_LINES = 100
private const val MAX_ANCHOR_CHARS = 4096

/** Only the after side is selectable. Staged and working-tree line numbers may overlap. */
private data class SourceLine(
    val side: String,
    val number: Int,
    val text: String,
)

private fun AgentUiState.sourceLines(note: ReviewComment): List<SourceLine> {
    if (note.scope == ReviewScope.AGENT) {
        val diff =
            turns
                .asReversed()
                .asSequence()
                .filterIsInstance<Turn.Agent>()
                .flatMap { it.blocks.asReversed() }
                .filterIsInstance<Block.Diff>()
                .firstOrNull { sameReviewPath(it.absolutePath, note.path, workspacePath) }
        val path = diff?.absolutePath ?: note.path
        val content = reviewVersion(path, diff)?.text ?: diff?.newText ?: return emptyList()
        return content.lineSequence().mapIndexed { i, line -> SourceLine("Agent", i + 1, line) }.toList()
    }
    val review = workspaceReview
    if (review.revision != workspaceRevision || review.previewPath != note.path || review.loading) return emptyList()
    val preview = review.preview ?: return emptyList()
    if (preview.endsWith("\nPreview truncated.")) return emptyList()
    var side = "Working tree"
    return parseWorkspacePreviewLines(preview).mapNotNull { line ->
        if (line.text == "Staged changes") side = "Index"
        if (line.text == "Working-tree changes") side = "Working tree"
        val number = line.newLine ?: return@mapNotNull null
        SourceLine(side, number, if (line.kind == PreviewLineKind.CONTENT) line.text else line.text.drop(1))
    }
}

internal fun AgentUiState.attachNote(note: ReviewComment): ReviewComment {
    val range = parseReviewLineRange(note.lines) ?: return note.copy(anchor = null, needsRecheck = false)
    val selected = sourceLines(note).filter { it.number in range }
    val anchor =
        selected
            .takeIf {
                it.isNotEmpty() && it.size <= MAX_ANCHOR_LINES && it.size == range.last - range.first + 1 &&
                    it.sumOf { line -> line.text.length.toLong() } <= MAX_ANCHOR_CHARS &&
                    it.indices.all { i -> it[i].number == range.first + i && it[i].side == it.first().side }
            }?.let { ReviewAnchor(it.first().side, note.lines, it.map(SourceLine::text)) }
    return note.copy(anchor = anchor ?: note.anchor, needsRecheck = anchor == null)
}

/** A moved range is trusted only if the entire original text occurs exactly once on its original side. */
internal fun AgentUiState.recheckNotes(
    scope: ReviewScope,
    path: String? = null,
): AgentUiState {
    val sources = mutableMapOf<String, List<SourceLine>>()
    val updated =
        reviewComments.map { note ->
            val anchor = note.anchor
            if (note.scope != scope || (path != null && note.path != path) || anchor == null ||
                anchor.context.isEmpty()
            ) {
                return@map note
            }
            val lines = sources.getOrPut(note.path) { sourceLines(note) }
            val start =
                lines.indices.singleOrNull { i ->
                    i + anchor.context.size <= lines.size &&
                        anchor.context.indices.all { offset ->
                            val candidate = lines[i + offset]
                            candidate.side == anchor.side && candidate.number == lines[i].number + offset &&
                                candidate.text == anchor.context[offset]
                        }
                }
            if (start == null) {
                note.copy(needsRecheck = true)
            } else {
                val first = lines[start].number
                note.copy(lines = formatReviewLineRange(first, first + anchor.context.lastIndex), needsRecheck = false)
            }
        }
    return copy(reviewComments = updated)
}

internal fun ReviewComment.inDraft(input: String): Boolean = input.contains(promptText())

internal fun AgentUiState.pendingFeedback(): List<ReviewComment> =
    reviewComments.filterNot { it.resolved || it.needsRecheck || it.inDraft(composerInput) }

internal fun AgentUiState.composeFeedback(): AgentUiState {
    val pending = pendingFeedback()
    if (pending.isEmpty()) return this
    return copy(
        composerInput =
            listOf(
                composerInput,
                reviewFeedbackPrompt(pending),
            ).filter(String::isNotBlank).joinToString("\n\n"),
        reviewVisible = false,
    )
}
