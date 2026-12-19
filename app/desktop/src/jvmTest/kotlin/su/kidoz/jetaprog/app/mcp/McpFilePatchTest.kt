package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.java.JavaLevels
import su.kidoz.jetaprog.app.build.java.standardScope
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.mcp.server.protocol.MCP_PROTOCOL_VERSION
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class McpFilePatchTest {
    private val session = mockk<ProjectSession>()
    private val files = JvmFileSystem()
    private val edits = McpEditHistory(files, { session }, { error(it) })
    private val editor = MutableStateFlow(EditorState())
    private var enabled = true
    private var review = false
    private var allow = true
    private val decisions = mutableListOf<Pair<McpSensitiveAction, String>>()
    private var duringReview: () -> Unit = {}
    private val server = newProjectMcpServer(0) { it != "write_file" || enabled }
    private lateinit var file: File

    private fun workspace(test: suspend () -> Unit) =
        runBlocking {
            val root = Files.createTempDirectory("mcp-patch").toRealPath().toFile()
            file = root.resolve("Example.kt")
            try {
                every { session.projectPath } returns root.path
                every { session.editorViewModel.state } returns editor
                every { session.editorViewModel.openDocumentContent(any()) } returns null
                every { session.reindexFile(any()) } returns Unit
                coEvery { session.editorViewModel.commitReviewedFiles(any(), any()) } coAnswers {
                    secondArg<suspend () -> Unit>().invoke()
                }
                registerIdeTools(
                    server,
                    files,
                    { session },
                    requireReview = { review },
                    compact = { true },
                    editHistory = edits,
                    approve = { action, message ->
                        decisions.add(action to message)
                        duringReview()
                        allow
                    },
                )
                test()
            } finally {
                server.stop()
                root.deleteRecursively()
            }
        }

    private fun patch(
        vararg edits: FileEdit,
        hash: String? = sourceSha256(file.readText()),
        path: String = file.name,
    ) = buildJsonObject {
        put("path", path)
        hash?.let { put("expectedSha256", it) }
        put("edits", JsonArray(edits.map { it.json() }))
    }

    private suspend fun write(args: JsonObject) = server.tools.execute("write_file", args)

    @Test
    fun appliesOneReviewedBatchAgainstOriginalCoordinatesAndReturnsTheNewBase() =
        workspace {
            file.writeText("one\r\ntwo\nthree\rfour")
            review = true
            val args =
                patch(
                    FileEdit(4, 1, "🌳"),
                    FileEdit(1, 0, "zero\r\n"),
                    FileEdit(2, 1, ""),
                )
            val result = assertIs<ToolResult.Success>(write(args))
            val expected = "zero\r\none\r\nthree\r🌳"
            assertEquals(expected, file.readText())
            val data = requireNotNull(result.structuredContent)
            assertEquals(JsonPrimitive(3), data["appliedEdits"])
            assertEquals(sourceSha256(expected), data.sourceString("sourceSha256"))
            val (action, preview) = decisions.single()
            assertEquals(McpSensitiveAction.REVIEW, action)
            assertContains(preview, """- "two\n"""")
            assertContains(preview, """+ "zero\r\n"""")
            assertContains(preview, "🌳")
            assertFalse("three" in preview)
            assertIs<ToolResult.Error>(write(args))
            assertEquals(1, decisions.size)
            assertIs<ToolResult.Success>(write(patch(FileEdit(4, 1, "last"), hash = data.sourceString("sourceSha256"))))
            assertEquals("zero\r\none\r\nthree\rlast", file.readText())
        }

    @Test
    fun undoChecksTheExactVersionAndTheEditorBeforeRestoringLineEndings() =
        workspace {
            val original = "line\r\nend"
            file.writeText(original)
            val args = patch(FileEdit(2, 1, "changed"))
            allow = false
            assertIs<ToolResult.Error>(write(args))
            assertTrue(edits.history.value.isEmpty())
            allow = true
            assertIs<ToolResult.Success>(write(args))
            val first = edits.history.value.single()
            assertEquals(listOf(file.name), first.paths)
            assertContains(first.diff, "changed")
            assertIs<ToolResult.Success>(write(patch(FileEdit(2, 1, "later"))))
            val second = edits.history.value.first()
            assertTrue(edits.undo(first.id) != null)
            assertEquals("line\r\nlater", file.readText())
            assertEquals(null, edits.undo(second.id))
            val tab = EditorTab(DocumentUri.file(file.path), file.name, isDirty = true)
            editor.value = EditorState(tabs = listOf(tab))
            assertTrue(edits.undo(first.id) != null)
            assertEquals("line\r\nchanged", file.readText())
            editor.value = EditorState()
            assertEquals(null, edits.undo(first.id))
            assertEquals(original, file.readText())
            assertTrue(edits.redo(second.id) != null)
            assertEquals(original, file.readText())
            assertEquals(null, edits.redo(first.id))
            assertEquals("line\r\nchanged", file.readText())
            assertEquals(null, edits.redo(second.id))
            assertEquals("line\r\nlater", file.readText())
        }

    @Test
    fun restoresAdjacentDeletionsInsertionsAndReplacementsInAnyOrder() =
        workspace {
            val original = "a\r\nb\nc\rd\ne"
            file.writeText(original)
            val args =
                patch(
                    FileEdit(5, 1, "longer🌳"),
                    FileEdit(2, 1, ""),
                    FileEdit(1, 1, ""),
                    FileEdit(3, 0, "insert\r"),
                    FileEdit(4, 1, "d\n"),
                )
            assertIs<ToolResult.Success>(write(args))
            val edit = edits.history.value.single()
            assertEquals(4, edit.parts.size)
            assertTrue(edits.undo(edit.id, emptySet()) != null)
            assertTrue(edits.undo(edit.id, setOf(0, 4)) != null)
            assertEquals("insert\rc\rd\nlonger🌳", file.readText())
            assertEquals(null, edits.undo(edit.id, setOf(3, 1)))
            assertEquals("b\ninsert\rc\rd\ne", file.readText())
            assertTrue(edits.undo(edit.id, setOf(1, 2)) != null)
            assertEquals(
                setOf(1, 3),
                edits.history.value
                    .single()
                    .restored,
            )
            file.writeText("external")
            assertTrue(edits.undo(edit.id, setOf(0)) != null)
            assertEquals("external", file.readText())
            file.writeText("b\ninsert\rc\rd\ne")
            assertEquals(null, edits.undo(edit.id, setOf(0)))
            assertEquals("a\r\nb\ninsert\rc\rd\ne", file.readText())
            assertEquals(null, edits.undo(edit.id))
            assertEquals(original, file.readText())
            assertTrue(
                edits.history.value
                    .single()
                    .undone,
            )
        }

    @Test
    fun redoUsesTheExactOriginalRangesAcrossRepeatedPartialRestores() =
        workspace {
            val original = "one\r\ntwo\nthree\rfour"
            file.writeText(original)
            val args =
                patch(
                    FileEdit(1, 1, ""),
                    FileEdit(2, 1, ""),
                    FileEdit(3, 0, "added🌳\r"),
                    FileEdit(4, 1, "longer value"),
                )
            assertIs<ToolResult.Success>(write(args))
            val id =
                edits.history.value
                    .single()
                    .id
            val applied = file.readText()
            assertTrue(edits.redo(id) != null)
            assertEquals(null, edits.undo(id))
            assertTrue(edits.redo(id, emptySet()) != null)
            assertTrue(edits.redo(id, setOf(0, 4)) != null)
            assertEquals(original, file.readText())
            assertEquals(null, edits.redo(id, setOf(1, 3)))
            assertEquals("one\r\nthree\rlonger value", file.readText())
            assertEquals(
                setOf(0, 2),
                edits.history.value
                    .single()
                    .restored,
            )
            assertTrue(edits.redo(id, setOf(1, 2)) != null)
            assertEquals(null, edits.undo(id, setOf(3)))
            assertEquals(null, edits.redo(id, setOf(2)))
            assertEquals("one\r\nadded🌳\rthree\rfour", file.readText())
            assertEquals(null, edits.redo(id))
            assertEquals(applied, file.readText())
            assertFalse(
                edits.history.value
                    .single()
                    .redoable,
            )
            assertEquals(null, edits.undo(id))
            assertEquals(original, file.readText())
            edits.clear()
            assertTrue(edits.redo(id) != null)
            assertEquals(1, decisions.size)
        }

    @Test
    fun wholeFileUndoGroupsSeparatedLinesAndPreservesFinalTerminators() =
        workspace {
            val original = "one\r\nkeep\nlast"
            file.writeText(original)
            val args =
                buildJsonObject {
                    put("path", file.name)
                    put("content", "longer\nkeep\nlast\r\n")
                }
            assertIs<ToolResult.Success>(write(args))
            val edit = edits.history.value.single()
            assertEquals(2, edit.parts.size)
            assertEquals(null, edits.undo(edit.id, setOf(0)))
            assertEquals("one\r\nkeep\nlast\r\n", file.readText())
            assertEquals(null, edits.undo(edit.id))
            assertEquals(original, file.readText())
            assertEquals(null, edits.redo(edit.id, setOf(1)))
            assertEquals("one\r\nkeep\nlast\r\n", file.readText())
            assertEquals(null, edits.redo(edit.id))
            assertEquals("longer\nkeep\nlast\r\n", file.readText())
        }

    @Test
    fun undoCreationRequiresAnUnchangedClosedRegularFile() =
        workspace {
            val args =
                buildJsonObject {
                    put("path", file.name)
                    put("content", "created")
                    put("expectedSha256", "missing")
                }
            assertIs<ToolResult.Success>(write(args))
            val edit = edits.history.value.single()
            assertTrue(edit.created)
            every { session.editorViewModel.openDocumentContent(file.path) } returns "created"
            assertTrue(edits.undo(edit.id) != null)
            every { session.editorViewModel.openDocumentContent(file.path) } returns null
            file.writeText("another")
            assertTrue(edits.undo(edit.id) != null)
            assertEquals("another", file.readText())
            file.writeText("created")
            assertEquals(null, edits.undo(edit.id))
            assertFalse(file.exists())
            assertTrue(
                edits.history.value
                    .single()
                    .undone,
            )
        }

    @Test
    fun redoCreationRequiresAFreePathAndNeverReplacesAnOpenDocumentOrLink() =
        workspace {
            val content = "created\r\n🌳"
            assertIs<ToolResult.Success>(
                write(
                    buildJsonObject {
                        put("path", file.name)
                        put("content", content)
                    },
                ),
            )
            val id =
                edits.history.value
                    .single()
                    .id
            assertEquals(null, edits.undo(id))
            every { session.editorViewModel.openDocumentContent(file.path) } returns "open"
            assertTrue(edits.redo(id) != null)
            assertFalse(file.exists())
            every { session.editorViewModel.openDocumentContent(file.path) } returns null
            file.writeText("somebody else's file")
            assertTrue(edits.redo(id) != null)
            assertEquals("somebody else's file", file.readText())
            assertTrue(file.delete())
            val target = file.resolveSibling("other.txt")
            if (runCatching { Files.createSymbolicLink(file.toPath(), target.toPath()) }.isSuccess) {
                assertTrue(edits.redo(id) != null)
                assertFalse(target.exists())
                assertTrue(Files.isSymbolicLink(file.toPath()))
                Files.delete(file.toPath())
            }
            assertTrue(
                edits.history.value
                    .single()
                    .undone,
            )
            assertEquals(null, edits.redo(id))
            assertEquals(content, file.readText())
            assertTrue(edits.redo(id) != null)
            assertEquals(null, edits.undo(id))
            assertFalse(file.exists())
        }

    @Test
    fun mergeCarriesIndependentSavedLinesThroughUndoAndRedo() =
        workspace {
            file.writeText("one\r\nkeep\nend")
            assertIs<ToolResult.Success>(
                write(
                    buildJsonObject {
                        put("path", file.name)
                        put("content", "longer🌳\r\nkeep\nend")
                    },
                ),
            )
            val id =
                edits.history.value
                    .single()
                    .id
            val disk = "header\nlonger🌳\r\nkeep\nmanual"
            file.writeText(disk)
            assertTrue(edits.undo(id) != null)
            val review = requireNotNull(edits.merge.value)
            assertFalse(review.toString().contains("manual"))
            assertTrue(review.conflicts.isEmpty())
            assertEquals(disk, file.readText())
            assertEquals(null, edits.applyMerge(review.id, emptyMap()))
            assertEquals("header\none\r\nkeep\nmanual", file.readText())
            assertTrue(edits.applyMerge(review.id, emptyMap()) != null)
            assertTrue(edits.redo(id) != null)
            val redo = requireNotNull(edits.merge.value)
            assertTrue(redo.redo)
            assertEquals(null, edits.applyMerge(redo.id, emptyMap()))
            assertEquals(disk, file.readText())
            assertEquals(1, decisions.size)
        }

    @Test
    fun identicalSavedResultCannotDeleteASecondOccurrence() =
        workspace {
            val original = "same\nend"
            file.writeText(original)
            assertIs<ToolResult.Success>(write(patch(FileEdit(1, 0, "same\n"))))
            val id =
                edits.history.value
                    .single()
                    .id
            file.writeText(original)
            assertTrue(edits.undo(id) != null)
            val review = requireNotNull(edits.merge.value)
            assertEquals(1, review.blocks.size)
            assertEquals(review.blocks.single().current, review.blocks.single().proposed)
            assertEquals(null, edits.applyMerge(review.id, emptyMap()))
            assertEquals(original, file.readText())
            assertEquals(null, edits.redo(id))
            assertEquals("same\nsame\nend", file.readText())
        }

    @Test
    fun explicitConflictChoicesAdvanceOnlyTheAcceptedParts() =
        workspace {
            file.writeText("a\nb\nc")
            val args = patch(FileEdit(1, 1, "longer\n"), FileEdit(2, 1, "B\n"), FileEdit(3, 1, "C"))
            assertIs<ToolResult.Success>(write(args))
            val id =
                edits.history.value
                    .single()
                    .id
            file.writeText("mine\nyours\nC")
            assertTrue(edits.undo(id) != null)
            val review = requireNotNull(edits.merge.value)
            assertEquals(setOf(0, 1), review.conflicts)
            assertTrue(edits.applyMerge(review.id, mapOf(0 to true)) != null)
            assertEquals("mine\nyours\nC", file.readText())
            assertEquals(null, edits.applyMerge(review.id, mapOf(0 to true, 1 to false)))
            assertEquals("a\nyours\nc", file.readText())
            assertEquals(
                setOf(0, 2),
                edits.history.value
                    .single()
                    .restored,
            )
            assertTrue(edits.redo(id, setOf(0)) != null)
            val redo = requireNotNull(edits.merge.value)
            assertEquals(null, edits.applyMerge(redo.id, emptyMap()))
            assertEquals("longer\nyours\nc", file.readText())
            assertEquals(
                setOf(2),
                edits.history.value
                    .single()
                    .restored,
            )
            assertTrue(edits.undo(id, setOf(1)) != null)
            val keep = requireNotNull(edits.merge.value)
            assertEquals(null, edits.applyMerge(keep.id, mapOf(1 to false)))
            assertEquals(
                setOf(2),
                edits.history.value
                    .single()
                    .restored,
            )
            assertEquals("longer\nyours\nc", file.readText())
        }

    @Test
    fun customResultsMixWithKeptAndProposedRegionsAndOnlyAdvanceChangedParts() =
        workspace {
            file.writeText("a\nb\nc\ntail")
            val args = patch(FileEdit(1, 1, "A\n"), FileEdit(2, 1, "B\n"), FileEdit(3, 1, "C\n"))
            assertIs<ToolResult.Success>(write(args))
            val id =
                edits.history.value
                    .single()
                    .id
            file.writeText("local1\nlocal2\nlocal3\nmanual")
            assertTrue(edits.undo(id) != null)
            val review = requireNotNull(edits.merge.value)
            val custom = "a + local1 🌳\r\nnext\n"
            assertEquals(null, edits.applyMerge(review.id, mapOf(1 to false, 2 to true), mapOf(0 to custom)))
            assertEquals(custom + "local2\nc\nmanual", file.readText())
            assertEquals(
                setOf(0, 2),
                edits.history.value
                    .single()
                    .restored,
            )
            assertEquals(null, edits.merge.value)
            assertTrue(edits.redo(id, setOf(0)) != null)
            val redo = requireNotNull(edits.merge.value)
            val block = redo.blocks.single { it.conflict == 0 }
            assertEquals(null, edits.applyMerge(redo.id, emptyMap(), mapOf(0 to block.current)))
            assertEquals(
                setOf(0, 2),
                edits.history.value
                    .single()
                    .restored,
            )
            assertEquals(custom + "local2\nc\nmanual", file.readText())
        }

    @Test
    fun editedRegionsRequireUniqueValidDecisionsAndAllowExplicitDeletion() =
        workspace {
            file.writeText("old\nrest")
            assertIs<ToolResult.Success>(write(patch(FileEdit(1, 1, "new\n"))))
            val id =
                edits.history.value
                    .single()
                    .id
            file.writeText("local\nrest")
            assertTrue(edits.undo(id) != null)
            val review = requireNotNull(edits.merge.value)
            assertTrue(edits.applyMerge(review.id, emptyMap(), mapOf(123 to "unknown")) != null)
            assertTrue(edits.applyMerge(review.id, mapOf(0 to true), mapOf(0 to "ambiguous")) != null)
            assertTrue(edits.applyMerge(review.id, emptyMap(), mapOf(0 to "\uD800")) != null)
            val oversized = "x".repeat(3 * MAX_WRITE_PREVIEW + 1)
            assertTrue(edits.applyMerge(review.id, emptyMap(), mapOf(0 to oversized)) != null)
            assertEquals("local\nrest", file.readText())
            assertEquals(null, edits.applyMerge(review.id, emptyMap(), mapOf(0 to "")))
            assertEquals("rest", file.readText())
            assertTrue(
                edits.history.value
                    .single()
                    .undone,
            )
            assertTrue(edits.redo(id) != null)
            val redo = requireNotNull(edits.merge.value)
            assertEquals(null, edits.applyMerge(redo.id, emptyMap(), mapOf(0 to "new + manual\n")))
            assertEquals("new + manual\nrest", file.readText())
            assertFalse(
                edits.history.value
                    .single()
                    .undone,
            )
        }

    @Test
    fun samePositionInsertionsRequireAChoiceAndDirtyEditorsCannotMerge() =
        workspace {
            file.writeText("a\nb\nc")
            assertIs<ToolResult.Success>(write(patch(FileEdit(1, 1, ""), FileEdit(2, 1, ""))))
            val id =
                edits.history.value
                    .single()
                    .id
            file.writeText("manual\nc")
            assertTrue(edits.undo(id) != null)
            val review = requireNotNull(edits.merge.value)
            assertEquals(1, review.conflicts.size)
            assertEquals("a\nb\n", review.blocks.single().proposed)
            val choices = mapOf(review.conflicts.single() to true)
            val tab = EditorTab(DocumentUri.file(file.path), file.name, isDirty = true)
            editor.value = EditorState(tabs = listOf(tab))
            assertTrue(edits.applyMerge(review.id, choices) != null)
            assertTrue(edits.undo(id) != null)
            assertEquals(null, edits.merge.value)
            assertEquals("manual\nc", file.readText())
            editor.value = EditorState()
            assertTrue(edits.undo(id) != null)
            val retry = requireNotNull(edits.merge.value)
            edits.cancelMerge(retry.id)
            assertTrue(edits.applyMerge(retry.id, choices) != null)
            assertEquals("manual\nc", file.readText())
            assertTrue(edits.undo(id) != null)
            val fresh = requireNotNull(edits.merge.value)
            assertEquals(null, edits.applyMerge(fresh.id, choices))
            assertEquals("a\nb\nc", file.readText())
        }

    @Test
    fun historyEvictsOldEditsAndDropsOversizedUndoData() =
        workspace {
            val change = ReviewedFileChange(file.path, "old", "new")
            repeat(21) { edits.record("write_file", listOf(change), "diff $it") }
            assertEquals(20, edits.history.value.size)
            assertEquals(
                "diff 1",
                edits.history.value
                    .last()
                    .diff,
            )
            edits.record("write_file", listOf(change.copy(before = "x".repeat(12 * 1024 * 1024))), "large")
            assertFalse(
                edits.history.value
                    .first()
                    .undoable,
            )
            edits.clear()
            assertTrue(edits.history.value.isEmpty())
        }

    @Test
    fun malformedConflictingAndOversizedPatchesNeverPromptOrPartiallyWrite() =
        workspace {
            file.writeText("a\nb\nc\n")
            val edit = FileEdit(1, 1, "new\n")
            val valid = patch(edit)
            val invalid =
                listOf(
                    patch(),
                    patch(edit, hash = null),
                    patch(edit, hash = "missing"),
                    patch(edit, hash = sourceSha256("old")),
                    patch(edit, path = "../outside"),
                    patch(edit, hash = "missing", path = "absent"),
                    patch(edit, FileEdit(1, 0, "duplicate")),
                    patch(FileEdit(1, 2, ""), FileEdit(2, 1, "overlap")),
                    patch(edit, FileEdit(4, 1, "")),
                    patch(edit, FileEdit(5, 0, "out")),
                    patch(FileEdit(0, 0, "x")),
                    patch(FileEdit(1, -1, "x")),
                    patch(FileEdit(1, Int.MAX_VALUE, "")),
                    patch(FileEdit(1, 1, "a\n")),
                    patch(edit.copy(continued = true)),
                    patch(edit.copy(text = "X".repeat(MAX_WRITE_PREVIEW + 1))),
                    JsonObject(valid + ("content" to JsonPrimitive("ambiguous"))),
                    JsonObject(valid + ("source" to JsonPrimitive("editor"))),
                    JsonObject(valid + ("edits" to JsonArray(List(201) { edit.json() }))),
                )
            for (request in invalid) assertIs<ToolResult.Error>(write(request))
            assertTrue(decisions.isEmpty())
            assertEquals("a\nb\nc\n", file.readText())
            assertFalse(file.resolveSibling("absent").exists())
        }

    @Test
    fun denialDiskChangesDirtyBuffersAndRevocationPreventReplacement() =
        workspace {
            file.writeText("base")
            val request = patch(FileEdit(1, 1, "updated"))
            allow = false
            assertIs<ToolResult.Error>(write(request))
            assertEquals(McpSensitiveAction.EDIT, decisions.single().first)
            assertEquals("base", file.readText())
            allow = true
            duringReview = { file.writeText("terminal") }
            assertIs<ToolResult.Error>(write(request))
            assertEquals("terminal", file.readText())
            file.writeText("base")
            duringReview = {
                val tab = EditorTab(DocumentUri.file(file.path), file.name, isDirty = true)
                editor.value = EditorState(tabs = listOf(tab))
            }
            assertIs<ToolResult.Error>(write(request))
            assertIs<ToolResult.Error>(write(request))
            assertEquals(3, decisions.size)
            editor.value = EditorState()
            duringReview = { enabled = false }
            assertIs<ToolResult.Error>(write(request))
            assertEquals("base", file.readText())
        }

    @Test
    fun javaPreflightValidatesTheReconstructedSource() =
        workspace {
            val root = file.parentFile
            val path = "src/main/R.java"
            file = root.resolve(path)
            file.parentFile.mkdirs()
            file.writeText("class R {\n}\n")
            val level = standardScope(".", "main").copy(version = 8, api = 8)
            every { session.javaLevels } returns
                MutableStateFlow(JavaLevels(root.invariantSeparatorsPath, listOf(level)))
            allow = false
            assertIs<ToolResult.Error>(
                write(patch(FileEdit(2, 0, "  Object value() { return java.util.List.of(); }\n"), path = path)),
            )
            assertContains(decisions.single().second, "java.util.List.of unavailable in the Java 8 API")
            assertEquals("class R {\n}\n", file.readText())
        }

    @Test
    fun completedReadEditsCanBeAppliedToTheSameBaseWithoutResendingTheFile() =
        workspace {
            val original = "head\r\nkeep\nmiddle\nlast"
            val updated = "changed\r\nkeep\nlast"
            file.writeText(original)

            suspend fun read(since: String): JsonObject {
                val result =
                    server.tools.execute(
                        "read_file",
                        buildJsonObject {
                            put("path", file.name)
                            put("since", since)
                        },
                    )
                return requireNotNull(assertIs<ToolResult.Success>(result).structuredContent)
            }
            val baseline = read("start")
            file.writeText(updated)
            val delta = read(requireNotNull(baseline.sourceString("revision")))
            val target = file.resolveSibling("Copy.kt")
            target.writeText(original)
            val args =
                buildJsonObject {
                    put("path", target.name)
                    put("expectedSha256", delta.getValue("baseSha256"))
                    put("edits", delta.getValue("edits"))
                }
            val written = assertIs<ToolResult.Success>(write(args))
            assertEquals(updated, target.readText())
            assertEquals(delta["sourceSha256"], written.structuredContent?.get("sourceSha256"))
            assertFalse("keep" in decisions.single().second)
        }

    @Test
    fun emptyFileAndFinalLineBoundariesRoundTrip() =
        workspace {
            file.writeText("")
            assertIs<ToolResult.Success>(write(patch(FileEdit(1, 0, "first\n"))))
            assertIs<ToolResult.Success>(write(patch(FileEdit(2, 0, "last"))))
            assertEquals("first\nlast", file.readText())
            assertIs<ToolResult.Success>(write(patch(FileEdit(1, 2, ""))))
            assertEquals("", file.readText())
        }

    @Test
    fun authenticatedCompactClientAppliesOneSmallEditToALargeFile() =
        workspace {
            val original = (1..10000).joinToString("") { "untouched line $it\n" }
            file.writeText(original)
            server.start()
            HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build().use { client ->
                fun request(arguments: JsonObject): String =
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", 1)
                        put("method", "tools/call")
                        putJsonObject("params") {
                            put("name", "write_file")
                            put("arguments", arguments)
                        }
                    }.toString()

                fun send(body: String): JsonObject {
                    val http =
                        HttpRequest
                            .newBuilder(URI(requireNotNull(server.endpoint)))
                            .timeout(Duration.ofSeconds(10))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer ${server.authToken}")
                            .header("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build()
                    val response = client.send(http, HttpResponse.BodyHandlers.ofString())
                    assertEquals(200, response.statusCode())
                    return Json.parseToJsonElement(response.body()).jsonObject
                }

                val line = "untouched line 5000\n"
                val changed = original.replace(line, "updated\n")
                val full =
                    request(
                        buildJsonObject {
                            put("path", file.name)
                            put("content", changed)
                            put("expectedSha256", sourceSha256(original))
                        },
                    )
                val small = request(patch(FileEdit(5000, 1, "updated\n")))
                val malformed = request(patch(FileEdit(5000, -1, "invalid")))
                assertTrue("error" in send(malformed))
                assertTrue(decisions.isEmpty())
                val result = send(small).getValue("result").jsonObject
                assertEquals(JsonPrimitive(false), result["isError"])
                assertEquals(changed, file.readText())
                assertEquals(
                    sourceSha256(changed),
                    result.getValue("structuredContent").jsonObject.sourceString("sourceSha256"),
                )
                assertFalse("untouched line 4999" in decisions.single().second)
                assertTrue(decisions.single().second.length < 200)
                assertEquals(JsonPrimitive(true), send(small).getValue("result").jsonObject["isError"])
                assertEquals(1, decisions.size)
                println("Write request bytes ${full.encodeToByteArray().size} -> ${small.encodeToByteArray().size}")
                assertTrue(small.length * 100 < full.length)
            }
        }
}
