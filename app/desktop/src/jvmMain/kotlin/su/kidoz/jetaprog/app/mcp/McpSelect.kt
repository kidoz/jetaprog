package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.database.SqlCommand

private val comparisons =
    mapOf("where" to "=", "gt" to ">", "gte" to ">=", "lt" to "<", "lte" to "<=", "ne" to "<>", "like" to "LIKE")
private val joins = setOf("joinTable", "joinKey", "foreignKey")
internal val advancedFields =
    comparisons.keys - "where" + joins + setOf("aggregate", "metric", "offset", "joins", "exists")

internal suspend fun DatabaseRequest.generatedSelect(
    args: JsonObject,
    limit: Int,
): SqlCommand {
    val base = table(args)
    val bind = DatabaseBindings(base)
    val legacy = args.keys.any { it in joins }
    val specs =
        if (legacy) {
            require(args.keys.containsAll(joins) && "joins" !in args)
            listOf(JsonObject(args + ("table" to args.getValue("joinTable"))))
        } else {
            args["joins"]?.jsonArray.orEmpty().map { it.jsonObject }
        }
    val aliased = specs.isNotEmpty() || "exists" in args
    val tables = mutableMapOf<String, DatabaseTableRef>()

    fun column(field: String): String {
        if (!aliased) return base.column(field)
        if ('.' !in field) return "a." + base.column(field)
        val alias = field.substringBefore('.')
        return alias + "." + tables.getValue(alias).column(field.substringAfter('.'))
    }

    suspend fun resolve(spec: JsonObject): DatabaseTableRef {
        checkAccess()
        return table(JsonObject(args + ("table" to spec.getValue("table"))))
    }
    val clauses =
        specs.mapIndexed { i, spec ->
            val target = resolve(spec)
            val alias = if (legacy) "joined" else "j${i + 1}"
            val left = column(spec.text("joinKey"))
            tables[alias] = target
            " INNER JOIN ${target.name} $alias ON $left = $alias." + target.column(spec.text("foreignKey"))
        }

    val fields = args["columns"]?.jsonArray.orEmpty().map { column(it.jsonPrimitive.content) }
    val projections = fields.toMutableList()
    val aggregate = args["aggregate"]?.jsonPrimitive?.content
    if (aggregate != null) {
        require(aggregate in setOf("count", "sum", "avg", "min", "max"))
        val metric =
            if ("metric" in args) {
                column(args.text("metric"))
            } else {
                require(aggregate == "count")
                "*"
            }
        projections += "${aggregate.uppercase()}($metric) AS mcp_value"
    } else {
        require("metric" !in args)
    }
    require(projections.isNotEmpty())
    val conditions =
        comparisons.flatMap { (key, op) ->
            args.fields(key).map { (field, value) ->
                val left = column(field)
                if (value == JsonNull) {
                    require(key == "where" || key == "ne")
                    if (key == "where") "$left IS NULL" else "$left IS NOT NULL"
                } else {
                    "$left $op ${bind.bind(value)}"
                }
            }
        }
    val exists =
        args["exists"]?.jsonObject?.let { spec ->
            val target = resolve(spec)
            val key = target.column(spec.text("foreignKey"))
            val terms =
                spec.fields("where").map { (field, value) ->
                    "sub." + target.column(field) + if (value == JsonNull) " IS NULL" else " = ${bind.bind(value)}"
                }
            val link = "sub.$key = " + column(spec.text("joinKey"))
            "EXISTS (SELECT 1 FROM ${target.name} sub WHERE " + (terms + link).joinToString(" AND ") + ")"
        }
    val predicates = conditions + listOfNotNull(exists)
    val sql =
        buildString {
            append("SELECT ").append(projections.joinToString(", ")).append(" FROM ").append(base.name)
            if (aliased) append(" a")
            clauses.forEach { append(it) }
            if (predicates.isNotEmpty()) append(" WHERE ").append(predicates.joinToString(" AND "))
            if (aggregate != null && fields.isNotEmpty()) append(" GROUP BY ").append(fields.joinToString(", "))
            val sort = args.fields("sort")
            if (sort.isNotEmpty()) {
                append(" ORDER BY ")
                append(
                    sort.entries.joinToString(", ") { (field, order) ->
                        val expr = if (aggregate != null && field == "mcp_value") "mcp_value" else column(field)
                        expr + if (order.jsonPrimitive.int == 1) " ASC" else " DESC"
                    },
                )
            }
            append(" LIMIT ").append(limit)
            args["offset"]?.let { append(" OFFSET ").append(it.jsonPrimitive.int) }
        }
    return SqlCommand(sql, bind.values)
}
