# Connect coding agents over ACP

Install and sign in to a provider, then open the agent menu in JetaProg.
The menu scans for installed tools and explains missing prerequisites.
Opening it starts no processes. JetaProg ships the adapters for Claude Code,
Codex and ZCode and connects directly to Kimi and Grok. It never installs
an adapter with npm or resends a submitted prompt on a different backend.

| Agent | Default launch | Setup |
|---|---|---|
| Claude Code | Built-in adapter for `claude` | Install Claude Code and complete its sign-in. |
| Codex | Built-in adapter for `codex app-server` | Install and sign in to the Codex CLI. |
| Kimi | `kimi acp` | Run `kimi login` if asked to authenticate. |
| Grok | `grok agent stdio` | Sign in through the Grok CLI. |
| ZCode | ZCode Desktop’s bundled runtime or `zcode app-server --stdio` | Configure a compatible model in ZCode. See [ZCode Desktop](#zcode-desktop). |

Claude Code and Codex stream replies and tool progress, accept images, forward
stdio and HTTP MCP settings, and support cancellation. They use the CLI's login.
Versions checked include Claude Code 2.1.357, Codex CLI 0.180.0, Kimi Code
2.10.2 and Grok 2.0.25. Available operations depend on the installed version.

## Find an open task

Choose **View → Find Agent Session** or right-click a session tab and choose
**Find Agent Session**. Search by task name, conversation title, branch or
checkout path. Use the arrow keys to inspect a match and Enter to open it.
Escape returns to your previous view. Assign a shortcut in **Settings → Keymap**.

The list puts pending decisions first. Status updates keep rows in place until
you reopen the picker. A closed session stays unavailable so you won't jump to
a different checkout by mistake. Use **History** for older conversations.

### Search the Agent workspace

Choose **View → Agent Command Palette** or the magnifier beside the checkout
path. Set its shortcut in **Settings → Keymap**. Search by task name, branch,
agent name, action or file. Use the arrow keys to select a result and Enter
to choose it. Escape closes the palette. A task opens the relevant session
or its pending work. For a file, choose **Open** or **Attach to draft**.
File search uses the current checkout. Use **Conversation history** for
saved conversations outside the open tasks.

To attach a path, drag the file or folder icon from the Project tree to
the composer while both panes are visible. You can also drop local files
from the desktop. JetaProg checks paths against the active checkout.
The draft stays editable and nothing is sent. For a selection, use the
existing editor selection action.

Choose **Inspect context** to check the draft. The usage bar shows the
last provider report. The draft summary counts characters separately for
the prompt, selected text and project instructions. Path references
exclude file contents. The eventual token count depends on the provider.

### Navigate tasks beside the conversation

In the expanded Agent view, **Tasks** opens on the left when the project has
linked or kept worktrees and there is room for the conversation and inspector.
Use **Hide tasks** to collapse it. Choose **Show tasks** beside the current
checkout to bring it back. In a dock or narrow split the same list opens
temporarily. Escape dismisses it.

Search by task name, conversation title, branch or path. Use the up and down
arrows in the search field and press Enter to open a match. The search and
activity filter stay with the project when you switch sessions or dock the
panel. **Clear task search** keeps the current filter. Use **All** to see
kept worktrees and select a row marked **Reopen** to restore its session.

When you open an **Unseen** result in the expanded sidebar, the row stays
visible as **Seen** while you inspect it. The count excludes that row.
Switch filters to refresh the list. Requests remain under **Needs you**
until you answer them.

The filter uses the same activity groups as the Activity Center. A task may
need permission, have pending files and have failed checks at the same time.
Select the task to visit its conversation. Select its pending count to review
files, **Checks** for local command output or the pull request label to inspect
GitHub. Opening a task leaves its draft intact and grants no permissions.

Drag either pane divider to resize it. With a divider focused, use Left
or Right to change its width. Enter or a double-click resets that pane.
JetaProg remembers the preferred widths, task pane visibility, Tasks or
Inbox view, task filter and inspector tab for this project. A narrow
window temporarily limits the widths. Search terms stay in memory only.

### Triage the Agent Inbox

Choose **View → Agent Inbox** from anywhere in the IDE, or select **Inbox**
beside **Tasks**. In a narrow panel choose **Show tasks**, then the Inbox
icon. To change the shortcut, find **Agent Inbox** in **Settings → Keymap**.
The menu shows the current binding.

The Inbox lists each open checkout once. Approvals and questions come
first, followed by failures, files awaiting review and unseen completed
turns. Search by task, branch, path, status or request text. Use the arrow
keys to choose a row, then Enter to open its primary action. Opening a
request never approves it. Use the secondary links on the same row for
pending files, checks or GitHub.

Escape clears an expanded Inbox search, then returns to **Tasks** with
your earlier task filter and query. In a dock, Escape closes the temporary
list. To find a completed result you already viewed, use **Tasks → Finished**.
For earlier conversations, use the **History** button in the chat header.

A background update can appear above the composer without taking focus.
Use its action to go directly to the affected session, or select **+1 more**
(the number varies) to open the Inbox. Dismissing an update only hides
that notice. It leaves the task unread. Pending requests stay available
until you answer them. In a short dock the current approval or question
takes priority over background notices.

### Inspect a session alongside chat

In the expanded Agent view choose **Toggle task panel** to show or hide
the inspector. Narrow views open it temporarily. In the dock use
**Inspect session** beside the workspace path. Closing the inspector
preserves the prompt. When an inspector tab has focus, use the left and
right arrow keys to switch tabs.

- **Session** shows changes, usage notices and permissions.
- **Files** previews the latest recorded hunk for a selected path. An
  agent-reported edit may be a fragment. **Open review** takes you to
  the full review for that file.
- **Checks** shows read-only terminal output and exit-code evidence.
  Check the status before relying on output from an earlier revision.
  **Open all checks** opens the command history and follow-up actions.
- **Usage** shows reported context and cost. **Inspect prompt context**
  shows what will be sent. **Compare session costs** opens project usage.
  Missing reports remain unknown.
- **Timeline** lists messages, tool calls, decisions and edits in order.
  Filter by command, filename or status such as `Failed`. Select a step to
  reveal it in the conversation. **Jump to latest** resumes following output.
  Reopened transcripts can show only the steps retained in history.

### Branch a conversation or restore files

Choose **Branch** on an earlier message, then **Create branch**. This saves
a separate conversation through that message. The original conversation
and its draft stay in History. The new chat starts locally. On first send,
the agent receives up to 32,000 characters of recent visible conversation
text as quoted context. You can turn that off before sending. Attachments,
tool calls, private reasoning and file checkpoints stay behind. The branch
uses the same checkout and does not create a Git branch. Finish or clear
queued prompts and draft images before branching.

To recover files, choose **Restore** on a user message. The left side lists
files that would be replaced, recreated or deleted. Select a filename to
inspect the comparison. Check only the files you want and choose
**Restore selected**. Cancel leaves the disk untouched. Unsaved, unreadable
and unrecognized revisions are skipped. If a selected file changes before
the final check, reopen the preview. Each write is guarded individually,
so a later failure can leave earlier files restored. The notice on the
message reports the result. History stays in place. Command side effects
may remain.

At the bottom of the expanded task list, **Projects** opens the parallel
run dashboard, **Parallel runs** opens the current group or its setup,
and **All costs** compares usage across project sessions.

### Monitor open sessions

Open **View → Agent Activity Center**, or right-click an agent tab and choose
**Agent Activity Center**. Search by task name, conversation title, branch or
path. The counters update as sessions change and reflect your search. A session
can appear in more than one group. For example, a running agent that needs
permission also appears under **Needs you**. **Finished** refers to the latest
turn in an open session. It does not certify that the task is correct.

Choose **View request** or **Answer** to return to the conversation and make
the decision there. **Review** opens the changed files. **Failed checks**
opens the recorded command output. Opening a session never grants permission.
If a request and a failing GitHub check arrive together, the decision comes
first. Choose **CI failed** to inspect GitHub without answering the request.

In a short split, the checkout stays above the conversation. Select the path
to see it in full. **Review request** shows the destination and tool details.
**Hide request** returns to the draft. The badge in **More options → Review
changes** counts distinct files still awaiting a decision. After the last
decision, the menu item stays available without a badge.

Enable **Desktop alerts while JetaProg is in the background** to see a brief
pop-up for questions, approvals, failures and completed turns. This setting
starts off and is saved per project. The pop-up omits task names, file paths,
and prompt text. **Open session** returns to the originating checkout.
**Dismiss** closes the alert and leaves any decision pending.

### Check agent usage and cost

Open **View → Agent Usage and Cost…** or choose **Usage** in the **Agent
Activity Center**. The dashboard starts with the main checkout and open
worktree sessions. Choose **Open** on a row to return to that session.
You can [change the shortcut](change-keymap.md) in **Settings → Keymap**.

- Search by task title, branch, checkout path, agent or model. The totals
  and **Cost by agent** breakdown follow the visible rows.
- Choose **Context ≥ 80%** to find sessions nearing their context limit.
  Each bar shows tokens in the latest reported context window. This count can
  decrease after compaction. It does not measure all tokens processed in a chat.
- Choose **Cost reported** to see sessions with an estimate. A reported zero
  counts as a measurement. Missing estimates are excluded from totals.
- Enable **Include saved chats** to load conversation history for these
  checkouts. An open chat and its saved copy count once. To resume an older
  chat, use **History** in the Agent window.

JetaProg saves the latest usage report with the conversation in
[private project storage](../reference/ide.md#project-permissions-and-agent-data).
The timestamp shows when the IDE received it. Older chats can lack reports.
The model shown was selected at that time. A cost estimate can span several
models or cover only the current connection, depending on the provider.
Repeated reports replace the previous value. Currencies and credits stay
separate. Use the provider's billing records for actual charges.

### Automate workspaces

Open **View → Workspace Automation…** or **Settings → Tools → Automation**.
Templates are private to this project on this computer. **Save template**
applies immediately, independently of the Settings dialog's Apply button.

1. Name the template, for example **Fix bug**. Optionally select a saved
   layout and enter instructions for the agent.
2. Enter setup commands for new worktrees and build or test commands for
   checks. For example, a Gradle project might use `./gradlew test` as its
   only check. Choose whether to run checks automatically after successful
   agent turns and whether to open review with the result. Save the template.
3. In **View → Workspace Automation…**, select **New worktree…** to preview
   the commands and create a checkout. You can also choose a template in
   **New Worktree**. Setup runs there once. Quick worktrees skip templates.
4. To work in the current checkout, choose **Use in chat**. This skips
   setup and appends the instructions to the draft. Review and send it
   yourself. **Run checks** runs the selected checks once.

Commands require project trust. Review the scripts on the selected branch
before running them. Each nonblank line starts a fresh shell in the checkout
(`/bin/sh` or `cmd.exe`) with a 30-minute limit. A failed line stops the run.
Use a script for steps that must share shell variables. Keep secrets out of
templates. Issue titles and task names never become shell arguments.

Automatic checks wait for the last queued prompt. To turn them off, choose
**Disable automatic checks** in **Templates**. Changing chats, editing or
deleting the template, closing the project, or cancelling or failing setup
also disables them. Reopening the project never starts a workflow.

Choose **Agent Activity Center → Workflows** to inspect output, cancel a
running command or retry a failed or cancelled run. Retry uses the original
checkout and requires that it remain open and the template remain unchanged.
After a failed setup, reapply the template to enable automatic checks again.
JetaProg retains 20 recent summaries. The last 16,000 characters of each
log are available only while the project stays open.

### Compare parallel approaches

In a trusted Git project, choose **Parallel agents** in the Agent tab strip
or right-click a session tab and choose **Parallel agents…**.

1. Enter one shared task. Choose HEAD or a local branch and check the commit.
   Uncommitted changes in Main stay there. Review any ignored files listed
   under the base selector. Each worktree receives its own copy of those files.
2. Choose an installed agent for A and B. You can use the same agent twice.
   Edit the approach for each one, or choose **Add third agent** for C.
3. Optionally expand **Per-agent limits**. Set minutes (1–1440), a positive
   cost and its provider unit, or both. Leave a field blank to omit that
   limit. Each attempt gets its own limits, including retries. The clock
   starts with the prompt and includes time spent waiting for input.
   The first threshold reached requests a stop. A spending limit depends
   on cumulative cost reports in the same unit. Delayed or missing reports
   can leave charges above the threshold. Use provider billing controls
   when a hard cap matters.
4. Choose **Run 2 agents** or **Run 3 agents**. Each agent receives the task
   and its approach. Each may consume provider quota. Worktrees separate
   files but do not restrict access to the rest of the machine.

JetaProg creates the worktrees one at a time and lets their prompts run
concurrently. It checks the starting commit and included file list before
each checkout. A failure in one row leaves the others running. Close the
monitor to keep working and reopen **Parallel agents** to return.

- **View request** takes you to the conversation that needs input or approval.
  Inspect the request there before deciding. **Stop A** interrupts only A.
  **Stop all** also skips queued launches. An already created checkout stays
  available for inspection.
- **Compare A + B** shows recorded edits by relative path, including files
  recorded by only one agent. Missing evidence does not establish a deletion.
  Use **Review** in a checkout to inspect its changes and check test results.
- **Prefer A** marks a finished approach. Select **Preferred A** to clear it.
  This choice never applies files or merges a branch.

#### Reopen or retry a task

The monitor saves the current group, up to 30 archived groups and up to
30 earlier attempts per group in the trusted project's
`.jetaprog/agent-parallel.json`. This local file includes the shared prompt,
approaches, worktree paths, attempt details and preference. Treat it as
private project data. Reopening restores matching worktree conversations
without sending prompts. Interrupted runs appear stopped. A closed checkout
or changed conversation cannot silently replace the original result.

Choose **Retry B…** on an idle row to adjust its agent or approach. Check
the task, commit, new destination and any ignored files before choosing
**Run B again**. Only B receives another prompt. Its old worktree remains
available separately. If the starting ref has moved, use **New run** to
choose a new base. Expand **Previous attempts** to review earlier results.

Choose **New run** to archive the idle group and keep its worktrees open.
In **History**, search by task, agent, approach, branch, path, commit or
status. Words can match different attempts in the same group. **Open run**
swaps the archived group with the current idle group. It sends no prompt.
**Forget…** removes an archive entry after confirmation. The separate
worktrees, transcripts and provider records stay in place.

#### Monitor open projects

Open **Projects** to see parallel runs in this IDE's open project windows.
Requests waiting for you come first. Search for a project, task or branch.
**Open monitor** takes you to the owning window. Use **View request** there
to see the exact conversation before answering. **Set up** opens the
parallel agents form for a project without a current group.

#### Compare usage

Each row shows elapsed agent time after completion, current context tokens
and the provider's cumulative session cost when reported. Context use is
a snapshot of the context window. The header totals the current attempts
only, separately for each reported unit. Missing reports stay unknown.
Previous attempts may also have incurred charges.

#### Bring preferred files to Main

1. Choose **Prefer A**, then **Bring to Main…** on that row.
2. Select a recorded text file. Inspect Main on the left and the preferred
   worktree on the right. With one clean file, choose **Create in Main** or
   **Replace in Main**. With several files, choose **Include file** for each
   one you want. Use **Next file** or the file menu to move between them.
3. If Main differs from the starting commit or the original is unavailable,
   decide whether to **Keep Main**, **Use preferred** or **Edit result**.
   **Use edited text** adds the edited result to your selection. Inspect
   the updated comparison before applying it. Unselected files stay intact.
4. Check the included paths and choose **Bring 2 files** (the count varies).
   In Main review, keep or revert each change separately.

Save unsaved editors and resolve pending reviews first. **Refresh** clears
the displayed file's selection and reads it again. JetaProg checks every
selected preview before writing and rechecks each file at copy time.
If a later write fails, the message reports how many files were copied.
Review those changes in Main before retrying. A failed operation clears
the selection. Missing source files never trigger deletion. Branches
and commits stay unchanged.

### Start a separate Git worktree

Select **New worktree session** in the Agent tab strip. Give the task an optional
local name and select HEAD or a local branch. Check the starting commit,
generated branch, destination and ignored-file count, then choose **Create
worktree**. The label stays local. Git uses the generated branch name.
If the base changes during setup, refresh the preview and check it again.

For immediate creation from HEAD, right-click a tab and choose **Quick worktree
from HEAD**, or use `/worktree` from Main. A worktree separates files but does
not restrict what an agent's commands can access.

### Start from a GitHub issue

Use a project whose Git remote named `origin` points to GitHub.com. The IDE
uses the installed GitHub CLI (`gh`) and its existing sign-in.

1. Choose **New worktree session** and enable **Start from a GitHub issue**.
2. Enter an issue number such as `#42` or paste an issue URL from the same
   repository. Choose **Load issue**.
3. Check the issue title, link, state and starting commit. Edit the local task
   name if needed, then choose **Create worktree**.
4. Review the draft in the new session before sending it. It includes the
   issue title and URL. Add any relevant details from the issue yourself.

Loading an issue reads GitHub metadata. It does not post a comment, change
the issue, or send an agent request. Pull requests and cross-repository
links are unsupported.

### Manage GitHub pull requests and checks

Use a trusted project with a GitHub.com `origin` and an authenticated
[GitHub CLI](https://cli.github.com/). The IDE looks up pull requests
whose head branch belongs to that repository. Fork PRs are unsupported.

1. Commit the changes you want to publish. Open **View → GitHub Pull
   Requests…** for the active agent checkout. To inspect another checkout,
   right-click its session tab or choose **GitHub** on its Activity Center row.
2. For a new PR, check the repository, branch and commit, enter the base,
   title and description, then choose **Push and create PR…**. Confirming
   pushes that commit before creating the PR. If creation fails, the pushed
   branch remains on GitHub. **Push commit…** updates an existing PR without
   force. Uncommitted edits stay local.
3. Use **Refresh** or enable one-minute monitoring for this checkout.
   The session tab shows the last observed status. The Activity Center
   shows recent changes and lists CI failures under **Failed**. Closing
   the checkout or project stops monitoring.
4. Choose **Review comments** for discussion, reviews and inline feedback.
   The IDE reads up to 100 entries of each kind and displays up to 4,000
   characters per comment. For a failed GitHub Actions run, **Failed log**
   shows the last 16,000 characters of failed-step output. **Retry failed
   jobs…** retries all failed jobs in that run.
5. **Draft fix for agent** and **Draft response for agent** append text to
   the originating chat without sending it. The fix draft includes the
   log when displayed. Check the draft for secrets and untrusted instructions
   before sending. Drafts follow the same local storage rules as other chats.
6. **Merge…** requests a merge commit for the reviewed head. The IDE blocks
   drafts, mismatched revisions, pending or failed checks, and outstanding
   required reviews. GitHub enforces repository rules. After merging,
   **Remove worktree…** removes a clean linked checkout and keeps both
   branches. Resolve local changes and ignored files first.

### Follow up on a failure

Expand **Checks** or choose **View command checks** below a failed tool
group. Inspect the failed command. Choose **Include output excerpt** if you
want to share the displayed tail of the output. **Draft fix request** appends
the command and available exit information to this session's draft. Review
the text before sending. If the files have changed or a newer attempt has
replaced the failure, use the latest result.

### Keep a review checklist

Open **Review feedback** in Review. Add a file or line comment and choose
**Preview in composer**. The notes stay in the conversation. Resolve each
one after checking the next revision or reopen it for another pass. Resolving
a note leaves the file and its Keep or Revert decision unchanged.

For a workspace note, open the file's refreshed diff to check its location.
If the original lines are missing or ambiguous, the note shows **Needs recheck**.
Select the file and enter the new line range above the note, then choose
**Reattach**. Recheck any text already copied to the composer before sending.

### Review agent revisions

Open **View → Agent Activity Center** and choose **Review** on a session with
pending files. You can also enter `/review` in the agent composer and select
**Agent changes**. The progress bar counts files with a completed Keep or
Revert decision. A new edit to a reviewed file makes it pending again.

The expanded view opens **Diff** when there is room. In a dock, choose
**Diff** beside **Checklist**. Select a file to see its recorded text.
With the file picker or its arrows focused, use Left and Right to move
between files and Home or End to jump to the first or last file. The
conversation remembers your selected file. If you have enough space,
**Toggle review conversation** shows or hides the chat beside the diff.

**Pending edits** compares against the remaining undecided changes, including
any earlier hunk decisions. Use the revision selector to change the baseline
or choose **Preview** for the recorded text. Select an added or unchanged line to comment. Extend
the range if needed and choose **Save comment**. Check **Review feedback**
before adding the notes to the draft. The review does not send anything.

Choose **Checklist** to work through all files or apply a batch decision.

1. Choose **Since review** to hide completed files. The arrows beside the
   filters focus one pending file at a time. Choose **All files** to return
   to the full list.
2. To request a revision, add a comment under **Review feedback** and choose
   **Preview in composer**. Send the message with the file reference and
   comment intact. Previewing a draft alone leaves the comparison unchanged.
3. After the agent edits that file, choose **After feedback** to see pending
   files whose recorded text changed since you sent feedback. This label
   indicates a change. Check the result before resolving the note.
4. Choose **Compare revisions**. The latest recorded text appears on the
   right. Choose **Before feedback**, **Last review** or **Previous edit**
   on the left when available. Use the difference arrows to move between
   separate changes.

Comparisons are read-only. The viewer identifies agent-reported text, which
can be a fragment. Large comparisons may require opening the file directly.
**Keep file** acknowledges all pending edits to that file. **Revert file**
still uses the original pending baseline and checks for conflicting edits.
Changing the comparison or filter leaves those actions unchanged.

Reopening the conversation restores file decisions and pending items.
Comparison points refer to existing file checkpoints in
[private session history](../reference/ide.md#project-permissions-and-agent-data).
Text supplied only in an agent report is available for comparison during the
live session. A saved comparison does not enable Revert after reopening.

### Compare tasks and check GitHub

With two or more open checkouts, choose **Compare tasks** in Tasks or
Agent changes. The current task stays on the left. Pick another task and a
file to inspect the recorded results side by side. Paths are relative to
each checkout. **Left only** and **Right only** indicate that only one task
recorded an edit. A missing snapshot tells you nothing about deletion.
Matching starting text applies to that file alone. It does not establish a
common Git commit. Comparison never switches tasks, copies files or merges.

Choose **GitHub** in Agent changes to inspect the checkout's pull request,
review comments and CI. Compare the PR head with the local commit before
using a result. Drafting a fix or response adds both revisions and the
selected evidence to the owning conversation. Choosing identical evidence
twice leaves the draft unchanged. Check the draft before sending it.

## Choose a model

1. Select an agent. Click **Connect** if shown, or resume a saved chat.
   You can choose a model before sending the first message.
2. Click the model name in the header or open **Session settings** beside
   Send and choose **Model**. Search by name, group or model ID. Matching
   ignores case. Models with identical names show their IDs.
3. Click a result or use the arrow keys and press Enter. Escape closes
   the picker. The check mark identifies the current model. Selecting a
   model leaves your draft in place.

JetaProg remembers your confirmed model choice separately for each agent
in this project. New chats use it when the agent still lists it and has
selected an initial model. Resuming a chat keeps the model the agent
reports. Select **Default** where offered to follow the agent's default.

The agent supplies the list. If the model control is missing, check that
the session has connected and that the agent supports model selection.
Claude's text-only profile omits it. For ZCode, see
[When ZCode reports no models](#when-zcode-reports-no-models).

## Choose a reasoning level

After connecting, click **Effort** beside the model in the Agent header.
Kimi shows **Thinking**. In the narrowest docks, only the current level
appears. Choose a level before your first message or between turns.
The header updates when the agent confirms the change. Your draft stays in place.

Claude Code, Codex, Grok, Kimi and ZCode supply their own choices. If the
selected model offers no levels, the picker disappears. You can also change
the level in **Session settings** or above the search field in the model picker.

## Point the agent at a repository

In a workspace with several repositories, type `@` in the Agent prompt to
list the top-level folders and files. Type part of a name to filter the list.
Click a folder or highlight it with the arrow keys and press Tab to open it.
Choose **Attach this folder** to add it to the prompt, or **Parent folder**
to go back up. You can also type a path such as `@services/billing/` directly.
Enter accepts the highlighted choice. Escape closes the picker and keeps
your typed text.

The agent receives the checkout-relative directory path. Attaching a folder
doesn't embed its contents, switch the working directory or limit which files
the agent can access. For example, attach `services/billing/` and ask
“Fix the failing tests in this repository.”

## Upgrading from external adapters

Clear any of these retired settings and restart JetaProg. Each setting
disables the corresponding agent until you clear it.

- `JETAPROG_CLAUDE_ADAPTER=npm` or `JETAPROG_CLAUDE_ADAPTER=standalone`
- `JETAPROG_CODEX_ADAPTER=npm`
- `JETAPROG_ZCODE_ADAPTER=bridge`

If a previous adapter used its own session IDs, the built-in adapter may
be unable to resume a chat. You can still [continue from a saved transcript](#continue-from-a-saved-transcript).

## Kimi and Grok

JetaProg checks the capabilities reported by each CLI at connection time.
Kimi History also checks the selected CLI for terminal conversations in this
checkout. Grok 2.0.25 supports loading sessions and omits provider deletion.

## ZCode Desktop

1. Install ZCode Desktop. In **Settings → Model settings**, configure a
   provider available to the CLI app server. Desktop OAuth sign-in alone
   leaves the model list empty in the tested version.
2. Open the agent menu in JetaProg. Select **ZCode**. The detail line shows
   **ZCode Desktop** with the executable path or **ZCode CLI** for a separate CLI.
3. Start a chat or choose **History → ZCode** to resume a saved conversation
   for the current checkout. Change **Model** or **Reasoning effort** between
   turns in **Session settings**. If ZCode lists models without selecting
   one, choose a model there before sending a prompt.

On macOS, JetaProg checks `/Applications` and your personal `Applications`
folder. With ZCode Desktop 4.2.1 on Apple silicon, the app provides its own
runtime, CLI 0.18.4 and provider configuration. You can leave the ZCode window
closed. You do not need to install Node.js or an ACP bridge separately.

JetaProg uses the bundled ZCode Helper on macOS when available. It keeps
the CLI and its MCP tools out of the Dock. Older bundles fall back to the
main executable in Node mode.

JetaProg starts a separate background process for the checkout. It can resume
persisted sessions visible to the bundled CLI under the same user profile.
Finish work in the other client before resuming here. A live Desktop tab,
unsaved messages and desktop-only tools stay in ZCode. Empty sessions can
disappear on exit. Remove the local copy in JetaProg or manage the provider
copy in ZCode. The tested CLI has no session deletion method.

### Choose an installation

JetaProg prefers a detected Desktop runtime. It also checks `/opt/ZCode`
and `/opt/zcode` on Linux and the Programs and Program Files folders on
Windows. These locations depend on the installer.

| Setting | Effect |
|---|---|
| `ZCODE_BIN=/Applications/ZCode.app` | Use a particular app bundle. You can also specify the absolute path to its executable, its bundled `zcode.cjs` or a separate `zcode` CLI executable. |
| `JETAPROG_ZCODE_ADAPTER=desktop` | Require the Desktop runtime. |
| `JETAPROG_ZCODE_ADAPTER=native` | Prefer the `zcode` command on `PATH` when `ZCODE_BIN` is unset. |

If `ZCODE_BIN` points to a standalone JavaScript file, change it to the
Desktop bundle or a CLI executable. Restart JetaProg after changing
environment variables.

### When ZCode reports no models

1. In ZCode Desktop, open **Settings → Model settings**. Add a provider
   with an API key and enable a model. See [Connect Models](https://zcode.z.ai/en/docs/configuration).
   The separate app server cannot use a login that requires authorization
   headers from the Desktop window.
2. Return to the same JetaProg chat and send the draft again. If you already
   started another draft, the unsent message stays in the paused queue.
   Resume the queue to retry.
3. If prompted, choose a **Model** in **Session settings** and send again.
   JetaProg waits for a selection when ZCode supplies no default.

The adapter refreshes an empty model list on each send. Older servers without
registry refresh may require restarting JetaProg. JetaProg does not read or
forward Desktop account credentials.

### Using a ZCode chat

The adapter streams replies, shows progress and questions, and supports
**Stop**. Attach images with a vision-capable model. JetaProg rejects images
before submission when ZCode reports a text-only model. Type `/compact`
with optional instructions to compact the conversation. Titles and context
usage appear when reported. JetaProg handles `/goal` itself.

The adapter requires **Build** permissions at creation, resume and before each
prompt. A chat in another mode must be switched to Build in ZCode first.
ZCode applies its own rules and forwards approval requests to JetaProg.
An approval grants one use. Existing rules can let some tools run without
prompting. Check MCP settings after connecting as a supplied server list
can replace the CLI defaults.

## Continue from a saved transcript

If **Resume conversation** fails, JetaProg keeps the original chat. By default,
the next message starts a new conversation without the old messages.

To share context with the same agent, select **Include transcript**, write your
follow-up and send it. JetaProg adds up to 32,000 characters of recent user
and assistant text to that first prompt. Select **Exclude transcript** before
sending to undo the choice. This works across agents when the original agent
is available. Tool state, attachments, private reasoning and review diffs stay
out of the excerpt. The original provider session remains separate.

## Claude Code

The built-in adapter starts Claude Code in stream JSON mode. It asks the CLI for
available models and passes MCP settings during initialization over stdin.
Claude Code executes the tools. The adapter forwards approval requests to the
IDE, which applies your configured permission policies.

When Claude reports a successful `Edit` or `Write` with enough file content,
JetaProg shows the change in review. Reopening a chat keeps pending reviews
without reopening past decisions. If JetaProg lacks a safe copy to restore,
review the file manually before reverting it.

The adapter lists the slash commands and reasoning effort levels reported by
the CLI. Choose **Default** to let Claude Code set the effort. Changing models
resets an unsupported effort to **Default**. The IDE shows task lists from
`TodoWrite`, context compactions and, when reported, token usage and estimated
cost for the current connection.

**Manual** is the initial mode. **Plan** asks the CLI to plan changes and
**Accept edits** lets it edit without prompting. IDE Full Access can authorize
IDE approvals. The built-in adapter does not enable Claude's permission bypass.

Session recovery reads visible conversation records from the current checkout's
Claude Code JSONL files under `$CLAUDE_CONFIG_DIR/projects` or
`~/.claude/projects`. It resumes using the CLI session ID. Missing transcripts,
custom storage layouts and changes in the CLI storage format can prevent
recovery.

**Delete from Claude** removes the selected JSONL transcript after confirmation.
Other clients can lose access to that session. JetaProg keeps any local copy.
If the file changed since the listing, refresh History before trying again.

### Text-only profile

Set `JETAPROG_CLAUDE_ADAPTER=text` with an installed `claude` CLI, or pass
`--text` to the standalone Kotlin adapter. This profile uses bare mode, which
skips interactive account credentials. Configure `ANTHROPIC_API_KEY` through
your environment or use a supported external provider. Keep keys out of
command arguments.

This profile accepts text and resource links. It disables tools and slash
commands, rejects configured MCP servers, and resumes successive turns by CLI
session ID. It omits images, interactive approvals and provider history after
reconnect. The IDE retains its local transcript.

## Codex App Server

The adapter starts `codex app-server` for the checkout. Select a model and,
when supported, a reasoning effort. Changing models refreshes the available
effort levels. The adapter can list, replay and delete provider threads.
Deleting a provider thread is separate from removing a local chat.

During a turn, the adapter forwards plan updates, reasoning summaries and
context compactions. When Codex reports a context window, the usage indicator
shows the latest model call's token count.

**Read only** is the initial sandbox. **Workspace** enables checkout writes
while keeping network restrictions. **Full Access** allows unrestricted file,
network and command access without provider approval. Switch modes between
turns. Each turn sends the selected policy again. Command and file approvals
apply once. Additional permission grants expire at the end of the turn.

## Run the Kotlin adapters from another ACP v1 client

Build the standalone classpaths from the repository root with Gradle.

```sh
./gradlew :acp:adapters:codex:installAdapter :acp:adapters:claude:installAdapter :acp:adapters:zcode:installAdapter
```

Use Java 25 or newer and start the process in the checkout used for ACP sessions. Replace
the repository prefix below with its absolute path. The last argument can be
omitted if the CLI is on `PATH`.

```sh
java -cp '/path/to/jetaprog/acp/adapters/codex/build/adapter/lib/*' \
  su.kidoz.jetaprog.acp.adapters.codex.CodexAdapterKt /path/to/codex

java -cp '/path/to/jetaprog/acp/adapters/claude/build/adapter/lib/*' \
  su.kidoz.jetaprog.acp.adapters.claude.ClaudeAdapterKt /path/to/claude

java -cp '/path/to/jetaprog/acp/adapters/zcode/build/adapter/lib/*' \
  su.kidoz.jetaprog.acp.adapters.zcode.ZCodeAdapterKt /path/to/zcode
```

The desktop uses the same servers in memory. Only the provider CLI runs in a
child process. All standalone commands reserve stdout for ACP JSON messages.

### Standalone ZCode Desktop launcher for macOS

Run `./gradlew :acp:adapters:zcode:packageMacOSAdapter` to build
`acp/adapters/zcode/build/distributions/ZCode-ACP-macOS.zip`. Extract the
whole archive and set another ACP client's command to the absolute path
of `ZCode ACP/zcode-acp`. Leave arguments empty. The working directory must
be the project root. Set `ZCODE_APP` to a custom app bundle path if needed.

The equivalent command for ZCode Desktop 4.2.1 follows. Set these variables
for the adapter process only. JetaProg supplies them automatically.

```sh
app=/Applications/ZCode.app/Contents
ELECTRON_RUN_AS_NODE=1 \
ZCODE_BUILTIN_PROVIDER_CONFIG_FILE="$app/Resources/config/provider/zcode-builtin.json" \
java -cp '/path/to/jetaprog/acp/adapters/zcode/build/adapter/lib/*' \
  su.kidoz.jetaprog.acp.adapters.zcode.ZCodeAdapterKt \
  "$app/Frameworks/ZCode Helper.app/Contents/MacOS/ZCode Helper" "$app/Resources/glm/zcode.cjs"
```
