package su.kidoz.jetaprog.app.library

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import java.util.UUID

@Immutable
internal data class LibraryState(
    val items: List<LibraryItem> = emptyList(),
    val active: LibraryItem? = null,
    val deleted: LibraryItem? = null,
    val error: String? = null,
    val notice: String? = null,
    val query: String = "",
    val kind: LibraryKind? = null,
    val language: String? = null,
    val capture: Capture? = null,
    val editorKey: Long = 0,
) : State {
    val saved: LibraryItem? get() = items.firstOrNull { it.id == active?.id }
    val dirty: Boolean get() = active != saved

    fun results(): List<LibraryItem> =
        (listOfNotNull(active) + items.filterNot { it.id == active?.id })
            .filter { item ->
                (kind == null || item.kind == kind) &&
                    (
                        language == null || item.language == language ||
                            (kind == LibraryKind.SNIPPET && item.language == "plaintext")
                    ) &&
                    (item.name.contains(query, ignoreCase = true) || item.body.contains(query, ignoreCase = true))
            }.sortedWith(
                compareBy<LibraryItem> { it.scope }.thenByDescending { it.pinned }.thenByDescending { it.modified },
            )
}

@Immutable
internal data class Capture(
    val body: String,
    val language: String,
    val source: String?,
    val line: Int,
)

internal sealed interface LibraryIntent : Intent {
    data object Refresh : LibraryIntent

    data object Dismiss : LibraryIntent

    data object Save : LibraryIntent

    data object UndoDelete : LibraryIntent

    data class Pick(
        val id: String,
    ) : LibraryIntent

    data class Create(
        val kind: LibraryKind,
        val scope: LibraryScope = LibraryScope.PROJECT,
    ) : LibraryIntent

    data class FromSelection(
        val selection: Capture?,
    ) : LibraryIntent

    data class Edit(
        val id: String,
        val change: (LibraryItem) -> LibraryItem,
    ) : LibraryIntent

    data class Move(
        val id: String,
    ) : LibraryIntent

    data class Delete(
        val id: String,
    ) : LibraryIntent

    data class Export(
        val id: String,
        val path: String,
    ) : LibraryIntent

    data class Search(
        val text: String,
    ) : LibraryIntent

    data class Filter(
        val kind: LibraryKind?,
        val language: String? = null,
    ) : LibraryIntent
}

/** One draft per window. Persist before changing selection and when the session closes. */
internal class LibraryViewModel(
    private val store: LibraryStore,
) : MviViewModel<LibraryIntent, LibraryState, Effect>(LibraryState()) {
    private var timer: Job? = null

    init {
        viewModelScope.launch {
            LibraryStore.changes.collect { perform(LibraryIntent.Refresh) }
        }
    }

    override suspend fun handleIntent(intent: LibraryIntent) {
        try {
            when (intent) {
                LibraryIntent.Refresh -> {
                    refresh()
                }

                LibraryIntent.Dismiss -> {
                    updateState { copy(error = null, notice = null, deleted = null) }
                }

                LibraryIntent.Save -> {
                    save()
                }

                LibraryIntent.UndoDelete -> {
                    val deleted = currentState.deleted ?: return
                    save()
                    updateState { copy(deleted = null) }
                    select(deleted)
                    save()
                }

                is LibraryIntent.Pick -> {
                    if (currentState.active?.id == intent.id) return
                    save()
                    currentState.items.find { it.id == intent.id }?.let { select(it) }
                }

                is LibraryIntent.Create -> {
                    save()
                    create(intent)
                }

                is LibraryIntent.FromSelection -> {
                    updateState { copy(capture = intent.selection) }
                }

                is LibraryIntent.Edit -> {
                    val item = active(intent.id) ?: return
                    val next = intent.change(item).copy(modified = System.currentTimeMillis())
                    updateState { copy(active = next, notice = null) }
                    scheduleSave()
                }

                is LibraryIntent.Move -> {
                    save()
                    val item = active(intent.id) ?: return
                    val scope = if (item.scope == LibraryScope.GLOBAL) LibraryScope.PROJECT else LibraryScope.GLOBAL
                    replace(item, item.copy(scope = scope, source = null, line = 1))
                }

                is LibraryIntent.Delete -> {
                    save()
                    val item = active(intent.id) ?: return
                    replace(item, null)
                    updateState { copy(deleted = item) }
                }

                is LibraryIntent.Export -> {
                    val item = active(intent.id) ?: return
                    store.export(intent.path, item.body)
                    updateState { copy(notice = "Exported ${intent.path}", error = null) }
                }

                is LibraryIntent.Search -> {
                    updateState { copy(query = intent.text) }
                }

                is LibraryIntent.Filter -> {
                    save()
                    select(null)
                    updateState {
                        copy(kind = intent.kind, language = intent.language, query = "", capture = null)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            updateState { copy(error = failure.message ?: "Could not update library") }
        }
    }

    fun resolveSource(relative: String): String? =
        runCatching { store.sourcePath(relative) }.getOrElse {
            updateState { copy(error = "Cannot open the source outside this project") }
            null
        }

    private fun active(id: String): LibraryItem? = currentState.active?.takeIf { it.id == id }

    private fun create(intent: LibraryIntent.Create) {
        val capture = currentState.capture
        val note = intent.kind == LibraryKind.NOTE
        val item =
            LibraryItem(
                kind = intent.kind,
                scope = intent.scope,
                id = UUID.randomUUID().toString(),
                modified = System.currentTimeMillis(),
                body = capture?.body.orEmpty(),
                language = if (note) "markdown" else capture?.language ?: currentState.language ?: "plaintext",
                source = capture?.source?.takeIf { note && intent.scope == LibraryScope.PROJECT },
                line = if (note && intent.scope == LibraryScope.PROJECT) capture?.line ?: 1 else 1,
            )
        updateState { copy(query = "", kind = null, language = null, capture = null) }
        select(item)
        scheduleSave()
    }

    private fun select(item: LibraryItem?) {
        updateState { copy(active = item, editorKey = editorKey + 1, notice = null, error = null) }
    }

    private fun scheduleSave() {
        timer?.cancel()
        timer =
            viewModelScope.launch {
                delay(300)
                dispatch(LibraryIntent.Save)
            }
    }

    private suspend fun refresh() {
        var unreadable = 0
        val incoming = store.load { unreadable++ }
        val previous = currentState.active
        if (currentState.dirty) {
            // Preserve the original comparison version until the pending edit reaches disk.
            updateState { copy(items = incoming.filterNot { it.id == previous?.id } + listOfNotNull(saved)) }
        } else {
            val next = incoming.find { it.id == previous?.id }
            updateState {
                copy(
                    items = incoming,
                    editorKey = if (previous == next) editorKey else editorKey + 1,
                    active = next,
                )
            }
        }
        if (unreadable > 0) {
            updateState { copy(error = "Could not read $unreadable library file(s). Originals were left in place.") }
        }
    }

    private suspend fun save() {
        val item = currentState.active ?: return
        if (!currentState.dirty) return
        if (store.change(currentState.saved, item)) {
            updateState { copy(items = items.filterNot { it.id == item.id } + item, error = null) }
        } else {
            val recovered =
                item.copy(
                    id = UUID.randomUUID().toString(),
                    scope = LibraryScope.PROJECT,
                    title = "${item.name} (recovered)",
                )
            check(store.change(null, recovered)) { "Could not save a recovery copy" }
            updateState {
                copy(
                    items = items.filterNot { it.id == item.id } + recovered,
                    active = recovered,
                    notice = "Another window changed this item. Your copy is in This Project.",
                    error = null,
                )
            }
            refresh()
        }
    }

    private suspend fun replace(
        item: LibraryItem,
        replacement: LibraryItem?,
    ) {
        if (!store.change(item, replacement)) {
            refresh()
            error("This item changed in another window. Review it and try again.")
        }
        updateState {
            copy(
                items = items.filterNot { it.id == item.id } + listOfNotNull(replacement),
                active = replacement,
                error = null,
                notice = null,
            )
        }
    }
}
