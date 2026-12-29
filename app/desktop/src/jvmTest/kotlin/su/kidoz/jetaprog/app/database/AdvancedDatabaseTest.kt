package su.kidoz.jetaprog.app.database

import su.kidoz.jetaprog.app.ui.database.comparePlanLines
import su.kidoz.jetaprog.app.ui.database.planLines
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SqlCommand
import su.kidoz.jetaprog.database.SqlParameters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class AdvancedDatabaseTest {
    private val context = QueryContext("pg", "Demo", 100, false)
    private val source = SqlRun(1, context, SqlChoice("SELECT label, id FROM model"), "Demo")
    private val dest = source.copy(id = 2, transaction = "owner", table = "customers", previewLimit = 100)
    private val id = DatabaseResultColumn("id", "int4")
    private val label = DatabaseResultColumn("label", "text")
    private val data =
        DatabaseQueryResult(
            listOf(label, id),
            listOf(listOf("new", "2"), listOf(null, "3")),
            null,
            1,
            false,
            emptyList(),
        )
    private val target =
        PinnedResult(
            dest,
            data.copy(
                columns = listOf(id, label, DatabaseResultColumn("ctid", "text"), DatabaseResultColumn("xmin", "text")),
                rows = listOf(listOf("1", "keep", "(0,1)", "9"), listOf("2", "before", "(0,2)", "9")),
            ),
        )

    @Test
    fun keyMatchPreservesVersionsAndOmitsDeletes() {
        val pinned = PinnedResult(source, data)
        val delta = compareRows(pinned, target, "id")
        assertNull(delta.issue)
        assertEquals(1, delta.destinationOnly)
        val selected = assertNotNull(delta.stage(2, setOf(0, 1)))
        assertTrue(selected.deletes.isEmpty())
        assertEquals(mapOf(1 to mapOf(1 to "new")), selected.updates)
        assertEquals(listOf(mapOf(0 to "3", 1 to null)), selected.inserts)
        val queries = selected.commands(dest, target.result)
        assertEquals("(0,2)", queries.first().values["row_id"])
        assertEquals("9", queries.first().values["version"])
        assertTrue("NULL" in queries.last().sql)
        val state =
            DatabaseState(
                pinned = pinned,
                run = dest,
                result = target.result,
                transaction = SqlTransaction("owner", "doc", "pg"),
            )
        val intent = SqlIntent.SyncRows(1, 2, "id", setOf(0))
        assertEquals(selected.updates, state.syncDraft(intent)?.updates)
        assertNull(state.copy(run = dest.copy(id = 4)).syncDraft(intent))
        assertNull(state.copy(transaction = state.transaction?.copy(changes = selected)).syncDraft(intent))
        assertNull(state.copy(pinned = null).syncDraft(intent))
        assertNull(state.copy(showPinned = true).syncDraft(intent))
    }

    @Test
    fun ambiguousAndIncompleteResultsAreBlocked() {
        val cases =
            listOf(
                data.copy(rows = data.rows + data.rows),
                data.copy(rows = listOf(listOf("new", null))),
                data.copy(truncated = true),
                data.copy(warnings = listOf("clipped")),
                data.copy(rows = listOf(listOf("value…", "1"))),
                data.copy(columns = listOf(id, id)),
                data.copy(columns = listOf(label.copy(typeName = "bytea"), id)),
            )
        for (invalid in cases) assertNotNull(compareRows(PinnedResult(source, invalid), target, "id").issue)
        val input = PinnedResult(source, data)
        assertNotNull(compareRows(input, target.copy(run = dest.copy(previewLimit = 2)), "id").issue)
        assertNotNull(
            compareRows(
                input,
                target.copy(result = target.result.copy(rows = target.result.rows + target.result.rows)),
                "id",
            ).issue,
        )
        assertNull(compareRows(input, target, "id").stage(2, setOf(99)))
    }

    @Test
    fun planAlignmentPreservesAnUnchangedBranch() {
        fun steps(vararg lines: String) = planLines(data.copy(columns = listOf(label), rows = lines.map { listOf(it) }))
        val root = "Nested Loop  (cost=0.00..42.00 rows=2 width=8)"
        val unchanged = "  -> Seq Scan on a"
        val changes =
            comparePlanLines(steps(root, unchanged), steps(root.replace("42", "10"), "  -> Index Scan", unchanged))
        assertEquals(listOf("Changed", "Added", "Unchanged"), changes.map { it.status })
        assertEquals(-32.0, changes.first().delta)
        assertEquals("Removed", comparePlanLines(steps(root), emptyList()).single().status)
        assertEquals(500, comparePlanLines(List(501) { steps(root).first() }, emptyList()).size)
    }

    @Test
    fun builderUsesQuotedCatalogFieldsAndDialectWindows() {
        val name = "order name"
        val table = DatabaseTable("Order", "TABLE", listOf(DatabaseColumn(name, "text", true, 1)))
        val schema = DatabaseSchema(null, "sales", listOf(table))
        val field = QueryField(name)
        for (dialect in DatabaseDialect.entries.filter { it.isSql }) {
            val root = TableStructure(DatabaseConnectionProfile.create(dialect), schema, table)
            val query = VisualQuery(listOf(field), filter = field, order = field, descending = true, limit = 10)
            val sql = assertNotNull(query.draft(root))
            assertTrue("a.${dialect.quoteIdentifier(name)}" in sql)
            assertEquals(listOf("value"), SqlParameters.parse(sql, dialect).names)
            assertTrue(" DESC" in sql)
            assertTrue(
                when (dialect) {
                    DatabaseDialect.SQLSERVER -> "TOP (10)" in sql
                    DatabaseDialect.ORACLE -> "FETCH NEXT 10" in sql
                    else -> "LIMIT 10" in sql
                },
            )
            assertNull(query.copy(fields = emptyList()).draft(root))
            assertNull(query.copy(filter = QueryField("missing")).draft(root))
            assertNull(query.copy(order = QueryField(name, true)).draft(root))
            assertNull(query.copy(limit = 0).draft(root))
            assertTrue("IS NULL" in assertNotNull(query.copy(predicate = Predicate.NULL).draft(root)))
        }
    }
}

internal suspend fun exerciseAdvanced(
    profile: DatabaseConnectionProfile,
    service: JvmDatabaseExecutionService,
    secret: DatabaseCredential,
    owner: String,
    child: String,
    parent: String,
) {
    suspend fun execute(sql: String) = service.execute(profile, secret, sql)

    suspend fun read(command: SqlCommand) = service.executeCommand(profile, secret, command, 200)
    execute("INSERT INTO $parent VALUES (10)")
    execute("INSERT INTO $child (id,parent_id,label) VALUES (1,10,'North')")
    val view = "v$child"
    execute("CREATE VIEW $view AS SELECT id FROM $child")
    try {
        val schema = service.introspect(profile, secret).single { it.name == owner }

        fun structure(name: String) = TableStructure(profile, schema, schema.tables.single { it.name == name })
        val root = structure(child)
        val join = QueryJoin(structure(parent).table, "parent_id", "id", true)
        val label = QueryField("label")
        val select = VisualQuery(listOf(label, QueryField("id", true)), join, label, order = label)
        val sql = assertNotNull(select.draft(root))
        val result = read(SqlCommand(sql, mapOf("value" to "North")))
        assertEquals(listOf("North", "10"), result.rows.single())
        val plan = read(SqlCommand(profile.dialect.explainQuery(sql), mapOf("value" to "North")))
        assertTrue(planLines(plan).isNotEmpty())
        val links = read(root.dependencyCommand()).rows
        assertTrue(links.any { it[0] == "Uses" && it[3] == parent })
        assertTrue(links.any { it[1] == "Trigger" })
        assertTrue(read(structure(parent).dependencyCommand()).rows.any { it[0] == "Used by" && it[3] == child })
        if (profile.dialect == DatabaseDialect.POSTGRESQL || profile.dialect == DatabaseDialect.MYSQL) {
            assertTrue(links.any { it[3] == view })
            assertTrue(read(structure(view).dependencyCommand()).rows.any { it[3] == child })
        }
        val maintenance = AdminRequest(profile, AdminPage.MAINTENANCE, owner)
        val row = read(maintenance.command()).rows.single { it[1] == child }
        val draft = assertNotNull(maintenance.draft(row, ""))
        assertTrue(draft.startsWith("ANALYZE"))
        execute(draft)
        if (profile.dialect == DatabaseDialect.POSTGRESQL) verifySync(service, profile, secret, child)
    } finally {
        execute("DROP VIEW IF EXISTS $view")
    }
}

private suspend fun verifySync(
    service: JvmDatabaseExecutionService,
    profile: DatabaseConnectionProfile,
    secret: DatabaseCredential,
    child: String,
) {
    val context = QueryContext(profile.id, profile.name, 100, false)
    val sql = "SELECT 1 AS id,10 AS parent_id,'East'::text AS label UNION ALL SELECT 2,10,NULL"
    val run = SqlRun(1, context, SqlChoice(sql), "test")
    val reference = PinnedResult(run, service.execute(profile, secret, sql))
    val target = run.copy(id = 2, transaction = "sync", table = child, previewLimit = 100)
    service.begin(profile, secret, "sync")
    try {
        val command = SqlCommand("SELECT *,ctid::text,xmin::text FROM ONLY $child LIMIT 100", transaction = "sync")
        val result = service.executeCommand(profile, secret, command, 100)
        val delta = compareRows(reference, PinnedResult(target, result), "id")
        val stage = assertNotNull(delta.stage(2, setOf(0, 1)), delta.issue)
        for (change in stage.commands(target, result)) {
            assertEquals(1L, service.executeCommand(profile, secret, change, 100).affectedRows)
        }
        val rows = service.executeCommand(profile, secret, command, 100).rows
        assertEquals(setOf("East", null), rows.map { it[2] }.toSet())
    } finally {
        service.finish("sync", false)
    }
    assertEquals(
        "North",
        service
            .execute(profile, secret, "SELECT label FROM $child")
            .rows
            .single()
            .single(),
    )
}
