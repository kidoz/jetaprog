package su.kidoz.jetaprog.database

import su.kidoz.jetaprog.common.completion.CompletionItemKind
import kotlin.test.Test
import kotlin.test.assertTrue

internal class SqlSchemaCompletionTest {
    private val pgSchemas =
        listOf(
            DatabaseSchema(
                catalog = "app",
                name = "public",
                tables =
                    listOf(
                        DatabaseTable(
                            name = "orders",
                            type = "TABLE",
                            columns =
                                listOf(
                                    DatabaseColumn("order_id", "int8", nullable = false, ordinal = 1),
                                    DatabaseColumn("total_cents", "int8", nullable = false, ordinal = 2),
                                    DatabaseColumn("orders_total", "int8", nullable = false, ordinal = 3),
                                ),
                        ),
                        DatabaseTable(
                            name = "active_orders",
                            type = "VIEW",
                            columns = listOf(DatabaseColumn("order_id", "int8", nullable = false, ordinal = 1)),
                        ),
                    ),
            ),
        )

    private val srSchemas =
        listOf(
            DatabaseSchema(
                catalog = "iceberg_cat",
                name = "sales",
                tables =
                    listOf(
                        DatabaseTable(
                            name = "daily_metrics",
                            type = "TABLE",
                            columns =
                                listOf(
                                    DatabaseColumn("dt", "DATE", nullable = false, ordinal = 1),
                                    DatabaseColumn("revenue", "DECIMAL", nullable = true, ordinal = 2),
                                ),
                        ),
                    ),
            ),
        )

    @Test
    fun `completes table columns through SQL alias after dot`() {
        val sql = "SELECT o. FROM public.orders o"
        val caret = sql.indexOf("o.") + 2

        val items = SqlSchemaCompletion.complete(sql, caret, DatabaseDialect.POSTGRESQL, pgSchemas)

        assertTrue(items.any { it.label == "order_id" && it.kind == CompletionItemKind.Field })
        assertTrue(items.any { it.label == "total_cents" && it.typeText == "int8" })
    }

    @Test
    fun `completes PostgreSQL tables and views after schema dot`() {
        val sql = "SELECT * FROM public."
        val items = SqlSchemaCompletion.complete(sql, sql.length, DatabaseDialect.POSTGRESQL, pgSchemas)

        assertTrue(items.any { it.label == "orders" && it.kind == CompletionItemKind.Struct })
        assertTrue(items.any { it.label == "active_orders" && it.kind == CompletionItemKind.Interface })
    }

    @Test
    fun `completes StarRocks catalog databases and catalog-database tables`() {
        val catalogSql = "SELECT * FROM iceberg_cat."
        val dbItems = SqlSchemaCompletion.complete(catalogSql, catalogSql.length, DatabaseDialect.STARROCKS, srSchemas)
        assertTrue(dbItems.any { it.label == "sales" && it.kind == CompletionItemKind.Module })

        val tableSql = "SELECT * FROM iceberg_cat.sales."
        val tableItems = SqlSchemaCompletion.complete(tableSql, tableSql.length, DatabaseDialect.STARROCKS, srSchemas)
        assertTrue(tableItems.any { it.label == "daily_metrics" && it.kind == CompletionItemKind.Struct })
    }

    @Test
    fun `provides dialect-specific keywords and functions`() {
        val pgItems = SqlSchemaCompletion.complete("SELECT ", 7, DatabaseDialect.POSTGRESQL, pgSchemas)
        val srItems = SqlSchemaCompletion.complete("SELECT ", 7, DatabaseDialect.STARROCKS, srSchemas)

        assertTrue(pgItems.any { it.label == "JSONB" })
        assertTrue(pgItems.any { it.label == "ILIKE" })
        assertTrue(srItems.any { it.label == "BITMAP_COUNT" })
        assertTrue(srItems.any { it.label == "SHOW CATALOGS" })
    }

    @Test
    fun `sortText carries relevance because the editor orders by it before match scoring`() {
        val typed = "SELECT ord FROM public.orders o"
        val rank =
            SqlSchemaCompletion
                .complete(typed, typed.indexOf(" FROM"), DatabaseDialect.POSTGRESQL, pgSchemas)
                .associate { it.label to requireNotNull(it.sortText) }

        // Among prefix matches: column of the referenced table, then the table, then keywords,
        // regardless of alphabetical order.
        assertTrue(rank.getValue("order_id") < rank.getValue("orders"))
        assertTrue(rank.getValue("orders") < rank.getValue("ORDER BY"))
        // A prefix match outranks a higher-priority item that does not match the typed text.
        assertTrue(rank.getValue("orders") < rank.getValue("total_cents"))

        // An exact match outranks a higher-priority item that only shares its prefix.
        val exactTyped = "SELECT orders FROM public.orders o"
        val exact =
            SqlSchemaCompletion
                .complete(exactTyped, exactTyped.indexOf(" FROM"), DatabaseDialect.POSTGRESQL, pgSchemas)
                .associate { it.label to requireNotNull(it.sortText) }
        assertTrue(exact.getValue("orders") < exact.getValue("orders_total"))
    }
}
