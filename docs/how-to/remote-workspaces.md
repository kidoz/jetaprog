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
| Agent | Open projects report live SSH chat activity across IDE windows. **View agent** or **Review request** takes you to the owning window. **Stop agent** cancels the turn. **Disconnect** ends the connection. **Resume agent** requests the same session when the loaded adapter can restore it. |
| Pending sync | Open the count to [resume a draft or verify a transfer](#recover-pending-work). You can inspect saved results and discard items offline. |
| Last review | Counts reflect saved files at the displayed time. **Compare files** reads eligible text and opens the transfer review. Choose what to transfer there. |

Opening the dashboard starts no SSH connections. Check times include connection
setup and expire when you leave the dashboard. A successful check does not
refresh file counts or connect an agent. The agent indicator covers the SSH
chat in the Agent panel. Interactive CLI sessions stay in their terminal tabs.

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
   tool activity. Review any permission request before choosing **Allow once**
   or **Deny**. **Stop** requests cancellation of the current turn.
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
`recovery.json` holds the recovery entries. Files named `draft-*.json` can
contain edited source text. Each workspace can hold 12 MiB of draft records.
Files named `upload-*.json` and `download-*.json` contain paths and hashes
for verification. These local records are unencrypted.
OpenSSH manages authentication. To remove a copy, back up unsent edits, close the project
and remove that connection's directory locally. Remote files are unaffected.
