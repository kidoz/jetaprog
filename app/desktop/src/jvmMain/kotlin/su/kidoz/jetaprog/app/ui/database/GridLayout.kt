package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.database.GridChanges
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult
import java.util.UUID
import java.util.prefs.Preferences

@Serializable
internal data class GridLayout(
    val order: List<Int>,
    val hidden: Set<Int> = emptySet(),
    val frozen: Int? = null,
    val widths: Map<Int, Float> = emptyMap(),
    val sort: Int? = null,
    val descending: Boolean = false,
    val roomy: Boolean? = null,
) {
    val visible: List<Int> get() = listOfNotNull(frozen) + order.filter { it != frozen && it !in hidden }

    fun cycle(index: Int): GridLayout =
        when {
            sort != index -> copy(sort = index, descending = false)
            !descending -> copy(descending = true)
            else -> copy(sort = null, descending = false)
        }

    fun toggle(index: Int): GridLayout =
        when {
            index in hidden -> {
                copy(hidden = hidden - index)
            }

            visible.size <= 1 -> {
                this
            }

            else -> {
                copy(
                    hidden = hidden + index,
                    frozen = frozen?.takeUnless { it == index },
                    sort = sort?.takeUnless { it == index },
                )
            }
        }

    fun move(
        index: Int,
        by: Int,
    ): GridLayout {
        val next = order.toMutableList()
        val destination = order.indexOf(index) + by
        if (destination !in order.indices) return this
        next.removeAt(order.indexOf(index))
        next.add(destination, index)
        return copy(order = next)
    }

    fun resize(
        index: Int,
        width: Float,
    ): GridLayout =
        copy(
            widths =
                widths + (
                    index to
                        width.coerceIn(
                            Dimensions.databaseResultCellMinWidth.toFloat(),
                            Dimensions.databaseResultCellMaxWidth.toFloat(),
                        )
                ),
        )

    fun project(
        data: DatabaseQueryResult,
        filter: String,
        edits: GridChanges?,
    ): GridProjection {
        val fields = visible
        val natural = fields.size == data.columns.size && fields.indices.all { fields[it] == it }
        val rows =
            if (filter.isBlank()) {
                RowNumbers(data.rows.size)
            } else {
                data.rows.indices.filter { row ->
                    fields.any { field ->
                        (data.rows[row].getOrNull(field) ?: "NULL").contains(filter, true)
                    }
                }
            }
        val ordered =
            sort?.let { column ->
                if (rows.size < 2) return@let rows
                // Sort compact keys for matching rows, then restore source indices for edits and export.
                val filtered = rows.size != data.rows.size
                val values =
                    if (filtered) {
                        rows.map { row -> data.rows[row].getOrNull(column) }
                    } else {
                        data.rows.map { it.getOrNull(column) }
                    }
                val numeric =
                    data.columns[column]
                        .typeName
                        .lowercase()
                        .substringBefore('(') in numericTypes
                val numbers = if (numeric) values.map { it?.toBigDecimalOrNull() } else emptyList()
                val indices = if (filtered) RowNumbers(rows.size) else rows
                val sorted =
                    indices.sortedWith { a, b ->
                        val left = values[a]
                        val right = values[b]
                        when {
                            left == null && right == null -> {
                                0
                            }

                            left == null -> {
                                1
                            }

                            right == null -> {
                                -1
                            }

                            else -> {
                                val compare =
                                    if (numeric) {
                                        val x = numbers[a]
                                        val y = numbers[b]
                                        if (x != null && y != null) {
                                            x.compareTo(y)
                                        } else if (x == null && y == null) {
                                            left.compareTo(right)
                                        } else if (x == null) {
                                            1
                                        } else {
                                            -1
                                        }
                                    } else {
                                        left.compareTo(right)
                                    }
                                if (descending) -compare else compare
                            }
                        }
                    }
                if (filtered) sorted.map { rows[it] } else sorted
            } ?: rows
        // Keep the entire logical projection available to export, but resolve only requested cells.
        val projected =
            if (natural && filter.isBlank() && sort == null && edits?.updates.isNullOrEmpty()) {
                data
            } else {
                data.copy(
                    columns = if (natural) data.columns else fields.map { data.columns[it] },
                    rows = ProjectedRows(data.rows, ordered, fields, natural, edits?.updates.orEmpty()),
                )
            }
        return GridProjection(projected, ordered, fields)
    }
}

private class RowNumbers(
    override val size: Int,
) : AbstractList<Int>(),
    RandomAccess {
    override fun get(index: Int): Int {
        if (index !in indices) throw IndexOutOfBoundsException(index)
        return index
    }
}

private class ProjectedRows(
    private val source: List<List<String?>>,
    private val order: List<Int>,
    private val fields: List<Int>,
    private val natural: Boolean,
    private val edits: Map<Int, Map<Int, String?>>,
) : AbstractList<List<String?>>(),
    RandomAccess {
    override val size: Int get() = order.size

    override fun get(index: Int): List<String?> {
        val row = order[index]
        val data = source[row]
        val changes = edits[row].orEmpty()
        if (natural && changes.isEmpty()) return data
        return object : AbstractList<String?>(), RandomAccess {
            override val size: Int get() = fields.size

            override fun get(index: Int): String? {
                val field = fields[index]
                return if (field in changes) changes[field] else data.getOrNull(field)
            }
        }
    }
}

private val numericTypes =
    setOf(
        "int",
        "int2",
        "int4",
        "int8",
        "integer",
        "smallint",
        "bigint",
        "numeric",
        "decimal",
        "float",
        "float4",
        "float8",
        "double",
        "double precision",
        "real",
        "tinyint",
        "largeint",
    )

internal data class GridProjection(
    val result: DatabaseQueryResult,
    val rows: List<Int>,
    val fields: List<Int>,
) {
    fun page(index: Int): GridProjection {
        if (rows.size <= GRID_PAGE_SIZE) return this
        val start = index.coerceIn(0, rows.lastIndex / GRID_PAGE_SIZE) * GRID_PAGE_SIZE
        val end = minOf(rows.size, start + GRID_PAGE_SIZE)
        return copy(result = result.copy(rows = result.rows.subList(start, end)), rows = rows.subList(start, end))
    }
}

internal const val GRID_PAGE_SIZE = 500

internal fun layoutKey(
    run: SqlRun?,
    result: DatabaseQueryResult,
): String {
    val identity = listOf(run?.context?.profileId, run?.target, run?.table, result.columns).toString()
    return UUID.nameUUIDFromBytes(identity.toByteArray()).toString()
}

internal fun loadLayout(
    key: String,
    default: GridLayout,
): GridLayout =
    runCatching {
        val saved = Preferences.userNodeForPackage(GridLayout::class.java).get(key, null) ?: return default
        val layout = Json.decodeFromString<GridLayout>(saved)
        require(layout.order.sorted() == default.order && layout.visible.isNotEmpty())
        require(layout.visible.all { it in default.order } && layout.visible.distinct() == layout.visible)
        require(
            layout.widths.values.all {
                it.isFinite() && it >= Dimensions.databaseResultCellMinWidth &&
                    it <= Dimensions.databaseResultCellMaxWidth
            },
        )
        layout.copy(sort = null, descending = false)
    }.getOrDefault(default)

internal fun saveLayout(
    key: String,
    layout: GridLayout,
) {
    val preferences = Preferences.userNodeForPackage(GridLayout::class.java)
    preferences.put(key, Json.encodeToString(layout.copy(sort = null, descending = false)))
    preferences.flush()
}

@Composable
internal fun GridColumnsDialog(
    data: DatabaseQueryResult,
    layout: GridLayout,
    change: (GridLayout) -> Unit,
    save: () -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var query by remember { mutableStateOf("") }
    val shown = layout.order.size - layout.hidden.size
    val matching =
        remember(layout.order, data.columns, query) {
            layout.order.filter { index ->
                val column = data.columns[index]
                column.label.contains(query.trim(), true) || column.typeName.contains(query.trim(), true)
            }
        }
    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text("Columns · $shown of ${layout.order.size} shown", color = colors.textPrimary)
            Text("Freeze a column to keep it on the left. Drag header edges to resize.", color = colors.textSecondary)
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJTextField(
                    query,
                    { query = it },
                    Modifier.weight(1f),
                    placeholder = "Find by name or type",
                    inputModifier = Modifier.semantics { contentDescription = "Find result columns" },
                )
                IntelliJDropdown(
                    selectedItem =
                        when (layout.roomy) {
                            true -> "Roomy"
                            false -> "Compact"
                            null -> "Workspace density"
                        },
                    items = listOf("Workspace density", "Compact", "Roomy"),
                    onItemSelected = { choice ->
                        change(layout.copy(roomy = if (choice == "Workspace density") null else choice == "Roomy"))
                    },
                    accessibleLabel = "Row density",
                    modifier = Modifier.weight(1f),
                )
            }
            if (matching.isEmpty()) Text("No matching columns", color = colors.textSecondary)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(matching, key = { it }) { field ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    ) {
                        val name = data.columns[field].label
                        IntelliJCheckbox(
                            checked = field !in layout.hidden,
                            onCheckedChange = { change(layout.toggle(field)) },
                            label = name,
                            accessibleLabel = "Show $name, column ${field + 1}",
                            enabled = field in layout.hidden || shown > 1,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            data.columns[field].typeName,
                            modifier = Modifier.weight(0.5f),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val frozen = layout.frozen == field
                        IntelliJButton(
                            if (frozen) "Unfreeze" else "Freeze",
                            { change(layout.copy(frozen = if (frozen) null else field)) },
                            enabled = field !in layout.hidden,
                        )
                        IntelliJButton(
                            "Left",
                            { change(layout.move(field, -1)) },
                            enabled =
                                field != layout.order.first() && !frozen,
                        )
                        IntelliJButton(
                            "Right",
                            { change(layout.move(field, 1)) },
                            enabled =
                                field != layout.order.last() && !frozen,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton(
                    "Show all",
                    { change(layout.copy(hidden = emptySet())) },
                    enabled = layout.hidden.isNotEmpty(),
                )
                IntelliJButton("Reset", {
                    query = ""
                    change(GridLayout(data.columns.indices.toList()))
                })
                IntelliJButton("Save layout", save)
                IntelliJButton("Done", dismiss)
            }
        }
    }
}
