package su.kidoz.jetaprog.app.database

import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable

internal class SchemaSnapshot(
    val profile: DatabaseConnectionProfile,
    val schema: DatabaseSchema,
    val load: SchemaLoad?,
) {
    val label = listOfNotNull(profile.name, schema.catalog, schema.name).joinToString(" · ")
    val status =
        when {
            load == null -> "Unverified snapshot"
            load.stale -> "Stale · ${load.time}"
            load.limited -> "Partial · ${load.time}"
            else -> "Loaded ${load.time}"
        }
    val complete = load != null && !load.stale && !load.limited
}

internal fun DatabaseState.schemaSnapshots(): List<SchemaSnapshot> =
    profiles.filter { it.dialect.isSql }.flatMap { profile ->
        schemasByProfileId[profile.id].orEmpty().map { SchemaSnapshot(profile, it, loads[profile.id]) }
    }

internal enum class Difference(
    val title: String,
) {
    MISSING("Missing at destination"),
    EXTRA("Only at destination"),
    CHANGED("Changed"),
}

internal data class SchemaDelta(
    val table: String,
    val column: String?,
    val kind: Difference,
    val reference: String?,
    val destination: String?,
    val draft: String? = null,
) {
    val path = if (column == null) table else "$table.$column"
}

private val plainTypes =
    mapOf(
        "int2" to "smallint",
        "int4" to "integer",
        "int8" to "bigint",
        "bool" to "boolean",
        "smallint" to "smallint",
        "integer" to "integer",
        "bigint" to "bigint",
        "boolean" to "boolean",
        "text" to "text",
        "uuid" to "uuid",
        "jsonb" to "jsonb",
        "date" to "date",
        "bytea" to "bytea",
    )

private fun DatabaseColumn.summary(): String = "$typeName " + if (nullable) "nullable" else "required"

internal fun migrationBlock(
    reference: SchemaSnapshot,
    destination: SchemaSnapshot,
): String? =
    when {
        !reference.complete || !destination.complete -> {
            "Refresh both schemas with complete metadata to prepare SQL."
        }

        reference.profile.dialect != destination.profile.dialect -> {
            "Migration drafts require matching engines."
        }

        !destination.profile.dialect.supportsDiagram -> {
            "Drafts support PostgreSQL, MySQL, MariaDB and SQLite."
        }

        destination.profile.readOnly -> {
            "The destination is read-only."
        }

        destination.schema.isSystem -> {
            "System schemas are for comparison only."
        }

        else -> {
            null
        }
    }

private fun SchemaSnapshot.addColumn(
    table: DatabaseTable,
    column: DatabaseColumn,
): String? {
    if (!column.nullable || table.type !in listOf("TABLE", "BASE TABLE") || table.columns.isEmpty()) return null
    val declared = column.typeName.lowercase()
    val type =
        when (profile.dialect) {
            DatabaseDialect.POSTGRESQL -> {
                plainTypes[column.typeName]
            }

            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> {
                declared.takeIf {
                    it in setOf("int", "integer", "smallint", "bigint", "mediumint", "tinyint", "date", "text", "blob")
                }
            }

            DatabaseDialect.SQLITE -> {
                declared.takeIf { it in setOf("integer", "text", "real", "blob", "numeric") }
            }

            else -> {
                null
            }
        } ?: return null
    if (listOf(schema.name, table.name, column.name).any { it.isBlank() || it.any(Char::isISOControl) }) return null
    val name = profile.dialect.quoteIdentifier(column.name)
    return "ALTER TABLE ${profile.dialect.qualifyTableName(schema, table)} ADD COLUMN $name $type;"
}

/** A directional, exact-name comparison. An absent object never implies a rename or removal. */
internal fun compareSchemas(
    reference: SchemaSnapshot,
    destination: SchemaSnapshot,
): List<SchemaDelta> {
    val source = reference.schema.tables.associateBy { it.name }
    val target = destination.schema.tables.associateBy { it.name }
    val allow = migrationBlock(reference, destination) == null
    return buildList {
        for (name in (source.keys + target.keys).sorted()) {
            val left = source[name]
            val right = target[name]
            when {
                left == null -> {
                    add(SchemaDelta(name, null, Difference.EXTRA, null, right?.type))
                }

                right == null -> {
                    add(SchemaDelta(name, null, Difference.MISSING, left.type, null))
                }

                left.type != right.type -> {
                    add(SchemaDelta(name, null, Difference.CHANGED, left.type, right.type))
                }

                else -> {
                    val columns = right.columns.associateBy { it.name }.toMutableMap()
                    for (column in left.columns) {
                        val existing = columns.remove(column.name)
                        if (existing == null) {
                            val sql = if (allow) destination.addColumn(right, column) else null
                            add(SchemaDelta(name, column.name, Difference.MISSING, column.summary(), null, sql))
                        } else if (existing.typeName != column.typeName || existing.nullable != column.nullable) {
                            add(
                                SchemaDelta(
                                    name,
                                    column.name,
                                    Difference.CHANGED,
                                    column.summary(),
                                    existing.summary(),
                                ),
                            )
                        }
                    }
                    for (column in columns.values) {
                        add(SchemaDelta(name, column.name, Difference.EXTRA, null, column.summary()))
                    }
                }
            }
        }
    }
}
