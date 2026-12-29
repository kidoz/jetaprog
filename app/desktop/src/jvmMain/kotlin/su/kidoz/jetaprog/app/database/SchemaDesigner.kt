package su.kidoz.jetaprog.app.database

import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseTable

internal fun DatabaseState.designBlock(target: TableStructure): String? {
    val profile = target.profile
    val load = loads[profile.id]
    return when {
        profile.dialect != DatabaseDialect.POSTGRESQL || target.table.type != "TABLE" -> {
            "Choose a regular PostgreSQL table."
        }

        profile.readOnly || target.schema.isSystem -> {
            "Choose a writable connection and a user schema."
        }

        profile !in profiles || target.schema !in schemasByProfileId[profile.id].orEmpty() ||
            target.table !in target.schema.tables || load == null || load.stale || load.limited -> {
            "Refresh complete metadata and reopen this table."
        }

        transaction != null || review != null || isBusy -> {
            "Finish the current database operation first."
        }

        else -> {
            null
        }
    }
}

internal enum class DesignAction(
    val title: String,
) {
    COLUMN("Add column"),
    INDEX("Create index"),
    REFERENCE("Foreign key"),
    TABLE("New table"),
}

internal data class DesignChange(
    val action: DesignAction,
    val name: String,
    val field: String = "",
    val type: String = "text",
    val parent: String = "",
    val key: String = "",
)

internal data class DesignStep(
    val change: DesignChange,
    val forward: String,
    val reverse: String,
    val table: DatabaseTable,
)

private fun String.validIdentifier() = isNotBlank() && toByteArray().size <= 63 && none(Char::isISOControl)

private fun String.pgType(): String =
    when (this) {
        "int4" -> "integer"
        "int8" -> "bigint"
        "int2" -> "smallint"
        "bool" -> "boolean"
        else -> this
    }

private fun quoted(value: String) = DatabaseDialect.POSTGRESQL.quoteIdentifier(value)

/** Every step retains its resulting table so undo restores the exact field and dependency choices. */
internal class SchemaDesign(
    val source: TableStructure,
    private val history: List<DesignStep> = emptyList(),
    private val cursor: Int = history.size,
) {
    val steps = history.take(cursor)
    val table = steps.lastOrNull()?.table ?: source.table
    val creating = steps.firstOrNull()?.change?.action == DesignAction.TABLE
    val canRedo = cursor < history.size
    val forward get() = steps.joinToString("\n") { it.forward }
    val reverse get() = steps.asReversed().joinToString("\n") { it.reverse }

    fun undo() = SchemaDesign(source, history, (cursor - 1).coerceAtLeast(0))

    fun redo() = SchemaDesign(source, history, (cursor + 1).coerceAtMost(history.size))

    fun parents(field: String): List<DatabaseTable> {
        val type =
            table.columns
                .singleOrNull { it.name == field }
                ?.typeName
                ?.pgType() ?: return emptyList()
        return source.schema.tables.filter { it.type == "TABLE" && it.name.validIdentifier() }.mapNotNull { parent ->
            val keys = parent.columns.filter { it.typeName.pgType() == type && it.name.validIdentifier() }
            if (keys.isEmpty()) null else parent.copy(columns = keys)
        }
    }

    fun problem(change: DesignChange): String? {
        val name = change.name
        val action = change.action
        val relation = action == DesignAction.TABLE || action == DesignAction.INDEX
        val selected = action == DesignAction.INDEX || action == DesignAction.REFERENCE
        return when {
            source.profile.dialect != DatabaseDialect.POSTGRESQL || source.table.type != "TABLE" ||
                source.profile.readOnly || source.schema.isSystem -> {
                "Choose a writable PostgreSQL table."
            }

            !source.schema.name.validIdentifier() || !table.name.validIdentifier() || !name.validIdentifier() -> {
                "Use a name of 1–63 bytes without control characters."
            }

            action == DesignAction.TABLE && steps.isNotEmpty() -> {
                "Start a new table with an empty plan."
            }

            relation && (name == table.name || source.schema.tables.any { it.name == name }) -> {
                "That relation already exists."
            }

            action == DesignAction.COLUMN && change.type !in COLUMN_TYPES -> {
                "Choose a supported type."
            }

            action == DesignAction.COLUMN && table.columns.any { it.name == name } -> {
                "That column already exists."
            }

            selected && (!change.field.validIdentifier() || table.columns.none { it.name == change.field }) -> {
                "Select a field in the table."
            }

            selected && steps.any { it.change.action == action && it.change.name == name } -> {
                "That name is already in the plan."
            }

            action == DesignAction.REFERENCE &&
                parents(change.field).none { parent ->
                    parent.name == change.parent && parent.columns.any { it.name == change.key }
                }
            -> {
                "Choose a referenced column of the same type."
            }

            else -> {
                null
            }
        }
    }

    fun stage(change: DesignChange): SchemaDesign {
        require(problem(change) == null)
        val schema = quoted(source.schema.name)
        val target = "$schema.${quoted(table.name)}"
        val id = quoted(change.name)
        val field = quoted(change.field)
        val step =
            when (change.action) {
                DesignAction.TABLE -> {
                    DesignStep(
                        change,
                        """CREATE TABLE $schema.$id ("id" bigint PRIMARY KEY);""",
                        "DROP TABLE $schema.$id;",
                        DatabaseTable(change.name, "TABLE", listOf(DatabaseColumn("id", "bigint", false, 1))),
                    )
                }

                DesignAction.COLUMN -> {
                    val column = DatabaseColumn(change.name, change.type, true, table.columns.size + 1)
                    DesignStep(
                        change,
                        "ALTER TABLE $target ADD COLUMN $id ${change.type};",
                        "ALTER TABLE $target DROP COLUMN $id;",
                        table.copy(columns = table.columns + column),
                    )
                }

                DesignAction.INDEX -> {
                    DesignStep(
                        change,
                        "CREATE INDEX $id ON $target ($field);",
                        "DROP INDEX $schema.$id;",
                        table,
                    )
                }

                DesignAction.REFERENCE -> {
                    DesignStep(
                        change,
                        "ALTER TABLE $target ADD CONSTRAINT $id FOREIGN KEY ($field) " +
                            "REFERENCES $schema.${quoted(change.parent)} (${quoted(change.key)});",
                        "ALTER TABLE $target DROP CONSTRAINT $id;",
                        table,
                    )
                }
            }
        return SchemaDesign(source, steps + step)
    }
}
