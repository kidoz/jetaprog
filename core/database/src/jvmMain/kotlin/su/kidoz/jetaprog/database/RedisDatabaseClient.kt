package su.kidoz.jetaprog.database

import kotlinx.serialization.json.Json
import redis.clients.jedis.DefaultJedisClientConfig
import redis.clients.jedis.RedisClient
import redis.clients.jedis.SslOptions
import redis.clients.jedis.SslVerifyMode
import redis.clients.jedis.params.ScanParams
import redis.clients.jedis.resps.ScanResult

internal class RedisDatabaseClient(
    private val profile: DatabaseConnectionProfile,
    credential: DatabaseCredential,
) : NativeDatabase {
    private val client =
        RedisClient
            .builder()
            .hostAndPort(profile.host, profile.port)
            .clientConfig(profile.redisConfig(credential))
            .build()

    override fun close() = client.close()

    override fun testConnection(): DatabaseConnectionInfo {
        check(client.ping() == "PONG") { "Unexpected Redis PING response" }
        return DatabaseConnectionInfo("Redis", "", "Jedis")
    }

    override fun introspect(limit: Int): List<DatabaseSchema> =
        profile.objectTree(scan { client.scan(it, scanParams) }.distinct().take(limit).toList(), "KEY")

    fun previewChange(
        key: String,
        field: String?,
        value: String?,
        expected: String?,
    ): NativeChange {
        require(!profile.readOnly && (value != null || (field == null && expected != null)))
        val current =
            if (field == null) {
                client
                    .getrange(key, 0, MAX_CELL_LENGTH.toLong())
                    .takeUnless { it.isEmpty() && !client.exists(key) }
            } else {
                require(client.hstrlen(key, field) <= MAX_CELL_LENGTH)
                client.hget(key, field)
            }
        require(current == expected)
        val action =
            when {
                field != null -> "HSET"
                value == null -> "DEL"
                else -> "SET"
            }
        val arguments =
            listOf(action, field.orEmpty(), value.orEmpty(), (expected != null).toString(), expected.orEmpty())
        return NativeChange(profile) { target ->
            (target as RedisDatabaseClient).client.eval(COMPARE_AND_WRITE, listOf(key), arguments) == 1L
        }
    }

    override fun execute(
        command: String,
        rowLimit: Int,
    ): DatabaseQueryResult {
        val args = parseRedisCommand(command)
        val op = args.first().uppercase()
        val key = args.getOrNull(1).orEmpty()
        val result = NativeResult(rowLimit)
        return when (op) {
            "PING" -> {
                result.value(client.ping())
            }

            "DBSIZE" -> {
                result.value(client.dbSize())
            }

            "GET" -> {
                get(key, result)
            }

            "TTL" -> {
                result.value(client.ttl(key))
            }

            "TYPE" -> {
                result.value(client.type(key))
            }

            "EXISTS" -> {
                result.value(client.exists(key))
            }

            "HGET" -> {
                result.value(client.hget(key, args[2]))
            }

            "LLEN" -> {
                result.value(client.llen(key))
            }

            "SCARD" -> {
                result.value(client.scard(key))
            }

            "HLEN" -> {
                result.value(client.hlen(key))
            }

            "ZCARD" -> {
                result.value(client.zcard(key))
            }

            "PREVIEW" -> {
                preview(key, NativeResult(minOf(rowLimit, args[2].toInt())))
            }

            "HGETALL", "SMEMBERS", "LRANGE", "ZRANGE", "XRANGE" -> {
                members(op, key, result, args)
            }

            "SCAN" -> {
                val params = ScanParams().count(SCAN_COUNT)
                if (args.size == 4) params.match(args[3])
                result.rows(listOf("key"), scan { client.scan(it, params) }.distinct().map { listOf(it) })
            }

            else -> {
                require(!profile.readOnly) { "This Redis connection is read-only" }
                when (op) {
                    "SET" -> result.value(client.set(key, args[2]))
                    "HSET" -> result.value(client.hset(key, args[2], args[3]))
                    "DEL" -> result.value(client.del(key))
                    else -> error("Unsupported Redis command")
                }
            }
        }
    }

    private fun preview(
        key: String,
        result: NativeResult,
    ): DatabaseQueryResult =
        when (val type = client.type(key)) {
            "none" -> result.value(null)
            "string" -> get(key, result)
            "hash" -> members("HGETALL", key, result)
            "list" -> members("LRANGE", key, result)
            "set" -> members("SMEMBERS", key, result)
            "zset" -> members("ZRANGE", key, result)
            "stream" -> members("XRANGE", key, result)
            else -> result.value(type)
        }

    private fun get(
        key: String,
        result: NativeResult,
    ): DatabaseQueryResult {
        val value = client.getrange(key, 0, MAX_CELL_LENGTH * 4L)
        return result.value(value.takeUnless { it.isEmpty() && !client.exists(key) })
    }

    private fun members(
        op: String,
        key: String,
        result: NativeResult,
        args: List<String> = emptyList(),
    ): DatabaseQueryResult {
        val start = args.getOrNull(2)?.toLongOrNull() ?: 0L
        val last = args.getOrNull(3)?.toLongOrNull() ?: -1L
        val capped = Math.addExact(start, result.limit.toLong())
        val end = if (last == -1L) capped else minOf(last, capped)
        return when (op) {
            "HGETALL" -> {
                result
                    .rows(
                        listOf("field", "value"),
                        scan { client.hscan(key, it, scanParams) }.map { listOf(it.key, it.value) },
                    )
            }

            "SMEMBERS" -> {
                result.rows(listOf("member"), scan { client.sscan(key, it, scanParams) }.map { listOf(it) })
            }

            "LRANGE" -> {
                result.rows(listOf("value"), client.lrange(key, start, end).asSequence().map { listOf(it) })
            }

            "ZRANGE" -> {
                result
                    .rows(
                        listOf("member", "score"),
                        client.zrangeWithScores(key, start, end).asSequence().map { listOf(it.element, it.score) },
                    )
            }

            "XRANGE" -> {
                result
                    .rows(
                        listOf("id", "fields"),
                        client.xrange(key, "-", "+", result.limit + 1).asSequence().map { listOf(it.id, it.fields) },
                    )
            }

            else -> {
                error("Unsupported Redis collection")
            }
        }
    }

    private val scanParams = ScanParams().count(SCAN_COUNT)

    private fun <T> scan(fetch: (String) -> ScanResult<T>): Sequence<T> =
        sequence {
            var cursor = "0"
            do {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val page = fetch(cursor)
                yieldAll(page.result)
                cursor = page.cursor
            } while (cursor != "0")
        }
}

private const val SCAN_COUNT = 100
private val redisToken = Regex(""""(?:[^"\\]|\\.)*+"|[^\s"]+""")

internal fun parseRedisCommand(command: String): List<String> {
    require('\n' !in command && '\r' !in command) { "Run one Redis command per line" }
    val args = mutableListOf<String>()
    var offset = 0
    for (match in redisToken.findAll(command)) {
        require(command.substring(offset, match.range.first).isBlank() && (offset == 0 || offset < match.range.first)) {
            "Separate Redis arguments with spaces and use double quotes for strings"
        }
        args += if (match.value.startsWith('"')) Json.decodeFromString<String>(match.value) else match.value
        offset = match.range.last + 1
    }
    require(command.substring(offset).isBlank() && args.isNotEmpty()) { "Invalid Redis command" }
    val valid =
        when (args.first().uppercase()) {
            "PING", "DBSIZE" -> {
                args.size == 1
            }

            "GET", "TTL", "TYPE", "EXISTS", "HGETALL", "HLEN", "LLEN", "SCARD", "ZCARD", "SMEMBERS", "DEL" -> {
                args.size == 2
            }

            "HGET", "SET" -> {
                args.size == 3
            }

            "HSET" -> {
                args.size == 4
            }

            "PREVIEW" -> {
                args.size == 3 && (args[2].toIntOrNull() ?: 0) > 0
            }

            "LRANGE", "ZRANGE" -> {
                args.size == 4 && (args[2].toLongOrNull() ?: -1) >= 0 &&
                    (args[3].toLongOrNull() ?: -2) >= -1
            }

            "XRANGE" -> {
                args.size == 4 && args[2] == "-" && args[3] == "+"
            }

            "SCAN" -> {
                args.getOrNull(1) == "0" && (args.size == 2 || (args.size == 4 && args[2].equals("MATCH", true)))
            }

            else -> {
                error("Unsupported Redis command. Try PING, SCAN 0 or GET key.")
            }
        }
    require(valid) { "Check the Redis command arguments" }
    return args
}

private fun DatabaseConnectionProfile.redisConfig(credential: DatabaseCredential) =
    DefaultJedisClientConfig
        .builder()
        .database(database.toInt())
        .timeoutMillis(connectTimeoutSeconds * 1_000)
        .apply {
            if (username.isNotBlank()) user(username)
            if (credential.hasPassword || username.isNotBlank()) password(credential.value)
            if (sslMode == DatabaseSslMode.VERIFY_FULL) {
                sslOptions(SslOptions.builder().sslVerifyMode(SslVerifyMode.FULL).build())
            }
        }.build()

// The caller supplies only arguments. Redis checks and writes atomically, retaining any key expiry.
private const val COMPARE_AND_WRITE = """
local op, field, value, present, original = unpack(ARGV)
local key = KEYS[1]
local kind = redis.call('TYPE', key).ok
local wanted = op == 'HSET' and 'hash' or 'string'
if kind ~= 'none' and kind ~= wanted then return 0 end
local actual
if op == 'HSET' then actual = redis.call('HGET', key, field)
else actual = redis.call('GET', key) end
if present == 'true' and actual ~= original then return 0 end
if present == 'false' and actual then return 0 end
if op == 'DEL' then return redis.call('DEL', key) end
if op == 'HSET' then redis.call('HSET', key, field, value)
else redis.call('SET', key, value, 'KEEPTTL') end
return 1
"""
