package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.AgentCheckpointFile
import su.kidoz.jetaprog.app.agent.AgentReviewBookmark
import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.ui.panels.DiffKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReviewRevisionsTest {
    private val path = "/project/Reader.kt"
    private val disk = listOf(AgentCheckpointFile(path, true, "one"), AgentCheckpointFile("/other", true, "two"))

    @Test
    fun focusAdvancesToTheNextOutstandingFileAndWraps() {
        val files =
            listOf("A", "B", "C", "D").map {
                ReviewFile(it, it, "", null, null, listOf("diff-$it"), null)
            }
        val remaining = listOf(files[0], files[3])
        assertEquals(1, nextReviewIndex(files, remaining, "B"))
        assertEquals(1, nextReviewIndex(files, remaining, "D"))
        assertEquals(0, nextReviewIndex(files, remaining.take(1), "D"))
        assertEquals(0, nextReviewIndex(files, emptyList(), "A"))
    }

    @Test
    fun historyNeverUsesOtherFilesOrInvalidIndicesAndExcludesReports() {
        val state =
            AgentUiState(
                reviewRevisions = mapOf(path to ReviewRevision(true, ReviewVersion("one"), ReviewVersion("one", true))),
            )
        val references = state.savedRevisions(disk)
        assertEquals(AgentReviewBookmark(true, reviewed = 0), references[path])
        val invalid = references.getValue(path).copy(reviewed = 1, feedback = -1, latest = 2)
        val history = AgentSessionRecord(checkpointDisk = disk, reviewRevisions = mapOf(path to invalid))
        assertEquals(ReviewRevision(true), history.restoreRevisions()[path])
        assertTrue(AgentSessionRecord().restoreRevisions().isEmpty())
    }

    @Test
    fun onlySubmittedAgentNotesCaptureFeedback() {
        val note = ReviewComment("n", path, "1", "Check parser", ReviewScope.AGENT)
        val other = note.copy(scope = ReviewScope.WORKSPACE, path = "/other")
        val state = AgentUiState(reviewComments = listOf(note, other), reviewContents = mapOf(path to "one"))
        assertTrue(state.captureFeedback("Check parser").isEmpty())
        assertTrue(state.captureFeedback(other.promptText()).isEmpty())
        val capture = state.captureFeedback(reviewFeedbackPrompt(listOf(note, other)))
        assertEquals(setOf(path), capture.keys)
        val sent = state.copy(reviewRevisions = capture)
        assertFalse(sent.comparisons(path, null).changedAfterFeedback())
        val edited = sent.copy(reviewContents = mapOf(path to "two"))
        assertTrue(edited.comparisons(path, null).changedAfterFeedback())
    }

    @Test
    fun changesAreAlignedWithContextAcrossInsertionsDeletionsAndLongGaps() {
        val original = (1..30).map { "line $it" }
        val updated = original.toMutableList()
        updated.removeAt(25)
        updated.add(3, "new")
        updated[6] = "changed"

        fun version(lines: List<String>) = ReviewVersion(lines.joinToString("\n"))
        val comparison = RevisionPair("Last review", version(original), version(updated))
        val lines = parseWorkspacePreviewLines(assertNotNull(comparison.preparePatch()))
        assertEquals(4, lines.single { it.text == "+new" }.newLine)
        assertEquals(7, lines.single { it.text == "+changed" }.newLine)
        assertEquals(26, lines.single { it.text == "-line 26" }.oldLine)
        assertEquals(2, lines.count { it.kind == PreviewLineKind.HUNK })
        val review = assertNotNull(comparison.prepareComparison())
        assertEquals(2, review.additions)
        assertEquals(2, review.deletions)
        assertEquals(4, review.new.single { it.text == "new" }.number)
        assertEquals(26, review.old.single { it.text == "line 26" }.number)
        assertEquals(7, review.new.single { it.text == "changed" }.number)
        assertEquals(1, review.old.count { it.kind == DiffKind.HUNK })
        assertEquals(1, review.old.count { it.text == "line 4" })
        assertEquals(review.old.size, review.new.size)
    }

    @Test
    fun comparisonsBoundMemoryAndTreatLineEndingsSeparately() {
        fun compare(
            before: String,
            after: String,
        ) = RevisionPair("Last review", ReviewVersion(before), ReviewVersion(after)).prepareComparison()
        assertNull(compare("left\r".repeat(1500), "right\r".repeat(1500)))
        assertNull(compare("", "a".repeat(524289)))
        assertTrue(assertNotNull(compare("a\r\n", "a\n")).old.isEmpty())
        assertEquals(1, assertNotNull(compare("", "first\n")).additions)
        assertEquals(1, assertNotNull(compare("first\n", "")).deletions)
    }
}
