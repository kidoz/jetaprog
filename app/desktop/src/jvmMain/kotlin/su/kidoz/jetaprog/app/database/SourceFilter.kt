package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.SqlCommand

/** Table identity for a bounded database preview. No filter values or column data are retained here. */
@Immutable
@ConsistentCopyVisibility
public data class PreviewOrigin internal constructor(
    internal val profile: DatabaseConnectionProfile,
    internal val catalog: String?,
    internal val schema: String,
    internal val table: String,
) {
    internal fun resolve(state: DatabaseState): TableStructure? {
        if (profile !in state.profiles || !profile.dialect.isSql) return null
        val owner =
            state.schemasByProfileId[profile.id]?.singleOrNull { it.name == schema && it.catalog == catalog }
                ?: return null
        val loaded = owner.tables.singleOrNull { it.name == table } ?: return null
        return TableStructure(profile, owner, loaded)
    }
}

internal enum class Predicate(
    val label: String,
    val needsValue: Boolean = true,
) {
    EQUAL("="),
    NOT_EQUAL("<>"),
    ABOVE(">"),
    AT_LEAST(">="),
    BELOW("<"),
    AT_MOST("<="),
    CONTAINS("Contains"),
    PREFIX("Starts with"),
    NULL("IS NULL", false),
    NOT_NULL("IS NOT NULL", false),
}

internal data class FilterTerm(
    val column: String,
    val operator: Predicate = Predicate.EQUAL,
    val value: String = "",
) {
    override fun toString(): String = "FilterTerm($column, $operator)"
}

internal const val SOURCE_TERMS = 5

/** Bound filter values live only in the open form and current result, outside statement history and pins. */
public class SourceFilter internal constructor(
    internal val terms: List<FilterTerm>,
    internal val matchAny: Boolean = false,
    internal val sort: String? = null,
    internal val descending: Boolean = false,
) {
    internal fun command(
        target: TableStructure,
        limit: Int,
        page: ServerPage? = null,
    ): SqlCommand {
        val dialect = target.profile.dialect
        require(dialect.isSql && limit in 1..100)
        require(terms.size <= SOURCE_TERMS && (terms.isNotEmpty() || sort != null || page != null))
        if (page != null) {
            require(target.supportsPaging && page.keys.isNotEmpty() && page.index in 0..(Int.MAX_VALUE / limit - 1))
        }

        val selected = select(target, page?.keys.orEmpty())
        val count = if (page == null) limit else limit + 1
        val offset = (page?.index ?: 0) * limit
        return SqlCommand(dialect.window(selected.sql, count, offset) + ";", selected.values)
    }

    internal fun select(
        target: TableStructure,
        keys: List<String> = emptyList(),
    ): SqlCommand {
        val dialect = target.profile.dialect
        require(dialect.isSql && terms.size <= SOURCE_TERMS)

        fun field(name: String): String {
            require(target.table.columns.count { it.name == name } == 1) { "Refresh the column list" }
            return dialect.quoteIdentifier(name)
        }

        val args = mutableMapOf<String, String>()
        val conditions =
            terms.mapIndexed { i, term ->
                val column = field(term.column)
                val operator = term.operator
                if (!operator.needsValue) return@mapIndexed "$column ${operator.label}"
                val key = "filter_${i + 1}"
                args[key] = term.value
                if (operator == Predicate.CONTAINS || operator == Predicate.PREFIX) {
                    val expression =
                        when (dialect) {
                            DatabaseDialect.POSTGRESQL -> {
                                "STRPOS($column, :$key)"
                            }

                            DatabaseDialect.SQLSERVER -> {
                                "CHARINDEX(:$key, $column)"
                            }

                            DatabaseDialect.CLICKHOUSE -> {
                                "position($column, :$key)"
                            }

                            DatabaseDialect.ORACLE,
                            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB,
                            DatabaseDialect.STARROCKS, DatabaseDialect.SQLITE,
                            -> {
                                "INSTR($column, :$key)"
                            }

                            else -> {
                                error("Expected SQL")
                            }
                        }
                    if (operator == Predicate.CONTAINS) "$expression > 0" else "$expression = 1"
                } else {
                    "$column ${operator.label} :$key"
                }
            }
        val text =
            buildString {
                append("SELECT * FROM ${target.target}")
                if (conditions.isNotEmpty()) {
                    append("\nWHERE ")
                    append(conditions.joinToString(if (matchAny) "\n   OR " else "\n  AND "))
                }
                val order =
                    buildList {
                        if (sort != null) add(field(sort) + if (descending) " DESC" else " ASC")
                        keys.filterNot { it == sort }.forEach { add("${field(it)} ASC") }
                    }
                if (order.isNotEmpty()) append("\nORDER BY ${order.joinToString()}")
            }
        return SqlCommand(text, args)
    }
}
