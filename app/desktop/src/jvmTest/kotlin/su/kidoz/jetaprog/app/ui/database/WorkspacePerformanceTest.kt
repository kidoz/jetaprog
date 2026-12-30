package su.kidoz.jetaprog.app.ui.database

import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** Exercise the largest selectable result and the first visible cells after a column reorder. */
internal class WorkspacePerformanceTest {
    @Test
    fun largeExplorerKeepsExpansionAndSearchIndependent() {
        val fields = List(25) { DatabaseColumn("col_$it", "text", false, it + 1) }
        val tables = List(500) { DatabaseTable("table_$it", "TABLE", fields) }
        val schemas = List(20) { DatabaseSchema(null, "tenant_$it", tables) }
        val key = SchemaTreeNode.schemaKey(schemas.last())
        val open = setOf(key, SchemaTreeNode.tableKey(key, tables.last()))
        val normal = SchemaRows(schemas, open, searching = false, openSchemas = false)
        assertEquals(545, normal.size)
        assertEquals("col_24: text", normal[544].label)
        val filtered = filterSchemas(schemas, "TENANT_19.TABLE_499.COL_24")
        val results = SchemaRows(filtered, emptySet(), searching = true, openSchemas = true)
        assertEquals(3, results.size)
        assertEquals("col_24: text", results[2].label)
        assertEquals("table_499", normal[519].label)
        val all = SchemaRows(schemas, emptySet(), searching = true, openSchemas = true)
        assertEquals(260020, all.size)
        assertEquals("col_24: text", all[all.size - 1].label)
    }

    @Test
    fun onlyMatchingRowsSupplyNumericKeys() {
        val fields = listOf(DatabaseResultColumn("bucket", "text"), DatabaseResultColumn("amount", "numeric"))
        var reads = 0
        val amounts = listOf("10", null, "2", "2", "invalid")
        val data =
            List(5000) { i ->
                object : AbstractList<String?>() {
                    override val size = 2

                    override fun get(index: Int): String? {
                        if (index == 0) return if (i % 1000 == 0) "match" else "other"
                        reads++
                        return amounts[i / 1000]
                    }
                }
            }
        val result = DatabaseQueryResult(fields, data, null, 1, false, emptyList())
        val layout = GridLayout(listOf(0, 1), sort = 1)
        val view = layout.project(result, "match", null)
        // The text filter needs the amount of each rejected row. Only five remaining rows need a sort key.
        assertEquals(data.size, reads)
        assertEquals(listOf(2000, 3000, 0, 4000, 1000), view.rows)
        assertEquals("2", view.result.rows.first()[1])
        assertEquals(listOf(4000, 0, 2000, 3000, 1000), layout.cycle(1).project(result, "match", null).rows)
        assertEquals(emptyList(), layout.project(result, "absent", null).rows)
    }

    @Test
    fun filteredNumericSort() {
        val fields = listOf(DatabaseResultColumn("bucket", "text"), DatabaseResultColumn("amount", "numeric"))
        val data =
            List(5000) { i ->
                listOf(if (i % 100 == 0) "match" else "other", "${(i * 163) % 5000}.0000123456789")
            }
        val result = DatabaseQueryResult(fields, data, null, 1, false, emptyList())
        val layout = GridLayout(listOf(0, 1), sort = 1)
        for (filter in listOf("match", "")) {
            val expected = data.indices.filter { filter.isEmpty() || it % 100 == 0 }.sortedBy { it * 163 % 5000 }
            repeat(12) { assertEquals(expected, layout.project(result, filter, null).rows) }
            val times =
                List(41) {
                    val start = System.nanoTime()
                    val observed = layout.project(result, filter, null).rows
                    val elapsed = System.nanoTime() - start
                    assertEquals(expected, observed)
                    elapsed
                }.sorted()
            println("SORT_GRID rows=${expected.size} median_ns=${times[20]} p95_ns=${times[38]}")
        }
    }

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
