package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.editor.editing.EditResult
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.IOException

internal fun Key.isClipboardKey(): Boolean = this == Key.V || this == Key.X || this == Key.C

/** Resolve the selection when the command reaches the front of the editor queue. */
@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun Clipboard.editSelection(
    key: Key,
    value: () -> TextFieldValue,
    apply: (EditResult) -> Unit,
) {
    val before = value()
    val selection = before.selection
    val replacement =
        try {
            when (key) {
                Key.V -> {
                    val source = getClipEntry()?.asAwtTransferable ?: return
                    withContext(Dispatchers.IO) {
                        source.getTransferData(DataFlavor.stringFlavor) as? String
                    }?.takeIf { it.isNotEmpty() } ?: return
                }

                Key.X, Key.C -> {
                    if (selection.collapsed) return
                    val text = before.text.substring(selection.min, selection.max)
                    setClipEntry(ClipEntry(StringSelection(text)))
                    if (key == Key.C) return
                    ""
                }

                else -> {
                    return
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            // A busy system clipboard must not turn Cut into Delete.
            return
        } catch (_: UnsupportedFlavorException) {
            return
        } catch (_: IOException) {
            return
        }
    // A pointer gesture or external edit can move the target while the clipboard is being read.
    if (value() != before) return
    val text = before.text.replaceRange(selection.min, selection.max, replacement)
    apply(EditResult(text, selection.min + replacement.length))
}
