# Keeping Version Control in sync with terminal Git commands

An external commit can leave every project file untouched. A push can also
leave the local branch tip unchanged. Both operations can change what the
IDE should show.

## Reproduction

Start with a temporary repository on `main` tracking a local bare remote
as `origin/main`. Stage a change and wait for it to appear in Version Control.
Run each command from a terminal and let the panel settle before continuing.
Leave the editor untouched and do not click Refresh.

| Terminal command | Expected IDE state |
| --- | --- |
| `git commit -m "Update tracked file"` | Staged list clears, new commit tops the log, branch is one ahead. |
| `git push` | Ahead count returns to zero and the `origin/main` label moves to the new commit. |
| `git switch -c feature/same-tip` | The branch indicator and current branch in the list both change. |

In a local run with Git 2.56.1, the tracked file's checksum stayed the same
across all three commands. The commit changed the index and `refs/heads/main`.
The push changed `refs/remotes/origin/main` while HEAD, the index and the
local branch tip stayed unchanged. Switching branches changed HEAD while
both branches pointed to the same commit.

Before the fix, the regression test timed out after ten seconds waiting for
the first transition. The project watcher excludes `.git` to keep tool state
out of the editor and indexer. A source edit could hide the bug by triggering
a separate refresh. The log cache also compared only the HEAD commit and
local branch tips, so it could miss changes to remote labels.

## Refresh path

[GitMetadataWatcher](../../../core/vcs/src/jvmMain/kotlin/su/kidoz/jetaprog/vcs/GitMetadataWatcher.kt)
registers before the initial status read. It monitors the worktree's HEAD,
index and configuration, plus shared configuration, packed refs and the
refs tree. This follows Git's [repository layout](https://git-scm.com/docs/gitrepository-layout)
and [linked worktree layout](https://git-scm.com/docs/git-worktree).
It ignores temporary locks and leaves objects and reflogs outside the scan.

[GitViewModel](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/GitViewModel.kt)
waits for an active IDE operation to finish, then reloads status, branches
and log decorations. Status uses `GIT_OPTIONAL_LOCKS=0` to avoid writing
the index during a [background refresh](https://git-scm.com/docs/git-status#_background_refresh).
The watcher groups events for 250 ms after the OS reports a change.
Filesystem delivery can add several seconds.

Monitoring is local. A push from another machine becomes visible once
[git fetch](https://git-scm.com/docs/git-fetch) or another command updates
the local remote-tracking refs. The watcher makes no network requests.
If the filesystem cannot supply watch events, use **Git → Refresh** to
recheck status. Reopen the project to start monitoring a newly initialized
repository.

## Automated check

The desktop tests use temporary repositories, a local bare remote and a
linked worktree. They observe the state consumed by the IDE without calling
the refresh action.

```sh
./gradlew :app:desktop:jvmTest --tests '*GitWorkflowRegressionTest*' :core:vcs:jvmTest
```
