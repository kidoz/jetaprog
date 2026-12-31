# Initialize a repository, browse history and integrate Git branches

Click **Version Control** below **Project** on the left, or choose **Git →
Show Version Control** (or **VCS → Show Version Control**). The sidebar
shows changed files and, for Git, the commit message and actions. Click a file
to review its diff in the editor area. Choose **Return to editor** to go back.

Use the checkboxes to stage files. The staged version of each file goes into
the commit, even if you're previewing a different change. If a file appears in
both lists, select its **Staged Changes** row to check exactly what will go in.

JetaProg uses the repository containing the active file when it opens this
view. If the project has several repositories, use
**Repository root** above the changes list to choose one. Check the system
and path before changing a branch. Each root keeps its own selection.

Install the relevant command-line tool on the IDE's `PATH`. Git supports
initialization, review and changes. Mercurial (`hg`) supports initialization
and local review. Use
**Refresh changes** after an external Mercurial operation.

## Inspect Git changes in the editor

Open a tracked text file and click the colored mark beside a line number.
The popup compares the last commit (`HEAD`) with your current text, including
unsaved edits. Green marks additions, blue marks replacements and a short red
bar marks a deletion. A deletion at the start appears above the first line.
Choose **Blame previous lines** to see who last changed the replaced or
deleted text. **Copy previous text** leaves the editor and index untouched.

To investigate committed code, right-click a line and choose **Inspect Line**.
For several lines, select them and choose **Inspect Selection**. You can also
use **Code → Inspect Line or Selection**. **Previous** and **Next** step through
the selected changes. Each committed change shows its author, date, commit
ID and subject, with the relevant old and new lines. Press Escape to return
to the editor.

Choose **Code → Toggle Git Blame** to display dates and authors in the gutter.
Click an annotation to inspect it. Locally changed rows say **Uncommitted**.
To see only what will go into the next commit, open **Staged Changes** in
Version Control.

Inspection supports local UTF-8 text files with a committed version. Select
up to 2,000 lines at once. Large files over 2 MB or 100,000 lines are skipped.

## Edit a file in the diff

Select an unstaged text file. Click a line on the working-tree side or choose
**Edit working tree** in the diff toolbar. In unified view, click an added or
unchanged line. The original, staged and historical versions stay read-only.

Edit the text, press Enter to insert a line, or use the trash icon to remove a
line. **Save diff edits** writes the file and refreshes the diff. Stage the
file separately when you're ready. **Cancel diff edits** discards the draft.

Drafts stay in memory while you switch files or layouts. Save them before
closing the project. If the file changed on disk or has unsaved editor changes,
resolve those changes before saving. Copy any draft text you need before
canceling to reload a changed file.

## Start version control in an existing folder

1. Choose **VCS → Initialize Repository…** or click **Initialize Repository…**
   in the empty Version Control view. To start from a subfolder in an
   unversioned project, right-click the folder in **Project** and choose
   **Initialize Repository…**.
2. Keep **Git** selected or choose **Mercurial**. Check the directory and
   use **Browse…** to select another folder. JetaProg checks the folder and
   its ancestors for an existing repository.
3. Choose **Initialize Git** or **Initialize Mercurial**. JetaProg creates
   local metadata using the installed tool's defaults, then opens that root
   in Version Control. A directory chosen outside the project remains in
   the selector for this session.

Initialization leaves existing files in place. It does not stage files,
create a commit or configure a remote. For Git, select the files to stage
under **Unversioned Files** and write your first commit message. For
Mercurial, use `hg` to add and commit files, then refresh the view.

## Review a push

1. Choose **Git → Push** or click **Push** on the toolbar. **Commit and Push**
   creates the local commit first and opens the same preview.
2. Check the repository, branch, destination and outgoing commits. The preview
   uses the last fetched branch and lists up to 250 commits. On a new branch,
   the list includes its ancestry. Choose **Cancel** to keep everything local.
3. Leave **Force push** unchecked for a normal push. Choose **Push** in the
   preview to send the reviewed branch.

If you deliberately rewrote history, check the number of remote commits that
would be removed from the branch. Select **Force push**, then **Force Push**
to confirm. JetaProg uses an explicit lease on the last fetched commit. If the
remote changed, fetch and review again. Without a local tracking ref, the IDE
can only create a new branch and disables force pushing.

## Switch Git branches

Click the branch name in the toolbar. If the toolbar is hidden or too narrow,
look for the branch name in the status bar. Expand **Local** or
**Remote**, then expand folders to follow a branch name such as
`feature/DEV-0000/consul`. The current branch has a check mark. Search
matches the full name and opens matching folders. Clear the search to
restore the previous tree.

- Select a local branch to switch to it. Hover over a local branch to rename
  it or delete it.
- Select a remote branch under its remote name, such as **origin**. Confirm
  the proposed local name or enter an unused name and choose **Check out**.
  Git creates a local tracking branch using the last fetched commit.
  This leaves the remote unchanged.

## Find a branch or commit

Open **History** next to **Terminal** in the bottom panel. If the panel is
closed, use **Show history** in the sidebar or choose **Git → Show History**.
Drag the top edge to resize the graph and commit list. In a narrow workspace,
use **Show branches** or **Hide branches** to switch views.

1. Find a branch by name or tip hash. In Git the check mark identifies the
   checked out branch. Mercurial lists branch heads and bookmarks separately.
   Select a row to see its ancestors without switching the working copy.
   **All branches** restores the combined history. In Git this includes local
   and remote-tracking branches, tags and HEAD. The log uses local data.
2. Filter commits by subject, author, email, ref or hash. Both search boxes
   ignore case and have independent `.*` regular expression toggles.
   Try `^feature/` for branch names or `fix|revert` for commits.
3. The log initially shows up to 250 commits. A search automatically scans
   older batches until it finds at least 250 matches or exhausts the scope.
   A plus sign means more history is available. Use **Load older commits**
   to continue. Clearing the search restores the unfiltered log.
4. Select a commit to inspect its message and files. Select a file to see
   its diff. A ring marks a merge. Its file list and diff use the first parent.
   Graph lines connect visible direct parents. Filtering can leave gaps.

## Delete a local Git branch

In **History**, click the trash icon beside a branch under **Local**. Check the
branch name and repository path, then choose **Delete**. If you delete the
branch you were viewing, the log returns to **All branches**.

JetaProg uses `git branch -d`. Git checks that the branch is merged into its
upstream, or into HEAD if it has no upstream. Switch to another branch first
if the branch you want to delete is checked out. Remote branches are unchanged.

## Merge or rebase in Git

Check out the branch you want to change using the toolbar. Commit or stash
tracked changes first. Select a different branch in the log and review the
direction and repository path in the dialog.

- **Merge…** brings the selected branch into the checked out branch.
  Git may fast-forward it.
- **Rebase…** replays the checked out branch onto the selected branch.
  This can change commit IDs. Avoid rebasing work that others depend on.
- **Interactive rebase…** opens the replay plan for up to 250 commits in a
  linear range. Use the arrows to change the order. The first retained commit
  must be a **pick**. **Squash** combines changes and messages with the
  previous commit, **fixup** keeps the previous message, and **drop** omits
  a commit. Review the plan from top to bottom before choosing **Start rebase**.
  If either branch tip has moved, reopen the plan.

JetaProg saves open documents and checks the working tree before starting.
None of these operations pushes to a remote.

## Resolve a paused operation

Select a conflicted file in **Changes**, then choose **Resolve**. In a merge,
the left side shows the current branch and the right side shows the incoming
change. During a rebase, the left side includes changes already replayed onto
the target and the right side shows the commit being replayed.

Edit **Result** in the center or use **Take left**, **Take right** or **Take
both** on the highlighted block. **Show base** reveals the common ancestor
when available. **Save and stage** checks for remaining markers and verifies
that the file and index still match the opened conflict.

The editor handles regular UTF-8 text files with both sides present, up to
2,000,000 bytes per input. For binary files, deletion conflicts, shorter
custom markers or larger files, resolve externally and stage with Git.
Choose **Continue** once the resolutions are staged. A rebase may pause more
than once. **Abort** asks Git to restore the previous state and can discard
resolutions. See [git merge](https://git-scm.com/docs/git-merge) and
[git rebase](https://git-scm.com/docs/git-rebase) for recovery details.
