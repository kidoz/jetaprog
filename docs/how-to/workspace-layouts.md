# Split the workspace and save layouts

Use **View → Workspace Layouts…** to keep tools beside or below the main
pane. For example, keep your editor on the left with an agent above a terminal
on the right.

## Set up a split

1. Choose **Right** or **Below**, then select **Agent**, **Terminal**, **Diff**
   or **Browser**. The tool opens as soon as you select it.
2. Drag the divider to adjust the size. With the divider focused, use the arrow
   keys to resize it. Double-click the divider or press Enter to reset it to 50%.
3. Use **+** in a pane header to add another tool on its right or below it.
   Repeat in either pane. Each of the four tools can appear once.
4. Drag a pane's dotted handle onto a different pane to swap their positions.
   You can also select an already visible tool from the pane menu to swap.
   Close a pane with **×** and its neighbor expands into the freed space.

The orientation button moves the whole tool group beside or below the editor.
Choosing a tool in **Workspace Layouts…** replaces the group with that one
tool. Save the group first if you want to reuse it.

If the panes no longer fit side by side, JetaProg stacks them when space allows.
In a smaller window, use **Back to main pane** and **Show** to switch between
them. A nested group that no longer fits has a **Show** menu for its tools.
Enlarging the window restores the preferred arrangement.

## Reorder tabs

Drag a file tab onto another file tab to move it to that position. The same
gesture works within the terminal tab strip. The active document or shell
stays selected. Drop outside the strip to cancel.

## Save a coding layout and a review layout

1. Open **Agent** on the right. Arrange the sidebar and bottom panel.
2. Open **Workspace Layouts…** again, enter `Coding` under **Save current layout
   as**, then choose **Save layout**.
3. Select **Below** and **Diff**. Pick a changed file in the split. Staged
   changes have a **Staged** label.
4. Open **Workspace Layouts…** and save this arrangement as `Review`. Use
   **Restore** beside either name to switch back.

Each name saves the current arrangement for this project, including panel sizes,
visible tools, agent docking and nested divider positions. Switching layouts keeps your current
files and conversations. Type an existing name to **Replace layout**, or use the
remove button beside its name to delete the preset.

You can [assign a shortcut](change-keymap.md) to **Workspace Layouts**.

## Reopen the project

JetaProg remembers the last split even if you never name a layout. It restores
editor tabs and agent drafts through their existing recovery settings. The diff
pane looks for the last selected change and falls back to another available change.

Restored ordinary terminal tabs show their working directories. Choose **Start new shell**
to start a fresh system shell in one tab. If its directory no longer exists or
was remote, the shell starts in the project directory. To use a specific profile,
open a new tab from the [terminal profile menu](../reference/ide.md#integrated-terminal).

JetaProg stores layout presets, split preferences, the last diff selection and
terminal tab metadata in `workspace-recovery.json` in your private per-project
user data. It saves terminal directories, custom labels, the selected tab and
persistent session IDs. It does not save shell commands, environment variables
or terminal output in that file.

## Keep a shell running across IDE restarts

On macOS or Linux with GNU Screen available, open the arrow beside **+** in the
terminal tab strip and choose **Persistent shell**. This starts a new shell in
the project directory. Ordinary tabs keep their usual behavior.

- Close the project or quit JetaProg to leave the shell and its jobs running.
  Reopen the project, select the terminal tab and choose **Reconnect**.
  GNU Screen retains the live process and its environment. JetaProg never
  replays commands.
- Close the terminal tab and confirm to end its session. Closing the workspace
  pane only hides the terminal.
- A computer restart or an exited shell ends the session. If reconnecting finds
  that the session has ended, choose **Start new shell**.

The persistent option requires an executable `screen` in `/usr/bin`,
`/opt/homebrew/bin` or `/usr/local/bin`. It is unavailable on Windows.

## Read a web page

In **Browser**, enter an HTTP or HTTPS address and press Enter or choose **Go**.
The reader displays text and links from pages up to 1 MiB. It skips scripts and
images. Use **Open externally** for interactive sites. Back and Forward use
in-memory history. Reopening the project starts with an empty reader and sends
no web request.
