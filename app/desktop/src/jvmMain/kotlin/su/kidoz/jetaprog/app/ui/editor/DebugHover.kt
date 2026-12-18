package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.HoverState
import su.kidoz.jetaprog.editor.syntax.TokenType

private const val LOCAL_HOVER_DELAY_MS = 400L
private val nonCode =
    setOf(
        TokenType.COMMENT_LINE,
        TokenType.COMMENT_BLOCK,
        TokenType.COMMENT_DOC,
        TokenType.STRING,
        TokenType.STRING_ESCAPE,
        TokenType.CHARACTER,
    )

/** Show a local alongside language documentation without running code in the debuggee on pointer movement. */
@Composable
internal fun EditorHover(
    language: HoverState,
    target: MutableState<TextPosition?>?,
    lines: EditorLineIndex,
    syntax: EditorSyntaxTokens,
    debug: EditorDebugInfo?,
    dismiss: () -> Unit,
    anchor: (TextPosition, Boolean) -> IntOffset,
) {
    val position = target?.value
    var settled by remember(position, target) { mutableStateOf(false) }
    if (position != null) {
        LaunchedEffect(position, target) {
            delay(LOCAL_HOVER_DELAY_MS)
            settled = true
        }
    }
    val local =
        if (settled && position != null && debug != null) {
            localInspection(lines, syntax, position, debug)
        } else {
            null
        }
    val popup =
        if (local != null && position != null) {
            val docs = language.contents.takeIf { language.isVisible && language.position == position }.orEmpty()
            HoverState(isVisible = true, position = position, contents = listOf(local) + docs)
        } else {
            language
        }
    if (popup.isLoading || popup.isVisible) {
        HoverPopup(
            state = popup,
            onDismiss = {
                target?.value = null
                dismiss()
            },
            offset = anchor(popup.position, true),
        )
    }
}

internal fun localInspection(
    lines: EditorLineIndex,
    syntax: EditorSyntaxTokens,
    position: TextPosition,
    debug: EditorDebugInfo,
): MarkedString.Code? {
    val text = lines.text
    val offset = lines.offset(position)
    if (offset >= text.length || debug.executionLine == null) return null
    if (syntax.intersecting(offset..offset).any { it.type in nonCode }) return null
    var start = offset
    var end = offset
    while (start > 0 && text[start - 1].isJavaIdentifierPart()) start--
    while (end < text.length && text[end].isJavaIdentifierPart()) end++
    if (end <= offset) return null
    // A member access such as order.total must never display a same-named local total.
    var before = start - 1
    if (text.getOrNull(before) == '@') before--
    while (before >= 0 && text[before].isWhitespace()) before--
    if (text.getOrNull(before) == '.') return null
    val name = text.substring(start, end)
    val value = debug.variableValues[name] ?: return null
    val type = debug.variableTypes[name].orEmpty()
    val declaration = if (type.isEmpty()) name else "$type $name"
    return MarkedString.Code("Debugger", "$declaration = $value")
}

/** Read the explicit editor selection only when the user requests Quick Evaluate. */
internal fun EditorState.evaluationSelection(): String {
    if (!cursor.hasSelection) return ""
    val start = positionToOffset(content, cursor.selectionStart)
    val end = positionToOffset(content, cursor.selectionEnd)
    return content.substring(start, end)
}
