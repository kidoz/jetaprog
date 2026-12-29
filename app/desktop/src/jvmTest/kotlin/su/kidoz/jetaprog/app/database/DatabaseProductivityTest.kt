package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.ui.database.foreignLinks
import su.kidoz.jetaprog.app.ui.database.planLines
import su.kidoz.jetaprog.app.ui.database.visiblePlan
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SqlSchemaCompletion
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal class DatabaseProductivityTest {
    private val pg = DatabaseConnectionProfile.create()
    private val id = DatabaseColumn("id", "int8", false, 1)
    private val table = DatabaseTable("Order", "TABLE", listOf(id))
    private val load = SchemaLoad("09:00", false)
    private val current = DatabaseSchema(null, "build", listOf(table))
    private val target = SchemaSnapshot(pg, current, load)

    @Test
    fun onlyPlainNullableAdditionsCanProduceSql() {
        val fields =
            listOf(
                id.copy(nullable = true),
                DatabaseColumn("a\"b", "text", true, 2),
                DatabaseColumn("rate", "numeric", true, 3),
                DatabaseColumn("required", "text", false, 4),
            )
        val desired = SchemaSnapshot(pg, DatabaseSchema(null, "model", listOf(table.copy(columns = fields))), load)
        val changes = compareSchemas(desired, target)
        assertEquals(4, changes.size)
        assertEquals(Difference.CHANGED, changes.first().kind)
        assertEquals(
            "ALTER TABLE \"build\".\"Order\" ADD COLUMN \"a\"\"b\" text;",
            changes.mapNotNull { it.draft }.single(),
        )
        assertTrue(compareSchemas(target, desired).none { it.draft != null })
        for (blocked in listOf(
            SchemaSnapshot(pg, current, load.copy(stale = true)),
            SchemaSnapshot(pg, current, load.copy(limited = true)),
            SchemaSnapshot(pg, current, null),
            SchemaSnapshot(pg.copy(readOnly = true), current, load),
            SchemaSnapshot(pg, current.copy(isSystem = true), load),
            SchemaSnapshot(DatabaseConnectionProfile.create(DatabaseDialect.MYSQL), current, load),
        )) {
            assertTrue(compareSchemas(desired, blocked).all { it.draft == null })
        }
    }

    @Test
    fun objectChangesStayManualAndCaseSensitive() {
        val desired =
            SchemaSnapshot(
                pg,
                current.copy(tables = listOf(table.copy(name = "order"), table.copy(type = "VIEW"))),
                load,
            )
        val result = compareSchemas(desired, target)
        assertEquals(setOf(Difference.CHANGED, Difference.MISSING), result.map { it.kind }.toSet())
        assertTrue(result.none { it.draft != null })
        assertTrue(compareSchemas(target, target).isEmpty())
    }

    @Test
    fun treeSearchAndFoldingHandleNonTextPlans() {
        fun result(
            names: List<String>,
            rows: List<List<String?>>,
        ) = DatabaseQueryResult(names.map { DatabaseResultColumn(it, "text") }, rows, null, 1L, false, emptyList())
        val sqlite =
            planLines(
                result(
                    listOf("id", "parent", "aux", "detail"),
                    listOf(
                        listOf("1", "0", "0", "SCAN orders"),
                        listOf("2", "1", "0", "SEARCH index"),
                        listOf("3", "2", "0", "Child"),
                        listOf("4", "0", "0", "SCAN items"),
                    ),
                ),
            )
        assertEquals(listOf(0, 1, 2, 0), sqlite.map { it.depth })
        assertEquals(listOf(0, 3), visiblePlan(sqlite, setOf(0), ""))
        assertEquals(listOf(2), visiblePlan(sqlite, setOf(0), "child"))
        val mysql = planLines(result(listOf("id", "table", "type", "rows"), listOf(listOf("1", "items", "ALL", "24"))))
        assertEquals("24", mysql.single().estimate)
        assertTrue("items" in mysql.single().label)
    }

    @Test
    fun disposablePostgresDiagramPlanAndReviewedMigration() =
        runBlocking {
            val port = System.getenv("JETAPROG_TEST_PG_PORT")?.toIntOrNull()
            assumeTrue(port != null)
            val prefix = "jp4_" + UUID.randomUUID().toString().replace("-", "")
            // The underscore is a JDBC metadata wildcard unless the schema pattern is escaped.
            val dst = prefix.replace('_', 'x')
            val profile =
                pg.copy(
                    host = "127.0.0.1",
                    port = checkNotNull(port),
                    username = "jetaprog_test",
                    database = "jetaprog_test",
                    includedSchemas = setOf(prefix, dst),
                )
            val password = DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_PG_PASSWORD")))
            val driver = JvmDatabaseExecutionService()

            suspend fun execute(sql: String) = driver.execute(profile, password, sql)
            try {
                execute("CREATE SCHEMA $prefix")
                execute("CREATE SCHEMA $dst")
                execute("CREATE TABLE $prefix.users (id int PRIMARY KEY)")
                execute("CREATE TABLE $prefix.orders (id int, owner int REFERENCES $prefix.users, note text)")
                execute("CREATE TABLE $dst.orders (id int, owner int)")
                val schemas = driver.introspect(profile, password)
                val model = schemas.single { it.name == prefix }
                val actual = schemas.single { it.name == dst }
                val orders = TableStructure(profile, model, model.tables.single { it.name == "orders" })
                val links = driver.executeCommand(profile, password, orders.diagramCommand(), 500)
                val edge = foreignLinks(links).single()
                assertEquals("orders", edge.from.name)
                assertEquals("users", edge.to.name)
                assertTrue("FOREIGN KEY" in edge.definition)
                val query = "SELECT o.* FROM $prefix.orders o WHERE o.id=1"
                val expanded = assertNotNull(SqlSchemaCompletion.expandWildcard(query, profile.dialect, schemas))
                assertEquals(listOf("id", "owner", "note"), execute(expanded).columns.map { it.label })
                val plan = planLines(execute(profile.dialect.explainQuery(query)))
                assertTrue(plan.any { it.estimate != null && it.cost != null })
                val delta = compareSchemas(SchemaSnapshot(profile, model, load), SchemaSnapshot(profile, actual, load))
                val sql = delta.mapNotNull { it.draft }.single()
                assertEquals(2, execute("SELECT * FROM $dst.orders").columns.size)
                execute(sql)
                val after = driver.introspect(profile, password).single { it.name == dst }
                assertEquals(
                    "note",
                    after.tables
                        .single()
                        .columns
                        .last()
                        .name,
                )
                assertTrue(
                    compareSchemas(SchemaSnapshot(profile, model, load), SchemaSnapshot(profile, after, load))
                        .none { it.table == "orders" },
                )
            } finally {
                try {
                    execute("DROP SCHEMA IF EXISTS $dst CASCADE")
                    execute("DROP SCHEMA IF EXISTS $prefix CASCADE")
                } finally {
                    driver.dispose()
                }
            }
        }
}
