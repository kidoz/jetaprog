package su.kidoz.jetaprog.app.ui.database

import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** Exercise the largest selectable result and the first visible cells after a column reorder. */
internal class WorkspacePerformanceTest {
    @Test
    fun projectingAndPagingOnlyTouchRequestedCells() {
        var reads = 0
        val row =
            object : AbstractList<String>() {
                override val size: Int get() = 96

                override fun get(index: Int): String {
                    reads++
                    return index.toString()
                }
            }
        val fields = List(96) { DatabaseResultColumn("field_$it", "text") }
        val data = DatabaseQueryResult(fields, List(5000) { row }, null, 1, false, emptyList())
        val page = GridLayout(fields.indices.reversed().toList()).project(data, "", null).page(9)
        assertEquals(0, reads)
        assertEquals(
            "95",
            page.result.rows
                .first()
                .first(),
        )
        assertEquals(1, reads)
    }

    @Test
    fun projectWideResults() {
        val columns = List(96) { DatabaseResultColumn("field_$it", "int4") }
        val rows = List(5000) { row -> List(columns.size) { column -> (row * 100 + column).toString() } }
        val data = DatabaseQueryResult(columns, rows, null, 1, false, emptyList())
        val view = GridLayout(columns.indices.reversed().toList())

        fun readViewport() {
            val page = view.project(data, "", null).page(6)
            assertEquals(3000, page.rows.first())
            assertEquals(500, page.rows.size)
            for (i in 0 until 50) {
                for (j in 0 until 12) assertEquals(rows[3000 + i][95 - j], page.result.rows[i][j])
            }
        }
        repeat(5) { readViewport() }
        val samples = List(21) { measureNanoTime { readViewport() } }.sorted()
        println("WORKSPACE_5000x96 median_ns=${samples[10]} p95_ns=${samples[19]}")
        val sorted = view.copy(sort = 1, descending = true).project(data, "4999", null)
        assertEquals(4999, sorted.rows.first())
        assertEquals(
            "499995",
            sorted.result.rows
                .first()
                .first(),
        )
    }
}
