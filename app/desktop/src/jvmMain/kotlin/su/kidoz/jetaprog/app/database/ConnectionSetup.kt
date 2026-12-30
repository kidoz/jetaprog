package su.kidoz.jetaprog.app.database

import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileField
import su.kidoz.jetaprog.database.DatabaseSslMode
import java.net.URI

/** A cross-connection tree action is bound to the exact saved target the user saw. */
internal data class BrowseConnection(
    val profile: DatabaseConnectionProfile,
    val load: Boolean = false,
    val filter: String? = null,
) : DatabaseIntent

internal val DatabaseConnectionProfile.folder: String
    get() = group.ifBlank { if (production) "Production" else environment.title }

internal fun DatabaseConnectionProfile.matchesConnection(text: String): Boolean =
    text.isBlank() ||
        listOf(name, host, database, dialect.displayName, folder, if (production) "Production" else environment.title)
            .any { it.contains(text.trim(), ignoreCase = true) }

/** Only folder placement and favorite status have no effect on a reviewed target. */
internal fun DatabaseConnectionProfile.grantTarget(): DatabaseConnectionProfile =
    if (group.isEmpty() && !favorite) this else copy(group = "", favorite = false)

internal fun DatabaseConnectionProfile.sameLogin(other: DatabaseConnectionProfile): Boolean =
    dialect == other.dialect && host == other.host && port == other.port && username == other.username &&
        authSource == other.authSource && sslMode == other.sslMode

private val schemes =
    mapOf(
        "postgres" to DatabaseDialect.POSTGRESQL,
        "postgresql" to DatabaseDialect.POSTGRESQL,
        "mysql" to DatabaseDialect.MYSQL,
        "mariadb" to DatabaseDialect.MARIADB,
        "starrocks" to DatabaseDialect.STARROCKS,
        "sqlserver" to DatabaseDialect.SQLSERVER,
        "oracle" to DatabaseDialect.ORACLE,
        "clickhouse" to DatabaseDialect.CLICKHOUSE,
        "mongodb" to DatabaseDialect.MONGODB,
        "redis" to DatabaseDialect.REDIS,
        "rediss" to DatabaseDialect.REDIS,
    )

/** Only recognized fields enter the editable draft. Never pass an imported string to a driver. */
internal fun DatabaseConnectionProfile.importAddress(input: String): DatabaseConnectionProfile? {
    val raw = input.trim().removePrefix("jdbc:")
    if (raw.isEmpty() || raw.length > 4096 || raw.any(Char::isISOControl)) return null
    if (raw.startsWith("sqlite:")) {
        val location = raw.removePrefix("sqlite:").removePrefix("file:")
        if (location.startsWith("//") && !location.startsWith("///")) return null
        val path = location.removePrefix("//")
        val file = path.removeSuffix("?mode=ro").removeSuffix("?mode=rw")
        val local =
            copy(
                dialect = DatabaseDialect.SQLITE,
                name = nameFor(DatabaseDialect.SQLITE),
                database = file,
                host = "localhost",
                username = "",
                port = 0,
                readOnly = true,
                sslMode = DatabaseSslMode.DISABLE,
                includedSchemas = emptySet(),
                defaultSchema = "",
            )
        return local.takeIf { it.validationErrors().isEmpty() }
    }
    val canonical =
        when {
            raw.startsWith("oracle:thin:@tcps://") -> "oracle://" + raw.substringAfter("://")
            raw.startsWith("ch:https://") -> "clickhouse://" + raw.substringAfter("://")
            raw.startsWith("sqlserver://") && ";databaseName=" in raw -> raw.replace(";databaseName=", "/")
            else -> raw
        }
    val url = runCatching { URI(canonical) }.getOrNull() ?: return null
    val scheme = url.scheme?.lowercase() ?: return null
    val next = schemes[scheme] ?: return null
    val server = url.host ?: return null
    if (url.rawUserInfo != null || url.rawFragment != null || url.rawAuthority.endsWith(':')) return null
    val path = url.path.removePrefix("/")
    if (path.any { it in "/\\;?@#%" || it.isISOControl() }) return null
    val options = mutableMapOf<String, String>()
    for (pair in url.rawQuery?.split('&').orEmpty()) {
        val key = pair.substringBefore('=')
        val value = pair.substringAfter('=', "")
        if (value.isBlank() || !value.matches(Regex("[a-zA-Z0-9._-]+")) || options.put(key, value) != null) return null
    }
    val tls =
        options.remove("sslmode")?.let { mode ->
            if (next != DatabaseDialect.POSTGRESQL) return null
            DatabaseSslMode.entries.firstOrNull { it.postgresValue == mode } ?: return null
        } ?: when {
            scheme == "rediss" || raw.startsWith("ch:https://") || raw.startsWith("oracle:thin:@tcps://") -> {
                DatabaseSslMode.VERIFY_FULL
            }

            next == dialect -> {
                sslMode
            }

            else -> {
                next.defaultSslMode
            }
        }
    val auth = if (next == DatabaseDialect.MONGODB) options.remove("authSource") ?: "admin" else "admin"
    val schema = if (next == DatabaseDialect.POSTGRESQL) options.remove("currentSchema").orEmpty() else ""
    if (options.isNotEmpty()) return null
    val star = next == DatabaseDialect.STARROCKS && '.' in path
    val draft =
        copy(
            dialect = next,
            host = server,
            port = if (url.port == -1) next.defaultPort else url.port,
            name = nameFor(next),
            sslMode = tls,
            defaultSchema = schema,
            includedSchemas = emptySet(),
            catalog = if (star) path.substringBefore('.') else DatabaseConnectionProfile.DEFAULT_STARROCKS_CATALOG,
            database = if (star) path.substringAfter('.') else path.ifEmpty { next.defaultDatabase },
            authSource = auth,
            username = "",
            readOnly = readOnly || !next.supportsReviewedSql,
        )
    return draft.takeIf { it.fieldValidationErrors().keys.all { field -> field == DatabaseProfileField.USERNAME } }
}

private fun DatabaseConnectionProfile.nameFor(next: DatabaseDialect): String =
    if (name.isBlank() || name == dialect.displayName) next.displayName else name

internal fun connectionAdvice(message: String): String {
    val cause = message.lowercase()
    return when {
        "password" in cause || "auth" in cause || "access denied" in cause -> {
            "Check the username, password and database permissions."
        }

        "certificate" in cause || "ssl" in cause || "tls" in cause -> {
            "Check the server name and trusted certificates in Security."
        }

        "timeout" in cause || "timed out" in cause -> {
            "Check network access and the timeout in Advanced."
        }

        else -> {
            "Check the host, port and database, then test again."
        }
    }
}
