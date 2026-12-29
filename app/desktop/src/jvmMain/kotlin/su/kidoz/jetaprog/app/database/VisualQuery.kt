package su.kidoz.jetaprog.app.database

import su.kidoz.jetaprog.database.DatabaseTable

internal data class QueryField(
    val name: String,
    val joined: Boolean = false,
) {
    val alias: String get() = if (joined) "b" else "a"
    val label: String get() = "$alias.$name"
}

internal data class QueryJoin(
    val table: DatabaseTable,
    val left: String,
    val right: String,
    val outer: Boolean = false,
)

internal data class VisualQuery(
    val fields: List<QueryField>,
    val join: QueryJoin? = null,
    val filter: QueryField? = null,
    val predicate: Predicate = Predicate.EQUAL,
    val order: QueryField? = null,
    val descending: Boolean = false,
    val limit: Int = 100,
) {
    fun draft(target: TableStructure): String? {
        val dialect = target.profile.dialect
        if (!dialect.isSql || fields.isEmpty() || fields.distinct().size != fields.size ||
            limit !in 1..1000
        ) {
            return null
        }
        if (target.table !in target.schema.tables || (join != null && join.table !in target.schema.tables)) return null
        val used =
            fields +
                listOfNotNull(
                    filter,
                    order,
                    join?.let { QueryField(it.left) },
                    join?.let { QueryField(it.right, true) },
                )
        if (used.any { field ->
                val source = if (field.joined) join?.table else target.table
                source?.columns?.count { it.name == field.name } != 1
            }
        ) {
            return null
        }
        if (predicate == Predicate.PREFIX || predicate == Predicate.CONTAINS) return null

        fun field(f: QueryField) = "${f.alias}.${dialect.quoteIdentifier(f.name)}"
        val sql =
            buildString {
                append("SELECT ")
                append(fields.joinToString(",\n       ", transform = ::field))
                append("\nFROM ${target.target} a")
                if (join != null) {
                    val kind = if (join.outer) "LEFT" else "INNER"
                    append("\n$kind JOIN ${dialect.qualifyTableName(target.schema, join.table)} b")
                    append(" ON ${field(QueryField(join.left))} = ${field(QueryField(join.right, true))}")
                }
                if (filter != null) {
                    append("\nWHERE ${field(filter)} ${predicate.label}")
                    if (predicate.needsValue) append(" :value")
                }
                if (order != null) {
                    append("\nORDER BY ${field(order)}")
                    append(if (descending) " DESC" else " ASC")
                }
            }
        return dialect.window(sql, limit) + ";"
    }
}
