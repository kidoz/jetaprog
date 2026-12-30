package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.SqlCommand

internal enum class ObjectAction(
    val label: String,
) {
    CREATE("Create table"),
    MODIFY("Add column"),
    RENAME("Rename table"),
    DUPLICATE("Duplicate table"),
    DROP("Drop table"),
}

internal data class ObjectDraft(
    val profile: DatabaseConnectionProfile,
    val schema: DatabaseSchema,
    val table: DatabaseTable?,
    val action: ObjectAction,
) {
    val destination get() =
        table?.let { profile.dialect.qualifyTableName(schema, it) }
            ?: profile.dialect.quoteIdentifier(schema.name)

    fun valid(state: DatabaseState): Boolean =
        state.selectedProfile == profile && state.schemas.any { it === schema } &&
            state.loads[profile.id]?.stale != true && !schema.isSystem &&
            (table == null || schema.tables.any { it == table })

    fun preview(
        name: String,
        type: String,
    ): String? {
        val dialect = profile.dialect
        if (!dialect.supportsDiagram || schema.isSystem ||
            (action == ObjectAction.CREATE) != (table == null)
        ) {
            return null
        }
        if (table != null && table.type != "TABLE") return null
        if (action == ObjectAction.DROP) return "DROP TABLE $destination;"
        if (name.isBlank() || name.trim() != name || name.toByteArray().size > 63 ||
            name.any { it.isISOControl() }
        ) {
            return null
        }
        val id = dialect.quoteIdentifier(name)
        if (action == ObjectAction.MODIFY) {
            if (type !in objectTypes || table?.columns?.any { it.name == name } == true) return null
            return "ALTER TABLE $destination ADD COLUMN $id $type;"
        }
        if (schema.tables.any { it.name == name }) return null
        val next = "${dialect.quoteIdentifier(schema.name)}.$id"
        return when (action) {
            ObjectAction.CREATE -> {
                "CREATE TABLE $next (\n    id INTEGER PRIMARY KEY\n);"
            }

            ObjectAction.RENAME -> {
                "ALTER TABLE $destination RENAME TO $id;"
            }

            ObjectAction.DUPLICATE -> {
                when (dialect) {
                    DatabaseDialect.POSTGRESQL -> "CREATE TABLE $next (LIKE $destination INCLUDING ALL);"
                    DatabaseDialect.SQLITE -> "CREATE TABLE $next AS SELECT * FROM $destination WHERE 1 = 0;"
                    else -> "CREATE TABLE $next LIKE $destination;"
                }
            }
        }
    }
}

internal val objectTypes = listOf("integer", "bigint", "text", "numeric", "date", "boolean")

internal enum class ObjectFolder(
    val label: String,
) {
    TABLES("Tables"),
    VIEWS("Views"),
    INDEXES("Indexes"),
    KEYS("Keys"),
    TRIGGERS("Triggers"),
    ROUTINES("Routines"),
}

internal fun DatabaseDialect.extraFolders(): List<ObjectFolder> =
    if (!supportsDiagram) {
        emptyList()
    } else {
        ObjectFolder.entries.drop(2).filter {
            it != ObjectFolder.ROUTINES || this != DatabaseDialect.SQLITE
        }
    }

/** A single bounded folder, tied to the exact schema snapshot used to load it. */
@Immutable
public class ObjectListing internal constructor(
    internal val profile: DatabaseConnectionProfile,
    internal val schema: DatabaseSchema,
    internal val folder: ObjectFolder,
    internal val data: DatabaseQueryResult? = null,
) {
    internal fun command(): SqlCommand {
        val dialect = profile.dialect
        require(folder in dialect.extraFolders())
        val sqlite = dialect == DatabaseDialect.SQLITE
        val postgres = dialect == DatabaseDialect.POSTGRESQL
        val sql =
            when {
                sqlite -> {
                    require(schema.name == "main")
                    when (folder) {
                        ObjectFolder.INDEXES -> {
                            "SELECT name, tbl_name FROM main.sqlite_schema WHERE type='index'"
                        }

                        ObjectFolder.TRIGGERS -> {
                            "SELECT name, tbl_name FROM main.sqlite_schema WHERE type='trigger'"
                        }

                        else -> {
                            """
                        SELECT 'PK · ' || p.name, t.name FROM main.sqlite_schema t JOIN pragma_table_info(t.name) p
                        WHERE t.type='table' AND p.pk > 0
                        UNION ALL
                        SELECT 'FK · ' || f."from" || ' → ' || f."table", t.name
                        FROM main.sqlite_schema t JOIN pragma_foreign_key_list(t.name) f WHERE t.type='table'
                    """
                        }
                    }
                }

                postgres -> {
                    when (folder) {
                        ObjectFolder.INDEXES -> {
                            "SELECT indexname, tablename FROM pg_catalog.pg_indexes WHERE schemaname=:owner"
                        }

                        ObjectFolder.KEYS -> {
                            """
                    SELECT c.conname, t.relname FROM pg_catalog.pg_constraint c
                    JOIN pg_catalog.pg_class t ON t.oid=c.conrelid
                    JOIN pg_catalog.pg_namespace n ON n.oid=t.relnamespace
                    WHERE n.nspname=:owner AND c.contype IN ('p','f','u')
                """
                        }

                        ObjectFolder.ROUTINES -> {
                            """
                    SELECT p.proname, pg_catalog.pg_get_function_identity_arguments(p.oid)
                    FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON n.oid=p.pronamespace
                    WHERE n.nspname=:owner AND p.prokind IN ('f','p')
                """
                        }

                        else -> {
                            """
                    SELECT g.tgname, t.relname FROM pg_catalog.pg_trigger g
                    JOIN pg_catalog.pg_class t ON t.oid=g.tgrelid
                    JOIN pg_catalog.pg_namespace n ON n.oid=t.relnamespace
                    WHERE n.nspname=:owner AND NOT g.tgisinternal
                """
                        }
                    }
                }

                else -> {
                    when (folder) {
                        ObjectFolder.INDEXES -> {
                            """
                    SELECT DISTINCT INDEX_NAME, TABLE_NAME FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=:owner
                """
                        }

                        ObjectFolder.KEYS -> {
                            """
                    SELECT CONSTRAINT_NAME, TABLE_NAME FROM information_schema.TABLE_CONSTRAINTS
                    WHERE TABLE_SCHEMA=:owner AND CONSTRAINT_TYPE IN ('PRIMARY KEY','FOREIGN KEY','UNIQUE')
                """
                        }

                        ObjectFolder.ROUTINES -> {
                            """
                    SELECT ROUTINE_NAME, ROUTINE_TYPE FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA=:owner
                """
                        }

                        else -> {
                            """
                    SELECT TRIGGER_NAME, EVENT_OBJECT_TABLE FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=:owner
                """
                        }
                    }
                }
            }
        return SqlCommand(
            sql.trimIndent() + " ORDER BY 1, 2 LIMIT 201",
            if (sqlite) {
                emptyMap()
            } else {
                mapOf("owner" to schema.name)
            },
        )
    }
}

internal val TableStructure.origin get() = PreviewOrigin(profile, schema.catalog, schema.name, table.name)

internal fun TableStructure.isCurrent(state: DatabaseState): Boolean =
    state.loads[profile.id]?.stale != true && origin.resolve(state)?.table == table

internal fun TableStructure.definitionCommand(): SqlCommand {
    val dialect = profile.dialect
    require(dialect.supportsDiagram)
    return when (dialect) {
        DatabaseDialect.SQLITE -> {
            require(schema.name == "main")
            SqlCommand(
                "SELECT sql FROM main.sqlite_schema WHERE name=:name AND type IN ('table','view')",
                mapOf("name" to table.name),
            )
        }

        DatabaseDialect.POSTGRESQL -> {
            val select =
                if (table.type.contains("VIEW", true)) {
                    "SELECT pg_catalog.pg_get_viewdef(c.oid, true)"
                } else {
                    """
                SELECT pg_catalog.quote_ident(a.attname) || ' ' || pg_catalog.format_type(a.atttypid, a.atttypmod) ||
                       CASE WHEN a.attnotnull THEN ' NOT NULL' ELSE '' END
                """
                }
            val columns =
                if (table.type.contains("VIEW", true)) {
                    ""
                } else {
                    " JOIN pg_catalog.pg_attribute a ON c.oid=a.attrelid AND a.attnum>0 AND NOT a.attisdropped"
                }
            val order = if (columns.isBlank()) "" else " ORDER BY a.attnum"
            return SqlCommand(
                select.trimIndent() +
                    " FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace" +
                    columns + " WHERE n.nspname=:owner AND c.relname=:name" + order,
                mapOf("owner" to schema.name, "name" to table.name),
            )
        }

        else -> {
            SqlCommand(dialect.showDdlQuery(schema, table))
        }
    }
}

internal fun TableStructure.definitionText(): String? {
    val rows = definition?.takeUnless { it.truncated }?.rows?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        profile.dialect == DatabaseDialect.SQLITE -> rows.first().firstOrNull()
        profile.dialect != DatabaseDialect.POSTGRESQL -> rows.first().getOrNull(1)
        table.type.contains("VIEW", true) -> rows.first().firstOrNull()
        else -> "CREATE TABLE $target (\n    " + rows.joinToString(",\n    ") { it.first().orEmpty() } + "\n);"
    }
}
