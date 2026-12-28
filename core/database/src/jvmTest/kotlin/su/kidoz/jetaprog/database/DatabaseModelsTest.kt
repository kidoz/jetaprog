package su.kidoz.jetaprog.database

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class DatabaseModelsTest {
    @Test
    fun `builds dialect-specific JDBC URLs`() {
        val postgresql = profile(DatabaseDialect.POSTGRESQL)
        val starRocksWithDb =
            profile(DatabaseDialect.STARROCKS).copy(
                port = DatabaseDialect.STARROCKS.defaultPort,
                catalog = "analytics",
            )
        val starRocksCatalogOnly =
            starRocksWithDb.copy(database = "")

        assertEquals("jdbc:postgresql://localhost:5432/demo", postgresql.jdbcUrl())
        assertEquals("jdbc:starrocks://localhost:9030/analytics.demo", starRocksWithDb.jdbcUrl())
        assertEquals("jdbc:starrocks://localhost:9030/", starRocksCatalogOnly.jdbcUrl())
        assertTrue(starRocksCatalogOnly.validationErrors().isEmpty())
    }

    @Test
    fun `requires database for PostgreSQL but allows blank database for StarRocks`() {
        val pgErrors = profile(DatabaseDialect.POSTGRESQL).copy(database = "").fieldValidationErrors()
        val srErrors = profile(DatabaseDialect.STARROCKS).copy(database = "").fieldValidationErrors()

        assertTrue(DatabaseProfileField.DATABASE in pgErrors)
        assertTrue(DatabaseProfileField.DATABASE !in srErrors)
    }

    @Test
    fun `rejects a username in the PostgreSQL host field`() {
        val profile = profile(DatabaseDialect.POSTGRESQL).copy(host = "developer@db.example.com")

        assertEquals(
            "Enter only the hostname or IP address. Put the login in Username.",
            profile.fieldValidationErrors()[DatabaseProfileField.HOST],
        )
        assertTrue(profile.copy(host = "db.example.com").validationErrors().isEmpty())
    }

    @Test
    fun `rejects JDBC URL delimiter injection`() {
        val errors =
            profile(
                DatabaseDialect.POSTGRESQL,
            ).copy(host = "localhost?sslmode=disable").fieldValidationErrors()

        assertTrue(DatabaseProfileField.HOST in errors)
    }

    @Test
    fun `formats dialect-specific identifiers, preview, explain, and DDL queries`() {
        val pgSchema = DatabaseSchema(catalog = "demo", name = "public", tables = emptyList())
        val pgTable = DatabaseTable(name = "user_events", type = "TABLE", columns = emptyList())
        val srSchema = DatabaseSchema(catalog = "iceberg_cat", name = "sales", tables = emptyList())
        val srTable = DatabaseTable(name = "daily_orders", type = "TABLE", columns = emptyList())

        assertEquals("\"public\".\"user_events\"", DatabaseDialect.POSTGRESQL.qualifyTableName(pgSchema, pgTable))
        assertEquals(
            "`iceberg_cat`.`sales`.`daily_orders`",
            DatabaseDialect.STARROCKS.qualifyTableName(srSchema, srTable),
        )
        assertEquals(
            "SELECT * FROM \"public\".\"user_events\" LIMIT 100;",
            DatabaseDialect.POSTGRESQL.previewQuery(pgSchema, pgTable),
        )
        assertEquals(
            "SELECT * FROM `iceberg_cat`.`sales`.`daily_orders` LIMIT 50;",
            DatabaseDialect.STARROCKS.previewQuery(srSchema, srTable, limit = 50),
        )
        assertEquals(
            "EXPLAIN (ANALYZE FALSE)\nSELECT 1;",
            DatabaseDialect.POSTGRESQL.explainQuery("SELECT 1;"),
        )
        assertEquals(
            "EXPLAIN\nSELECT 1;",
            DatabaseDialect.STARROCKS.explainQuery("SELECT 1;"),
        )
        assertEquals(
            "SHOW CREATE TABLE `iceberg_cat`.`sales`.`daily_orders`;",
            DatabaseDialect.STARROCKS.showDdlQuery(srSchema, srTable),
        )
    }

    @Test
    fun `credential string is always redacted`() {
        val credential = DatabaseCredential.fromPassword("never-print-this")

        assertEquals("DatabaseCredential(***)", credential.toString())
    }

    @Test
    fun `runtime includes both JDBC drivers`() {
        assertEquals("org.postgresql.Driver", Class.forName("org.postgresql.Driver").name)
        assertEquals("com.starrocks.cj.jdbc.Driver", Class.forName("com.starrocks.cj.jdbc.Driver").name)
    }
}

internal fun profile(dialect: DatabaseDialect): DatabaseConnectionProfile =
    DatabaseConnectionProfile(
        id = "profile-1",
        name = "Demo",
        dialect = dialect,
        host = "localhost",
        port = dialect.defaultPort,
        database = "demo",
        username = "developer",
    )
