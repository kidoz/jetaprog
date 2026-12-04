package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.app.ui.navigation.NavigationState
import su.kidoz.jetaprog.editor.navigation.UsageHighlight

/**
 * Usages of one symbol in the active document, painted the way IntelliJ IDEA marks them after
 * Highlight Usages in File. F3 / Shift+F3 move through them.
 *
 * @property filePath Path of the document the usages belong to.
 * @property ranges The usages, in document order.
 * @property currentIndex The usage stepping has reached, or -1 before the first step.
 * @property stepVersion Counts the steps taken; it changes even when a step lands on the usage
 *   that was already current, which has to be selected again.
 * @property onCleared Reports that the usages have to go: the user pressed Escape, or an edit or
 *   a file switch moved the text they point at.
 */
public data class EditorUsageHighlights(
    val filePath: String,
    val ranges: List<UsageHighlight>,
    val currentIndex: Int,
    val stepVersion: Int,
    val onCleared: () -> Unit,
)

/**
 * The editor's share of the highlighted usages, or null while none are.
 *
 * @param onCleared Reports that the editor needs the usages dropped.
 */
public fun NavigationState.toEditorUsageHighlights(onCleared: () -> Unit): EditorUsageHighlights? =
    usageHighlightsFile?.let { filePath ->
        EditorUsageHighlights(
            filePath = filePath,
            ranges = usageHighlights,
            currentIndex = currentUsageHighlightIndex,
            stepVersion = usageHighlightStepVersion,
            onCleared = onCleared,
        )
    }
