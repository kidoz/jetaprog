# Choose when the editor saves files

Open **File → Settings → Editor → Automatic Saving**. Choose **User** for
all projects or **Workspace** for the current project. Select **Apply** to
try your settings or **OK** to save them and close Settings.

With **Auto-Save** enabled, Run, Debug and Build wait for modified project
files to be saved. You can also choose any combination of these triggers.

| Setting | Default | What happens |
| --- | --- | --- |
| Save After Editing | On, 1,000 ms | Each file saves after its own delay. Typing in another tab leaves the first file’s timer running. |
| Save on Focus Loss | On | Switching to another application saves modified files in open projects. Focusing a built-in shell saves files in its project. |
| Save When Idle | Off, 15 seconds | Keyboard or mouse activity in any IDE window restarts the wait. The interval can be 1–300 seconds. |

For IntelliJ-style timing, leave **Auto-Save** and **Save on Focus Loss**
on, then clear **Save After Editing**. Enable **Save When Idle** if you
also want saves during a pause. To turn off background saving
while keeping automatic saves before launches, clear all three optional triggers.

With **Auto-Save** off, a launch with modified files asks you to **Save and
Continue** or cancel. **File → Save** still saves the active file. Existing
close and version control workflows can also ask to save or save files.

## If a launch stops

Check the files named in the notification. Confirm or cancel pending
replacements, resolve external edits, or use **Save As** for a missing
file. Retry the launch after resolving the issue. Files already saved
remain on disk. A failed write leaves your edits in the editor.

**Save Actions** controls whitespace cleanup and the final newline.
Automatic saves preserve indentation on blank lines and spaces at the
caret. They skip trimming files containing triple double quotes to avoid
changing multiline strings. An explicit save applies the configured cleanup.
