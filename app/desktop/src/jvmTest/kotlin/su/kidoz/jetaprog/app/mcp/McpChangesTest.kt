package su.kidoz.jetaprog.app.mcp

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import su.kidoz.jetaprog.mcp.server.protocol.McpDispatcher
import su.kidoz.jetaprog.mcp.server.protocol.ServerInfo
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class McpChangesTest {
    private val editor = MutableStateFlow(EditorState())
    private val git = MutableStateFlow(GitState(branch = "main"))
    private var session = project()
    private var compact = false
    private var disabled = emptySet<String>()
    private val server = newProjectMcpServer(0) { it !in disabled }

    init {
        registerIdeTools(server, JvmFileSystem(), { session }, compact = { compact })
    }

    private fun project(): ProjectSession =
        mockk<ProjectSession>().also {
            every { it.editorViewModel.state } returns editor
            every { it.gitViewModel.state } returns git
            every { it.projectPath } returns "/project"
        }

    private fun issue(
        message: String,
        column: Int = 0,
    ): WorkspaceDiagnostic =
        WorkspaceDiagnostic(
            DocumentUri.file("/project/A.kt"),
            Diagnostic(
                TextRange(TextPosition(0, column), TextPosition(0, column + 1)),
                message,
                DiagnosticSeverity.ERROR,
                source = "compiler",
                code = "E1",
            ),
        )

    private suspend fun poll(
        since: String = "start",
        cursor: String? = null,
        tool: String = "get_diagnostics",
    ): ToolResult {
        val args =
            buildJsonObject {
                put("since", since)
                if (cursor != null) put("cursor", cursor)
            }
        return if (compact) {
            server.tools.execute(
                "inspect",
                buildJsonObject {
                    put("tool", tool)
                    put("arguments", args)
                },
            )
        } else {
            server.tools.execute(tool, args)
        }
    }

    private fun ToolResult.data() = requireNotNull(assertIs<ToolResult.Success>(this).structuredContent)

    private fun ToolResult.text() = (assertIs<ToolResult.Success>(this).content.single() as ToolContent.Text).text

    private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.rows(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun changesAreRelativeToEachClientAndIgnoreReordering() =
        runTest {
            val one = issue("first")
            val two = issue("second\nline")
            editor.value = EditorState(workspaceDiagnostics = listOf(one, two, one))
            val snapshot = poll()
            val a = snapshot.data().value("revision")
            assertContains(snapshot.text(), a)
            assertEquals(3, snapshot.data().rows("entries").size)
            editor.value = EditorState(workspaceDiagnostics = listOf(two, one, one))
            val quiet = poll(a).data()
            assertEquals(a, quiet.value("revision"))
            assertEquals("0", quiet.value("total"))
            assertTrue(quiet.rows("added").isEmpty() && quiet.rows("removed").isEmpty())
            editor.value = EditorState(workspaceDiagnostics = listOf(one, two, issue("first", 3)))
            val delta = poll(a)
            val b = delta.data().value("revision")
            assertNotEquals(a, b)
            assertContains(delta.data().rows("added").single(), "1:4-1:5")
            assertContains(delta.data().rows("removed").single(), "1:1-1:2")
            assertFalse("second" in delta.text())
            assertEquals(delta, poll(a))
            editor.value = EditorState()
            assertEquals(3, poll(b).data().rows("removed").size)
            assertEquals(3, poll(a).data().rows("removed").size)
        }

    @Test
    fun compactContinuationsAreBoundToSnapshotAndBaseline() =
        runTest {
            compact = true
            val base = poll().data().value("revision")
            editor.value = EditorState(workspaceDiagnostics = (1..45).map { issue("issue $it") })
            val first = poll(base).data()
            val cursor = first.value("nextCursor")
            assertFalse("revision" in first)
            assertEquals(20, first.rows("added").size)
            assertIs<ToolResult.Error>(poll("start", cursor))
            val second = poll(base, cursor).data()
            val last = poll(base, second.value("nextCursor")).data()
            assertEquals(45, listOf(first, second, last).flatMap { it.rows("added") }.distinct().size)
            assertEquals("0", poll(last.value("revision")).data().value("total"))
            editor.value = EditorState(workspaceDiagnostics = listOf(issue("new")))
            assertIs<ToolResult.Error>(poll(base, cursor))
            disabled = setOf("get_diagnostics")
            assertIs<ToolResult.Error>(poll(base))
        }

    @Test
    fun gitReportsBranchIndexWorkingTreeAndRenameChanges() =
        runTest {
            val file = GitChange("A.kt", GitChangeType.MODIFIED, false)
            git.value = git.value.copy(unstaged = listOf(file))
            val baseline = poll(tool = "git_status").data()
            val rev = baseline.value("revision")
            val unchanged = poll(rev, tool = "git_status")
            assertEquals("0", unchanged.data().value("total"))
            git.value =
                GitState(
                    branch = "next",
                    ahead = 2,
                    staged = listOf(GitChange("B.kt", GitChangeType.RENAMED, true, originalPath = "A.kt")),
                )
            val result = poll(rev, tool = "git_status").data()
            assertEquals(baseline.rows("entries"), result.rows("removed"))
            assertTrue(result.rows("added").any { "staged RENAMED" in it && "A.kt" in it && "B.kt" in it })
            assertTrue(result.rows("added").any { "next" in it && "ahead=2" in it })
            assertIs<ToolResult.Error>(poll(rev))
            assertIs<ToolResult.Error>(poll(tool = "git_status", cursor = "invalid"))
        }

    @Test
    fun expiredAndForeignRevisionsRequireFreshSnapshots() =
        runTest {
            val old = poll().data().value("revision")
            repeat(8) { index ->
                editor.value = EditorState(workspaceDiagnostics = listOf(issue("item $index")))
                poll().data()
            }
            assertContains(assertIs<ToolResult.Error>(poll(old)).message, "since=start")
            val current = poll().data().value("revision")
            session = project()
            assertIs<ToolResult.Error>(poll(current))
            assertIs<ToolResult.Error>(poll(""))
            assertNotEquals(current, poll().data().value("revision"))
        }

    @Test
    fun longRowsRemainDistinctWhenSwitchingPageBudgets() =
        runTest {
            val common = "🌲".repeat(COMPACT_BYTES)
            editor.value = EditorState(workspaceDiagnostics = listOf(issue(common + "first")))
            val snapshot = poll().data()
            val previous = snapshot.rows("entries").single()
            assertEquals("true", snapshot.value("clipped"))
            assertContains(previous, "sha256=")
            compact = true
            editor.value = EditorState(workspaceDiagnostics = listOf(issue(common + "second")))
            val first = poll(snapshot.value("revision")).data()
            val last = poll(snapshot.value("revision"), first.value("nextCursor")).data()
            val removed = (first.rows("removed") + last.rows("removed")).single()
            val added = (first.rows("added") + last.rows("added")).single()
            assertEquals(previous, removed)
            assertNotEquals(previous, added)
        }

    @Test
    fun compactWirePollConsumesTheSameRevisionAndOmitsUnchangedFindings() =
        runTest {
            val dispatcher = McpDispatcher(ServerInfo("test", "1"), server.tools)

            suspend fun request(since: String): JsonObject {
                val rpc =
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", 1)
                        put("method", "tools/call")
                        putJsonObject("params") {
                            put("name", if (compact) "inspect" else "get_diagnostics")
                            putJsonObject("arguments") {
                                if (compact) {
                                    put("tool", "get_diagnostics")
                                    putJsonObject("arguments") { put("since", since) }
                                } else {
                                    put("since", since)
                                }
                            }
                        }
                    }
                return requireNotNull(dispatcher.handle(rpc))
            }

            fun JsonObject.fields() = getValue("result").jsonObject.getValue("structuredContent").jsonObject
            val issues = (1..100).map { issue("Missing symbol $it") }
            editor.value = EditorState(workspaceDiagnostics = issues)
            val start = request("start")
            val revision = start.fields().value("revision")
            compact = true
            val unchanged = request(revision)
            assertEquals(revision, unchanged.fields().value("revision"))
            assertTrue(unchanged.toString().length * 20 < start.toString().length)
            editor.value = EditorState(workspaceDiagnostics = issues.dropLast(1))
            val delta = request(revision)
            assertContains(delta.fields().rows("removed").single(), "Missing symbol 100")
            assertFalse("Missing symbol 99" in delta.toString())
            println(
                "Diagnostic response bytes " +
                    listOf(start, unchanged, delta).map { it.toString().encodeToByteArray().size },
            )
        }

    @Test
    fun languageRowsAreStructuredAndBoundToTheSourceAndRange() =
        runTest {
            val history = McpChangeHistory()

            suspend fun report(
                rows: List<Int>,
                since: String = "start",
                path: String = "first",
                start: Int = 1,
                cursor: String? = null,
                source: String = "hash",
            ): ToolResult {
                val args =
                    buildJsonObject {
                        put("since", since)
                        put("startLine", start)
                        cursor?.let { put("cursor", it) }
                    }
                val report = LanguageReport(session, args, true, source, path, history)
                rows.forEach { line -> report.addItem(buildJsonObject { put("line", line) }) }
                return report.finish("Empty", "tokens")
            }
            val snapshot = report(listOf(1, 1, 2)).data()
            val revision = snapshot.value("revision")
            assertEquals(3, snapshot.getValue("entries").jsonArray.size)
            val change = report(listOf(2, 1, 3), revision, source = "new").data()
            assertEquals(
                "1",
                change
                    .getValue("removed")
                    .jsonArray
                    .single()
                    .jsonObject
                    .value("line"),
            )
            assertEquals(
                "3",
                change
                    .getValue("added")
                    .jsonArray
                    .single()
                    .jsonObject
                    .value("line"),
            )
            assertIs<ToolResult.Error>(report(emptyList(), revision, path = "second"))
            assertIs<ToolResult.Error>(report(emptyList(), revision, start = 3))
            val many = (1..30).toList()
            val page = report(many, revision).data()
            assertFalse("revision" in page)
            val cursor = page.value("nextCursor")
            assertIs<ToolResult.Error>(report(many, revision, cursor = cursor, source = "new"))
            assertTrue("revision" in report(many, revision, cursor = cursor).data())
        }

    @Test
    fun ordinaryCallsKeepTheirOriginalTextAndFields() =
        runTest {
            val empty = buildJsonObject {}
            val diagnostics = server.tools.execute("get_diagnostics", empty)
            assertEquals("No workspace problems.", diagnostics.text())
            assertFalse("revision" in diagnostics.data())
            val status = server.tools.execute("git_status", empty).text()
            assertContains(status, "branch: main")
            assertContains(status, "Unstaged:")
        }
}
