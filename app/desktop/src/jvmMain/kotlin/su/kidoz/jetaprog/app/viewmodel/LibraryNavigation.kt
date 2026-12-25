package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.state.EditorIntent

/** Limit each open snapshot. Closing its tab releases the text. */
internal const val MAX_LIBRARY_CHARS = 4 * 1024 * 1024

internal fun EditorIntent.changesDocument(): Boolean =
    when (this) {
        is EditorIntent.NavigateTo,
        is EditorIntent.OpenFile,
        is EditorIntent.OpenVirtualDocument,
        is EditorIntent.RestoreSession,
        is EditorIntent.SwitchTab,
        is EditorIntent.CloseTab,
        is EditorIntent.CloseAllTabs,
        is EditorIntent.CloseOtherTabs,
        EditorIntent.GoToDefinition,
        -> true

        else -> false
    }

/** Shared tab management is allowed separately. All new editing commands default to disabled. */
internal fun EditorIntent.allowedInLibrary(): Boolean =
    when (this) {
        is EditorIntent.MoveCursor,
        EditorIntent.MoveUp,
        EditorIntent.MoveDown,
        EditorIntent.MoveLeft,
        EditorIntent.MoveRight,
        EditorIntent.MoveToLineStart,
        EditorIntent.MoveToLineEnd,
        EditorIntent.MoveToDocumentStart,
        EditorIntent.MoveToDocumentEnd,
        is EditorIntent.Select,
        is EditorIntent.SelectionChanged,
        EditorIntent.SelectAll,
        EditorIntent.ClearSelection,
        EditorIntent.SelectUp,
        EditorIntent.SelectDown,
        EditorIntent.SelectLeft,
        EditorIntent.SelectRight,
        EditorIntent.Copy,
        is EditorIntent.ScrollToLine,
        is EditorIntent.GoToLine,
        EditorIntent.GoToDefinition,
        is EditorIntent.Find,
        is EditorIntent.OpenFindBar,
        EditorIntent.CloseFindBar,
        is EditorIntent.UpdateFindQuery,
        is EditorIntent.ToggleFindOption,
        EditorIntent.FindNext,
        EditorIntent.FindPrevious,
        -> true

        else -> false
    }

/** Some decompilers return the start of the header instead of a type selection. */
internal fun LibraryDocument.libraryPosition(
    text: String,
    requested: TextPosition,
): TextPosition {
    if (requested != TextPosition.Zero) return requested
    val file = displayPath.substringAfterLast('/').substringBeforeLast('.')
    val declaration =
        if (languageId == "csharp") {
            val name = file.substringAfterLast('.').substringBefore('`')
            Regex("""\b(?:class|interface|struct|enum|record)\s+(${Regex.escape(name)})\b""")
        } else {
            val name = file.substringAfterLast('$')
            val modifiers = """(?:(?:public|protected|private|abstract|static|final|sealed|non-sealed|strictfp)\s+)*"""
            Regex("""^\s*$modifiers(?:class|interface|@interface|enum|record)\s+(${Regex.escape(name)})\b""")
        }
    return text
        .lineSequence()
        .mapIndexedNotNull { index, line ->
            declaration
                .find(line)
                ?.groups
                ?.get(1)
                ?.let { TextPosition(index, it.range.first) }
        }.take(2)
        .singleOrNull() ?: requested
}
