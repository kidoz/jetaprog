package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.database.GRID_CHANGE_LIMIT
import su.kidoz.jetaprog.app.database.GridChanges
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

private const val PASTE_LIMIT = 1024 * 1024

@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun Clipboard.gridText(): String {
    val source = getClipEntry()?.asAwtTransferable ?: error("Clipboard is empty")
    return withContext(Dispatchers.IO) {
        require(source.isDataFlavorSupported(DataFlavor.stringFlavor)) { "Copy plain text or spreadsheet cells" }
        source.getTransferData(DataFlavor.stringFlavor) as? String ?: error("No clipboard text")
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun Clipboard.writeGridCells(
    selection: SelectedCell,
    data: DatabaseQueryResult,
) {
    val text = withContext(Dispatchers.Default) { selection.copyCells(data) }
    setClipEntry(ClipEntry(StringSelection(text)))
}

internal fun SelectedCell.copyCells(data: DatabaseQueryResult): String {
    if (!multiple) return value ?: "NULL"
    var remaining = 16L * 1024 * 1024
    return rows.joinToString("\n") { r ->
        fields.joinToString("\t") { c ->
            val text = data.rows[r][c] ?: "NULL"
            remaining -= text.length + 1L
            require(remaining >= 0) { "Select fewer cells to copy" }
            if (text.any { it == '\t' || it == '\n' || it == '\r' || it == '"' }) {
                "\"" + text.replace("\"", "\"\"") + "\""
            } else {
                text
            }
        }
    }
}

/** Validate the entire rectangle against the original preview before returning a single undoable batch. */
internal fun SelectedCell.paste(
    text: String,
    view: GridProjection,
    original: DatabaseQueryResult,
    draft: GridChanges,
): GridChanges {
    require(text.length <= PASTE_LIMIT) { "Paste up to one million characters at a time" }
    val cells =
        if (text.none { it == '\t' || it == '\n' || it == '\r' }) {
            listOf(listOf(text))
        } else {
            delimitedRows(text, '\t')
        }
    val height = cells.size
    val width = cells.firstOrNull()?.size ?: 0
    require(width > 0 && cells.all { it.size == width }) { "Paste a rectangular block of cells" }
    val fill = height == 1 && width == 1
    require(!multiple || fill || (height == rows.count() && width == fields.count())) {
        "Select a matching rectangle or just its top-left cell"
    }
    val count = if (fill) rows.count() else height
    val span = if (fill) fields.count() else width
    require(rows.first + count <= view.rows.size && fields.first + span <= view.fields.size) {
        "The pasted block extends beyond visible rows or columns"
    }
    require(count <= GRID_CHANGE_LIMIT && span <= MAX_FIELDS) { "Paste up to 500 rows and 256 columns" }
    if (fill) require(text.length.toLong() * count * span <= PASTE_LIMIT) { "Select fewer cells to fill" }
    val updates = draft.updates.toMutableMap()
    repeat(count) { r ->
        val source = view.rows[rows.first + r]
        require(source !in draft.deletes) { "Undo the staged deletion before pasting into this row" }
        val values = updates[source].orEmpty().toMutableMap()
        repeat(span) { c ->
            val field = view.fields[fields.first + c]
            val before = original.rows[source][field]
            require(before?.endsWith("…") != true) { "Cannot replace a shortened value" }
            val after = if (fill) cells[0][0] else cells[r][c]
            if (after == before) values.remove(field) else values[field] = after
        }
        if (values.isEmpty()) updates.remove(source) else updates[source] = values
    }
    val result = draft.copy(updates = updates)
    require(result.size <= GRID_CHANGE_LIMIT) { "Stage at most 500 rows" }
    return result
}

@Composable
internal fun InlineGridCell(
    width: Dp,
    cell: SelectedCell,
    input: TextFieldState,
    finish: (Boolean) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(cell) { focus.requestFocus() }
    Box(
        Modifier
            .width(width)
            .height(Dimensions.databaseResultRowHeight.dp)
            .background(colors.inputBackground)
            .border(Dimensions.activeRule.dp, colors.accent)
            .padding(horizontal = Spacing.sm.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            state = input,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = TextStyle(color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont, fontSize = 12.sp),
            cursorBrush = SolidColor(colors.accent),
            modifier =
                Modifier
                    .focusRequester(focus)
                    .semantics {
                        contentDescription =
                            "Edit ${cell.columnLabel} in place"
                    }.onPreviewKeyEvent { key ->
                        if (key.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (key.key) {
                            Key.Enter, Key.NumPadEnter -> {
                                finish(true)
                            }

                            Key.Escape -> {
                                finish(false)
                            }

                            else -> {
                                return@onPreviewKeyEvent false
                            }
                        }
                        true
                    },
        )
    }
}
