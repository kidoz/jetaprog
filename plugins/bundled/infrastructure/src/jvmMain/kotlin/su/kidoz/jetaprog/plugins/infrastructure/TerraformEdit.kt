package su.kidoz.jetaprog.plugins.infrastructure

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange

/** Some terraform-ls attribute edits replace the entire assignment, including an existing expression. */
public fun preserveTerraformValue(
    item: CompletionItem,
    line: String,
    cursor: TextPosition,
): CompletionItem {
    val range = item.range ?: return item
    if (range.start.line != cursor.line || !identifier.matches(item.label)) return item
    val match = assignment.find(line, range.start.column.coerceAtMost(line.length)) ?: return item
    if (match.range.first != range.start.column || cursor.column > match.groups[1]!!.range.last + 1) return item
    if (!item.insertText.trimStart().startsWith(item.label)) return item
    val end = TextPosition(cursor.line, match.groups[1]!!.range.last + 1)
    return item.copy(
        range = TextRange(range.start, end),
        replaceRange = null,
        insertText = item.label,
        insertTextIsSnippet = false,
    )
}

private val assignment = Regex("([\\p{L}_][\\p{L}\\p{N}_-]*)\\s*=(?!=|>)")
