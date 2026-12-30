package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.ui.database.planLines
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SqlParameters
import su.kidoz.jetaprog.database.SqlStatementTools
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Optional server checks use disposable loopback fixtures, like the console integration tests. */
internal class DatabaseWorkflowTest {
    @Test
    fun sqlitePreview() =
        runBlocking {
            val file = Files.createTempFile("db-preview", ".sqlite")
            try {
                val profile =
                    DatabaseConnectionProfile
                        .create(DatabaseDialect.SQLITE)
                        .copy(database = file.toString(), readOnly = false)
                exercise(profile, DatabaseCredential.Empty)
            } finally {
                Files.deleteIfExists(file)
            }
        }

    @Test
    fun mysqlPreview() = server(DatabaseDialect.MYSQL, "MYSQL")

    @Test
    fun mariaPreview() = server(DatabaseDialect.MARIADB, "MARIADB")

    @Test
    fun postgresPreview() = server(DatabaseDialect.POSTGRESQL, "PG")

    @Test
    fun starRocksPreview() = server(DatabaseDialect.STARROCKS, "SR")

    @Test
    fun generatedPreviewsUseDialectWindows() {
        val table = DatabaseTable("items", "TABLE", listOf(DatabaseColumn("label", "text", false, 1)))
        val schema = DatabaseSchema(null, "sales", listOf(table))
        val filter = SourceFilter(listOf(FilterTerm("label", Predicate.CONTAINS, "O'Brien")), sort = "label")
        for (dialect in DatabaseDialect.entries.filter { it.isSql }) {
            val target = TableStructure(DatabaseConnectionProfile.create(dialect), schema, table)
            val command = filter.command(target, 7)
            val sql = command.sql
            assertEquals(listOf("filter_1"), SqlParameters.parse(sql, dialect).names)
            assertTrue(SqlStatementTools.inspect(sql, dialect).none { "row limit" in it })
            when (dialect) {
                DatabaseDialect.SQLSERVER -> assertTrue(sql.startsWith("SELECT TOP (7) ") && "CHARINDEX" in sql)
                DatabaseDialect.ORACLE -> assertTrue("FETCH NEXT 7 ROWS ONLY" in sql && "INSTR" in sql)
                DatabaseDialect.CLICKHOUSE -> assertTrue("LIMIT 7" in sql && "position(" in sql)
                else -> assertTrue("LIMIT 7" in sql)
            }
        }
    }

    private fun server(
        dialect: DatabaseDialect,
        code: String,
    ) = runBlocking {
        val port = System.getenv("JETAPROG_TEST_${code}_PORT")?.toIntOrNull()
        assumeTrue(port != null)
        val profile =
            DatabaseConnectionProfile.create(dialect).copy(
                host = "127.0.0.1",
                port = checkNotNull(port),
                database = "jetaprog_test",
                username = if (code == "SR") "root" else "jetaprog_test",
                includedSchemas = setOf(if (code == "PG") "public" else "jetaprog_test"),
                sslMode = if (dialect == DatabaseDialect.MYSQL) DatabaseSslMode.REQUIRE else DatabaseSslMode.DISABLE,
            )
        exercise(profile, DatabaseCredential.fromPassword(System.getenv("JETAPROG_TEST_${code}_PASSWORD").orEmpty()))
    }

    private suspend fun exercise(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ) {
        val driver = JvmDatabaseExecutionService()
        val create = profile.dialect != DatabaseDialect.STARROCKS
        val name = if (create) "items_" + UUID.randomUUID().toString().replace("-", "") else "items"

        suspend fun execute(sql: String) = driver.execute(profile, credential, sql)
        try {
            if (create) {
                execute("CREATE TABLE $name (id INTEGER, label VARCHAR(100))")
                execute("INSERT INTO $name VALUES (1,'West'), (2,'East'), (3,'O''Brien%_'), (4,NULL)")
            }
            val schema = driver.introspect(profile, credential).single { owner -> owner.tables.any { it.name == name } }
            driver.openExplorer(profile, credential).use { client ->
                assertTrue(client.info.productName.isNotBlank())
                repeat(2) { assertTrue(client.introspect(false).any { s -> s.tables.any { it.name == name } }) }
            }
            val target = TableStructure(profile, schema, schema.tables.single { it.name == name })

            val preview = profile.dialect.previewQuery(schema, target.table, 1)
            val plan = planLines(execute(profile.dialect.explainQuery(preview)))
            assertTrue(plan.isNotEmpty() && plan.any { it.raw.isNotBlank() })
            when (profile.dialect) {
                DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> assertTrue(plan.first().label.contains(name))
                DatabaseDialect.SQLITE -> assertTrue(plan.first().label.contains("SCAN", true))
                DatabaseDialect.POSTGRESQL -> assertTrue(plan.first().cost != null)
                else -> Unit
            }

            suspend fun rows(filter: SourceFilter) =
                driver.executeCommand(profile, credential, filter.command(target, 1), 50).rows
            val match = FilterTerm("label", Predicate.CONTAINS, "st")
            val sorted = SourceFilter(listOf(match), sort = "id", descending = true)
            assertEquals("East", rows(sorted).single()[1])
            val more = FilterTerm("id", Predicate.AT_LEAST, "2")
            assertEquals("2", rows(SourceFilter(listOf(more, match))).single()[0])
            val prefix = FilterTerm("label", Predicate.PREFIX, "We")
            assertEquals("1", rows(SourceFilter(listOf(prefix, more), matchAny = true, sort = "id")).single()[0])
            val literal = match.copy(value = "O'Brien%_")
            val bound = SourceFilter(listOf(literal))
            assertTrue(literal.value !in bound.command(target, 1).sql && literal.value !in literal.toString())
            if (create) {
                assertEquals("3", rows(bound).single()[0])
                assertEquals("4", rows(SourceFilter(listOf(FilterTerm("label", Predicate.NULL)))).single()[0])
            }
            assertFailsWith<IllegalArgumentException> { sorted.command(target, 101) }
            assertFailsWith<IllegalArgumentException> {
                SourceFilter(
                    listOf(match),
                    sort = "unknown",
                ).command(target, 1)
            }
            assertFailsWith<IllegalArgumentException> { SourceFilter(List(6) { match }).command(target, 1) }
        } finally {
            try {
                if (create) execute("DROP TABLE IF EXISTS $name")
            } finally {
                driver.dispose()
            }
        }
    }
}
