# Open a remote workspace over SSH

Use **Remote Workspaces** to work on a small folder of text files. JetaProg
opens a local working copy. Editing, search, builds and agents run locally.
Only the SSH terminal runs commands on the remote host. Save your changes and
upload them before testing them there.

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
