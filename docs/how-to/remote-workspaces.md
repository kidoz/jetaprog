# Open a remote workspace over SSH

Use **Remote Workspaces** to work on a small folder of text files. JetaProg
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
4. Choose **Connect and compare**. This reads eligible remote text into memory
   and compares it with saved local files. Review the paths and skipped count.
5. Select the files to keep locally, then choose **Download … and open**.
   JetaProg saves only the checked incoming files, then
   opens the copy as a project. Review the project before granting trust.

## Check saved workspaces

Open **File → Remote Dashboard…**, search for **Remote Dashboard** in the
command palette, or choose **Dashboard** in **Remote Workspaces**. The current
copy comes first. Filter by SSH host, port or remote folder and select a row
to see its actions. **Open local copy** works offline.

| What you see | How to use it |
| --- | --- |
| SSH | **Check SSH** verifies OpenSSH, Python and access to the saved folder without scanning project files. **Check all** checks up to three folders at a time. With a filter, **Check filtered** only contacts matching destinations. Correct the reported problem and choose **Retry SSH**. |
| Agent | Open projects report live SSH chat activity across IDE windows. **View agent** or **Review request** takes you to the owning window. **Stop agent** cancels the turn. **Disconnect** ends the connection. **Resume agent** requests the same session when the loaded adapter can restore it. |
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
   may already be saved locally. Compare again before retrying.

To keep one entire file, **Use local…** uploads the saved local version and
**Use remote…** downloads the reviewed remote version. Check the destination
on the confirmation button.

Bulk downloads skip conflicts and never propagate deletions. Before downloading,
JetaProg checks the selected remote files against the snapshot and verifies
the saved local copies. Uploads check the remote destination before replacing
it. Save or close dirty tabs before resolving. If a transfer stops, compare
again to see which files still differ. Completed changes remain in place.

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
and time. Two other files beside the project can contain source text.
`merge-bases.json` caches up to 12 MiB of common text for future comparisons.
`recovery.json` holds the recovery entries. These local files are unencrypted.
OpenSSH manages authentication. To remove a copy, back up unsent edits, close the project
and remove that connection's directory locally. Remote files are unaffected.
