package su.kidoz.jetaprog.app.build

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.FeatureLifecycleManager
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.NuGetChange
import su.kidoz.jetaprog.build.dotnet.NuGetHit
import su.kidoz.jetaprog.build.dotnet.NuGetResults
import su.kidoz.jetaprog.build.dotnet.nuGetChange
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State

@Immutable
internal data class NuGetState(
    val visible: Boolean = false,
    val project: String? = null,
    val term: String = "",
    val prerelease: Boolean = false,
    val results: List<NuGetHit>? = null,
    val listingVersions: Boolean = false,
    val selected: String? = null,
    val version: String = "",
    val review: NuGetChange? = null,
    val searching: Boolean = false,
    val writing: Boolean = false,
    val message: String? = null,
    val error: String? = null,
) : State

internal sealed interface NuGetIntent : Intent {
    data class Open(
        val project: String?,
        val id: String? = null,
    ) : NuGetIntent

    data class Query(
        val term: String,
    ) : NuGetIntent

    data class Prerelease(
        val include: Boolean,
    ) : NuGetIntent

    data class Select(
        val id: String,
        val version: String?,
    ) : NuGetIntent

    data class Version(
        val value: String,
    ) : NuGetIntent

    data class Review(
        val remove: Boolean,
    ) : NuGetIntent

    data class Search(
        val exact: Boolean = false,
    ) : NuGetIntent

    data object Installed : NuGetIntent

    data object CancelReview : NuGetIntent

    data object Apply : NuGetIntent

    data object Close : NuGetIntent

    data object Sync : NuGetIntent
}

internal fun DotNetWorkspace.packageProjects(): List<String> =
    targets
        .map { it.path }
        .distinct()
        .filter { it.endsWith(".csproj", true) }
        .sorted()

internal interface NuGetSession {
    val state: StateFlow<DotNetWorkspace>

    fun dispatch(intent: DotNetIntent)

    suspend fun searchPackages(
        term: String,
        prerelease: Boolean,
        exact: Boolean,
    ): NuGetResults

    suspend fun applyPackage(
        change: NuGetChange,
        dirty: (String) -> Boolean,
    )
}

/** Keep search inputs across dialog closes. Never restore a package change or its approval. */
internal data class NuGetPreferences(
    val entry: String?,
    val project: String?,
    val term: String,
    val prerelease: Boolean,
)

internal fun nuGetFeature(
    scope: CoroutineScope,
    session: NuGetSession,
    dirty: (String) -> Boolean,
    reload: (List<String>) -> Unit,
) = FeatureLifecycleManager(
    scope = scope,
    create = { saved: NuGetPreferences? -> NuGetViewModel(session, dirty, reload, saved) },
    save = { it.preferences },
    changes = { it.state },
    busy = { it.state.value.writing || it.state.value.searching },
    visible = { it.state.value.visible },
)

internal class NuGetViewModel(
    private val session: NuGetSession,
    private val dirty: (String) -> Boolean,
    private val reload: (List<String>) -> Unit,
    saved: NuGetPreferences? = null,
) : MviViewModel<NuGetIntent, NuGetState, Effect>(NuGetState()) {
    internal var preferences = saved
        private set
    private var openedEntry: String? = null
    private var search: Job? = null
    private val workspace get() = session.state.value

    override suspend fun handleIntent(intent: NuGetIntent) {
        if (currentState.writing) return
        if (currentState.review != null &&
            intent !in listOf(NuGetIntent.CancelReview, NuGetIntent.Apply, NuGetIntent.Close)
        ) {
            return
        }
        when (intent) {
            is NuGetIntent.Open -> {
                open(intent)
            }

            is NuGetIntent.Query -> {
                updateState { copy(term = intent.term) }
            }

            is NuGetIntent.Prerelease -> {
                updateState { copy(prerelease = intent.include) }
            }

            is NuGetIntent.Search -> {
                search(intent.exact)
            }

            is NuGetIntent.Select -> {
                select(intent.id, intent.version)
            }

            is NuGetIntent.Version -> {
                updateState { copy(version = intent.value, error = null) }
            }

            is NuGetIntent.Review -> {
                review(intent.remove)
            }

            NuGetIntent.CancelReview -> {
                updateState { copy(review = null) }
            }

            NuGetIntent.Apply -> {
                currentState.review?.let(::applyChange)
            }

            NuGetIntent.Installed -> {
                search?.cancel()
                updateState {
                    copy(
                        results = null,
                        listingVersions = false,
                        searching = false,
                        selected = null,
                        message = null,
                        error = null,
                    )
                }
            }

            NuGetIntent.Close, NuGetIntent.Sync -> {
                search?.cancel()
                val closing = currentState
                if (closing.visible) {
                    preferences = NuGetPreferences(openedEntry, closing.project, closing.term, closing.prerelease)
                }
                updateState { NuGetState() }
                if (intent == NuGetIntent.Sync) session.dispatch(DotNetIntent.Sync)
            }
        }
    }

    private fun open(intent: NuGetIntent.Open) {
        search?.cancel()
        val current = workspace
        openedEntry = current.entry
        val paths = current.packageProjects()
        val saved = preferences?.takeIf { it.entry == current.entry && it.project in paths }
        val project =
            intent.project?.takeIf { it in paths } ?: saved?.project ?: current.startup?.path?.takeIf { it in paths }
                ?: paths.singleOrNull()
        val restore = saved?.takeIf { it.project == project && intent.id == null }
        updateState {
            NuGetState(
                visible = true,
                project = project,
                term = restore?.term.orEmpty(),
                prerelease = restore?.prerelease ?: false,
            )
        }
        if (intent.project == project && project != null) intent.id?.let { select(it, null) }
    }

    private fun select(
        id: String,
        version: String?,
    ) {
        val targets = workspace.targets.filter { it.path == currentState.project }
        val installed = targets.flatMap { it.packages }.firstOrNull { it.id.equals(id, true) }
        val pin =
            targets
                .firstOrNull()
                ?.nuGet
                ?.versions
                ?.get(id.lowercase())
        val proposed =
            when {
                installed != null -> version ?: installed.version
                currentState.listingVersions -> version
                else -> pin ?: version
            }
        updateState { copy(selected = installed?.id ?: id, version = proposed.orEmpty(), error = null, message = null) }
    }

    private fun search(exact: Boolean) {
        val snapshot = currentState
        val term = if (exact) snapshot.selected ?: return else snapshot.term
        search?.cancel()
        updateState {
            copy(
                searching = true,
                listingVersions = exact,
                error = null,
                message = null,
                term = term,
                results = emptyList(),
            )
        }
        search =
            viewModelScope.launch {
                try {
                    val response = session.searchPackages(term, snapshot.prerelease, exact)
                    updateState {
                        copy(
                            results = response.packages,
                            selected = null,
                            searching = false,
                            error = response.problems.joinToString("\n").ifBlank { null },
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    updateState { copy(searching = false, error = failure.message ?: "Package search failed.") }
                }
            }
    }

    private fun review(remove: Boolean) {
        val state = currentState
        if (state.searching) return
        val project = state.project ?: return
        val id = state.selected ?: return
        try {
            val change = workspace.nuGetChange(project, id, state.version.trim().takeUnless { remove })
            val unsaved = change.files.firstOrNull(dirty)
            check(unsaved == null) { "Save $unsaved before changing packages." }
            updateState { copy(review = change, error = null, message = null) }
        } catch (failure: IllegalArgumentException) {
            updateState { copy(error = failure.message) }
        } catch (failure: IllegalStateException) {
            updateState { copy(error = failure.message) }
        }
    }

    private fun applyChange(change: NuGetChange) {
        updateState { copy(writing = true) }
        viewModelScope.launch {
            try {
                session.applyPackage(change, dirty)
                reload(change.files.filterNot(dirty))
                updateState {
                    val message = "${change.id} · ${change.action} completed"
                    NuGetState(visible = true, project = project, message = message)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                updateState {
                    copy(
                        writing = false,
                        review = null,
                        error = failure.message ?: "Package change failed.",
                    )
                }
            }
        }
    }
}
