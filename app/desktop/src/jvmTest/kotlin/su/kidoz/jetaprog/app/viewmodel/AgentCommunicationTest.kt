package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.acp.protocol.AcpPatch
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.app.ui.agent.AgentSessionTelemetry
import su.kidoz.jetaprog.app.ui.agent.PreviewLineKind
import su.kidoz.jetaprog.app.ui.agent.ReviewComment
import su.kidoz.jetaprog.app.ui.agent.ReviewScope
import su.kidoz.jetaprog.app.ui.agent.formatReviewLineRange
import su.kidoz.jetaprog.app.ui.agent.parseReviewLineRange
import su.kidoz.jetaprog.app.ui.agent.parseWorkspacePreviewLines
import su.kidoz.jetaprog.app.ui.agent.reviewFeedbackPrompt
import su.kidoz.jetaprog.app.ui.agent.sameReviewPath
import su.kidoz.jetaprog.app.ui.agent.validReviewLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentCommunicationTest {
    @Test
    fun formDefaultsAndPrimitiveConstraintsAreValidatedBeforeSubmission() {
        val schema =
            su.kidoz.jetaprog.acp.protocol.AcpConnection.defaultJson.parseToJsonElement(
                """{
              "type":"object",
              "properties":{
                "count":{"type":"integer","minimum":1,"maximum":3,"default":2},
                "enabled":{"type":"boolean","default":false},
                "targets":{"type":"array","items":{"type":"string","enum":["a","b"]},"minItems":1},
                "name":{"type":"string","minLength":2,"maxLength":3}
              },
              "required":["count","enabled","name"]
            }""",
            ) as kotlinx.serialization.json.JsonObject
        val form = AgentQuestionForm(schema)
        val question = form.question("q", "Configure")
        assertEquals(listOf("2"), question.answers["count"])
        assertEquals(listOf("false"), question.answers["enabled"])
        assertFailsWith<IllegalArgumentException> { form.content(question) }
        val answered = question.copy(answers = question.answers + ("name" to listOf("😀a")))
        assertEquals(kotlinx.serialization.json.JsonPrimitive(false), form.content(answered)["enabled"])
        assertFailsWith<IllegalArgumentException> {
            form.content(answered.copy(answers = answered.answers + ("count" to listOf("4"))))
        }
        assertFailsWith<IllegalArgumentException> {
            form.content(answered.copy(answers = answered.answers + ("targets" to listOf("unknown"))))
        }
    }

    @Test
    fun burstTextIsCoalescedWithoutLosingOrderAtControlBoundaries() =
        runTest {
            val output = mutableListOf<Pair<String, Boolean>>()
            val batcher = AgentTextBatcher(this) { text, thought -> output += text to thought }
            repeat(1000) { batcher.offer("$it,", false) }
            assertTrue(output.size < 10)
            advanceTimeBy(40)
            runCurrent()
            assertEquals((0 until 1000).joinToString("") { "$it," }, output.joinToString("") { it.first })
            batcher.offer("thinking", true)
            batcher.offer(" more", true)
            batcher.offer("answer", false)
            batcher.offer(" final", false)
            batcher.flush()
            assertEquals(
                listOf("thinking" to true, " more" to true, "answer" to false, " final" to false),
                output.takeLast(4),
            )
        }

    @Test
    fun compactionPatchesRetainIdentityAndClearExplicitly() {
        var state = AgentSessionTelemetry()
        state = state.applyTelemetry(SessionUpdate.SessionInfoUpdate(title = AcpPatch.Value("Title")))
        state = state.applyTelemetry(SessionUpdate.SessionInfoUpdate(updatedAt = AcpPatch.Value("now")))
        assertEquals("Title", state.title)
        state = state.applyTelemetry(SessionUpdate.SessionInfoUpdate(title = AcpPatch.Value(null)))
        assertNull(state.title)
        state = state.applyTelemetry(SessionUpdate.CompactionSummaryChunk("c", ContentBlock.Text("first")))
        state = state.applyTelemetry(SessionUpdate.CompactionSummaryChunk("c", ContentBlock.Text(" second")))
        state = state.applyTelemetry(SessionUpdate.CompactionUpdate("c", "completed"))
        assertEquals("first second", state.compactions.single().summary)
        state = state.applyTelemetry(SessionUpdate.CompactionUpdate("c", "completed", summary = AcpPatch.Value(null)))
        assertEquals("", state.compactions.single().summary)
        state =
            state.applyTelemetry(
                SessionUpdate.UsageUpdate(
                    size = 200_000,
                    used = 32_000,
                    cost =
                        su.kidoz.jetaprog.acp.protocol
                            .SessionCost(0.142, "USD"),
                ),
            )
        assertEquals(32_000L, state.contextUsed)
        assertEquals(200_000L, state.contextSize)
        assertEquals(0.142, state.cost?.amount)
        assertEquals("USD", state.cost?.currency)
        state = state.applyTelemetry(SessionUpdate.Notice("Rate limit", "warning", "80% used"))
        assertEquals(1, state.noticeItems.size)
        assertEquals("warning", state.noticeItems.single().severity)
        assertEquals("Rate limit", state.noticeItems.single().title)
    }

    @Test
    fun reviewFeedbackKeepsScopeAndLineReferences() {
        assertTrue(validReviewLines(""))
        assertTrue(validReviewLines("12-18"))
        assertFalse(validReviewLines("18-12"))
        assertFalse(validReviewLines("0"))
        assertFalse(validReviewLines("1-2-3"))
        val prompt =
            reviewFeedbackPrompt(
                listOf(
                    ReviewComment("one", "Reader.kt", "12-18", "Handle EOF", ReviewScope.AGENT),
                    ReviewComment("two", "Other.kt", "", "Preserve this change", ReviewScope.WORKSPACE),
                ),
            )
        assertTrue(prompt.contains("Reader.kt:12-18 (Agent changes)"))
        assertTrue(prompt.contains("Workspace changes; origin may be mixed"))
        assertTrue(prompt.contains("Handle EOF"))
    }

    @Test
    fun unifiedDiffPreviewLinesCarryAccurateOneBasedNumbers() {
        val preview =
            "Staged changes\n" +
                "diff --git a/src/Reader.kt b/src/Reader.kt\n" +
                "--- a/src/Reader.kt\n" +
                "+++ b/src/Reader.kt\n" +
                "@@ -10,3 +10,4 @@ fun readToken() {\n" +
                " val head = buffer.peek()\n" +
                "-return parse(head)\n" +
                "+if (head == null) return Token.EOF\n" +
                "+return parse(head)\n" +
                " }\n" +
                " \n" +
                "@@ -40 +41 @@\n" +
                "-val previous = 1\n" +
                "+val replacement = 2\n" +
                "\\ No newline at end of file\n" +
                "Working-tree changes\n" +
                "No working-tree text diff. Submodules may require separate review."
        val lines = parseWorkspacePreviewLines(preview)

        // Section heading and git file headers are metadata, so the first hunk starts at index 4.
        assertEquals(PreviewLineKind.META, lines[0].kind)
        assertEquals(PreviewLineKind.META, lines[1].kind)
        assertEquals(PreviewLineKind.META, lines[2].kind)
        assertEquals(PreviewLineKind.META, lines[3].kind)
        assertEquals(PreviewLineKind.HUNK, lines[4].kind)

        // Context lines advance both cursors; added lines only the new; removed only the old.
        fun assertLine(
            index: Int,
            kind: PreviewLineKind,
            newLine: Int?,
            oldLine: Int?,
        ) {
            assertEquals(kind, lines[index].kind, "kind at $index")
            assertEquals(newLine, lines[index].newLine, "newLine at $index")
            assertEquals(oldLine, lines[index].oldLine, "oldLine at $index")
        }
        assertLine(5, PreviewLineKind.CONTEXT, newLine = 10, oldLine = 10)
        assertLine(6, PreviewLineKind.REMOVED, newLine = null, oldLine = 11)
        assertLine(7, PreviewLineKind.ADDED, newLine = 11, oldLine = null)
        assertLine(8, PreviewLineKind.ADDED, newLine = 12, oldLine = null)
        // The closing brace is new line 13 but old line 12: the removed line consumed old 11.
        assertLine(9, PreviewLineKind.CONTEXT, newLine = 13, oldLine = 12)
        // Both hunk counts are now spent, so the blank line after the hunk is prose, not context.
        assertLine(10, PreviewLineKind.META, newLine = null, oldLine = null)
        // A single-line hunk omits counts and defaults them to one.
        assertLine(11, PreviewLineKind.HUNK, newLine = null, oldLine = null)
        assertLine(12, PreviewLineKind.REMOVED, newLine = null, oldLine = 40)
        assertLine(13, PreviewLineKind.ADDED, newLine = 41, oldLine = null)
        // The no-newline marker is metadata, and prose after the hunk is not misread as a hunk line.
        assertLine(14, PreviewLineKind.META, newLine = null, oldLine = null)
        assertLine(15, PreviewLineKind.META, newLine = null, oldLine = null)
    }

    @Test
    fun untrackedPreviewLinesAreNumberedFromOne() {
        val preview = "Untracked file · current contents\n\nval a = 1\nval b = 2"
        val lines = parseWorkspacePreviewLines(preview)

        // The header and its blank separator are metadata; file content is numbered from one.
        assertEquals(
            listOf(PreviewLineKind.META, PreviewLineKind.META, PreviewLineKind.CONTENT, PreviewLineKind.CONTENT),
            lines.map { it.kind },
        )
        assertEquals(listOf(null, null, 1, 2), lines.map { it.newLine })
    }

    @Test
    fun reviewLineRangeHelpersRoundTripAndNormalize() {
        assertEquals("12", formatReviewLineRange(12))
        assertEquals("12-18", formatReviewLineRange(18, 12))
        assertEquals("1-2", formatReviewLineRange(0, 2))
        assertEquals(12..12, parseReviewLineRange("12"))
        assertEquals(12..18, parseReviewLineRange("12-18"))
        assertNull(parseReviewLineRange(""))
        assertNull(parseReviewLineRange("18-12"))
        assertEquals(11..11, parseReviewLineRange(" 11 "))
    }

    @Test
    fun reviewPathsMatchAcrossAbsoluteAndRelativeForms() {
        val root = "/projects/jetaprog"
        assertTrue(sameReviewPath("src/Reader.kt", "src/Reader.kt", root))
        assertTrue(sameReviewPath("$root/src/Reader.kt", "src/Reader.kt", root))
        assertTrue(sameReviewPath("$root\\src\\Reader.kt", "src/Reader.kt", "/projects/jetaprog/"))
        assertFalse(sameReviewPath("src/Other.kt", "src/Reader.kt", root))
    }
}
