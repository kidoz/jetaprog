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
5. Choose **Download … and open**. JetaProg saves the incoming files, then
   opens the copy as a project. Review the project before granting trust.

## Work on the copy

Click **SSH · Local copy** in the status bar to return to the saved connection.
Choose **Open SSH terminal** to run commands in the remote directory. Opening
the project again leaves SSH disconnected until you request a connection.

Save any edits and compare again before transferring files.

| Result | Action |
| --- | --- |
| Remote change | Download the listed incoming files together. |
| Upload | Click next to the saved local file to send just that file. The list refreshes afterward. |
| Both changed | Keep a backup of each version and merge manually. Use the SSH terminal to inspect the remote version. |
| Missing on one side | Check for a deletion, rename or excluded file. Restore the missing version manually if needed. |

JetaProg skips conflicts and never propagates deletions. Once both versions
match, compare again to record the common version. If a transfer stops, compare
again to see which files still differ. Completed changes remain in place.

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
with the destination, folder paths, port and file hashes. OpenSSH manages
authentication. To remove a copy, back up unsent edits, close the project
and remove that connection's directory locally. Remote files are unaffected.
