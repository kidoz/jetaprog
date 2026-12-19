package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpBatchEditsTest {
    private val session = mockk<ProjectSession>()
    private val editor = MutableStateFlow(EditorState())
    private var disabled = emptySet<String>()
    private val server = newProjectMcpServer(0) { it !in disabled }
    private var current: ProjectSession? = session
    private val notices = mutableListOf<String>()
    private val reviews = mutableListOf<String>()
    private val indexed = mutableSetOf<String>()
    private var decision: () -> Boolean = { true }
    private var writing: (String, String) -> Unit = { _, _ -> }
    private lateinit var targets: List<File>
    private val disk = JvmFileSystem()
    private val edits = McpEditHistory(disk, { current?.takeIf { it === session } }, notices::add)
    private val files =
        object : FileSystem by disk {
            override suspend fun writeReviewedText(
                path: String,
                content: String,
                expected: String?,
                canCommit: () -> Boolean,
            ): Result<Boolean> {
                writing(File(path).name, content)
                return disk.writeReviewedText(path, content, expected, canCommit)
            }
        }

    private fun workspace(test: suspend () -> Unit) =
        runBlocking {
            val root = Files.createTempDirectory("mcp-batch").toRealPath().toFile()
            try {
                targets = listOf("A.kt", "B.kt", "C.kt").map { root.resolve(it).apply { writeText("old\r\nkeep") } }
                every { session.projectPath } returns root.path
                every { session.editorViewModel.state } returns editor
                every { session.editorViewModel.openDocumentContent(any()) } returns null
                every { session.reindexFile(any()) } answers {
                    indexed.add(firstArg())
                }
                coEvery { session.editorViewModel.commitReviewedFiles(any(), any()) } coAnswers {
                    secondArg<suspend () -> Unit>().invoke()
                }
                registerIdeTools(
                    server,
                    files,
                    { current },
                    onDestructiveTool = { notices.add(it) },
                    compact = { true },
                    editHistory = edits,
                    approve = { action, message ->
                        assertEquals(McpSensitiveAction.REVIEW, action)
                        reviews.add(message)
                        decision()
                    },
                )
                test()
            } finally {
                root.deleteRecursively()
            }
        }

    private fun patch(
        file: File,
        path: String = file.name,
    ): JsonObject =
        buildJsonObject {
            put("path", path)
            put("expectedSha256", sourceSha256(file.readText()))
            put("edits", JsonArray(listOf(FileEdit(1, 1, "new\n").json())))
        }

    private suspend fun preview(requests: List<JsonObject> = targets.map { patch(it) }) =
        server.tools.execute("edit_files", buildJsonObject { put("files", JsonArray(requests)) })

    private suspend fun apply(id: String) =
        server.tools.execute(
            "edit_files",
            buildJsonObject {
                put("action", "apply")
                put("previewId", id)
            },
        )

    private fun ToolResult.data() = assertNotNull(assertIs<ToolResult.Success>(this).structuredContent)

    private fun JsonObject.id() = assertNotNull(sourceString("previewId"))

    private fun contents() = targets.map { it.readText() }

    @Test
    fun previewsAndCommitsOnceAfterOneExplicitDecision() =
        workspace {
            val before = contents()
            val plan = preview().data()
            assertEquals(before, contents())
            assertTrue(edits.history.value.isEmpty())
            assertTrue(reviews.isEmpty())
            val diff = assertNotNull(plan.sourceString("diff"))
            targets.forEach { assertContains(diff, "--- ${it.name}") }
            assertFalse("keep" in diff)
            val result = apply(plan.id()).data()
            assertEquals("applied", result.sourceString("status"))
            assertEquals(List(3) { "new\nkeep" }, contents())
            assertEquals(listOf(diff), reviews)
            assertEquals(targets.map { it.path }.toSet(), indexed)
            assertEquals(3, result.getValue("files").jsonArray.size)
            for (row in result.getValue("files").jsonArray) {
                assertEquals(sourceSha256("new\nkeep"), row.jsonObject.sourceString("sourceSha256"))
            }
            assertIs<ToolResult.Error>(apply(plan.id()))
            assertEquals(1, reviews.size)
            val edit = edits.history.value.single()
            assertEquals(diff, edit.diff)
            current = null
            assertNotNull(edits.undo(edit.id))
            assertEquals(List(3) { "new\nkeep" }, contents())
        }

    @Test
    fun selectiveUndoCombinesIndividualChangesAndFilesAndSkipsDirtyUnselectedEditors() =
        workspace {
            val (a, b, c) = targets
            val operations = listOf(FileEdit(1, 1, "new\n"), FileEdit(2, 1, "replaced"))
            val first = JsonObject(patch(a) + ("edits" to JsonArray(operations.map { it.json() })))
            val plan = preview(listOf(first, patch(b), patch(c))).data()
            apply(plan.id()).data()
            val edit = edits.history.value.single()
            assertEquals(listOf(0, 0, 1, 2), edit.parts.map { it.file })
            indexed.clear()
            editor.value = EditorState(tabs = listOf(EditorTab(DocumentUri.file(c.path), c.name, isDirty = true)))
            assertNotNull(edits.undo(edit.id, setOf(1, 3)))
            assertTrue(
                edits.history.value
                    .single()
                    .restored
                    .isEmpty(),
            )
            assertEquals(listOf("new\nreplaced", "new\nkeep", "new\nkeep"), contents())
            assertEquals(null, edits.undo(edit.id, setOf(1, 2)))
            assertEquals(listOf("new\nkeep", "old\r\nkeep", "new\nkeep"), contents())
            assertEquals(setOf(a.path, b.path), indexed)
            editor.value = EditorState()
            b.writeText("saved after undo")
            assertEquals(null, edits.undo(edit.id))
            assertEquals(listOf("old\r\nkeep", "saved after undo", "old\r\nkeep"), contents())
            assertTrue(
                edits.history.value
                    .single()
                    .undone,
            )
        }

    @Test
    fun redoPreflightsOnlyTheSelectedFilesAndRetainsHistoryOnConflict() =
        workspace {
            val (a, b, c) = targets
            val before = contents()
            apply(preview().data().id()).data()
            val id =
                edits.history.value
                    .single()
                    .id
            assertEquals(null, edits.undo(id))
            indexed.clear()
            editor.value = EditorState(tabs = listOf(EditorTab(DocumentUri.file(b.path), b.name, isDirty = true)))
            assertNotNull(edits.redo(id))
            assertEquals(before, contents())
            editor.value = EditorState()
            b.writeText("external")
            assertNotNull(edits.redo(id))
            assertTrue(
                edits.history.value
                    .single()
                    .undone,
            )
            assertTrue(indexed.isEmpty())
            assertEquals(null, edits.redo(id, setOf(0, 2)))
            assertEquals(listOf("new\nkeep", "external", "new\nkeep"), contents())
            assertEquals(setOf(a.path, c.path), indexed)
            assertEquals(
                setOf(1),
                edits.history.value
                    .single()
                    .restored,
            )
            b.writeText(before[1])
            current = null
            assertNotNull(edits.redo(id))
            assertEquals(before[1], b.readText())
        }

    @Test
    fun finalPreviewMatchesTheSavedBatchAndDoesNotConsumeTheReview() =
        workspace {
            apply(preview().data().id()).data()
            val id =
                edits.history.value
                    .single()
                    .id
            val (a, b, c) = targets
            a.writeText("local\nkeep")
            b.writeText("private\nkeep")
            c.writeText("new\nmanual")
            val before = contents()
            assertNotNull(edits.undo(id))
            val review = assertNotNull(edits.merge.value)
            val choices = mapOf(1 to false)
            val custom = mapOf(0 to "joined ")
            assertFailsWith<IllegalArgumentException> { review.preview(McpMergeResults(choices)) }
            val diffs = review.preview(McpMergeResults(choices, custom))
            assertEquals(listOf("A.kt", "B.kt", "C.kt"), diffs.map { it.relative })
            assertEquals(listOf("@@ -1,2 +1 @@", "- \"local\\n\"", "- \"keep\"", "+ \"joined keep\""), diffs[0].lines)
            assertTrue(diffs[1].lines.isEmpty())
            assertEquals(listOf("@@ -1 +1 @@", "- \"new\\n\"", "+ \"old\\r\\n\""), diffs[2].lines)
            assertEquals(before, contents())
            assertEquals(review, edits.merge.value)
            assertEquals(null, edits.applyMerge(review.id, choices, custom))
            assertEquals(listOf("joined keep", "private\nkeep", "old\r\nmanual"), contents())
            assertNotNull(edits.redo(id))
            val redo = assertNotNull(edits.merge.value)
            val again = redo.preview(McpMergeResults(redo.conflicts.associateWith { true }))
            assertEquals(listOf("A.kt", "C.kt"), again.map { it.relative })
            assertEquals(listOf("@@ -1 +1 @@", "- \"old\\r\\n\"", "+ \"new\\n\""), again.last().lines)
        }

    @Test
    fun largePreviewFallsBackToExactReplacementsWithoutSplittingUnicodeOrCrLf() {
        val old = "x".repeat(511) + "🌊" + "\n".repeat(1500)
        val new = "y".repeat(511) + "\r\n".repeat(1500)
        val block = McpMergeBlock(2, "expected", old, "proposal", listOf(0), 5)
        val file = McpMergeFile("A.kt", "A.kt", "head\n$old", listOf(block))
        val review = McpMergeReview(McpEdit("write_file", listOf("A.kt"), ""), false, listOf(file))
        val diff = review.preview(McpMergeResults(emptyMap(), mapOf(0 to new))).single()
        assertEquals("@@ Saved offset 5 · UTF-16 @@", diff.lines.first())

        fun fragments(sign: String) =
            diff.lines
                .filter { it.startsWith(sign) }
                .map { Json.decodeFromString<String>(it.substring(it.indexOf('"'))) }
        val removed = fragments("- ")
        val added = fragments("+ ")
        assertTrue(removed[1].startsWith("🌊"))
        assertTrue(added[1].startsWith("\r\n"))
        assertEquals(old, removed.joinToString(""))
        assertEquals(new, added.joinToString(""))
    }

    @Test
    fun matchingPreviewAdvancesHistoryWithoutWritingFiles() =
        workspace {
            apply(preview().data().id()).data()
            val id =
                edits.history.value
                    .single()
                    .id
            targets.forEach { it.writeText("old\r\nkeep") }
            indexed.clear()
            assertNotNull(edits.undo(id))
            val review = assertNotNull(edits.merge.value)
            val diffs = review.preview(McpMergeResults(emptyMap()))
            assertEquals(3, diffs.size)
            assertTrue(diffs.all { it.lines.isEmpty() })
            assertFalse(
                edits.history.value
                    .single()
                    .undone,
            )
            assertEquals(null, edits.applyMerge(review.id, emptyMap()))
            assertTrue(
                edits.history.value
                    .single()
                    .undone,
            )
            assertTrue(indexed.isEmpty())
            assertEquals(List(3) { "old\r\nkeep" }, contents())
        }

    @Test
    fun mergeRechecksTheEntireBatchAndExpiresWithHistory() =
        workspace {
            apply(preview().data().id()).data()
            val id =
                edits.history.value
                    .single()
                    .id
            val (a, b, c) = targets
            a.writeText("new\nmanual")
            assertNotNull(edits.undo(id))
            val review = assertNotNull(edits.merge.value)
            assertTrue(review.conflicts.isEmpty())
            c.writeText("raced")
            assertNotNull(edits.applyMerge(review.id, emptyMap()))
            assertEquals(listOf("new\nmanual", "new\nkeep", "raced"), contents())
            assertTrue(
                edits.history.value
                    .single()
                    .restored
                    .isEmpty(),
            )
            assertNotNull(edits.undo(id, setOf(0, 1)))
            val retry = assertNotNull(edits.merge.value)
            assertEquals(null, edits.applyMerge(retry.id, emptyMap()))
            assertEquals(listOf("old\r\nmanual", "old\r\nkeep", "raced"), contents())
            assertNotNull(edits.redo(id))
            val redo = assertNotNull(edits.merge.value)
            edits.clear()
            assertEquals(null, edits.merge.value)
            assertNotNull(edits.applyMerge(redo.id, emptyMap()))
            assertEquals("old\r\nkeep", b.readText())
        }

    @Test
    fun failedCustomMergeLeavesTheDraftReviewOpenButCannotBeReplayed() =
        workspace {
            apply(preview().data().id()).data()
            val id =
                edits.history.value
                    .single()
                    .id
            val (a, b, c) = targets
            a.writeText("manual\nkeep")
            assertNotNull(edits.undo(id))
            val review = assertNotNull(edits.merge.value)
            val results = mapOf(review.conflicts.single() to "manual + old\n")
            c.writeText("raced")
            assertNotNull(edits.applyMerge(review.id, emptyMap(), results))
            assertEquals(listOf("manual\nkeep", "new\nkeep", "raced"), contents())
            assertTrue(assertNotNull(edits.merge.value).submitted)
            c.writeText("new\nkeep")
            assertNotNull(edits.applyMerge(review.id, emptyMap(), results))
            assertEquals("new\nkeep", b.readText())
            assertTrue(
                edits.history.value
                    .single()
                    .restored
                    .isEmpty(),
            )
            edits.cancelMerge(review.id)
            assertEquals(null, edits.merge.value)
        }

    @Test
    fun rejectsDuplicatesBadTargetsAndStaleOrDirtyFilesBeforeApproval() =
        workspace {
            val a = targets.first()
            val b = targets[1]
            assertIs<ToolResult.Error>(preview(listOf(patch(a), patch(a, "./A.kt"))))
            assertIs<ToolResult.Error>(preview(listOf(patch(a), patch(b, "../B.kt"))))
            assertIs<ToolResult.Error>(preview(listOf(patch(a), patch(b, "missing"))))
            val id = preview().data().id()
            b.writeText("external")
            assertIs<ToolResult.Error>(apply(id))
            editor.value = EditorState(tabs = listOf(EditorTab(DocumentUri.file(b.path), b.name, isDirty = true)))
            assertIs<ToolResult.Error>(preview())
            editor.value = EditorState()
            every { session.editorViewModel.openDocumentContent(b.path) } returns "older open buffer"
            assertIs<ToolResult.Error>(preview())
            assertTrue(reviews.isEmpty())
            assertEquals("old\r\nkeep", a.readText())
            assertEquals("external", b.readText())
        }

    @Test
    fun denialPolicyAndLastMinuteConflictsLeaveEarlierTargetsUntouched() =
        workspace {
            val before = contents()
            decision = { false }
            val denied = preview().data().id()
            assertIs<ToolResult.Error>(apply(denied))
            assertIs<ToolResult.Error>(apply(denied))
            assertEquals(1, reviews.size)
            for (name in listOf("read_file", "write_file", "edit_files")) {
                val id = preview().data().id()
                decision = {
                    disabled = setOf(name)
                    true
                }
                assertIs<ToolResult.Error>(apply(id))
                assertIs<ToolResult.Error>(preview())
                disabled = emptySet()
            }
            assertEquals(before, contents())
            var writes = 0
            writing = { _, _ -> writes++ }
            decision = {
                targets.last().writeText("external")
                true
            }
            assertIs<ToolResult.Error>(apply(preview().data().id()))
            assertEquals(before.dropLast(1) + "external", contents())
            assertEquals(0, writes)
            assertTrue(indexed.isEmpty())
        }

    @Test
    fun midWriteFailureRestoresInReverseOrderAndKeepsTheRacingEdit() =
        workspace {
            val writes = mutableListOf<String>()
            writing = { name, _ ->
                writes.add(name)
                if (name == "C.kt") targets.last().writeText("external")
            }
            val failure = assertIs<ToolResult.Error>(apply(preview().data().id()))
            assertContains(failure.message, "Restored")
            assertTrue(edits.history.value.isEmpty())
            assertEquals(listOf("A.kt", "B.kt", "C.kt", "B.kt", "A.kt"), writes)
            assertEquals(listOf("old\r\nkeep", "old\r\nkeep", "external"), contents())
            assertTrue(indexed.isEmpty())
        }

    @Test
    fun rollbackReportsUnrestoredPathsAndStillRestoresOtherFiles() =
        workspace {
            writing = { name, _ ->
                if (name == "C.kt") {
                    targets[1].writeText("newer manual edit")
                    error("disk failure")
                }
            }
            val failure = assertIs<ToolResult.Error>(apply(preview().data().id()))
            assertContains(failure.message, "B.kt")
            assertEquals(failure.message, notices.single())
            assertEquals(listOf("old\r\nkeep", "newer manual edit", "old\r\nkeep"), contents())
        }

    @Test
    fun finalVerificationCatchesAnEarlierFileChangingWhileTheLastWriteSucceeds() =
        workspace {
            writing = { name, content ->
                if (name == "C.kt" && content.startsWith("new")) targets.first().writeText("external")
            }
            val failure = assertIs<ToolResult.Error>(apply(preview().data().id()))
            assertContains(failure.message, "A.kt")
            assertEquals(listOf("external", "old\r\nkeep", "old\r\nkeep"), contents())
            assertTrue(indexed.isEmpty())
        }

    @Test
    fun aFailedRestoreDoesNotStopRemainingRecoveryAttempts() =
        workspace {
            writing = { name, content ->
                if (name == "C.kt" || (name == "B.kt" && content.startsWith("old"))) error("disk failure")
            }
            val failure = assertIs<ToolResult.Error>(apply(preview().data().id()))
            assertContains(failure.message, "B.kt")
            assertEquals(listOf("old\r\nkeep", "new\nkeep", "old\r\nkeep"), contents())
        }

    @Test
    fun previewRejectsAnOversizedCombinedReviewOrOriginalFiles() =
        workspace {
            val large =
                targets.map {
                    val edits = JsonArray(listOf(FileEdit(1, 1, "x".repeat(50_000)).json()))
                    JsonObject(patch(it) + ("edits" to edits))
                }
            assertContains(assertIs<ToolResult.Error>(preview(large)).message, "diff too large")
            targets.last().writeText("x".repeat(4 * 1024 * 1024))
            assertContains(assertIs<ToolResult.Error>(preview()).message, "4 MiB")
            assertTrue(reviews.isEmpty())
        }

    @Test
    fun cancellationRollsBackBeforePropagating() =
        workspace {
            val before = contents()
            writing = { name, _ -> if (name == "B.kt") throw CancellationException("cancelled") }
            assertFailsWith<CancellationException> { apply(preview().data().id()) }
            assertEquals(before, contents())
        }

    @Test
    fun oldPreviewsExpireAndCannotMoveToAnotherProject() =
        workspace {
            val id = preview().data().id()
            repeat(8) { preview().data() }
            assertIs<ToolResult.Error>(apply(id))
            val fresh = preview().data().id()
            current = mockk<ProjectSession>()
            assertIs<ToolResult.Error>(apply(fresh))
            assertTrue(reviews.isEmpty())
        }
}
