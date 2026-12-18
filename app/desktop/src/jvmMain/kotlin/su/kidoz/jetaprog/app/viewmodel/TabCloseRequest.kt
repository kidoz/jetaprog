package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorTab

/** A bulk close is valid only for the original group. Tab reordering does not change membership. */
internal class TabCloseRequest(
    val targets: Set<DocumentUri>,
    val keep: DocumentUri? = null,
    val single: Boolean = false,
) {
    fun includes(tab: EditorTab): Boolean = tab.uri in targets

    fun matches(tabs: List<EditorTab>): Boolean =
        if (single) {
            tabs.any(::includes)
        } else {
            tabs.size == targets.size + (if (keep == null) 0 else 1) &&
                tabs.all { it.uri == keep || includes(it) }
        }

    fun recovered(
        original: DocumentUri,
        saved: DocumentUri,
    ): TabCloseRequest = TabCloseRequest(targets - original + saved, keep, single)
}
