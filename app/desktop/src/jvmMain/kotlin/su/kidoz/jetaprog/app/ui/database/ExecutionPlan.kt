package su.kidoz.jetaprog.app.ui.database

import su.kidoz.jetaprog.database.DatabaseQueryResult

internal data class PlanLine(
    val label: String,
    val depth: Int,
    val cost: Double?,
    val estimate: String?,
    val raw: String,
)

private val costRange = Regex("""cost=[\d.]+\.\.([\d.]+)""")
private val rowCount = Regex("""\brows=(\d+)""")

/** Preserve a tabular explain as one operation per record, including SQLite parent ids. */
internal fun planLines(result: DatabaseQueryResult): List<PlanLine> {
    val names = result.columns.map { it.label.lowercase() }
    val parents = mutableMapOf<String?, Int>()
    val detail = names.indexOf("detail")
    val sqlite = detail >= 0 && "parent" in names && "id" in names
    return buildList {
        for (row in result.rows) {
            if (row.size > 1) {
                val raw =
                    row
                        .mapIndexedNotNull { i, value ->
                            value?.let { "${result.columns.getOrNull(i)?.label ?: i}=$it" }
                        }.joinToString("  ·  ")

                fun field(name: String) = row.getOrNull(names.indexOf(name))
                val depth = if (sqlite) parents[field("parent")] ?: 0 else 0
                if (sqlite) parents[field("id")] = depth + 1
                val label =
                    if (sqlite) {
                        row.getOrNull(detail)
                    } else {
                        listOfNotNull(
                            field("table"),
                            field("type"),
                            field("key"),
                            field("extra"),
                        ).joinToString("  ·  ").takeIf { it.isNotBlank() }
                    }
                add(PlanLine(label ?: raw, depth, null, field("rows"), raw))
            } else {
                for (text in row.firstOrNull().orEmpty().lineSequence()) {
                    if (text.isBlank()) continue
                    val clean = text.trimStart()
                    val cost =
                        costRange
                            .find(text)
                            ?.groupValues
                            ?.get(1)
                            ?.toDoubleOrNull()
                            ?.takeIf { it.isFinite() }
                    val label =
                        clean
                            .removePrefix("->")
                            .trimStart()
                            .substringBefore("(cost=")
                            .trimEnd()
                    val estimate = rowCount.find(text)?.groupValues?.get(1)
                    add(PlanLine(label.ifBlank { clean }, (text.length - clean.length) / 2, cost, estimate, text))
                }
            }
        }
    }
}

internal fun visiblePlan(
    plan: List<PlanLine>,
    folded: Set<Int>,
    query: String,
): List<Int> {
    val search = query.trim()
    var hiddenBelow = Int.MAX_VALUE
    return plan.indices.filter { i ->
        val line = plan[i]
        when {
            search.isNotEmpty() -> {
                line.raw.contains(search, true)
            }

            line.depth > hiddenBelow -> {
                false
            }

            else -> {
                hiddenBelow = if (i in folded) line.depth else Int.MAX_VALUE
                true
            }
        }
    }
}
