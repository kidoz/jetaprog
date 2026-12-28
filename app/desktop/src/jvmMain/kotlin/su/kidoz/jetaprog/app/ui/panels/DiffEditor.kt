package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.image.isImageFile
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.editor.EditorLineIndex
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.syntax.highlighting.DarkSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.LightSyntaxTheme
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.vcs.VcsChange
import su.kidoz.jetaprog.vcs.VcsChangeType
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** A working-tree edit belongs to one repository and path, independent of the diff layout. */
public class DiffEditor internal constructor(
    private val root: Path,
    internal val relativePath: String,
    private val files: FileSystem,
    private val editor: EditorViewModel,
    private val model: VcsReviewModel,
    private val scope: CoroutineScope,
) {
    private val file = root.resolve(relativePath).normalize()
    internal var draft by mutableStateOf<DiffDraft?>(null)
        private set
    internal var busy by mutableStateOf(false)
        private set
    internal var error by mutableStateOf<String?>(null)
        private set

    private fun regularFile(): Boolean =
        file.startsWith(root) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) &&
            file.toRealPath().startsWith(root.toRealPath())

    private fun checkEditor(base: String) {
        val uri = DocumentUri.file(file.toString())
        val tab =
            editor.state.value.tabs
                .firstOrNull { it.uri == uri } ?: return
        check(
            !tab.isDirty && tab.replacementPreview == null && tab.diskChange == null &&
                !tab.isMissing && editor.openDocumentContent(file.toString()) == base,
        ) { "Save or resolve changes in the editor first." }
    }

    internal fun begin(
        review: DiffReview,
        line: Int,
        column: Int = 0,
    ) {
        if (draft != null) return
        runOperation {
            val loaded =
                withContext(Dispatchers.IO) {
                    check(regularFile()) { "Only regular files in this repository can be edited." }
                    val base = files.readText(file.toString()).getOrThrow()
                    check('\u0000' !in base) { "Binary files cannot be edited in the diff." }
                    DiffDraft(review, EditorLineIndex(base), line, column)
                }
            checkEditor(loaded.source.text)
            draft = loaded
        }
    }

    internal fun save() {
        val current = draft ?: return
        if (!current.changed) return
        runOperation {
            val edits = current.edits.toMap()
            val replacement = withContext(Dispatchers.Default) { current.source.replaceLines(edits) }
            val path = file.toString()
            editor.commitReviewedFiles(setOf(path)) {
                checkEditor(current.source.text)
                val saved = files.writeReviewedText(path, replacement, current.source.text, ::regularFile).getOrThrow()
                check(saved) { "File changed on disk. Copy your edits and cancel to reload the diff." }
            }
            draft = null
            model.refresh()
        }
    }

    internal fun cancel() {
        if (busy) return
        draft = null
        error = null
        model.refresh()
    }

    private fun runOperation(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Could not edit this file."
            } finally {
                busy = false
            }
        }
    }
}

/** Retain pending edits when switching files, but release unmodified snapshots. */
@Composable
internal fun rememberDiffEditor(
    root: String,
    model: VcsReviewModel,
    change: VcsChange?,
    files: FileSystem,
    editor: EditorViewModel,
    scope: CoroutineScope,
): DiffEditor? {
    val pending = remember(editor) { mutableMapOf<Pair<String, String>, DiffEditor>() }
    if (change == null || change.staged || change.type == VcsChangeType.DELETED || isImageFile(change.path)) return null
    val key = root to change.path
    val editing =
        remember(editor, key) {
            pending.remove(key) ?: DiffEditor(Path.of(root), change.path, files, editor, model, scope)
        }
    DisposableEffect(editing) {
        onDispose {
            if (editing.draft?.changed == true) pending[key] = editing
        }
    }
    return editing
}

internal class DiffDraft(
    original: DiffReview,
    val source: EditorLineIndex,
    initialFocus: Int,
    val initialColumn: Int,
) {
    // Give empty files a real insertion point without making alignment gaps editable.
    val review =
        if (source.text.isEmpty() && original.new.none { it.number != null }) {
            val first = DiffLine(1, '+', "", DiffKind.ADD)
            val old = original.old.ifEmpty { listOf(DiffLine(null, ' ', "", DiffKind.CONTEXT)) }
            DiffReview(old, listOf(first) + original.new.drop(1))
        } else {
            original
        }
    var focus by mutableStateOf<Int?>(initialFocus)
    val edits = mutableStateMapOf<Int, String?>()
    val changed: Boolean get() = edits.isNotEmpty()

    init {
        // A patch may have omitted any number of lines before or between its hunks.
        for (line in review.new) {
            val index = (line.number ?: continue) - 1
            check(
                index in 0 until source.lineCount &&
                    source.text.substring(source.start(index), source.end(index)) == line.text,
            ) { "File changed on disk. Refresh the diff before editing." }
        }
        check(review.new.any { it.number != null }) { "Refresh the diff before editing." }
    }
}

/** Replace only reviewed lines. A null value removes the entire line including its terminator. */
internal fun EditorLineIndex.replaceLines(edits: Map<Int, String?>): String =
    buildString {
        var offset = 0
        for ((number, value) in edits.toSortedMap()) {
            val row = number - 1
            require(row in 0 until lineCount)
            append(text, offset, start(row))
            offset = start(row + 1)
            if (value != null) {
                val ending = text.substring(end(row), offset)
                val separator = ending.ifEmpty { if (lineEnding == "CRLF") "\r\n" else "\n" }
                append(value.replace("\r\n", "\n").replace("\n", separator))
                append(ending)
            }
        }
        append(text, offset, text.length)
    }

@Composable
internal fun DiffEditActions(
    editing: DiffEditor,
    onBegin: () -> Unit,
) {
    val draft = editing.draft
    if (draft == null) {
        ToolWindowButton(Icons.Default.Edit, onBegin, "Edit working tree", enabled = !editing.busy)
    } else {
        ToolWindowButton(Icons.Default.Save, editing::save, "Save diff edits", enabled = draft.changed && !editing.busy)
        ToolWindowButton(Icons.Default.Close, editing::cancel, "Cancel diff edits", enabled = !editing.busy)
    }
}

@Composable
internal fun DiffLineField(
    editing: DiffEditor,
    line: DiffLine,
    styled: AnnotatedString,
    modifier: Modifier,
) {
    val draft = editing.draft ?: return
    val number = line.number ?: return
    val palette = LocalIntelliJColors.current
    val value = draft.edits.getOrDefault(number, line.text)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (value == null) {
            Text("Line deleted", color = palette.diffRemovedText, fontSize = 12.sp, modifier = Modifier.weight(1f))
            ToolWindowButton(
                Icons.Default.Restore,
                { draft.edits.remove(number) },
                "Restore line $number",
                enabled = !editing.busy,
            )
        } else {
            val focus = remember { FocusRequester() }
            var field by remember(draft, number) {
                val column = if (draft.focus == number) draft.initialColumn.coerceIn(0, value.length) else 0
                mutableStateOf(TextFieldValue(value, selection = TextRange(column)))
            }
            val theme = if (palette.isDark) DarkSyntaxTheme else LightSyntaxTheme
            val extension = editing.relativePath.substringAfterLast('.', "")
            @Suppress("DEPRECATION")
            BasicTextField(
                value = field,
                onValueChange = {
                    field = it
                    if (it.text == line.text) draft.edits.remove(number) else draft.edits[number] = it.text
                },
                visualTransformation =
                    remember(styled, extension, theme, draft.review) {
                        VisualTransformation { input ->
                            val highlighted =
                                if (input.text == styled.text) {
                                    styled
                                } else {
                                    highlightDiffLine(input.text, extension, theme, draft.review)
                                }
                            TransformedText(highlighted, OffsetMapping.Identity)
                        }
                    },
                readOnly = editing.busy,
                textStyle =
                    TextStyle(
                        color = palette.textPrimary,
                        fontFamily = JetaProgFonts.codeFont,
                        fontFeatureSettings = LocalTextStyle.current.fontFeatureSettings,
                        fontSize = 14.sp,
                    ),
                cursorBrush = SolidColor(palette.accent),
                modifier =
                    Modifier
                        .weight(1f)
                        .focusRequester(focus)
                        .heightIn(min = Dimensions.lineHeightCode.dp)
                        .background(if (value == line.text) Color.Transparent else palette.diffAddedBackground)
                        .padding(horizontal = Spacing.xs.dp)
                        .semantics { contentDescription = "Working tree line $number" },
            )
            if (draft.focus == number) {
                LaunchedEffect(draft) {
                    focus.requestFocus()
                    draft.focus = null
                }
            }
            ToolWindowButton(
                Icons.Default.Delete,
                { draft.edits[number] = null },
                "Delete line $number",
                enabled = !editing.busy,
            )
        }
    }
}
