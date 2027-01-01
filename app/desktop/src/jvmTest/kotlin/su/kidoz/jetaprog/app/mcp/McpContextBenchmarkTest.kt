package su.kidoz.jetaprog.app.mcp

import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** Gate payload size and correctness. Record timing without making slow CI runners fail on a wall-clock threshold. */
class McpContextBenchmarkTest {
    @Test
    fun workspaceCandidatesFollowOnlyCurrentContentsAfterCacheEviction() {
        val index = JvmCallIndex()
        val files = MutableList(4000) { "class Caller$it { int run() { return Api.answer$it(); } }" }

        fun hits() = files.indices.filter { index.contains(files[it], "answer123") }
        val cold = measureTime { assertEquals(listOf(123), hits()) }
        val warm = measureTime { assertEquals(listOf(123), hits()) }
        files[123] = files[123].replace("answer123", "answer456")
        files[456] = files[456].replace("answer456", "answer123")
        assertEquals(listOf(456), hits())
        repeat(9000) { assertTrue(index.contains("class Fresh$it {}", "Fresh$it")) }
        assertEquals(listOf(456), hits())
        println("Caller candidates over ${files.size} files, cold $cold, warm $warm")
    }

    @Test
    fun largeReportPollCostTracksChangedRows() =
        runBlocking {
            val history = McpChangeHistory()
            val session = mockk<ProjectSession>()
            val rows = MutableList(2_000) { "src/file$it.kt:1:1 unused parameter" }

            suspend fun poll(
                since: String,
                cursor: String? = null,
            ) = assertIs<ToolResult.Success>(
                history.query(
                    session,
                    buildJsonObject {
                        put("since", since)
                        cursor?.let { put("cursor", it) }
                    },
                    false,
                    rows.asSequence(),
                ),
            ).structuredContent!!
            var cursor: String? = null
            var baseline = 0
            var entries = 0
            var revision: String?
            do {
                val page = poll("start", cursor)
                baseline += page.toString().encodeToByteArray().size
                entries += page.getValue("entries").jsonArray.size
                cursor = page.sourceString("nextCursor")
                revision = page.sourceString("revision")
            } while (cursor != null)
            assertEquals(rows.size, entries)
            val id = requireNotNull(revision)
            val elapsed =
                measureTime {
                    repeat(10) {
                        val response = poll(id)
                        assertEquals(id, response.sourceString("revision"))
                        assertTrue(response.toString().encodeToByteArray().size * 100 < baseline)
                    }
                }
            rows[300] = "src/file300.kt:2:1 unused parameter"
            val change = poll(id)
            assertEquals(1, change.getValue("removed").jsonArray.size)
            assertEquals(1, change.getValue("added").jsonArray.size)
            assertTrue(change.toString().encodeToByteArray().size * 100 < baseline)
            val bytes = change.toString().encodeToByteArray().size
            println("MCP 2000 rows, full $baseline bytes, one edit $bytes bytes, 10 unchanged polls $elapsed")
        }
}
