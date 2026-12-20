# One Version Control workspace with system-specific actions

JetaProg initializes **Git** and **Mercurial** repositories. Git supports
review and changes. Mercurial supports read-only local review after setup. GitHub and GitLab are hosting services. Repositories
hosted there use the Git controls.

## Decision

Keep one place to inspect changes, compare files and browse history. Choose
the provider for the focused repository root. Let that provider supply the
revision labels, history relationships and actions the user can actually run.
A separate workspace per system would duplicate file navigation, diff review,
filtering, keyboard focus and layout preferences.

Git and Mercurial have adapters. Subversion and Perforce are candidates for future work.

| System | Shared presentation | Controls belonging to the provider |
| --- | --- | --- |
| [Git](https://git-scm.com/docs/git-log) | File changes, diffs, parent graph, hash and refs | Index, amend, checkout, merge, rebase, push and pull |
| [Mercurial](https://mercurial-scm.org/help/topics/glossary) | Changeset graph, metadata and diffs | Distinguish bookmarks, named branches and multiple heads |
| [Subversion](https://svnbook.red-bean.com/en/1.6/svn-book.pdf#page=119) | Revision list, changed paths and diffs | Use repository revisions and directory copies for branches, with Update and Switch |
| [Perforce P4](https://help.perforce.com/helix-core/quickstart/current/Content/quickstart/admin-populate-stream.html) | Changed files, history and diffs | Group by pending changelist, expose checkout and submit |

## Implementation

- `ProjectSession` owns a `VcsWorkspace`. Opening Version Control checks the
  project and its nearest enclosing repository, searches up to four levels
  below the project and checks ancestors of the active file inside the
  project. The directory walk skips symlinks, hidden folders and common
  build and dependency directories. Opening a file can reveal a deeper root.
- A selector appears when several roots exist. The workspace creates models
  on first use and retains them by path and system until project disposal.
  The focused file determines the initial selection. An explicit file diff
  takes precedence. Project tree decorations and agent operations still use
  the primary Git model.
- `RepositorySetupViewModel` opens the same setup dialog from the VCS menu,
  the empty view and project directories. `RepositoryInitializer` validates
  the target and invokes the chosen CLI. A successful initialization selects
  that root and restarts the Git metadata watcher for an open project.
- `VcsReview` and `VcsReviewModel` expose changes, scoped and paged revisions,
  file lists and diffs. The graph takes ordered parent IDs. The inspector
  uses the selected provider. Working and historical diff viewports include
  the root in their identity.
- The Git controls use `GitViewModel`. Merge, rebase and recovery dialogs
  identify the repository. Interactive plans validate both tips, the full
  commit list and the permitted actions before invoking Git. Text conflict
  snapshots include the unmerged index entries and working file.
- `MercurialService` uses local `hg` commands. It resolves a head or bookmark
  to a node ID and queries its ancestry. It has no index or write controls.
  A manual refresh reads status, scopes and history again.

This follows the distinction between
[integration and directory mapping in IntelliJ IDEA](https://www.jetbrains.com/help/idea/enabling-version-control.html).
A future Subversion adapter would need a revision list and copy history.
A Perforce adapter would need changelist grouping. Add either when there is
project demand and a test repository for its native workflow.

## Git interaction and checks

The [IntelliJ IDEA log](https://www.jetbrains.com/help/idea/log-tab.html)
separates branch scope, commits and the selected revision. JetaProg uses the
same division with its existing inspector and diff preview. Branch selection
changes the history query. Checkout remains a separate toolbar action.
[Git's ordered parent hashes](https://git-scm.com/docs/pretty-formats) drive
the graph. A filter omits edges whose endpoints are missing. Graph colors
distinguish lanes, not permanent branch ownership.

The [merge and rebase workflow](https://www.jetbrains.com/help/idea/apply-changes-from-one-branch-to-another.html)
informs the direction labels and recovery controls. Check the implementation
with `GitHistoryIntegrationTest` for real repository operations,
`GitWorkflowRegressionTest` for state refresh, and `GitHistoryUiTest` for graph
edges, filters, confirmation, compact layout and both themes.
`VcsWorkspaceUiTest` covers repository selection, Mercurial presentation and
Git integration editors. `MercurialServiceTest` requires `hg` on the test
process path and uses a temporary repository. See the
[history and integration guide](../../how-to/git-history.md) for user steps and limits.
