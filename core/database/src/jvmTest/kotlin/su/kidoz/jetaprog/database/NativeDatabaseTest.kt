package su.kidoz.jetaprog.database

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class NativeDatabaseTest {
    @Test
    fun profilesHaveNativeDefaultsAndSupportUnauthenticatedLocalServers() {
        val mongo = DatabaseConnectionProfile.create(DatabaseDialect.MONGODB)
        val redis = DatabaseConnectionProfile.create(DatabaseDialect.REDIS)
        for (profile in listOf(mongo, redis)) {
            assertTrue(profile.validationErrors().isEmpty())
            assertTrue(profile.readOnly)
            assertFalse(profile.dialect.isSql)
            assertEquals(listOf(DatabaseSslMode.DISABLE, DatabaseSslMode.VERIFY_FULL), profile.dialect.sslModes)
        }
        assertEquals("localhost:27017/test", mongo.targetSummary())
        assertEquals("localhost:6379/0", redis.targetSummary())
        assertTrue(DatabaseProfileField.AUTH_SOURCE in mongo.copy(authSource = "").fieldValidationErrors())
        for (db in listOf("-1", "demo", "", "1.5")) {
            assertTrue(DatabaseProfileField.DATABASE in redis.copy(database = db).fieldValidationErrors())
        }
    }

    @Test
    fun previewsQuoteObjectNamesWithoutSqlInterpolation() {
        val name = "a b:\"test\";\\\n:name?"
        val table = DatabaseTable(name, "KEY", emptyList())
        val schema = DatabaseSchema(null, "test", listOf(table))
        val redis = DatabaseDialect.REDIS.previewQuery(schema, table, 12)
        val mongo = DatabaseDialect.MONGODB.previewQuery(schema, table, 12)
        assertEquals(listOf("PREVIEW", name, "12"), parseRedisCommand(redis))
        assertEquals(name, parseMongoCommand(mongo).getString("find").value)
        assertEquals(12, parseMongoCommand(mongo).getInt32("limit").value)
        assertTrue(SqlParameters.parse(redis, DatabaseDialect.REDIS).names.isEmpty())
        assertTrue(SqlParameters.parse(mongo, DatabaseDialect.MONGODB).names.isEmpty())
    }

    @Test
    fun commandsAreSplitOnlyAtNativeBoundaries() {
        val mongo = "{\n  \"find\": \"events;log\"\n}"
        assertEquals(mongo, SqlStatementExtractor.splitStatements(mongo, DatabaseDialect.MONGODB).single().sql)
        val redis = " PING\r\n GET user:one;two\n"
        val parts = SqlStatementExtractor.splitStatements(redis, DatabaseDialect.REDIS)
        assertEquals(listOf("PING", "GET user:one;two"), parts.map { it.sql })
        parts.forEach { assertEquals(it.sql, redis.substring(it.startOffset, it.endOffset)) }
        assertEquals(listOf("SET", "empty", ""), parseRedisCommand("SET empty \"\""))
        val longValue = "a".repeat(MAX_CELL_LENGTH)
        assertEquals(longValue, parseRedisCommand("""SET key "$longValue" """).last())
        assertFails { parseRedisCommand(redis) }
        assertFails { parseRedisCommand("GET \"unterminated") }
        assertFails { parseRedisCommand("SET missing") }
        assertFails { parseRedisCommand("FLUSHALL") }
        assertFails { parseMongoCommand("""{"find":"items"} {"ping":1}""") }
        assertFails { parseMongoCommand("""{"find":"items","unknown":1}""") }
        assertFails { parseMongoCommand("""{"drop":"items"}""") }
    }

    @Test
    fun gridConsumesOnlyOneExtraRowAndFlagsClippedCells() {
        var count = 0
        val rows =
            generateSequence {
                count++
                listOf("x".repeat(MAX_CELL_LENGTH + 1))
            }
        val result = NativeResult(2).rows(listOf("value"), rows)
        assertEquals(3, count)
        assertEquals(2, result.rows.size)
        assertTrue(result.truncated)
        assertTrue(result.warnings.isNotEmpty())
    }
}
