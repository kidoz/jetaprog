package su.kidoz.jetaprog.database

import su.kidoz.jetaprog.common.completion.CompletionItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test
    fun suggestsOneUnambiguousFieldWithoutGuessingQuotedOrNestedSources() {
        val dialect = DatabaseDialect.POSTGRESQL

        fun notes(field: String) =
            SqlSchemaCompletion.columnWarnings("SELECT o.$field FROM orders o", dialect, pgSchemas)
        assertTrue(notes("order_i").single().endsWith("Did you mean o.order_id?"))
        assertTrue(notes("order_ix").single().endsWith("Did you mean o.order_id?"))
        assertTrue(notes("order_idd").single().endsWith("Did you mean o.order_id?"))
        assertTrue(notes("id").single().endsWith("columns."))
        val table = pgSchemas.single().tables.first()
        val other = table.columns.first().copy(name = "order_is")
        val ambiguous = table.copy(columns = table.columns + other)
        val schemas = listOf(pgSchemas.single().copy(tables = listOf(ambiguous)))
        val issues = SqlSchemaCompletion.columnWarnings("SELECT o.order_i FROM orders o", dialect, schemas)
        assertTrue(issues.single().endsWith("columns."))
    }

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

    @Test
    fun dialectVocabularyAndMaskedContext() {
        for ((dialect, terms) in mapOf(
            DatabaseDialect.MYSQL to listOf("DATE_FORMAT", "AUTO_INCREMENT", "UNSIGNED"),
            DatabaseDialect.MARIADB to listOf("IFNULL", "RETURNING", "BIGINT"),
            DatabaseDialect.SQLITE to listOf("STRFTIME", "PRAGMA", "BLOB"),
        )) {
            val labels = SqlSchemaCompletion.complete("", 0, dialect, emptyList()).map { it.label }
            assertTrue(labels.containsAll(terms))
            for (text in listOf("SELECT 'orders", "SELECT /* orders", "-- orders")) {
                assertTrue(SqlSchemaCompletion.complete(text, text.length, dialect, pgSchemas).isEmpty())
                assertTrue(SqlSchemaCompletion.definitions(text, text.length, dialect, pgSchemas).isEmpty())
            }
        }
    }

    @Test
    fun inspectAndFormatOnlyOuterClauses() {
        val dialect = DatabaseDialect.POSTGRESQL
        val sql = "SELECT * FROM orders WHERE note=' FROM ' /* WHERE */ AND id IN (SELECT id FROM t) ORDER BY :id"
        val expected =
            "SELECT *\nFROM orders\nWHERE note=' FROM ' /* WHERE */" +
                " AND id IN (SELECT id FROM t)\nORDER BY :id"
        assertEquals(expected, SqlStatementTools.format(sql, dialect))
        assertEquals(expected, SqlStatementTools.format(expected, dialect))
        assertEquals(2, SqlStatementTools.inspect(sql, dialect).size)
        val write = "UPDATE items SET label=(SELECT value FROM t WHERE id=2) /* WHERE */"
        assertTrue("WHERE" in SqlStatementTools.inspect(write, dialect).single())
        assertTrue(SqlStatementTools.inspect("$write WHERE id=:id", dialect).isEmpty())
        val sqlite = "SELECT [name FROM a;], `a WHERE b` FROM data"
        assertEquals(
            sqlite.replace(" FROM data", "\nFROM data"),
            SqlStatementTools.format(sqlite, DatabaseDialect.SQLITE),
        )
    }

    @Test
    fun explicitAliasWinsOverOtherSchemas() {
        val sql = "SELECT public. FROM public.orders public"
        val items = SqlSchemaCompletion.complete(sql, sql.indexOf(" FROM"), DatabaseDialect.POSTGRESQL, pgSchemas)
        assertTrue(items.isNotEmpty() && items.all { it.kind == CompletionItemKind.Field })
    }

    @Test
    fun wildcardCopyPreservesScopeAndDoesNotGuessJoins() {
        val dialect = DatabaseDialect.POSTGRESQL
        val sql = "SELECT o.* FROM public.orders o WHERE o.order_id=:id AND label='*'"
        val expected =
            "SELECT o.\"order_id\",\n       o.\"total_cents\",\n       o.\"orders_total\" " +
                "FROM public.orders o WHERE o.order_id=:id AND label='*'"
        assertEquals(expected, SqlSchemaCompletion.expandWildcard(sql, dialect, pgSchemas))
        for (text in listOf(
            "SELECT * FROM orders,active_orders",
            "SELECT * FROM orders o JOIN active_orders a ON o.order_id=a.order_id",
            "SELECT * FROM orders WHERE order_id IN (SELECT order_id FROM active_orders)",
            "SELECT * FROM missing",
            "SELECT z.* FROM orders o",
            "SELECT * FROM orders; SELECT * FROM orders",
            "SELECT count(*) FROM orders",
        )) {
            assertEquals(null, SqlSchemaCompletion.expandWildcard(text, dialect, pgSchemas))
        }
    }

    @Test
    fun metadataWarningsRespectMaskingAndAliasedJoins() {
        val dialect = DatabaseDialect.POSTGRESQL
        val sql =
            "SELECT order_id, o.wrong, 'o.literal' FROM public.orders o " +
                "JOIN active_orders a ON o.order_id=a.order_id /* a.ignored */"
        val notes = SqlSchemaCompletion.columnWarnings(sql, dialect, pgSchemas)
        assertEquals(2, notes.size)
        assertTrue(notes.any { "o.wrong" in it })
        assertTrue(notes.any { "Qualify order_id" in it })
        assertTrue(
            SqlSchemaCompletion
                .columnWarnings(
                    "SELECT o.id FROM (SELECT * FROM orders) o",
                    dialect,
                    pgSchemas,
                ).isEmpty(),
        )
    }

    @Test
    fun joinedColumnCompletionsInsertExplicitAliasesAndDescribeTypes() {
        val sql = "SELECT order_ FROM orders o JOIN active_orders a ON o.order_id = a.order_id"
        val items = SqlSchemaCompletion.complete(sql, sql.indexOf(" FROM"), DatabaseDialect.POSTGRESQL, pgSchemas)
        val fields = items.filter { it.label == "order_id" }
        assertEquals(setOf("o.order_id", "a.order_id"), fields.map { it.insertText }.toSet())
        assertTrue(fields.all { "int8" in it.documentation.orEmpty() && "Required" in it.documentation.orEmpty() })
        assertEquals("total_cents", items.single { it.label == "total_cents" }.insertText)
        val dot =
            SqlSchemaCompletion.complete(
                sql.replace("order_ FROM", "a. FROM"),
                9,
                DatabaseDialect.POSTGRESQL,
                pgSchemas,
            )
        assertEquals("order_id", dot.single { it.label == "order_id" }.insertText)
    }

    @Test
    fun warningsPointOnlyAtTheUnresolvedAndAmbiguousTokens() {
        val sql = "  SELECT 'x.ghost', order_id, o.unknown FROM orders o JOIN active_orders a ON o.order_id=a.order_id"
        val issues = SqlSchemaCompletion.columnIssues(sql, DatabaseDialect.POSTGRESQL, pgSchemas)
        assertEquals(setOf("order_id", "o.unknown"), issues.map { sql.substring(it.range) }.toSet())
        assertTrue(SqlSchemaCompletion.columnIssues(sql, DatabaseDialect.POSTGRESQL, emptyList()).isEmpty())
    }
}
