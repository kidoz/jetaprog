package su.kidoz.jetaprog.app.ui.welcome

import kotlinx.coroutines.launch
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.settings.recent.RecentProjectEntry
import su.kidoz.jetaprog.settings.recent.RecentProjectsService
import kotlin.math.abs

/**
 * ViewModel for the Welcome Hub.
 *
 * Loads the recent-projects list from [recentProjectsService], filters it by the
 * search query, and translates user actions into [WelcomeEffect]s that the host
 * ([su.kidoz.jetaprog.app.ui.MainScreen]) wires to the real open/new/clone flows.
 */
public class WelcomeViewModel(
    private val recentProjectsService: RecentProjectsService,
) : MviViewModel<WelcomeIntent, WelcomeState, WelcomeEffect>(WelcomeState(loadingRecents = true)) {
    init {
        viewModelScope.launch {
            recentProjectsService.projects.collect {
                withIntentLock { updateRecents() }
            }
        }
        dispatch(WelcomeIntent.Refresh)
    }

    override suspend fun handleIntent(intent: WelcomeIntent) {
        when (intent) {
            is WelcomeIntent.Open -> {
                if (currentState.opening?.failure == null && currentState.opening != null) return
                updateState { copy(opening = ProjectOpening(intent.path)) }
                emitEffect(WelcomeEffect.OpenProject(intent.path))
            }

            is WelcomeIntent.OpeningChanged -> {
                updateState { copy(opening = intent.opening) }
            }

            is WelcomeIntent.NewProject -> {
                emitEffect(WelcomeEffect.ShowNewProject)
            }

            is WelcomeIntent.OpenProject -> {
                emitEffect(WelcomeEffect.BrowseToOpen)
            }

            WelcomeIntent.Remote -> {
                emitEffect(WelcomeEffect.ShowRemote)
            }

            is WelcomeIntent.Clone -> {
                emitEffect(WelcomeEffect.StartClone)
            }

            is WelcomeIntent.Search -> {
                updateState { copy(query = intent.query) }
            }

            WelcomeIntent.CheckFolders -> {
                recentProjectsService.load()
                updateRecents()
            }

            is WelcomeIntent.SetPinned -> {
                recentProjectsService.setPinned(intent.path, intent.pinned)
                updateRecents()
            }

            is WelcomeIntent.Remove -> {
                recentProjectsService.remove(intent.path)
                updateRecents()
            }

            is WelcomeIntent.OpenInNewWindow -> {
                emitEffect(WelcomeEffect.OpenInNewWindow(intent.path))
            }

            is WelcomeIntent.Refresh -> {
                recentProjectsService.load()
                updateRecents()
                updateState { copy(loadingRecents = false, query = "") }
            }
        }
    }

    private fun updateRecents() {
        val recents = recentProjectsService.projects.value.toRecentProjects()
        updateState { copy(recents = recents, query = if (recents.isEmpty()) "" else query) }
    }

    private fun List<RecentProjectEntry>.toRecentProjects(): List<RecentProject> =
        map {
            RecentProject(
                name = it.name,
                path = it.path,
                lastOpenedEpochMillis = it.lastOpenedEpochMillis,
                accentIndex = accentIndexFor(it.path),
                pinned = it.pinned,
                available = it.available,
            )
        }

    private companion object {
        /** Number of colors in the welcome-tile accent palette (see `WelcomeScreen`). */
        private const val TILE_ACCENT_COUNT = 7

        /** Deterministically picks a tile accent index from a project path. */
        private fun accentIndexFor(path: String): Int = abs(path.hashCode() % TILE_ACCENT_COUNT)
    }
}
