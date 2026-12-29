package su.kidoz.jetaprog.app.database

import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect

/** Temporary project grant. SQL entries are schema.table or schema.*. Native names are exact. */
@Serializable
public data class DatabaseScope(
    /** Comma-separated allowlist. Blank uses the saved connection's scope. */
    val objects: String = "",
    /** Permit a second, explicit review to execute generated PostgreSQL migrations. */
    val migrations: Boolean = false,
    /** Maximum returned data rows per request or metadata page. */
    @Required
    val maxRows: Int = 200,
    /** Maximum encoded structured result size in KiB. */
    @Required
    val maxKiB: Int = 32,
    /** Deadline for database work, excluding IDE review. */
    @Required
    val timeoutSeconds: Int = 30,
) {
    @Transient
    private val entries = if (objects.isBlank()) emptyList() else objects.split(',').map(String::trim)

    internal fun valid(
        profile: DatabaseConnectionProfile,
        access: DatabaseAccess,
    ): Boolean {
        if (maxRows !in 1..200 || maxKiB !in 2..32 || timeoutSeconds !in 1..30) return false
        if (access.writes && (profile.readOnly || profile.dialect == DatabaseDialect.CLICKHOUSE)) return false
        if (access.sql && (!profile.dialect.supportsReviewedSql || entries.isNotEmpty())) return false
        if (migrations && (!access.writes || profile.dialect != DatabaseDialect.POSTGRESQL)) return false
        return entries.size <= 100 &&
            entries.all {
                when {
                    profile.dialect.isSql -> qualified.matches(it)
                    profile.dialect == DatabaseDialect.MONGODB -> objectName.matches(it)
                    else -> it.length in 1..256 && it.none(Char::isISOControl)
                }
            }
    }

    internal fun includes(
        dialect: DatabaseDialect,
        schema: String,
        table: String,
    ): Boolean {
        if (entries.isEmpty()) return true
        if (!dialect.isSql) return table in entries
        return objectName.matches(schema) && ("$schema.*" in entries || "$schema.$table" in entries)
    }
}

private val objectName = Regex("[A-Za-z_][A-Za-z0-9_]{0,62}")
private val qualified = Regex("""$objectName\.(?:$objectName|\*)""")
