package su.kidoz.jetaprog.app.python

import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.defaultPythonInterpreter
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseSslMode
import java.net.URI

/** Parsed SQLAlchemy database URL ready for the IDE database tool. */
internal data class ParsedDatabaseUrl(
    val rawUrl: String,
    val baseScheme: String,
    val dialect: DatabaseDialect,
    val host: String,
    val port: Int,
    val database: String,
    val username: String,
    val password: String?,
    val sslMode: DatabaseSslMode,
) {
    val summary: String
        get() = "${dialect.displayName} · $username@$host:$port/$database · TLS ${sslMode.postgresValue}"
}

/** Decode RFC 3986 percent-escapes without turning literal '+' into space. */
internal fun decodePercentEscapes(value: String): String {
    if ('%' !in value) return value
    val bytes = java.io.ByteArrayOutputStream(value.length)
    var i = 0
    while (i < value.length) {
        val ch = value[i]
        if (ch == '%' && i + 2 < value.length) {
            val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
            if (hex != null) {
                bytes.write(hex)
                i += 3
                continue
            }
        }
        val encoded = ch.toString().toByteArray(Charsets.UTF_8)
        bytes.write(encoded, 0, encoded.size)
        i++
    }
    return String(bytes.toByteArray(), Charsets.UTF_8)
}

internal fun parseDatabaseUrl(rawUrl: String): ParsedDatabaseUrl? {
    val trimmed = rawUrl.trim()
    if ("://" !in trimmed) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = (uri.scheme ?: return null).substringBefore('+').lowercase()
    val (dialect, defaultPort) =
        when (scheme) {
            "postgresql", "postgres" -> DatabaseDialect.POSTGRESQL to 5432
            "mysql", "mariadb", "starrocks" -> DatabaseDialect.STARROCKS to 3306
            else -> return null
        }

    val userInfo = uri.userInfo.orEmpty()
    val userPart = userInfo.substringBefore(':', "")
    val passPart = if (':' in userInfo) decodePercentEscapes(userInfo.substringAfter(':')) else null
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
    val port = if (uri.port > 0) uri.port else defaultPort
    val database =
        uri.path
            .orEmpty()
            .removePrefix("/")
            .ifBlank { "postgres" }

    val queryParams =
        uri.query
            .orEmpty()
            .split('&')
            .mapNotNull { param ->
                if ('=' !in
                    param
                ) {
                    null
                } else {
                    decodePercentEscapes(param.substringBefore('=')) to
                        decodePercentEscapes(param.substringAfter('='))
                }
            }.toMap()
    val sslMode =
        when (queryParams["sslmode"]?.lowercase() ?: queryParams["ssl_mode"]?.lowercase()) {
            "disable", "disabled" -> DatabaseSslMode.DISABLE
            "prefer", "preferred" -> DatabaseSslMode.PREFER
            "require", "required" -> DatabaseSslMode.REQUIRE
            "verify-ca", "verify_ca" -> DatabaseSslMode.VERIFY_CA
            "verify-full", "verify_full" -> DatabaseSslMode.VERIFY_FULL
            else -> dialect.defaultSslMode
        }

    return ParsedDatabaseUrl(
        trimmed,
        scheme,
        dialect,
        host,
        port,
        database,
        decodePercentEscapes(userPart),
        passPart,
        sslMode,
    )
}

internal fun databaseProfileFor(parsed: ParsedDatabaseUrl): Pair<DatabaseConnectionProfile, DatabaseCredential> {
    val profile =
        DatabaseConnectionProfile.create(parsed.dialect).copy(
            name = "SQLAlchemy ${parsed.host}:${parsed.port}/${parsed.database}",
            host = parsed.host,
            port = parsed.port,
            database = parsed.database,
            username = parsed.username,
            sslMode = parsed.sslMode,
        )
    val credential = DatabaseCredential.fromPassword(parsed.password.orEmpty())
    return profile to credential
}

internal data class AlembicMigrationFile(
    val path: String,
    val line: Int,
    val revisionId: String,
)

internal data class AlembicRevisionSummary(
    val totalRevisions: Int,
    val headIds: List<String>,
    val filesByHead: Map<String, AlembicMigrationFile>,
) {
    val hasMultipleHeads: Boolean get() = headIds.size > 1
}

/** Parse Alembic revision and down_revision assignments to compute migration heads. */
internal fun analyzeAlembicRevisions(files: Map<String, String>): AlembicRevisionSummary {
    val quoted = Regex("""['"]([^'"]+)['"]""")
    val revisions = mutableMapOf<String, Pair<String, Int>>()
    val parents = mutableMapOf<String, List<String>>()

    for ((path, content) in files) {
        content.lines().forEachIndexed { lineIdx, line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("revision") && '=' in trimmed && !trimmed.startsWith("down_revision")) {
                val rhs = line.substringAfter('=')
                val id = quoted.find(rhs)?.groupValues?.get(1)
                if (id != null) {
                    revisions.putIfAbsent(id, path to lineIdx)
                    parents.putIfAbsent(id, emptyList())
                }
            }
        }
    }

    // Associate down_revision lines to the revision defined in the same file (typically nearest above).
    val fileRevisions = mutableMapOf<String, MutableList<Pair<Int, String>>>()
    for ((path, content) in files) {
        val regex = Regex("""(?m)^\s*(?:down_)?revision\s*(?::[^=\n]+)?=\s*([^\n]+)$""")
        for (match in regex.findAll(content)) {
            val lineNo = content.take(match.range.first).count { it == '\n' }
            val isDown = match.groupValues[0].trimStart().startsWith("down_revision")
            val ids = quoted.findAll(match.groupValues[1]).map { it.groupValues[1] }.toList()
            if (!isDown && ids.isNotEmpty()) {
                fileRevisions.getOrPut(path) { mutableListOf() }.add(lineNo to ids.first())
            } else if (isDown) {
                val targetRev =
                    fileRevisions[path]
                        .orEmpty()
                        .filter { it.first < lineNo }
                        .maxByOrNull { it.first }
                        ?.second
                if (targetRev != null) {
                    val allDowns = (parents[targetRev].orEmpty() + ids).distinct()
                    parents[targetRev] = allDowns
                }
            }
        }
    }

    val allParentIds = parents.values.flatten().toSet()
    val heads = revisions.keys.filter { it !in allParentIds }.sorted()
    val filesByHead =
        heads.associateWith { id ->
            val (path, line) = revisions.getValue(id)
            AlembicMigrationFile(path, line, id)
        }
    return AlembicRevisionSummary(revisions.size, heads, filesByHead)
}

internal fun alembicRunConfig(
    args: List<String>,
    pythonExe: String? = null,
    workingDir: String,
    databaseUrl: String? = null,
): RunConfiguration =
    RunConfiguration(
        ConfigurationId.generate(),
        "Alembic: ${args.joinToString(" ").take(50)}",
        ConfigurationType.PYTHON,
        settings =
            ConfigurationSettings.Python(
                scriptPath = "",
                pythonInterpreter = pythonExe ?: defaultPythonInterpreter(),
                module = "alembic",
                scriptArguments = args,
                workingDirectory = workingDir,
                environment = databaseUrl?.takeIf { it.isNotBlank() }?.let { mapOf("DATABASE_URL" to it) }.orEmpty(),
            ),
    )
