package su.kidoz.jetaprog.app.ui.welcome

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.State

/**
 * A recent project as presented on the Welcome Hub.
 *
 * @property name Display name (project directory name).
 * @property path Absolute path of the project root.
 * @property lastOpenedEpochMillis Last-opened wall-clock time in epoch milliseconds.
 * @property pinned Whether the project is kept at the top of the list.
 * @property available Whether the directory was accessible at last check.
 * @property accentIndex Index into the welcome-tile accent palette, derived
 *   deterministically from [path]; resolved to a color by the UI layer.
 */
@Immutable
public data class RecentProject(
    val name: String,
    val path: String,
    val lastOpenedEpochMillis: Long,
    val accentIndex: Int,
    val pinned: Boolean = false,
    val available: Boolean = true,
)

/** The operation currently holding up the editor handoff. */
public enum class ProjectOpeningStage {
    /** Check the requested directory before replacing a session. */
    CHECKING_FOLDER,

    /** Load settings and construct project services. */
    PREPARING_PROJECT,

    /** Recover saved checkouts and conversations. */
    RESTORING_SESSIONS,

    /** Detect workspace features and activate bundled plugins. */
    LOADING_PLUGINS,

    /** Reopen the previous layout, tabs and cursor positions. */
    RESTORING_WORKSPACE,

    /** Finish connecting the project services before publishing the session. */
    FINISHING,
}

/** A project being opened, or a failed attempt that can be retried. */
@Immutable
public data class ProjectOpening(
    val path: String,
    val failure: String? = null,
    val stage: ProjectOpeningStage = ProjectOpeningStage.CHECKING_FOLDER,
)

/**
 * State for the Welcome Hub.
 *
 * @property query Current search query filtering the recent list.
 * @property recents Pinned projects followed by recent history, newest first in each group.
 * @property loadingRecents True while the initial list is being read.
 * @property opening Current opening attempt or failure awaiting recovery.
 */
@Immutable
public data class WelcomeState(
    val query: String = "",
    val recents: List<RecentProject> = emptyList(),
    val loadingRecents: Boolean = false,
    val opening: ProjectOpening? = null,
) : State {
    /** [recents] filtered by [query] against project name and path. */
    val filtered: List<RecentProject>
        get() =
            if (query.isBlank()) {
                recents
            } else {
                recents.filter {
                    it.name.contains(query.trim(), ignoreCase = true) ||
                        it.path.contains(query.trim(), ignoreCase = true)
                }
            }
}

/** User intents for the Welcome Hub. */
public sealed interface WelcomeIntent : Intent {
    /** Open the project at [path] (recent-row click). */
    public data class Open(
        val path: String,
    ) : WelcomeIntent

    /** Reflect a host transition, or clear a failed attempt. */
    public data class OpeningChanged(
        val opening: ProjectOpening?,
    ) : WelcomeIntent

    /** Start the New Project wizard. */
    public data object NewProject : WelcomeIntent

    /** Open an existing project via the directory picker. */
    public data object OpenProject : WelcomeIntent

    /** Clone a remote repository. */
    public data object Clone : WelcomeIntent

    /** Compare a remote folder over SSH. */
    public data object Remote : WelcomeIntent

    /** Update the search query. */
    public data class Search(
        val query: String,
    ) : WelcomeIntent

    /** Recheck folders without resetting the Welcome search query. */
    public data object CheckFolders : WelcomeIntent

    /** Keep a project at the top of the history or return it to recency order. */
    public data class SetPinned(
        val path: String,
        val pinned: Boolean,
    ) : WelcomeIntent

    /** Remove the project at [path] from the recent list. */
    public data class Remove(
        val path: String,
    ) : WelcomeIntent

    /** Open the project at [path] in a new window (recent-row context menu). */
    public data class OpenInNewWindow(
        val path: String,
    ) : WelcomeIntent

    /** Reload the recent list from persistent storage. */
    public data object Refresh : WelcomeIntent
}

/** One-time side effects emitted by the Welcome Hub. */
public sealed interface WelcomeEffect : Effect {
    /** Request the host to open the project at [path]. */
    public data class OpenProject(
        val path: String,
    ) : WelcomeEffect

    /** Request the host to show the New Project wizard. */
    public data object ShowNewProject : WelcomeEffect

    /** Request the host to show the open-project directory picker. */
    public data object BrowseToOpen : WelcomeEffect

    /** Request the host to start a clone-repository flow. */
    public data object StartClone : WelcomeEffect

    /** Show the SSH workspace picker. */
    public data object ShowRemote : WelcomeEffect

    /** Request the host to open the project at [path] in a new window. */
    public data class OpenInNewWindow(
        val path: String,
    ) : WelcomeEffect
}
