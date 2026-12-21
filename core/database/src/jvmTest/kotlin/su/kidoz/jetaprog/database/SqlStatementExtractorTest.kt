package su.kidoz.jetaprog.database

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

internal class SqlStatementExtractorTest {
    @Test
    fun `bind names exclude casts strings identifiers comments and dollar blocks`() {
        val query = "SELECT :n::int, :n, ':value', \":id\", $$:skip$$, payload ? :key /* :ignored */ -- :comment"
        val parsed = SqlParameters.parse(query, DatabaseDialect.POSTGRESQL)
        assertEquals(listOf("n", "n", "key"), parsed.names)
        assertEquals(
            "SELECT ?::int, ?, ':value', \":id\", $$:skip$$, payload ?? ? /* :ignored */ -- :comment",
            parsed.jdbcSql,
        )
        val star = SqlParameters.parse("SELECT `:id`, :p # :ignored", DatabaseDialect.STARROCKS)
        assertEquals(listOf("p"), star.names)
    }

    @Test
    fun `extracts statement at caret across multi-statement script`() {
        val sql = "SELECT 1;\nSELECT id, name FROM users WHERE active = true;\nSELECT 3;"
        val caretInSecond = sql.indexOf("users")

        val extracted =
            SqlStatementExtractor.extractToExecute(
                documentText = sql,
                caretOffset = caretInSecond,
                dialect = DatabaseDialect.POSTGRESQL,
            )

        assertNotNull(extracted)
        assertEquals("SELECT id, name FROM users WHERE active = true", extracted.sql)
    }

    @Test
    fun `prefers explicit non-blank selection over caret statement`() {
        val sql = "SELECT a, b FROM items WHERE id = 1;"
        val start = sql.indexOf("SELECT")
        val end = sql.indexOf(" WHERE")

        val extracted =
            SqlStatementExtractor.extractToExecute(
                documentText = sql,
                caretOffset = 0,
                selectionRange = start until end,
                dialect = DatabaseDialect.POSTGRESQL,
            )

        assertNotNull(extracted)
        assertEquals("SELECT a, b FROM items", extracted.sql)
    }

    @Test
    fun `preserves semicolons inside PostgreSQL dollar-quoted blocks`() {
        val sql =
            """
            DO ${'$'}${'$'}
            BEGIN
                PERFORM 1;
                PERFORM 2;
            END;
            ${'$'}${'$'};
            SELECT 42;
            """.trimIndent()

        val statements = SqlStatementExtractor.splitStatements(sql, DatabaseDialect.POSTGRESQL)

        assertEquals(2, statements.size)
        assertEquals("SELECT 42", statements[1].sql)
        val caretInsideDo = sql.indexOf("PERFORM 2")
        val extracted = SqlStatementExtractor.extractToExecute(sql, caretInsideDo, dialect = DatabaseDialect.POSTGRESQL)
        assertNotNull(extracted)
        assertEquals(statements[0].sql, extracted.sql)
    }

    @Test
    fun `handles StarRocks hash comments, backticks, and nested block comments`() {
        val sql =
            """
            # StarRocks comment with ; semicolon
            SELECT `col;1` FROM `default_catalog`.`sales`.`orders` /* outer /* ; */ */;
            SHOW DATABASES;
            """.trimIndent()

        val statements = SqlStatementExtractor.splitStatements(sql, DatabaseDialect.STARROCKS)

        assertEquals(2, statements.size)
        assertEquals("SHOW DATABASES", statements[1].sql)
    }

    @Test
    fun `returns null for comment-only or blank SQL`() {
        assertNull(SqlStatementExtractor.extractToExecute("-- just a comment\n   ", 4))
    }
}
