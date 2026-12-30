package su.kidoz.jetaprog.app.ui.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReviewAnchorsTest {
    private val note = ReviewComment("n", "A.kt", "2-3", "Handle EOF", ReviewScope.WORKSPACE)

    private fun state(text: String) =
        AgentUiState(
            workspaceReview =
                WorkspaceReviewState(
                    previewPath = "A.kt",
                    revision = 0,
                    preview = "Untracked file · current contents\n\n$text",
                ),
            reviewScope = ReviewScope.WORKSPACE,
        )

    @Test
    fun previewRetainsStructuredNotesAndSkipsResolvedOrAlreadyIncludedFeedback() {
        val state = state("one\ntwo\nthree")
        val item = state.attachNote(note)
        val ready = state.copy(reviewComments = listOf(item, note.copy(id = "r", resolved = true, text = "resolved")))
        val preview = ready.composeFeedback()
        assertEquals(ready.reviewComments, preview.reviewComments)
        assertTrue(item.inDraft(preview.composerInput))
        assertFalse("resolved" in preview.composerInput)
        assertEquals(preview, preview.composeFeedback())
        assertEquals(listOf(item), preview.copy(composerInput = "").pendingFeedback())
    }

    @Test
    fun movesOnlyAnUnambiguousWholeRangeAndKeepsOriginalContext() {
        val item = state("one\ntwo\nthree").attachNote(note)

        fun check(text: String) =
            state(text)
                .copy(reviewComments = listOf(item))
                .recheckNotes(ReviewScope.WORKSPACE, "A.kt")
                .reviewComments
                .single()
        val shifted = check("new\none\ntwo\nthree")
        assertEquals("3-4", shifted.lines)
        assertEquals("2-3", shifted.anchor?.lines)
        assertTrue(check("two\nthree\ntwo\nthree").needsRecheck)
        assertTrue(check("one\ntwo\nother").needsRecheck)
        assertTrue(check("").needsRecheck)
        assertFalse(state("new\nother\nnew").attachNote(item).needsRecheck)
    }

    @Test
    fun restoredReviewNotesAnchorToTheDisplayedCheckpoint() {
        val state =
            AgentUiState(
                reviewRevisions = mapOf("A.kt" to ReviewRevision(true, ReviewVersion("one\ntwo\nthree"))),
            )
        val anchored = state.attachNote(note.copy(scope = ReviewScope.AGENT))
        assertEquals(listOf("two", "three"), anchored.anchor?.context)
        assertFalse(anchored.needsRecheck)
    }

    @Test
    fun identicalIndexAndWorktreeLineNumbersAreNotInterchangeable() {
        val diff = "@@ -1 +1 @@\n-old\n+new"
        val state =
            AgentUiState(
                workspaceReview =
                    WorkspaceReviewState(
                        previewPath = note.path,
                        revision = 0,
                        preview = "Staged changes\n$diff\nWorking-tree changes\n$diff",
                    ),
            )
        assertTrue(state.attachNote(note.copy(lines = "1")).needsRecheck)
    }
}
