# Open a remote workspace over SSH

Use **Remote Workspaces** to work on text files from an SSH host. JetaProg
opens a local working copy. Editing, search, the regular Run action and
**Local agent** use the local project. Choose **Run over SSH…** for a remote
terminal task or **View → Agent → SSH agent** for a remote conversation.

## Connect

1. Configure the local OpenSSH client for a trusted host. Verify its host key
   and make sure you can connect with a key or agent without a prompt. The
   remote host needs a POSIX shell and Python 3. JetaProg runs a short Python
   helper for each transfer. No service is installed.
2. Choose **Remote Workspaces** on first launch, **SSH…** beside recent
   projects, or **File → Remote Workspaces…** in an open project.
3. Enter an SSH alias, hostname or `user@host` and an absolute folder such as
   `/srv/shop`. Leave the port blank to use your OpenSSH configuration.
4. Choose **Browse files…** to [pick files by folder](#browse-remote-files),
   [search the host](#search-remote-files),
   [manage files and folders](#manage-remote-files-and-folders) or
   [edit a file on the host](#edit-a-remote-file).
   For a full comparison, choose **Connect and compare**. This reads eligible
   remote text into memory and compares it with saved local files. Review the
   paths and skipped count.
5. After a full comparison, select the files to keep locally, then choose
   **Download … and open**.
   JetaProg saves only the checked incoming files, then
   opens the copy as a project. Review the project before granting trust.

## Browse remote files

Choose **Browse files…** in **Remote Workspaces** or select a saved folder
in **Remote Dashboard** and choose **Browse files…**. You can pick files
even when the full remote tree exceeds the sync limits.

1. Open a folder to list its contents. Folders appear first, with up to 200
   entries per page. Use **Up**, **Root** or **Refresh** to navigate. Listing
   reads names and metadata for the current folder only.
2. Click a filename for a read-only preview. JetaProg fetches that file and
   displays up to 65,536 characters. A download includes the whole file.
   Binary files can appear in the list because JetaProg checks the contents
   only when you preview a file or review a selection.
3. Check **Include in download** and choose **Back to folder**, or check
   files directly in the list. Selections persist across folders and pages.
   **Clear selection** resets the entire selection.
4. Choose **Review downloads…** to fetch the selected files and check them
   against the local copy. Only new files and incoming changes count toward
   **Download**. JetaProg skips local changes, conflicts and unsaved edits.
   If a file changed since its preview, preview it again before downloading.
   If a file is missing or unsupported, choose **Remove** and **Check again**.
5. Check the count on **Download** and click it to save those files locally.
   Choose **Open local copy** to open the project. Review the project before
   granting trust.

The [file exclusions and size limits](#scope-and-storage) apply to the
selection and the resulting local copy. If a download stops, use
[Pending sync](#recover-pending-work) to retry just the selected paths.

## Review remote Git changes

Use this view when the SSH workspace is the top-level folder of a trusted
Git working tree. Git must be available on the host. Repository settings
can run filters on the host, so review the repository before using Git.

1. Choose **Browse files… → Git… → Read Git status**. The header shows the
   branch and abbreviated commit, a detached HEAD or a branch with no
   commits yet. Status covers the remote repository, even when you open
   Git while browsing a subfolder.
2. Choose **Diff** under **Changes** to compare the index with the working
   file. Choose **Stage file** to stage the reviewed file or deletion.
3. Choose **Diff** under **Staged** to compare HEAD with the index.
   **Unstage file** restores that index entry from HEAD. A newly added
   file remains on disk as untracked. Neither action modifies working
   files, commits changes or updates your local copy.
4. **Back to folder** shows a snapshot of the branch and file statuses.
   Choose **Git… → Refresh Git status** to update it. Folder monitoring
   does not run Git.

**Partial** means the path has both staged and unstaged changes. Review
both diffs before acting. Staging and unstaging apply to the entire file,
so edits that exist only in the index can be lost. If the reviewed state
changes or the SSH connection drops, refresh status and review again.
JetaProg does not replay an interrupted index operation.

Status shows up to 200 changed paths and omits submodules, ignored files
and [excluded paths](#scope-and-storage). Renames appear as separate
deletions and additions. Diffs support regular UTF-8 files up to 1 MiB
per side. [Resolve text conflicts](#resolve-remote-git-conflicts) in the IDE.
Use Git on the host for binary files, links, custom filters and staging
that would transform the reviewed text.

## Resolve remote Git conflicts

Open **Remote Workspaces → Browse files… → Git… → Read Git status** in a
trusted working tree on the SSH host. If status is already open, choose
**Refresh Git status**. The **Conflicts** group appears first. Choose
**Resolve…** beside a file to load its working text and unmerged Git
index entries. Opening the resolver leaves the host unchanged.

1. Choose **Compare versions** to see the full current file, common base
   and incoming file. Add/add conflicts have no base. During a rebase,
   the left side is the branch being rebased onto and the right side is
   the commit being replayed. **Back to result** returns to the draft.
2. Use **Previous** and **Next** to select a conflict. **Take left**,
   **Take right** or **Take both** replaces only that block. Taking both
   keeps the left text first. **Undo choice** reverses the last selection
   until you edit the result. Edits outside the block stay in place.
3. Choose **Edit result** to edit the entire working text. After the last
   block, the editor opens automatically. Remove all conflict markers,
   including any incomplete ones. **Show conflicts** returns to the
   remaining blocks. Leaving with edits prompts you to discard them.
4. Choose **Review resolution…**, check the complete file, then choose
   **Save and stage**. An empty result empties the file. The host checks
   the branch, file version and index stages again. A successful save
   updates just this file and its index entry, clears stale download
   selections and refreshes the remote root and Git status.

Repeat for remaining files. Saving a resolution leaves the operation
paused and your local workspace copy unchanged. Open
[Merge / rebase…](#merge-and-rebase-remote-git-branches) or
[resume a cherry-pick or revert](#cherry-pick-or-revert-a-remote-commit) to continue.
If the result is uncertain, copy the read-only
draft before closing and check the working file and Git status. A failed
or interrupted write is never replayed automatically.

Use the resolver for regular UTF-8 files up to 1 MiB per version with both
sides present and matching executable modes. Resolve delete/modify cases,
links, binary files, custom markers, filters and encoding conversions
directly on the host.

## Commit staged remote changes

Open **Remote Workspaces → Browse files… → Git… → Commit…** in a trusted
working tree. This creates a commit on the SSH host, including the first
commit on a local branch. It leaves your local workspace copy alone.

1. Check the branch, author and committer. Git on the host needs a configured
   name and email for each identity. If either is missing, set `user.name`
   and `user.email` on the host and reopen **Commit…**.
2. Check the complete staged list. **Diff** compares HEAD with the staged
   version. **Back to commit** keeps the message. To change the list, use
   **Back to Git** and [review remote Git changes](#review-remote-git-changes).
3. Enter a subject on the first line and an optional description. The
   message limit is 8 KiB in UTF-8. Choose **Create commit** to commit
   the reviewed index. Unstaged edits stay on the host. Git runs configured
   hooks and signing, which must work without interactive prompts.
4. Choose **View commit** to inspect the new revision and its files.
   To publish it separately, [sync the branch](#sync-a-remote-git-branch).

JetaProg blocks a commit if the staged list exceeds 200 paths or includes
conflicts, links, submodules or [excluded paths](#scope-and-storage).
Text diffs support UTF-8 files up to 1 MiB per side. Inspect binary or
larger files on the host before committing. Finish merges, rebases and
cherry-picks on the host first.

The host checks the branch, HEAD, identities and staged contents again
before committing. A hook can change or reject the commit. If the result
is uncertain or SSH disconnects, check **History…** before retrying.
JetaProg keeps the draft in the Git view and requires a fresh review.
It never retries a commit automatically.

## Manage remote Git stashes

Open **Remote Workspaces → Browse files… → Git… → Stashes…** in a trusted
Git working tree on the SSH host. Linked worktrees share the stash list.
The branch and commit at the top identify the current destination.
**Refresh** reads the latest list.

1. Choose **New stash…** to review tracked changes. **Staged** compares
   the current commit with the index. **Unstaged** compares the index
   with the working files. The same file can appear in both groups.
   Choose **Diff** to inspect either change.
2. Enter an optional one-line message of up to 128 characters and choose
   **Create stash**. Git saves the tracked changes and returns those files
   to the current commit. Untracked files stay in place.
3. Choose **Inspect** beside a stash to see its message, position, short
   ID and saved changes. Stashes created outside JetaProg can also
   contain an **Untracked** group.
4. Review the selected stash and choose an action. **Apply…** restores
   files and staging while keeping the stash. **Pop…** restores them and
   drops the stash only after Git reports success. **Drop…** removes the
   selected entry without applying it. Confirm the action or use **Back
   to review** to cancel. JetaProg cannot undo a drop.

Commit or stash any tracked edits before applying or popping. Move
untracked or ignored files that would conflict with restored paths.
Avoid simultaneous Git writes on the host. JetaProg checks the branch,
commit and stash list again before writing. If a pop conflicts, the stash
remains available and Git may leave partial changes. [Resolve text conflicts](#resolve-remote-git-conflicts)
before continuing. After a disconnect, cancellation or unexpected result, check
both **Stashes…** and **Read Git status** before retrying. JetaProg never
replays an interrupted operation.

Creating, applying or popping clears stale download selections and reloads
the remote root on success. Your local workspace copy stays unchanged.
The list supports up to 2,000 entries. Review supports up to 200 changes
across groups. Use Git on the host for excluded paths, links, submodules,
custom filters, encoding conversions and larger reviews. Diffs and unstaged
working file previews require UTF-8 text up to 1 MiB per side.

## Manage remote Git branches

Open a trusted Git working tree in **Remote Workspaces** and choose
**Browse files… → Git… → Branches…**. Branches here belong to the SSH host.
The list shows the current checkout, local branches and remote-tracking
branches. Type part of a name or upstream to filter it. **Refresh** rereads
the host's refs. Ahead and behind counts reflect the last fetch on the host.
A **gone** upstream means Git no longer finds its tracking ref.

- **New branch…** creates a local branch on the host at the current commit.
  Enter a name and choose **Create branch**. Uncommitted edits stay in
  the current working tree and are not saved to the new branch.
- **Track…** starts a local branch at a cached remote-tracking ref and
  sets its upstream. You can change the proposed local name.
- **Switch…** shows the current and destination commits. Choose **Switch
  on host** to update the checkout, or **Back to branches** to cancel.
  After switching, the explorer reloads the repository root. Your local
  copy stays unchanged. Review transfers again before syncing.

Switching requires a clean working tree, including staged, untracked and
[excluded files](#scope-and-storage). Git also protects ignored files that
would be overwritten. Branches marked **In use** belong to another worktree.
Resolve conflicts, finish other Git operations and handle hidden index
entries on the host. For a detached commit outside all local branches,
create a branch to keep it before switching. Make an initial commit on
the host before creating or switching branches in a new repository.

To avoid stale transfers, a switch attempt clears download selections and
the previous comparison. If a branch changes or SSH disconnects, reopen
**Branches…** to check the actual checkout before trying again. JetaProg
does not replay the operation. Branch controls do not fetch, push, force a
checkout or automatically stash changes. The branch metadata limit is 2 MiB.

## Manage remote Git worktrees

In a trusted repository, open **Browse files… → Git… → Worktrees…**.
Each worktree has its own files, index and checkout. Branches, objects
and stashes are shared. Checkouts still use the same host account.

1. Choose **New worktree…**. Enter a single unused folder name, for
   example `shop-cart`. JetaProg places it beside the main worktree,
   even when you start from a linked checkout.
2. Enter a new branch name such as `agent/cart`, or the exact name of an
   existing local branch that is free. Choose **Review worktree…**.
   Check the full destination, branch and starting commit. A new branch
   starts at the current commit. An existing branch keeps its own tip.
3. Choose **Create on host**. Git can run checkout hooks. Uncommitted
   edits stay in the original checkout. Choose **Switch** to browse the
   new folder. This changes the SSH folder in the dialog and clears old
   download selections. It leaves existing projects and agents running
   in their original folders.
4. To work with an agent, choose **Back to workspace → Connect and compare**,
   then **Download … and open**. Use separate project windows for parallel
   tasks. Start an [SSH agent](#chat-with-an-agent-over-ssh) or
   [run a CLI agent](#run-on-the-host) in each opened copy. Each folder
   has a separate local copy and agent session.

**Refresh** checks registered paths, branches, commit IDs, changes and
locks. Enable **Monitor** for checks every 15 seconds while the list is
visible. The count follows Git status, which may group untracked files
by directory. Ignored files have a separate indicator. Monitoring pauses
during setup and review and stops when you leave the list.

To remove a checkout, stop agents and terminals using it, finish pending
syncs and close its local project. From another checkout, choose **Remove…**,
check the path and branch, then choose **Remove on host**. Git removes the
linked folder and keeps the branch. Local copies stay on disk. JetaProg
cannot detect every process using a folder outside the IDE.

Removal is unavailable for the main or current worktree, locked, missing
or detached checkouts, changes including ignored files, hidden index
entries, submodules, nested worktrees and unfinished Git operations.
JetaProg checks again before writing and never forces removal. If SSH
disconnects, reopen **Worktrees…** and check both the folder and the
branch before retrying.

Use a non-bare repository and a Git version supporting
`git worktree list --porcelain -z`. The view supports up to 64 worktrees
and 5,000 local branches.

## Merge and rebase remote Git branches

Open **Browse files… → Git… → Branches…** in a trusted working tree on
the SSH host. Check out the branch you want to update. Commit or stash
changes and move untracked files aside. For a remote-tracking branch,
[fetch its upstream](#sync-a-remote-git-branch) first if you need newer commits.

1. Choose **Compare…** beside another local or remote-tracking branch.
   Check the branch names, commit IDs, common base and the latest 20
   commits unique to each side. Ahead and behind refer to the current
   branch. Conflict predictions use the host's Git when available and
   apply only to the merge. A rebase can stop at each replayed commit.
2. Choose **Merge…** to bring the selected branch into the current one.
   Git fast-forwards if possible. Divergent branches need a merge commit.
   Alternatively, choose **Rebase…** to replay the current branch's own
   commits onto the selected tip. This rewrites history. Use it for private
   work with linear history. Git may omit changes already present upstream.
3. Check the direction, then choose **Merge on host** or **Rebase on host**.
   **Back to preview** cancels review. Host hooks and signing rules apply.
   A write clears download selections. Your local workspace copy stays
   unchanged. Publishing requires a separate push.

If Git pauses, choose **Review changes…** and
[resolve and stage each conflict](#resolve-remote-git-conflicts).
Open **Git… → Merge / rebase…** to check progress after staging or
reconnecting. If no operation is active, this opens the branch list.

- Review all staged changes before choosing **Continue… → Continue on host**.
  Git uses the existing message. A later commit may need another resolution.
- **Abort… → Abort on host** asks Git to return to the original branch
  and commit. This can discard staged work and edits to conflicted files.
  Save anything you want to keep first.

Avoid concurrent Git writes. JetaProg checks both tips before starting
and rechecks operation details, conflict files and the index before
continuing or aborting. Handle unsupported operations such as multi-head
merges, apply-based rebases and custom rebase steps on the host. If SSH
disconnects, check Git status and **Merge / rebase…** before retrying.
The host may have completed the operation.

## Cherry-pick or revert a remote commit

Start from **Browse files… → Git…** in a trusted working tree on the SSH
host. Check out the destination branch first. Make sure the index and
working tree are clean and move untracked files aside.

- **Cherry-pick** copies one commit from another branch. Open
  **Branches… → Compare…** beside the source branch, then **Cherry-pick…**.
  The incoming list includes commits outside the current branch, 20 per
  page. Use **Older**, **Newer** or the author and message filters to find
  a commit. Choose **Inspect → Cherry-pick…**. For a remote-tracking
  branch the list uses the host's last fetch.
- **Revert** creates a commit that undoes an earlier change and keeps
  the original history. Open **History…** from Git, then **Inspect → Revert…**
  on the commit to undo. Use the full branch history with no comparison
  base selected.

Check the destination, selected commit and affected paths. **Diff** shows
the selected patch in the direction Git will apply it. Revert swaps the
two sides and reverses additions and deletions. The final result can
differ if the destination has other changes. **Back to commit** cancels
review. **Cherry-pick on host** or **Revert on host** applies the whole
commit. Host hooks and signing rules apply. This clears download selections
and leaves the local workspace copy alone. Publishing is a separate step.

If Git pauses, choose **Review changes…** and
[resolve the conflicts](#resolve-remote-git-conflicts). After reconnecting,
use **Read Git status** or **Refresh Git status**. Choose **Resume cherry-pick…**
or **Resume revert…** to review the paused operation.

- **Continue… → Continue on host** commits all staged changes using Git's
  existing message. Check the index first.
- **Abort… → Abort on host** asks Git to restore the previous checkout.
  Save any staged work or edits to conflict files you want to keep first.

Use the host directly for merge commits that need a mainline parent,
empty commits, shallow history boundaries, incomplete or excluded path lists and multi-commit
sequences. If a tip changes, compare again. After an interrupted write,
check Git status and history before retrying.

## Sync a remote Git branch

Open **Remote Workspaces → Browse files… → Git… → Sync…** in a trusted
working tree. This syncs the checked-out branch on the SSH host with its
configured Git upstream. Your local workspace copy stays unchanged.

1. Check the host branch, upstream and commit IDs. Opening the view reads
   the host's cached tracking ref. Choose **Fetch** to contact the upstream
   and update that ref. Fetch leaves the working tree and index unchanged.
2. Review incoming or outgoing commits, 20 per page. **Older** and **Newer**
   move through the list. When branches have diverged, select **Incoming**
   or **Outgoing** to see each side. [Merge or rebase](#merge-and-rebase-remote-git-branches)
   on the host and fetch again before pulling or pushing.
3. For incoming changes, choose **Review pull…** and **Fast-forward on host**.
   The host must have a clean working tree. This advances the branch to the
   reviewed commit without a merge commit, rebase or automatic stash.
   A pull attempt clears download selections and invalidates the previous
   file comparison. After success, the explorer reloads the repository root.
4. For outgoing changes, choose **Review push…** and **Push commits** to
   publish all reviewed commits to the displayed upstream branch. Staged
   and uncommitted changes stay on the host. **Back to sync** cancels review.

Sync requires a checked-out branch with a commit and a remote upstream,
a standard remote-tracking ref and one matching fetch and push URL.
Use [Track…](#manage-remote-git-branches) to create a tracking branch or
set the upstream on the host. Git on the host needs noninteractive access
to its remote. For SSH, the host must already trust the upstream server.

Pull and push check the live upstream against the preview. If either tip
changes or the connection drops, reopen **Sync…**, fetch and review again.
An interrupted operation may already have completed. JetaProg does not
retry it automatically, force a push or publish other branches and tags.

## Inspect remote Git history

Open a trusted Git working tree in **Remote Workspaces**. Choose
**Browse files… → Git… → History…** for the current branch or detached HEAD.
You can go straight to history without loading the working tree status.
For one file, open its preview and choose **Git history…**. **Edit history…**
opens local recovery copies instead.

1. Browse 20 commits at a time with **Older** and **Newer**. To narrow the
   list, enter a literal **Author** name or email fragment and a **Message**
   fragment, then choose **Filter** or press Enter. Both conditions must
   match. The message search includes the body. **Reset** clears the filters.
2. Choose **Inspect** to see the author, date, full commit ID, message and
   changed files. **Diff** compares a file with its first parent, or with
   an empty tree for the initial commit. The left side shows the earlier
   version. You can toggle **Show whitespace** to check line endings.
3. For an arbitrary pair, inspect the starting commit and choose **Set as base**.
   Find a second commit, even on another page, and choose **Compare**.
   Open **Diff** on a changed file to see the base on the left and the
   selected revision on the right. **Clear base** resumes normal inspection.
4. Choose **History** beside a changed path to see commits for that file,
   including a deleted file. File history uses the exact path and does not
   follow renames. Its comparisons show only that path.

Browsing history leaves the host's index, working files and local copy
unchanged. To undo a commit, [review its inverse patch](#cherry-pick-or-revert-a-remote-commit). If HEAD moves while you browse, return to
the list and choose **Refresh**. A new HEAD clears the comparison base.

Commit details show up to 200 supported paths and 8,192 message characters.
A history listing or change list larger than 2 MiB is rejected. The usual
[workspace exclusions](#scope-and-storage) apply to file paths. Diffs
support regular UTF-8 files up to 1 MiB per side. Renames appear as
deletions and additions.

## Trace a remote line with Git blame

In **Remote Workspaces**, choose **Browse files…**, preview a tracked file
and select **Git blame…**. The view shows the version committed at HEAD.
A warning appears if that text differs from your preview. Staged and
uncommitted edits stay out of the annotations.

- Select a line to see the author, timestamp with time zone, short commit
  ID and subject. **Previous** and **Next** move through 100 lines at a time.
  For longer files, enter a number in **Line** and choose **Go** to jump directly.
- Choose **Inspect commit** to open the full commit and its changed files.
  Use **Diff** to compare a file with its parent. **Back to blame** restores
  the selected line.
- Choose **Line history** to trace the selected line through earlier revisions
  with Git's `log -L`. This follows edits as line numbers shift. Git may
  group nearby changes into the same range. Use the
  [history controls](#inspect-remote-git-history) to filter, inspect or
  compare commits. These comparisons show all changed files in the commits.

If HEAD moves, return to **Git blame** and choose **Refresh** to reload
from the first line. **Back to preview** returns to the original preview.
Blame is read-only and requires a regular UTF-8 file up to 1 MiB at HEAD.
The view shortens source lines longer than 4,096 characters. The host
limits each Git metadata response to 2 MiB.

## Monitor remote changes

**Monitor** starts enabled when you open **Browse files…**. Every 15 seconds,
JetaProg checks the current folder page or the file open in the preview,
remote editor or save review. Each check makes a short SSH request for
metadata. It does not fetch file contents or update your local project.
Clear **Monitor** to stop automatic checks for this browsing session.
Choose **Check now** for a manual check, even with monitoring off.

- **Folder changed** means the visible entries or counts differ. Choose
  **Refresh** to update the list. Checks cover one page and its folder
  counts, so edits on other pages or deeper in the tree can go unnoticed.
- **File changed on host** means the file version differs. Choose **Compare**
  to fetch the current file and see it beside your draft or opened version.
  **Back** leaves your text alone. **Reload preview** or **Reload editor**
  adopts the compared text if you have no edits. With unsaved edits, choose
  **Use latest as base**, incorporate any changes you want to keep and
  [review the save again](#edit-a-remote-file).
- If the file disappears or becomes unavailable, **Keep draft locally**
  preserves unsaved edits. If a check fails, automatic checks pause.
  Choose **Retry check** after reconnecting.

A metadata change can trigger a warning even when the text is identical.
Checks pause during other remote operations and stop when you leave the
explorer. JetaProg also verifies the reviewed version when saving, including
when monitoring is off.

## Search remote files

1. In **Browse files…**, open the folder to search and choose **Search…**.
   The path beside the search modes shows the scope. Leave **Subfolders**
   checked to search recursively, or clear it for just this folder.
2. Choose **File names** to find part of a filename or **File contents**
   to find literal text. Enter one line of up to 128 characters in **Find**.
   Use **Match case** or **Whole words** to narrow results.
3. Optionally enter a **File mask** such as `*.kt, *.kts`. Masks match file
   names without regard to case. Use up to eight comma-separated patterns.
   Choose **Search** or press Enter in either field. **Cancel** stops the
   request and keeps your query.
4. Click a result to preview it. Text results show a highlighted excerpt
   with one-based line and column numbers. Choose **Edit** beside a result
   to open the full file in the [remote editor](#edit-a-remote-file) with the
   matching text selected. **Back to results** returns from the preview.
   If a file changed, run **Search** again to refresh its matches.

The host sends names and excerpts. Opening a result fetches that file.
Name searches use metadata only, so they can list binary files that the
editor cannot open. Content searches skip binary files, invalid UTF-8 and
files over 1 MiB. Both modes respect the [workspace exclusions](#scope-and-storage).
Search stops at 200 results, 20,000 directory entries or 64 MiB of file
content. If results are partial, search a smaller folder or narrow the mask.
No project download or remote index is required.

## Replace remote text

1. [Search remote files](#search-remote-files) using **File contents**.
   Choose **Replace…** beside the match count. If results are partial,
   narrow the search. If a match is outdated, search again.
2. Enter **Replace with** and select the files to change. All matching
   files start selected. Replacement text is literal, including dollar
   signs and backslashes. Use one line of up to 1,024 characters. An empty
   field deletes the matched text.
3. Choose **Preview changes**. Only selected files are fetched. The
   original and resulting selections each have a 12 MiB limit, with a
   1 MiB limit per file. Unchanged files are omitted. Use **Diff** to see
   a file side by side or **Back to selection** to adjust the batch.
4. Choose **Replace 2 files…** (the count varies), check the host and
   paths, then choose **Replace over SSH**. JetaProg checks every changed
   file against the preview and backs up the batch before uploading.
   The local working copy and sync base stay unchanged.

Writes happen one file at a time. JetaProg checks the version and content
before each write and reads the file back to verify it. If a save cannot
be verified, uploads stop. Earlier writes remain on the host. Check the
**Unconfirmed** file before retrying. **Not attempted** files were never
sent. After cancellation, check the host and run a fresh search.

To undo a change, preview the file in **Browse files…** and choose
**Edit history… → Open original** under **Replacement backup**. Review
and [save the original](#edit-a-remote-file) for each file you want to
restore. The next batch backup replaces the previous one, even if a
subsequent upload fails.

## Manage remote files and folders

Choose **Browse files…** and open the folder you want to change. Check the
host and workspace path above the list. These actions change the SSH host
directly. Local files, drafts and edit history stay at their existing paths.
Review the next comparison carefully before transferring files.

| Action | Steps |
| --- | --- |
| Create | Choose **New file…** or **New folder…**, enter one name and click **Create file** or **Create folder**. Open the empty file to [edit it](#edit-a-remote-file). |
| Rename | Open the item's three-dot menu, choose **Rename…**, enter a new name and check the destination before choosing **Rename**. |
| Move | Open the item's menu and choose **Move…**. Enter an existing folder relative to the workspace root, such as `src/tools`. Leave the field blank for the root. Check the destination and choose **Move**. |
| Delete | Choose **Delete…** in the item's menu. Check the path and choose **Move to Trash**. **Keep reviewing** cancels the deletion. |

Moving, renaming or deleting a folder affects **all its contents**, including
hidden and excluded files. If the source changed since it was listed,
refresh the folder and review the item again. JetaProg refuses to overwrite
an occupied name. Moves require the same filesystem and support for
exclusive rename on the host (Linux `renameat2` or macOS `renameatx_np`).

### Restore from Trash

1. Open the folder that contained the item and choose **Trash…**. Each
   folder has its own Trash. Use the timestamps to distinguish repeated names.
2. Choose **Restore…**. Check **Restore as** and enter a different name if
   the original one is occupied. Choose **Restore** to return the item to
   that folder.

Trash keeps the original data under `.jetaprog-trash` on the host until you
restore it or remove it externally. It uses disk space. JetaProg excludes
it from sync, but other tools such as Git, backups and deployment scripts
may include it. Check their exclusions before publishing project contents.
If a connection drops during an operation, **Refresh** the source and
destination folders and check **Trash…** before retrying.

## Edit a remote file

1. Choose **Browse files…**, click a filename and choose **Edit remote file…**.
   The editor loads the entire UTF-8 file, even when the preview was truncated.
   You can edit existing text files up to 1 MiB without downloading a project.
2. Make changes and choose **Review save…**. Compare the latest text from
   the host on the left with your edits on the right. **Show whitespace**
   helps you check line endings. **Back to editor** keeps your edits.
3. If the file changed on the host, saving is blocked. Review those changes,
   choose **Use latest as base** and incorporate the changes you want to keep.
   This keeps your draft intact. You must merge the text yourself.
   Choose **Review save…** again.
4. Check the host, folder and filename. **Save over SSH** saves both versions
   locally, checks the remote version again, replaces the file and reads it
   back to verify the text. The local working copy and its open tabs stay
   unchanged. Use **Review downloads…** to bring the change into that copy.

### Recover a remote edit

Choose **Keep draft locally** to leave the editor without uploading. To
recover an edit, reopen the same file in **Browse files…** and choose
**Edit history…**. **Open original** loads the earlier remote text and
**Open draft** loads your proposed text. Both open in the editor for review.
Only **Save over SSH** writes to the host.

If a save is unconfirmed, choose **Review save…** to check the host.
If the text already matches, JetaProg returns to the preview without another
upload. If the file was removed, the editor cannot recreate it. Keep a draft
locally before closing. History is available from the preview once the file
is readable again.

## Check saved workspaces

Open **File → Remote Dashboard…**, search for **Remote Dashboard** in the
command palette, or choose **Dashboard** in **Remote Workspaces**. The current
copy comes first. Filter by SSH host, port or remote folder and select a row
to see its actions. **Open local copy** works offline.

| What you see | How to use it |
| --- | --- |
| SSH | **Check SSH** verifies OpenSSH, Python and access to the saved folder without scanning project files. **Check all** checks up to three folders at a time. With a filter, **Check filtered** only contacts matching destinations. Correct the reported problem and choose **Retry SSH**. |
| SSH chat | Open projects report live SSH chat activity across IDE windows. **View agent** or **Review request** takes you to the owning window. **Stop agent** cancels the turn. **Disconnect** ends the connection. **Resume agent** requests the same session when the loaded adapter can restore it. |
| Worktree agents | [See which agents share a checkout](#coordinate-worktree-agents), open a chat or terminal and review changes on the host. |
| Pending sync | Open the count to [resume a draft or verify a transfer](#recover-pending-work). You can inspect saved results and discard items offline. |
| Last review | Counts reflect saved files at the displayed time. **Compare files** reads eligible text and opens the transfer review. Choose what to transfer there. |

Opening the dashboard starts no SSH connections. Check times include connection
setup and expire when you leave the dashboard. A successful check does not
refresh file counts or connect an agent.

## Coordinate worktree agents

1. In **File → Remote Dashboard…**, select a saved SSH folder and choose
   **Worktree agents…**. In a trusted Git repository, choose **Read worktrees**.
   Git may run filters on the host. The list includes the main checkout and
   [linked worktrees](#manage-remote-git-worktrees), even without a local copy.
2. Check the branch, path and active agents before assigning another task.
   **View agent**, **Review request** and **Terminal** focus the corresponding
   session in its own project window. **Resume agent** reconnects an eligible
   disconnected chat. For a closed project, **Open local copy** first.
   For a new checkout, **Compare files** starts the usual download review.
3. Select the change count to see staged files, working tree changes and
   conflicts. Choose **Diff** for a read-only comparison. Return to the list
   and choose **Refresh worktrees** after a commit or branch change.
   Git may group untracked files by directory. File reviews exclude unsupported
   paths and show up to 200 changed files.

The dashboard counts live SSH chats and running **Run over SSH → AI agent**
terminals in open projects. It warns when multiple sessions share the same
SSH destination, port and resolved folder, even across saved folder aliases.
Different SSH host aliases, manually launched processes and other IDE instances
can escape detection. A running terminal indicates a live process, which may
be waiting for input. Prompts, approval details and terminal output stay in
their sessions. Agent status updates live. Git refreshes only on request.

## Run parallel worktree tasks

1. [Create separate checkouts](#manage-remote-git-worktrees) and open their
   downloaded copies in separate project windows. Set up an
   [SSH agent](#chat-with-an-agent-over-ssh) for each. Check the adapter
   and account on the host. Agents can edit files, run commands and commit.
2. Go to **File → Remote Dashboard… → Worktree agents… → Read worktrees**.
   Choose **Assign tasks…**. Each eligible branch has a task field and
   shows whether JetaProg will use the connected chat, resume a session
   or start one. Finish any unsent chat draft before assigning a task.
3. Enter a separate instruction for each checkout you want to use.
   Leave the others blank. Review the paths and adapters, then choose
   **Launch** with the displayed task count. Leaving the form before launch
   discards these instructions.
4. Up to three tasks per batch run at once. The rest stay **Queued**.
   **Cancel task** removes a queued request. **Stop task** asks a running
   agent to stop. Use **Review request** for tool permissions in the
   owning project. Each chat retains its own trust and approval settings.
5. **View agent** opens the conversation. **Completed** means the agent
   ended its turn successfully. Check the result and run the project's
   tests. For **Failed** or **Cancelled**, check for partial edits before
   sending another task. An interrupted prompt is never replayed automatically.
6. Choose **Review result** to compare the starting commit with the current
   branch tip and inspect staged and working tree diffs separately.
   Review includes changes by other processes since launch. If the branch
   changed or history was rewritten, check Git history manually.
   [Integrate the branch](#merge-and-rebase-remote-git-branches) separately.

Tasks require an available, unlocked checkout on a committed branch with
clean Git status and no pending transfers. Close duplicate copies and active
agent terminals for that checkout. Refresh worktrees after changing branches.
The dashboard checks again before sending each task. Closing the dashboard
leaves submitted tasks running in their project windows. The dashboard shows
the latest task for each open chat. JetaProg posts an IDE notification when
a task completes, fails or is cancelled. Execution time excludes queue time.

## Manage task history and templates

Open **File → Remote Dashboard… → Task history**. Filter by SSH destination
or folder, agent adapter and status. **Reset** clears all three filters.
Browsing history uses local data. **Review result** and **Retry…** read
Git data on the host, so use them only with trusted repositories.

To retry a failed or cancelled task, open its original local copy and check
the host for partial work. Return to **Task history** with an idle SSH chat
and choose **Retry…**. JetaProg checks the original branch and opens an
editable assignment. Review the current adapter, chat and instruction before
choosing **Launch 1 task**. Each retry creates a new entry. After a restart,
unfinished entries appear as interrupted failures. JetaProg never resends
them automatically.

Task history keeps active tasks and the 100 most recent finished entries
across projects. It records the SSH destination, folder, branch, starting
commit, adapter, timestamps and status. Choose **Remove… → Remove from
history** to delete a finished entry. This leaves the chat and Git files
intact.

By default, failed and cancelled instructions are available for retry only
in the current IDE session. Select **Save task text locally for retries after
restart** before launch to include the batch's instructions in history.
Otherwise, enter the instruction again after restarting.

In an assignment, enter an instruction and choose **Templates…**. Give it
a unique name and select **Save template**. In another assignment, use
**Use template** for an empty field or **Append** to add it below existing
text. **Delete… → Delete template** removes a saved template. Templates are
shared across projects and saved independently of task history entries.

JetaProg stores history and up to 32 templates in `ssh-tasks/history.json`
beside the IDE settings file. Saved instructions and templates are limited
to 16,384 characters each. The file is local and unencrypted. Keep secrets
out of saved text.

## Compare task results and plan integration

1. In **File → Remote Dashboard… → Task history**, filter the list if needed
   and choose **Compare tasks…**. Select two or three finished tasks with
   saved workspaces. Use different linked worktrees of one trusted repository
   on the same SSH destination and port. Selection order sets the initial
   integration order.
2. Choose **Read results** to run Git on the host. JetaProg checks the
   worktrees and original branches. Each column covers the task's starting
   commit through the current branch tip, plus staged and working tree
   changes. This can include edits made by other people or later tasks.
   Review any **Partial list** warning. Git can omit unsupported files
   and each list is limited to 200 paths.
3. Use **Overlaps only** to find shared paths and file versus directory
   collisions. Choose a pair of numbered columns to compare the latest
   file contents side by side. **View diff** on a unique path compares
   the starting version with the result. File contents load on demand.
   **Refresh results** after changes on the host.
4. With matching starting versions, JetaProg checks for competing text
   edits. Treat these warnings as estimates. Different starting versions,
   renamed files, binary data and changes on the target branch can affect
   the actual merge. Resolve existing Git conflicts separately.
5. Use **Move earlier** to reorder the columns. **Copy order** copies the
   numbered branches, tip commits, SSH locations and review warnings to
   the clipboard. The order lasts for this review. Check uncommitted changes
   and tests before [merging the task branches](#merge-task-branches-in-order).
   Comparison and reordering leave branches, files and the Git index unchanged.

## Merge task branches in order

1. [Compare the tasks](#compare-task-results-and-plan-integration) and arrange
   them with **Move earlier**. Commit or stash changes, resolve pending syncs
   and stop agent work in the participating checkouts. Avoid other Git writes
   during integration.
2. Choose **Plan merges…** and select **Preview** beside a saved target
   checkout. The target must be an unlocked branch in the same repository.
   If you select one of the task branches as the target, only the other
   branches are merged into it.
3. Check the target folder, branch, tip and order. The preview uses Git on
   the host to simulate successive merges in temporary storage. It skips
   commits already in the target. For a predicted conflict, it shows the
   count and supported paths from the first 20. Later steps wait if a merge
   conflicts or prediction is unavailable. Actual results can differ.
4. Optionally [choose verification checks](#verify-merges-on-the-target)
   and [save the plan locally](#save-and-resume-an-integration-plan).
   Choose **Review merge…** for the next branch. Check the incoming commits
   and direction, then choose **Merge on host** to approve that one merge.
   **Back to preview** cancels review. Host hooks and signing rules apply.
   JetaProg checks the tips again, updates progress and previews the remaining
   steps against the new target. Each write needs a fresh review.
5. After completion, verify the target and run tests. Compare files before
   updating your local copy. Publishing requires a separate push.

If Git pauses, choose **Browse target… → Git…** to
[resolve and stage conflicts](#resolve-remote-git-conflicts), or work directly
on the host. Return to the same tasks, order and target to recover progress
from Git. **Check host** refreshes the current operation. Review all staged
changes before **Continue… → Continue on host**. **Abort… → Abort on host**
can discard work on the current conflict. Earlier merges stay in the target.

If the connection drops, check the target's Git status and history before
retrying. A merge can finish without a reply. JetaProg never resends it
automatically. Use [Merge / rebase…](#merge-and-rebase-remote-git-branches)
in the target checkout if the original task order is unavailable or another
operation is in progress.

## Verify merges on the target

Open the target’s local copy in a JetaProg window. In the merge preview,
choose **Choose checks…**. Filter by name and select build or test presets
or saved configurations compatible with **Run over SSH**. The numbers show
the run order. Clear and reselect a check to move it to the end. Choose
**Done**. Leaving the selection empty skips verification.

Review the command lines and working directories before **Merge on host**
or **Continue on host**. Only run code you trust, including changes from
incoming branches. JetaProg requests project trust and runs each command
in the target checkout over SSH without an interactive terminal. The
host needs the selected tools. Checks can change files and run project
scripts. They start only after a confirmed successful merge or continue.
Conflicts, aborts and already included branches do not trigger checks.

A failure pauses the plan and leaves the merge in Git. Inspect the output,
Git status and target commit. After fixing the cause, choose **Retry failed
check** to run that check and the remaining checks on the same clean tip.
Each check has a ten-minute time limit. After **Stop waiting** or a lost
connection, check for a command still running on the host before retrying.
If the branch, tip or selected configuration changed, compare tasks again
and verify the existing merge separately. Reopening a plan does not
replay checks.

**Integration report** lists branch and commit IDs, results and attempts.
**Show output** reveals up to the last 16 KiB of combined output per
attempt. **Copy report** omits command lines and output. Review host paths,
branch names and check names before sharing. Closing an unsaved plan
discards its selections and report. Diagnostic output stays in the current
session. Check results do not sync or push files.

## Save and resume an integration plan

Choose **Save plan locally** in the merge preview to keep the current order,
selected checks and progress. JetaProg updates that entry as you work.
You can also save a paused or completed plan before closing it.

1. Open **File → Remote Dashboard… → Task history → Integration history…**.
   Filter by host, folder or branch. **View report** reads the local summary
   without connecting to the host. **Copy report** includes commit IDs
   and each recorded attempt.
2. To continue, open the target project if checks were selected. Choose
   **Reopen plan…**. JetaProg reads Git over SSH and checks the saved
   worktrees, branches, commits and current check configurations. It does
   not repeat a Git write or start a check when you reopen the plan.
3. If a check was interrupted, first make sure it has stopped on the host.
   Review the commands and choose **Resume checks**. For a known failure,
   choose **Retry failed check**. Both start with the first unfinished
   check on the same clean target commit and skip earlier successes.
4. Review the next merge separately. If Git paused for conflicts, inspect
   the changes before choosing **Continue…** or **Abort…**.

If a branch moved or a merge reply was lost, inspect Git history before
making another plan. Compare tasks again and verify any already merged
changes separately. If a check configuration changed, restore it or start
a fresh plan. A saved report describes the recorded commits only.

The local, unencrypted `ssh-tasks/history.json` file keeps the 30 most
recent inactive plans plus active plans. It includes host paths, branches,
commit IDs, check IDs and names, command fingerprints, exit codes and
timings. Command arguments, diagnostic output and approvals are excluded.
**Remove… → Remove plan** deletes the local plan and report. Task entries
and Git history stay unchanged.

## Create a draft pull request from a verified integration

Run [verification checks](#verify-merges-on-the-target) on the final
target commit and [save the plan](#save-and-resume-an-integration-plan).
Open and trust the local copy of the target. Sign in to GitHub.com with
the [GitHub CLI](https://cli.github.com/) on the computer running JetaProg.
The SSH host needs one matching GitHub.com fetch and push URL for
`origin` and permission to publish a branch without an interactive prompt.

1. Choose **GitHub PR…** in the completed plan or under **File → Remote
   Dashboard… → Task history → Integration history…**. This action appears
   only when the saved target commit passed verification. Opening it checks
   for an existing pull request and does not publish changes.
2. Check the repository and base branch, edit the title and description,
   then choose **Review draft…**. Review the commit ID and the branch
   `jetaprog/verified-<first 12 characters of the commit ID>`. Only put
   information you want to share with the repository in the form.
3. **Push branch and create draft** publishes the verified commit from the
   clean SSH checkout on a new branch. Host hooks can run. If that branch
   already points to the verified commit, **Create draft** skips the push.
   JetaProg refuses to replace a different commit. It uses the local GitHub
   CLI to create the draft without attaching the integration report or logs.
4. Choose **Refresh** to read the PR state, individual CI checks, GitHub's
   review decision and the latest reviewer responses. An individual approval
   can appear while additional reviews are required. If the PR head changes,
   the results describe the new commit. **Open on GitHub** opens the PR.

The local history entry keeps the repository and PR number so you can
return through **GitHub PR #…**. Removing the plan leaves the published
branch and PR on GitHub. If a publication request fails or the reply is
lost, the branch or draft may already exist. Check GitHub and refresh
before retrying. JetaProg never retries publication automatically. This
workflow supports same-repository GitHub.com PRs.

### Watch a pull request

Open **GitHub PR #…** for a saved integration with an open PR at the
verified commit. Choose **Watch PR** to check it every minute while the
trusted target project stays open. Watching is off by default. You can
close the dashboard and continue working. The local GitHub CLI reads
only the linked PR. It does not use SSH, publish changes or rerun CI.

- Check the workspace row or **Integration history** for CI and review
  status. Select the watch badge to open the PR details. Choose
  **Refresh** to check now.
- The target project's notification center reports new CI failures,
  review approvals, requests for changes, and PR closure or merge.
  The initial status produces no alert.
- **Head changed** means the reviews and checks belong to a different
  commit. **Status unavailable** means the last read failed. JetaProg
  retries the read in a minute without repeating the same warning.

Choose **Stop watching** in the PR view to end checks. Removing the saved
plan, closing the target project, losing trust, or merging or closing the
PR also stops checks. Reopening the project does not restart them.

## Manage a remote environment

Open the working copy, then choose **File → Remote Dashboard…**. Select
the open workspace and choose **Environment…**. You can manage a project
open in another IDE window. Opening the panel starts no SSH sessions.

### Start a service and view its output

1. Choose **Run over SSH… → Run configuration**. Select a configuration
   for a foreground development server, review its command and start it.
   The command uses files already on the host. See [Run on the host](#run-on-the-host)
   for supported configurations.
2. Under **Services and terminals**, choose **View output** to focus the
   corresponding SSH terminal. Check the server log for its listening port.
   **Running** describes the terminal process. The application may still be starting.
3. Use the application's shutdown command for a graceful stop. **Stop and close**
   ends the SSH terminal and removes its tab. Detached processes may continue.
   The list covers this project's SSH terminals, including interactive shells
   and CLI agents. It does not manage system services.

### Forward a development port

For a server listening on the remote host at `127.0.0.1:3000`, enter **8080**
as the local port and **3000** as the remote port. Choose **Forward port**
and connect your local client to `127.0.0.1:8080`. Use a free local port
from 1024 through 65535 and a remote port from 1 through 65535.

**Listening** means the local port is bound. Each client opens an OpenSSH
channel on demand. The SSH server must allow TCP forwarding. Both ends use
IPv4 loopback. Other programs on your machine can also use the local port.
Each project supports eight concurrent clients. Choose **Stop forwarding**
to disconnect clients and release the port. Closing the panel keeps forwards
active. Closing the project stops them. Reopening never restores a listener.

### Check host resources

Choose **Refresh** for a single sample or **Monitor every 15 s** for repeated
samples. The panel shows one-minute load average, logical CPU count, memory
and free space on the workspace filesystem. Linux reports available memory.
macOS reports free pages. Other hosts may omit some readings. Sampling uses
the SSH helper without scanning project files. Leaving the panel or a failed
sample stops polling. The last successful sample retains its timestamp.

## Work on the copy

Click **SSH · Local copy** in the status bar to return to the saved connection.
Choose **Open SSH terminal** to run commands in the remote directory. Opening
the project again leaves SSH disconnected until you request a connection.

### Review and transfer files

Save any edits and compare again before transferring files. Choose **Diff**
or **Resolve…** beside a file to compare the saved local text on the left
with the remote snapshot on the right. **Previous** and **Next** move between
changes. **Show whitespace** reveals spaces, tabs and line endings.

Incoming files start checked. Select individual files in the list or use
**Include in download** in the diff. For multiple incoming files, **Clear
selection** and **Select all** change the whole list. **Back to files**
keeps your choices. Check the count on **Download … and open**. Unchecked
files remain available for the next comparison.

| Result | Action |
| --- | --- |
| Remote change | Select the files to download. |
| Upload | Click next to the saved local file to send just that file. The list refreshes afterward. |
| Both changed | Choose **Resolve…** and review the two versions before replacing either file. |
| Missing on one side | Check for a rename or intentional deletion. **Resolve…** can restore the missing file from the remaining version. |
| Unsupported local file | Inspect the local path manually. JetaProg leaves it untouched. |

### Queue multiple transfers

1. Save your changes and choose **Connect and compare** or **Compare again**.
   Inspect individual files with **Diff**, then choose **Sync queue…**.
2. Select individual files or use **Select uploads** and **Select downloads**.
   The queue starts empty, independently of the download checkboxes in the file
   list. Conflicts and missing files stay in the file list for separate review.
3. Choose **Review selection**. Check the host, folder, paths and transfer
   directions. **Edit selection** lets you change the list before **Start sync**.
4. Watch the active path and file count. JetaProg transfers one file at a time.
   If a transfer fails, it keeps completed changes and continues with the next
   file. **Retry** checks the selected file against the original review before
   trying it again. If a version changed, choose **Refresh files** to compare
   again and review the new contents.

**Cancel queue** interrupts the active transfer and cancels waiting files.
**Resume remaining** starts only the files that never began. Use **Retry**
on the interrupted file to check whether it arrived. If you close the results,
[Pending sync](#recover-pending-work) keeps unconfirmed transfers. Files
that never started must be selected again. Transfers never delete files or
open a project automatically.

### Resolve a conflict

For **Both changed**, open **Resolve…** and choose **Merge…** to combine edits.

1. Review the changes with **Previous** and **Next**. **Base** is the last
   verified common version. JetaProg preselects independent edits and matching
   changes. Select **Local**, **Base** or **Remote** to change a choice.
2. Use **Next unresolved** to find remaining conflicts. If there is no saved
   base, choose a starting version for the whole file. JetaProg also shows
   one whole-file choice if any version exceeds 50,000 lines.
3. Choose **Edit result** once every change has a selection. Check the combined
   file and make any further edits. **Back to changes** asks before discarding
   manual edits.
4. Choose **Save and upload…** and confirm to replace both saved versions.
   An empty result clears both files. **Keep reviewing** cancels the operation.
   The local save and upload are separate. If the connection drops, the result
   may already be saved locally. Open **Pending sync…** to check the upload.

To keep one entire file, **Use local…** uploads the saved local version and
**Use remote…** downloads the reviewed remote version. Check the destination
on the confirmation button.

Bulk downloads skip conflicts and never propagate deletions. Before downloading,
JetaProg checks the selected remote files against the snapshot and verifies
the saved local copies. Uploads check the remote destination before replacing
it. Save or close dirty tabs before resolving. If a transfer stops, compare
again to see which files still differ. Completed changes remain in place.

### Recover pending work

Open **File → Remote Dashboard…** and choose **Pending sync** beside the
workspace, or open the saved connection and choose **Pending sync…**.
Opening the list does not contact the host. Nothing uploads automatically.

- **Merge draft** — JetaProg saves choices and valid result edits locally as
  you work. Wait for **Draft saved locally** and choose **Keep draft and close**
  to return to the file list. After restarting, **Resume draft** compares the
  workspace again and restores your choices and edits if the versions still
  match. You must confirm any upload again. **Preview…** lets you copy an
  edited result even if the files have changed or the host is offline.
- **Upload unconfirmed** — choose **Retry… → Verify and retry**. JetaProg
  checks the local file, the remote folder and the remote version. If the
  upload already arrived, it clears the item without sending the file again.
  Otherwise it uploads only if the saved versions still match the reviewed
  ones. If the check fails, save unsaved edits and compare again.
- **Download interrupted** — choose **Retry…** to review the selected paths.
  **Verify and retry** checks the original file versions, skips files already
  received and downloads the remainder. If either side has changed, compare
  again and make a new selection.
- **Discard…** removes the selected draft or transfer record after confirmation.
  Both working files stay unchanged. Choose **Backups…** to inspect saved
  originals from a conflict.

### Restore a backup

Before a merge or whole-file replacement of a **Both changed** conflict,
JetaProg saves both originals locally. Open the saved connection and choose
**Backups…** even when offline. Select **Local version…** or **Remote version…**
to preview the text. **Restore locally** changes only the working copy. Save
any open edits first. Compare again before uploading the restored file.

Each workspace keeps the five most recent recovery entries. Restoring over a
different local file adds its previous text to this history. Ordinary transfers
and recreating a missing file do not create conflict backups.

## Run on the host

1. Open a saved SSH working copy. Save your edits locally and upload the files
   you want to test. Remote commands use the files already on the host.
2. Choose **Run → Run over SSH…** or click **SSH · Local copy** and choose
   **Run over SSH…**. Select **Compare files…** to return to the transfer list.
3. Pick a task and review the host, directory and exact command. Command
   arguments are visible in the preview and may appear in process listings.
   Keep secrets out of arguments.
4. Start the task. JetaProg checks workspace trust and opens a named SSH
   terminal. Use that tab for input, output and stopping the process. A
   disconnected session does not automatically restart.

| Task | What runs on the host |
| --- | --- |
| Build | Gradle or Maven with a wrapper or system installation, npm, Cargo, Go, .NET, Make or CMake. CMake expects an existing `build` directory. |
| Run configuration | The selected project's Gradle wrapper, Python, uv, Cargo, Go, Node.js, application or shell script file configuration. |
| AI agent | An interactive Codex, Claude Code, Gemini CLI, Grok, Kimi or custom CLI installed on the host. Enter an absolute executable path if the SSH session cannot find it. |

Set up the toolchain and agent account on the host. The remote CLI uses its own
terminal session and permissions. Review remote edits with **Compare files…**
before downloading them. JetaProg does not send local agent conversations or
automatically synchronize files when a task finishes.

For run configurations, select a working directory inside the local copy.
JetaProg maps it and absolute project paths in individual arguments to their
remote equivalents. Other paths must make sense on the host. Configure
environment variables there. Configurations with environment overrides,
Python environment files, inline shell scripts or before-launch tasks are
unavailable over SSH. Compound runs, IDE-managed servers and debugging stay
local.

## Chat with an agent over SSH

1. Install and sign in to a trusted [ACP adapter](acp-adapters.md) on the host.
   The executable must speak the Agent Client Protocol on standard input and
   output when started without arguments. If the adapter needs flags, provide
   a launcher on the host. For an interactive CLI, use **Run over SSH… → AI agent**.
2. In an open SSH working copy, select **View → Agent**, then **SSH agent**.
   Check the host and folder. Enter the remote executable name or its absolute
   path, such as `/opt/bin/codex-acp`. Choose **Connect**.
3. Enter a message and choose **Send**. The panel streams the reply and shows
   tool activity. When you see **Waiting for approval**, check the host, folder
   and command before choosing **Allow once** or **Deny**. **Stop** cancels
   the pending request and asks the remote agent to end the turn.
4. Switch to **Local agent** or another tool without closing the connection.
   Return to **SSH agent** to continue, or choose **Disconnect** to end the
   connection and cancel pending retries.

The remote adapter runs with the SSH account's access to the host. It can
change remote files. The panel sends the text you submit and your permission
decisions. It does not expose local editor files, IDE terminals or MCP servers
to the adapter. Use **SSH · Local copy** to compare and transfer changes.

### Recover a conversation

JetaProg shares one remote chat across the project's Agent panels. It stores
the adapter path, workspace identifier and latest resumable session ID in
private project settings. The adapter supplies the history. Unsent drafts
stay in memory while the project is open.

After a connection loss, JetaProg tries to reload the same session after
2, 5 and 10 seconds if the adapter supports `session/load`. A dropped turn
may already have changed files. Check the restored history and remote files
before sending another request. JetaProg never resends a prompt automatically.

Reopening a project leaves SSH disconnected. Choose **Reconnect** to request
the previous session, or **New chat** to replace its saved reference. If the
adapter cannot reload a session, start a new conversation explicitly. Remote
work may stop when the SSH process ends.

## Scope and storage

Choose a folder whose contents you are willing to copy locally. Each side
supports up to 1,500 UTF-8 files and 12 MiB of text. Individual files over
1 MiB, files containing NUL bytes, symbolic links, dotfiles and hidden
directories (including `.git`) are excluded. The helper also skips
`node_modules`, `vendor`, `target`, `dist`, `build`, `out`, `__pycache__`
and some common key filenames. Other files can still contain secrets.
Skipped directories are excluded from the file count. Choose a smaller
directory if a limit is exceeded or filenames collide.

JetaProg keeps each copy under `config/ssh-workspaces` in the IDE home.
Each connection has an `SSH-` project folder and a sibling `connection.json`
with the destination, folder paths, port, file hashes and last review counts
and time. The following local records sit beside the project.
`merge-bases.json` caches up to 12 MiB of common text for future comparisons.
`remote-edits.json` holds the five most recent distinct remote edit pairs
across the workspace, including kept drafts and save attempts. It contains
the original and proposed text. History entries can outlive a session.
`remote-replacements.json` holds the original and proposed text for every
changed file in the latest [replacement batch](#replace-remote-text).
`recovery.json` holds the recovery entries. Files named `draft-*.json` can
contain edited source text. Each workspace can hold 12 MiB of draft records.
Files named `upload-*.json` and `download-*.json` contain paths and hashes
for verification. These local records are unencrypted.
OpenSSH manages authentication. To remove a copy, back up unsent edits, close the project
and remove that connection's directory locally. Remote files are unaffected.
