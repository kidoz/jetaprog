package su.kidoz.jetaprog.app.mcp

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class McpFileSyncTest {
    private var compact = false
    private var enabled = true
    private val server = newProjectMcpServer(0) { enabled }
    private lateinit var file: File
    private lateinit var session: ProjectSession
    private var buffer: String? = null

    private fun project() =
        mockk<ProjectSession>().also {
            every { it.projectPath } returns file.parent
            every { it.editorViewModel.state } returns MutableStateFlow(EditorState())
            every { it.editorViewModel.openDocumentContent(file.path) } answers { buffer }
        }

    private fun workspace(test: suspend () -> Unit) =
        runTest {
            val root = Files.createTempDirectory("mcp-file-sync").toRealPath().toFile()
            try {
                file = root.resolve("Example.kt")
                session = project()
                registerIdeTools(server, JvmFileSystem(), { session }, compact = { compact })
                test()
            } finally {
                root.deleteRecursively()
            }
        }

    private suspend fun read(
        since: String = "start",
        cursor: String? = null,
        source: String = "disk",
        path: String = file.name,
        startLine: Int? = null,
    ) = server.tools.execute(
        "read_file",
        buildJsonObject {
            put("path", path)
            put("source", source)
            put("since", since)
            cursor?.let { put("cursor", it) }
            startLine?.let { put("startLine", it) }
        },
    )

    private fun ToolResult.data(): JsonObject {
        val result = assertIs<ToolResult.Success>(this)
        val data = requireNotNull(result.structuredContent)
        assertEquals(data, Json.parseToJsonElement((result.content.single() as ToolContent.Text).text))
        return data
    }

    private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content

    private suspend fun pages(since: String = "start"): List<JsonObject> =
        buildList {
            var cursor: String? = null
            do {
                val page = read(since, cursor).data()
                cursor = page.sourceString("nextCursor")
                assertEquals(cursor == null, "revision" in page)
                assertEquals(cursor != null, page.value("clipped").toBoolean())
                add(page)
                check(size < 100)
            } while (cursor != null)
        }

    /** Apply exactly what a client sees, retaining original line separators and joining continued replacements. */
    private fun apply(
        before: String,
        pages: List<JsonObject>,
    ): String {
        val starts = mutableListOf(0)
        Regex("\\r\\n|[\\n\\r]").findAll(before).forEach { starts.add(it.range.last + 1) }
        if (starts.last() < before.length) starts.add(before.length)
        val output = StringBuilder(before)
        val pending = StringBuilder()
        var boundary = Int.MAX_VALUE
        for (page in pages) {
            assertEquals(sourceSha256(before), page.value("baseSha256"))
            for (part in page.getValue("edits").jsonArray) {
                val edit = part.jsonObject
                pending.append(edit.value("text"))
                if (edit["continued"]?.jsonPrimitive?.content == "true") continue
                val index = edit.value("startLine").toInt() - 1
                val end = index + edit.value("deleteCount").toInt()
                assertTrue(end <= boundary)
                output.replace(starts[index], starts[end], pending.toString())
                pending.clear()
                boundary = index
            }
        }
        assertTrue(pending.isEmpty())
        assertEquals(pages.last().value("sourceSha256"), sourceSha256(output.toString()))
        return output.toString()
    }

    @Test
    fun sparseEditsOmitContextAndSupportIndependentReaders() =
        workspace {
            val lines = (1..3000).map { "unchanged $it\r\n" }
            val before = lines.joinToString("")
            file.writeText(before)
            val start = pages()
            assertEquals(before, start.joinToString("") { it.value("text") })
            val revision = start.last().value("revision")
            val quiet = pages(revision).single()
            assertEquals(revision, quiet.value("revision"))
            assertTrue(quiet.getValue("edits").jsonArray.isEmpty())
            val after =
                lines
                    .toMutableList()
                    .apply {
                        removeAt(2950)
                        add(1510, "added\r\n")
                        set(2, "edited\n")
                    }.joinToString("")
            file.writeText(after)
            val delta = pages(revision)
            assertEquals(after, apply(before, delta))
            assertFalse("unchanged" in delta.toString())
            assertEquals(
                3,
                delta
                    .single()
                    .getValue("edits")
                    .jsonArray.size,
            )
            val second = delta.single().value("revision")
            assertNotEquals(revision, second)
            file.writeText("")
            assertEquals("", apply(before, pages(revision)))
            assertEquals("", apply(after, pages(second)))
        }

    @Test
    fun compactPagesPreserveLongReplacementsAndRejectStaleCursors() =
        workspace {
            compact = true
            val before = "keep\rold\nlast"
            file.writeText(before)
            val revision = read().data().value("revision")
            val after = "keep\r" + "x".repeat(COMPACT_BYTES - 1) + "🌲".repeat(2200) + "\r\nlast"
            file.writeText(after)
            val delta = pages(revision)
            assertTrue(delta.size >= 3)
            assertEquals(after, apply(before, delta))
            val cursor = delta.first().value("nextCursor")
            assertIs<ToolResult.Error>(read("start", cursor))
            assertIs<ToolResult.Error>(read(revision, "invalid"))
            val snapshot = pages()
            assertEquals(after, snapshot.joinToString("") { it.value("text") })
            file.writeText("modified again")
            assertIs<ToolResult.Error>(read(revision, cursor))
            assertIs<ToolResult.Error>(read(cursor = snapshot.first().value("nextCursor")))
            assertEquals("modified again", apply(before, pages(revision)))
        }

    @Test
    fun editPagesResumeAtAnExactBoundaryAndKeepDescendingCoordinates() =
        workspace {
            compact = true
            val before = (1..90).joinToString("") { "line $it\n" }
            val after = (1..90).joinToString("") { if (it % 2 == 0) "update $it\n" else "line $it\n" }
            file.writeText(before)
            val revision = read().data().value("revision")
            file.writeText(after)
            val delta = pages(revision)
            assertEquals(listOf(20, 20, 5), delta.map { it.getValue("edits").jsonArray.size })
            assertEquals(after, apply(before, delta))
            val cursor = delta.first().value("nextCursor")
            assertIs<ToolResult.Error>(read(revision, "21:" + cursor.substringAfter(':')))
            compact = false
            assertEquals(after, apply(before, listOf(delta.first(), read(revision, cursor).data())))
        }

    @Test
    fun revisionsRespectPathSessionSourceAndPolicy() =
        workspace {
            file.writeText("disk")
            buffer = "draft"
            val revision = read().data().value("revision")
            val other = file.resolveSibling("Other.kt").apply { writeText("disk") }
            assertIs<ToolResult.Error>(read(revision, path = other.name))
            assertIs<ToolResult.Error>(read(revision, source = "editor"))
            assertIs<ToolResult.Error>(read(revision, startLine = 1))
            assertIs<ToolResult.Error>(read(startLine = 1))
            val draft = read(source = "editor").data().value("revision")
            buffer = "unsaved"
            assertEquals("unsaved", apply("draft", listOf(read(draft, source = "editor").data())))
            assertEquals("disk", file.readText())
            buffer = null
            assertIs<ToolResult.Error>(read(draft, source = "editor"))
            session = project()
            assertIs<ToolResult.Error>(read(revision))
            enabled = false
            assertIs<ToolResult.Error>(read())
        }

    @Test
    fun emptyFilesMixedSeparatorsAndDuplicateLinesRoundTrip() =
        workspace {
            val random = Random(31)
            var before = ""
            file.writeText(before)
            var revision = read().data().value("revision")
            repeat(80) {
                val parts = listOf("foo", "bar", "🌲", "\r", "\n", "\r\n", "\n\n")
                val after = List(random.nextInt(80)) { parts.random(random) }.joinToString("")
                file.writeText(after)
                val delta = pages(revision)
                assertEquals(after, apply(before, delta))
                revision = delta.last().value("revision")
                before = after
            }
        }

    @Test
    fun historyIsBoundedAndOversizedFilesKeepOrdinaryReads() =
        workspace {
            file.writeText("initial")
            val revision = read().data().value("revision")
            repeat(32) {
                file.writeText("update $it")
                read().data()
            }
            assertContains(assertIs<ToolResult.Error>(read(revision)).message, "since=start")
            file.writeText("\n".repeat(50_001))
            assertIs<ToolResult.Error>(read())
            assertIs<ToolResult.Success>(server.tools.execute("read_file", buildJsonObject { put("path", file.name) }))
        }
}
