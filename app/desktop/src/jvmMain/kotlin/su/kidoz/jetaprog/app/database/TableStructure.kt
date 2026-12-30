package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.SqlCommand

/** A browser bound to the exact metadata snapshot selected by the user. */
@Immutable
@ConsistentCopyVisibility
public data class TableStructure internal constructor(
    internal val profile: DatabaseConnectionProfile,
    internal val schema: DatabaseSchema,
    internal val table: DatabaseTable,
    internal val field: String? = null,
    internal val details: DatabaseQueryResult? = null,
    internal val diagramFirst: Boolean = false,
    internal val diagram: DatabaseQueryResult? = null,
    internal val definition: DatabaseQueryResult? = null,
    internal val dependencies: DatabaseQueryResult? = null,
) {
    internal val target: String get() = profile.dialect.qualifyTableName(schema, table)

    internal fun diagramCommand(): SqlCommand {
        val dialect = profile.dialect
        if (dialect == DatabaseDialect.SQLITE) {
            return SqlCommand(
                """
                SELECT 'main', t.name, 'main', k."table", 'FK ' || k.id,
                       'FOREIGN KEY (' || group_concat(k."from", ', ') || ') REFERENCES ' ||
                       k."table" || '(' || group_concat(coalesce(k."to", 'primary key'), ', ') || ')'
                FROM main.sqlite_schema t JOIN pragma_foreign_key_list(t.name) k
                WHERE t.type='table'
                GROUP BY t.name, k.id, k."table"
                ORDER BY t.name, k.id LIMIT 501
                """.trimIndent(),
            )
        }
        if (dialect == DatabaseDialect.MYSQL || dialect == DatabaseDialect.MARIADB) {
            return SqlCommand(
                """
                SELECT TABLE_SCHEMA, TABLE_NAME, REFERENCED_TABLE_SCHEMA, REFERENCED_TABLE_NAME, CONSTRAINT_NAME,
                       CONCAT('FOREIGN KEY (', GROUP_CONCAT(COLUMN_NAME ORDER BY ORDINAL_POSITION SEPARATOR ', '),
                              ') REFERENCES ', REFERENCED_TABLE_NAME, '(',
                              GROUP_CONCAT(REFERENCED_COLUMN_NAME ORDER BY ORDINAL_POSITION SEPARATOR ', '), ')')
                FROM information_schema.KEY_COLUMN_USAGE
                WHERE REFERENCED_TABLE_NAME IS NOT NULL AND (TABLE_SCHEMA=:schema OR REFERENCED_TABLE_SCHEMA=:schema)
                GROUP BY TABLE_SCHEMA, TABLE_NAME, REFERENCED_TABLE_SCHEMA, REFERENCED_TABLE_NAME, CONSTRAINT_NAME
                ORDER BY TABLE_SCHEMA, TABLE_NAME, CONSTRAINT_NAME LIMIT 501
                """.trimIndent(),
                mapOf("schema" to schema.name),
            )
        }
        require(dialect == DatabaseDialect.POSTGRESQL)
        return SqlCommand(
            """
            SELECT n.nspname, src.relname, m.nspname, dest.relname, k.conname,
                   pg_catalog.pg_get_constraintdef(k.oid)
            FROM pg_catalog.pg_constraint k
            JOIN pg_catalog.pg_class src ON src.oid = k.conrelid
            JOIN pg_catalog.pg_namespace n ON n.oid = src.relnamespace
            JOIN pg_catalog.pg_class dest ON dest.oid = k.confrelid
            JOIN pg_catalog.pg_namespace m ON m.oid = dest.relnamespace
            WHERE k.contype = 'f' AND (n.nspname = :schema OR m.nspname = :schema)
            ORDER BY n.nspname, src.relname, m.nspname, dest.relname, k.conname
            LIMIT 501
            """.trimIndent(),
            mapOf("schema" to schema.name),
        )
    }

    internal fun detailsCommand(): SqlCommand {
        require(profile.dialect == DatabaseDialect.POSTGRESQL)
        return SqlCommand(
            """
            WITH target AS (
              SELECT c.oid FROM pg_catalog.pg_class c
              JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
              WHERE n.nspname = :schema AND c.relname = :table
            )
            SELECT 'Index', i.indexrelid::regclass::text, pg_catalog.pg_get_indexdef(i.indexrelid),
                   NULL::text, NULL::text
            FROM pg_catalog.pg_index i JOIN target t ON t.oid = i.indrelid
            UNION ALL
            SELECT CASE WHEN k.contype <> 'f' THEN 'Constraint'
                        WHEN k.conrelid = t.oid THEN 'References' ELSE 'Referenced by' END,
                   k.conname, pg_catalog.pg_get_constraintdef(k.oid), n.nspname, other.relname
            FROM pg_catalog.pg_constraint k
            JOIN target t ON k.conrelid = t.oid OR (k.contype = 'f' AND k.confrelid = t.oid)
            LEFT JOIN pg_catalog.pg_class other ON other.oid =
                CASE WHEN k.conrelid = t.oid THEN k.confrelid ELSE k.conrelid END
            LEFT JOIN pg_catalog.pg_namespace n ON n.oid = other.relnamespace
            ORDER BY 1, 2
            """.trimIndent(),
            mapOf("schema" to schema.name, "table" to table.name),
        )
    }

    internal fun ddl(
        action: String,
        name: String,
        column: String,
        type: String,
    ): String? {
        if (profile.dialect != DatabaseDialect.POSTGRESQL || table.type != "TABLE") return null
        if (name.isBlank() || name.toByteArray().size > 63 || name.any { it.isISOControl() }) return null
        val id = profile.dialect.quoteIdentifier(name)
        val fieldName = profile.dialect.quoteIdentifier(column)
        if (action != "Add column" && table.columns.none { it.name == column }) return null
        return when (action) {
            "Add column" -> if (type in COLUMN_TYPES) "ALTER TABLE $target ADD COLUMN $id $type;" else null
            "Rename column" -> "ALTER TABLE $target RENAME COLUMN $fieldName TO $id;"
            "Create index" -> "CREATE INDEX $id ON $target ($fieldName);"
            "Unique constraint" -> "ALTER TABLE $target ADD CONSTRAINT $id UNIQUE ($fieldName);"
            else -> null
        }
    }
}

internal val DatabaseDialect.supportsDiagram: Boolean
    get() =
        this == DatabaseDialect.POSTGRESQL || this == DatabaseDialect.MYSQL ||
            this == DatabaseDialect.MARIADB || this == DatabaseDialect.SQLITE

internal val COLUMN_TYPES =
    listOf("text", "integer", "bigint", "numeric", "boolean", "date", "timestamptz", "uuid", "jsonb")
