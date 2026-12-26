# Jump between projects, sessions and tools

Choose **Navigate → Jump to Workspace…** to see destinations across your open
project windows. You can also choose **Workspace** in **Search Everywhere**.
The **All** tab shows up to six workspace matches alongside code results.

## Find a destination

1. Type part of a name or an abbreviation. For example, type `Services tskr`
   to find `TaskRunner.kt` in the open `Services` project, even if the file
   has no editor tab. Check the project and directory under the filename.
2. Move with the arrow keys or **Page Up** and **Page Down**. Choose
   **Show more results** to load another page of matching files.
3. Press **Enter** or click a row to switch to its project window and open the
   destination. Press **Esc** to dismiss the list.

In Search Everywhere, **Tab** and **Shift+Tab** cycle through categories.
To change or remove the shortcut for **Jump to Workspace**, open
[Settings → Keymap](change-keymap.md).

## See what needs attention

- Search for a main agent or a worktree by title or branch. Labels such as
  **Needs you**, **Running** and **Review** show the session's current state.
  The Workspace tab also checks for kept worktrees. Archived chats are outside
  the search.
- Select a terminal by name. A restored tab waits for you to choose
  **Start new shell** or [**Reconnect**](workspace-layouts.md#keep-a-shell-running-across-ide-restarts).
- Find a running Gradle task, run configuration, server or debugger to open its
  panel. You can also return to a split pane, the current sidebar or the
  selected bottom panel.

Recent projects can appear even when closed. Selecting one uses the usual
project opening flow. Open the project to search its files and sessions.

## Keep favorites across restarts

Click the star beside a result to pin it. Click again to unpin it. Clear the
query to see available pins first, followed by recent jumps and then work
that needs attention or is running.

JetaProg saves pins and the last 40 distinct destinations in the private
`workspace-recovery.json` of the project where you started the search.
Jump history stores destination identifiers, including file paths and stable
terminal IDs. It omits search text, conversation content and shell output.
