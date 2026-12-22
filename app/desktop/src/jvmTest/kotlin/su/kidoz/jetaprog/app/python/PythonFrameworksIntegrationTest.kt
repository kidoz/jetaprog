package su.kidoz.jetaprog.app.python

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StructguruLogParserTest {
    @Test
    fun parsesStructguruJsonLinesFieldsAndSeverity() {
        val line =
            """{"request_id":"req-1","logger":"svc.mod","level":"WARN","severity":4,"timestamp":"2026-12-22T10:00:00Z","service":"checkout","message":"slow request","duration_ms":120}"""
        val record = StructguruLogParser.parseLine(line)
        requireNotNull(record)
        assertEquals("WARNING", record.level)
        assertEquals(30, record.levelRank)
        assertEquals("slow request", record.message)
        assertEquals("req-1", record.fields["request_id"])
        assertEquals("120", record.fields["duration_ms"])
        assertEquals("checkout", record.service)

        assertTrue(StructguruLogParser.hasStructuredLogs(listOf("starting...", line)))
        assertNull(StructguruLogParser.parseLine("2026-01-01 INFO plain text log"))
        assertNull(StructguruLogParser.parseLine("""{"arbitrary":"json without level"}"""))
    }

    @Test
    fun stripsAnsiPrefixAndMapsCriticalSeverity() {
        val json = """{"logger":"a","level":"CRITICAL","severity":2,"timestamp":"T","service":"s","message":"boom"}"""
        val line = "\u001B[32m$json\u001B[0m"
        val record = StructguruLogParser.parseLine(line)
        requireNotNull(record)
        assertEquals("CRITICAL", record.level)
        assertEquals(50, record.levelRank)
    }
}
