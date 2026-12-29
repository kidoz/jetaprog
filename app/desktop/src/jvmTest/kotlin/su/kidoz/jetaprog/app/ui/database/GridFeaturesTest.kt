package su.kidoz.jetaprog.app.ui.database

import org.junit.jupiter.api.io.TempDir
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.GridChanges
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.SqlTransaction
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.database.commands
import su.kidoz.jetaprog.app.database.moveEdit
import su.kidoz.jetaprog.app.database.retainSnapshot
import su.kidoz.jetaprog.app.database.snapshots
import su.kidoz.jetaprog.app.database.stage
import su.kidoz.jetaprog.app.database.withoutEdits
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.SqlSchemaCompletion
import java.io.File
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class GridFeaturesTest {
    private val columns = listOf(DatabaseResultColumn("id", "int8"), DatabaseResultColumn("note", "text"))
    private val result =
        DatabaseQueryResult(
            columns,
            listOf(listOf("12", "a"), listOf("2", "b"), listOf(null, "c")),
            null,
            10L,
            false,
            emptyList(),
        )
    private val profile = DatabaseConnectionProfile.create()
    private val table = DatabaseTable("orders", "TABLE", listOf(DatabaseColumn("id", "int8", false, 1)))
    private val schema = DatabaseSchema(null, "sales", listOf(table))
    private val run = SqlRun(1, QueryContext(profile.id, profile.name, 500, false), SqlChoice("SELECT 1"), "sales")

    @Test
    fun projectionsPreserveSourceIdentity() {
        val layout = GridLayout(listOf(0, 1))
        val ascending = layout.cycle(0)
        val desc = ascending.cycle(0)
        assertEquals(listOf(1, 0, 2), ascending.project(result, "", null).rows)
        assertEquals(listOf(0, 1, 2), desc.project(result, "", null).rows)
        assertEquals(layout, desc.cycle(0))
        val reordered = ascending.move(1, -1)
        assertEquals(listOf(1, 0), reordered.visible)
        assertEquals(listOf(0, 1), reordered.copy(frozen = 0).visible)
        val hidden = reordered.toggle(0)
        assertEquals(listOf(1), hidden.toggle(1).visible)
        assertTrue(hidden.project(result, "12", null).rows.isEmpty())
        val changes = GridChanges(1).change(1, 1, "b", null)
        val view = reordered.project(result, "b", changes)
        assertEquals(listOf(1), view.rows)
        assertEquals(listOf(null, "2"), view.result.rows.single())
        assertEquals("b", result.rows[1][1])
        assertTrue(layout.resize(1, -10f).widths.getValue(1) > 0)
    }

    @Test
    fun rectangularPasteUsesSourceCoordinatesAndRejectsPartialWrites() {
        val reordered = GridLayout(listOf(1, 0)).cycle(0).project(result, "", null)
        val block = SelectedCell(1, 1, "id", "int8", "12", 0, 0)
        val base = GridChanges(3)
        val text = "\"A\tB\"\t10\r\n\"C\nD\"\t11\r\n"
        val changes = block.paste(text, reordered, result, base)
        assertEquals(mapOf(0 to "10", 1 to "A\tB"), changes.updates[1])
        assertEquals(mapOf(0 to "11", 1 to "C\nD"), changes.updates[0])
        assertEquals("b\t2\na\t12", block.copyCells(reordered.result))
        val fill = block.paste("NULL", reordered, result, base)
        assertEquals(mapOf(0 to "NULL", 1 to "NULL"), fill.updates[1])
        assertFails { block.paste("A\tB\nC", reordered, result, base) }
        assertFails { block.paste("A\tB", reordered, result, base) }
        assertFails { block.paste(text, reordered, result, base.remove(0)) }
        val last = SelectedCell(2, 1, "id", "int8", null)
        assertFails { last.paste(text, reordered, result, base) }
        assertEquals(0, base.size)
    }

    @Test
    fun editHistoryIsIsolatedByPreviewAndClearsAfterNewWork() {
        val first = GridChanges(1).change(0, 1, "a", "b")
        val second = first.remove(2)
        val tx = SqlTransaction("token", "doc", "id").stage(first).stage(second)
        assertEquals(tx, tx.moveEdit(2, false))
        val prior = tx.moveEdit(1, false)
        assertEquals(first, prior.changes)
        assertEquals(second, prior.moveEdit(1, true).changes)
        assertEquals(null, prior.moveEdit(1, false).changes)
        assertTrue(prior.stage(first.remove(1)).redo.isEmpty())
        assertTrue(tx.withoutEdits().undo.isEmpty())
        val many = (1..100).fold(tx) { state, i -> state.stage(first.change(0, 1, "a", i.toString())) }
        assertEquals(30, many.undo.size)
    }

    @Test
    fun pagesKeepOriginalRowsAndCoordinates() {
        val data = result.copy(rows = List(1003) { listOf(it.toString(), "item $it") })
        val layout = GridLayout(listOf(0, 1))
        val plain = layout.project(data, "", null)
        assertTrue(data === plain.result)
        val reversed = layout.cycle(0).cycle(0).project(data, "", null)
        assertEquals(listOf(2, 1, 0), reversed.page(2).rows)
        assertTrue(
            reversed
                .page(1)
                .result.rows
                .first() === data.rows[502],
        )
        assertEquals(500, reversed.page(0).rows.size)
    }

    @Test
    fun savedLayoutDoesNotPersistSortOrValues() {
        val key = UUID.randomUUID().toString()
        val default = GridLayout(listOf(0, 1))
        val layout = default.move(1, -1).copy(frozen = 1).resize(0, 210f)
        try {
            saveLayout(key, layout.cycle(0))
            assertEquals(layout, loadLayout(key, default))
            val incompatible = GridLayout(listOf(0))
            assertEquals(incompatible, loadLayout(key, incompatible))
        } finally {
            Preferences.userNodeForPackage(GridLayout::class.java).remove(key)
        }
    }

    @Test
    fun snapshotsAreBoundedAndKeepOriginalRows() {
        var state = DatabaseState()
        repeat(5) { index ->
            state =
                state
                    .copy(
                        run = run.copy(id = index.toLong()),
                        result = result,
                        showPinned = false,
                    ).retainSnapshot()
        }
        assertEquals(listOf(0L, 1L, 2L, 3L), state.snapshots().map { it.run.id })
        assertFalse(state.showPinned)
    }

    @Test
    fun reviewUsesBindingsAndQuotesIdentifiers() {
        val snapshot =
            result.copy(
                columns = listOf(DatabaseResultColumn("a\"b", "text")) + columns + columns.take(1),
                rows = listOf(listOf("old", "kept", "(0,1)", "17")),
            )
        val target = run.copy(table = "sales.orders", transaction = "tx")
        val change = GridChanges(1).change(0, 0, "old", "O'Brien").change(0, 1, "kept", null)
        val command = change.commands(target, snapshot).single()
        assertTrue("\"a\"\"b\" = :field_0" in command.sql)
        assertTrue("\"id\" = NULL" in command.sql)
        assertFalse("O'Brien" in command.sql || "O'Brien" in change.toString())
        assertEquals("O'Brien", command.values["field_0"])
        assertFails { change.commands(target.copy(id = 2), snapshot) }
    }

    @Test
    fun aliasesAndDdlUseTheChosenSchema() {
        val other = schema.copy(name = "public")
        val sql = "SELECT a.id FROM sales.orders a JOIN public.orders b ON a.id=b.id"
        val schemas = listOf(other, schema)

        fun definitions(at: Int) = SqlSchemaCompletion.definitions(sql, at, profile.dialect, schemas)
        assertEquals(schema, definitions(sql.indexOf("a.id") + 2).single().first)
        assertEquals(other, definitions(sql.lastIndexOf("b.id") + 2).single().first)
        val plain = "SELECT * FROM orders"
        assertEquals(2, SqlSchemaCompletion.definitions(plain, plain.length, DatabaseDialect.POSTGRESQL, schemas).size)
        val designer = TableStructure(profile, schema, table)
        assertEquals(
            """ALTER TABLE "sales"."orders" ADD COLUMN "a""b" integer;""",
            designer.ddl("Add column", "a\"b", "", "integer"),
        )
        assertEquals(null, designer.ddl("Add column", "new", "", "unknown"))
        assertTrue(designer.ddl("Create index", "by_id", "id", "").orEmpty().startsWith("CREATE INDEX"))
    }

    @Test
    fun executionPlanKeepsEstimatedCostAndIndentation() {
        val data =
            result.copy(
                rows =
                    listOf(
                        listOf("Sort  (cost=1.20..35.40 rows=5 width=8)"),
                        listOf("  ->  Seq Scan  (cost=0.00..20.35 rows=5 width=8)"),
                    ),
            )
        assertEquals(listOf(35.4, 20.35), planLines(data).map { it.cost })
        assertEquals(1, planLines(data).last().depth)
    }

    @Test
    fun transferPreservesQuotesNullsAndOrder(
        @TempDir dir: File,
    ) = kotlinx.coroutines.runBlocking<Unit> {
        val data = result.copy(rows = listOf(listOf("42", "a,\"b\"\n<&"), listOf("73", ""), listOf("83", null)))
        for (format in listOf("csv", "json", "xlsx")) {
            val file = File(dir, "data.$format")
            exportRows(file, data)
            assertFails { exportRows(file, data) }
            val loaded = importRows(file)
            assertEquals(columns.map { it.label }, loaded.headers)
            assertEquals(data.rows.first(), loaded.rows.first())
            assertEquals(if (format == "csv") "" else null, loaded.rows.last()[1])
            assertEquals(mapOf(0 to "a,\"b\"\n<&", 1 to "42"), loaded.mapTo(listOf(1, 0)).first())
            assertFails { loaded.mapTo(listOf(1, 1)) }
        }
        assertFails { parseCsv("a,b\n1") }
        assertFails { parseCsv("a,a\n1,2") }
        assertFails { parseCsv("a\n\"open") }
    }
}
