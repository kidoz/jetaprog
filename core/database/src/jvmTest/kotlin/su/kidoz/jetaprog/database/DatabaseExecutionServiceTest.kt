package su.kidoz.jetaprog.database

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.ResultSet
import java.sql.ResultSetMetaData
import java.sql.Statement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

internal class DatabaseExecutionServiceTest {
    @Test
    fun metadataSessionOwnsAnIndependentReadOnlyClient() =
        runBlocking {
            val held = mockk<Connection>(relaxed = true)
            val fresh = mockk<Connection>(relaxed = true)
            val clients = ArrayDeque(listOf(held, fresh))
            val driver = JvmDatabaseExecutionService { _, _ -> clients.removeFirst() }
            val profile = profile(DatabaseDialect.POSTGRESQL).copy(readOnly = true)
            val session = driver.openExplorer(profile, DatabaseCredential.Empty)
            verify(exactly = 1) { held.isReadOnly = true }
            driver.testConnection(profile, DatabaseCredential.Empty)
            verify(exactly = 1) { fresh.close() }
            verify(exactly = 0) { held.close() }
            session.close()
            session.close()
            verify(exactly = 1) { held.close() }
        }

    @Test
    fun abortRollsBackBeforeClosing() =
        runBlocking {
            val connection = mockk<Connection>(relaxed = true)
            val service = JvmDatabaseExecutionService { _, _ -> connection }
            val profile =
                DatabaseConnectionProfile.create(DatabaseDialect.ORACLE).copy(username = "demo", readOnly = false)
            service.begin(profile, DatabaseCredential.Empty, "test")
            service.abort()
            io.mockk.verifyOrder {
                connection.rollback()
                connection.close()
            }
        }

    @Test
    fun `materializes bounded query results`() =
        runTest {
            val connection = mockk<Connection>()
            val statement = mockk<Statement>()
            val resultSet = mockk<ResultSet>()
            val metadata = mockk<ResultSetMetaData>()
            stubClosable(connection, statement, resultSet)
            every { connection.createStatement() } returns statement
            every { statement.maxRows = any() } just runs
            every { statement.execute("select id, name from demo") } returns true
            every { statement.resultSet } returns resultSet
            every { statement.warnings } returns null
            every { resultSet.metaData } returns metadata
            every { metadata.columnCount } returns 2
            every { metadata.getColumnLabel(1) } returns "id"
            every { metadata.getColumnLabel(2) } returns "name"
            every { metadata.getColumnTypeName(1) } returns "int4"
            every { metadata.getColumnTypeName(2) } returns "text"
            every { resultSet.next() } returnsMany listOf(true, true, false)
            every { resultSet.getObject(1) } returnsMany listOf(1, 2)
            every { resultSet.getObject(2) } returnsMany listOf("alpha", "beta")
            val service = JvmDatabaseExecutionService { _, _ -> connection }

            val result =
                service.execute(
                    profile(DatabaseDialect.POSTGRESQL),
                    DatabaseCredential.Empty,
                    "select id, name from demo",
                    rowLimit = 10,
                )

            assertEquals(listOf("id", "name"), result.columns.map { it.label })
            assertEquals(listOf(listOf("1", "alpha"), listOf("2", "beta")), result.rows)
            assertFalse(result.truncated)
            verify { statement.maxRows = 11 }
        }

    @Test
    fun `loads PostgreSQL schema metadata using batched columns and hides system schemas by default`() =
        runTest {
            val connection = mockk<Connection>()
            val metadata = mockk<DatabaseMetaData>()
            val schemas = mockk<ResultSet>()
            val tables = mockk<ResultSet>()
            val columns = mockk<ResultSet>()
            every { connection.metaData } returns metadata
            every { connection.close() } just runs
            every { metadata.schemas } returns schemas
            every { metadata.searchStringEscape } returns "\\"
            every { schemas.close() } just runs
            every { schemas.next() } returnsMany listOf(true, true, false)
            every { schemas.getString("TABLE_CATALOG") } returns "demo"
            every { schemas.getString("TABLE_SCHEM") } returnsMany listOf("pg_catalog", "public")
            every { metadata.getTables("demo", "public", "%", any()) } returns tables
            every { tables.close() } just runs
            every { tables.next() } returnsMany listOf(true, false)
            every { tables.getString("TABLE_NAME") } returns "customers"
            every { tables.getString("TABLE_TYPE") } returns "TABLE"
            every { metadata.getColumns("demo", "public", "%", "%") } returns columns
            every { columns.close() } just runs
            every { columns.next() } returnsMany listOf(true, false)
            every { columns.getString("TABLE_NAME") } returns "customers"
            every { columns.getString("COLUMN_NAME") } returns "id"
            every { columns.getString("TYPE_NAME") } returns "int8"
            every { columns.getInt("NULLABLE") } returns DatabaseMetaData.columnNoNulls
            every { columns.getInt("ORDINAL_POSITION") } returns 1
            val service = JvmDatabaseExecutionService { _, _ -> connection }

            val result = service.introspect(profile(DatabaseDialect.POSTGRESQL), DatabaseCredential.Empty)

            assertEquals(listOf("public"), result.map { it.name })
            assertEquals(
                "customers",
                result
                    .single()
                    .tables
                    .single()
                    .name,
            )
            assertEquals(
                "id",
                result
                    .single()
                    .tables
                    .single()
                    .columns
                    .single()
                    .name,
            )
            verify(exactly = 1) { metadata.getColumns("demo", "public", "%", "%") }
        }

    @Test
    fun `loads StarRocks catalog databases using SHOW DATABASES and JDBC catalog mapping`() =
        runTest {
            val connection = mockk<Connection>()
            val metadata = mockk<DatabaseMetaData>()
            val showDbStmt = mockk<Statement>()
            val dbRows = mockk<ResultSet>()
            val tables = mockk<ResultSet>()
            val columns = mockk<ResultSet>()
            every { connection.metaData } returns metadata
            every { connection.close() } just runs
            every { connection.createStatement() } returns showDbStmt
            every { showDbStmt.close() } just runs
            every { showDbStmt.executeQuery("SHOW DATABASES FROM `iceberg_cat`") } returns dbRows
            every { dbRows.close() } just runs
            every { dbRows.next() } returnsMany listOf(true, true, false)
            every { dbRows.getString(1) } returnsMany listOf("information_schema", "sales")
            every { metadata.getTables("iceberg_cat", "sales", "%", any()) } returns tables
            every { tables.close() } just runs
            every { tables.next() } returnsMany listOf(true, false)
            every { tables.getString("TABLE_NAME") } returns "orders"
            every { tables.getString("TABLE_TYPE") } returns "TABLE"
            every { metadata.getColumns("iceberg_cat", "sales", "%", "%") } returns columns
            every { columns.close() } just runs
            every { columns.next() } returnsMany listOf(true, false)
            every { columns.getString("TABLE_NAME") } returns "orders"
            every { columns.getString("COLUMN_NAME") } returns "order_id"
            every { columns.getString("TYPE_NAME") } returns "BIGINT"
            every { columns.getInt("NULLABLE") } returns DatabaseMetaData.columnNoNulls
            every { columns.getInt("ORDINAL_POSITION") } returns 1
            val service = JvmDatabaseExecutionService { _, _ -> connection }
            val srProfile =
                profile(DatabaseDialect.STARROCKS).copy(
                    catalog = "iceberg_cat",
                    database = "",
                )

            val result = service.introspect(srProfile, DatabaseCredential.Empty)

            assertEquals(1, result.size)
            assertEquals("iceberg_cat", result.single().catalog)
            assertEquals("sales", result.single().name)
            assertEquals(
                "orders",
                result
                    .single()
                    .tables
                    .single()
                    .name,
            )
            assertEquals(
                "order_id",
                result
                    .single()
                    .tables
                    .single()
                    .columns
                    .single()
                    .name,
            )
        }

    @Test
    fun `applies readOnly flag on JDBC connection`() =
        runTest {
            val connection = mockk<Connection>()
            val metadata = mockk<DatabaseMetaData>()
            every { connection.isReadOnly = true } just runs
            every { connection.metaData } returns metadata
            every { connection.close() } just runs
            every { metadata.databaseProductName } returns "PostgreSQL"
            every { metadata.databaseProductVersion } returns "16.4"
            every { metadata.driverName } returns "PostgreSQL JDBC Driver"
            val service = JvmDatabaseExecutionService { _, _ -> connection }

            service.testConnection(
                profile(DatabaseDialect.POSTGRESQL).copy(readOnly = true),
                DatabaseCredential.Empty,
            )

            verify { connection.isReadOnly = true }
        }

    @Test
    fun `cancel reaches the active JDBC statement and connection`() {
        runBlocking<Unit> {
            val connection = mockk<Connection>()
            val statement = mockk<Statement>()
            val started = CompletableDeferred<Unit>()
            val released = CompletableDeferred<Unit>()
            every { connection.createStatement() } returns statement
            every { connection.close() } just runs
            every { statement.close() } just runs
            every { statement.maxRows = any() } just runs
            every { statement.execute(any()) } answers {
                started.complete(Unit)
                runBlocking { released.await() }
                false
            }
            every { statement.cancel() } just runs
            every { statement.largeUpdateCount } returns 0L
            every { statement.warnings } returns null
            val service = JvmDatabaseExecutionService { _, _ -> connection }
            val execution =
                async(Dispatchers.Default) {
                    service.execute(
                        profile(DatabaseDialect.POSTGRESQL),
                        DatabaseCredential.Empty,
                        "select pg_sleep(10)",
                    )
                }

            started.await()
            service.cancel()
            released.complete(Unit)
            execution.await()

            verify { statement.cancel() }
            verify(atLeast = 1) { connection.close() }
        }
    }

    private fun stubClosable(
        connection: Connection,
        statement: Statement,
        resultSet: ResultSet,
    ) {
        every { connection.close() } just runs
        every { statement.close() } just runs
        every { resultSet.close() } just runs
    }
}
