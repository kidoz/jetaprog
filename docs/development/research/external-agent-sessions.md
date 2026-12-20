# Managing external AI agent sessions in History

Research and proposal · 20 December 2026 · JetaProg `00744f30`

> **Implementation update, 20 December 2026.** The [desktop workspace][usage]
> now offers a History tab for the selected Claude, Codex, Kimi or Grok agent.
> Recent and Archived remain local. The provider tab loads metadata on demand.
> Resume uses ACP v1
> `session/load` and saves a local copy, as indicated in the panel. A matching
> transcript prefix keeps its local record and checkpoints. Diverging history
> opens a separate record to preserve the original. The provider ID is part
> of every request and local match. Legacy records without an agent ID
> belong to Claude. ZCode and replay-free `session/resume` remain out of scope.

### Codex, Kimi and Grok verification

On macOS, each installed adapter listed a conversation created outside
JetaProg in a disposable checkout. The desktop session model loaded the
original messages, sent a follow-up and started a separate chat. Resuming
the original session from each CLI sent all three user turns exactly once
in order. The new chat contained only its own prompt. These checks used
the actual CLIs and a local test endpoint with deterministic responses.

| Provider | Session source | Removal check |
| --- | --- | --- |
| Codex CLI 0.179.0, codex-acp 2.16.1 | A separate ACP client created a persisted thread. The CLI continued it with `codex exec resume`. The adapter filters which threads it lists. | Deleted the new session, confirmed its absence on refresh and retained its local transcript. |
| Kimi Code 2.10.1 | A terminal conversation created with `kimi -p` appeared only in the CLI listing before the first ACP follow-up. ACP could load it by ID. | Deleted the new ACP session, confirmed its absence on refresh and retained its local transcript. |
| Grok 2.0.25 | A terminal conversation created with `grok -p` appeared in the checkout's ACP listing. | No provider delete capability. UI and scripted tests verify the missing control and reject unsupported deletion. |

[Kimi's CLI lookup][kimi-list] runs `kimi session list --cwd <checkout> --json`
on the initial provider listing and explicit refresh. It uses the same
executable as the selected ACP launch. The merged list checks canonical
checkout paths, ignores archived CLI entries, prefers ACP metadata for
duplicates and sorts by last activity. When a CLI session lacks a title,
its label includes the final eight characters of its ID. If this command
fails, the tab reports the limitation and still shows ACP results.

### Claude verification

The implementation was checked on macOS with Claude Code 2.1.353 and
`claude-agent-acp` 0.118.1 in disposable homes and checkouts. These checks
used the desktop session model, the real adapter and the CLI. A loopback
test endpoint supplied deterministic model responses. No hosted account
or paid inference was involved.

- Started a conversation with `claude -p`, found it through History, resumed
  and sent a follow-up. A subsequent CLI `--resume` request contained each
  of the three user turns exactly once, in order. A separate New chat
  contained only its own prompt.
- Loaded a second, synthetic fixture, left it and deleted it through the
  desktop session model. A fresh listing was empty. The local transcript
  retained its messages and had no resumable Claude ID.
- The scripted [restoration tests][tests] cover additional failure and
  isolation cases. The [popup tests][popup-tests] exercise the rendered
  controls independently of any external adapter.

The original research and proposal follow.

**Add an “On agent” source to the existing Agent → History panel.** A user
who started a conversation in a terminal could select the same agent in
JetaProg, find the conversation for this checkout, and continue it with the
original agent. Keep “In JetaProg” available offline. Reuse this flow in the
docked and expanded views.

The Agent Client Protocol (ACP) already covers the main operations. Start with
Claude, where a disposable conversation passed the full sequence below. Enable
each action from the running adapter's capabilities. An adapter may expose only
part of its native history, and switching agents cannot transfer a conversation's
execution context.

## What the user would see

| Action | Proposed behavior |
| --- | --- |
| Browse | Select **On agent** to connect to the selected agent and list this checkout's sessions. Show title, agent, last activity when available, and whether a local copy exists. Search loaded titles and offer **Load more**. |
| Resume | Load the selected session and show its messages. Show the agent and checkout before sending. If the agent cannot replay history, explain what context is available. Never resend old prompts. |
| New chat | Save the outgoing draft and open a blank composer with the same agent and checkout. Keep the existing lazy creation of a new session on first send. |
| Remove from JetaProg | Remove the local record, backup and associated navigation data. Explain that the session may still appear under **On agent**. Keep the existing local archive for reversible organization. |
| Delete from agent | Only when supported, confirm the agent, title and checkout. Explain that other clients can lose access and recovery depends on the agent. Keep any local transcript and mark it as disconnected. |

Keep the two removal actions separate. Neither reverts file edits. Block
deletion of an active session until the user leaves it and any running turn
has settled. Warn before losing local review or checkpoint data. If a provider
refuses deletion, keep the row and display the reason.

## Evidence from JetaProg's five launch targets

The columns describe advertised **ACP v1** capabilities. The last column
records what was actually tested. All four live probes used the commands or
cached adapters selected by [agent discovery][discovery] on macOS, with
temporary homes and checkouts, no supplied credentials and no internet access.
Local sockets were allowed for the Grok service. No personal transcripts were
queried and no model prompts were sent.

| Agent and version | List | Load with replay | Resume without replay | Delete | Observed result |
| --- | --- | --- | --- | --- | --- |
| Claude Code 2.1.353, [adapter][claude] 0.118.1 | Yes | Yes | Yes | Yes | Listed and replayed a synthetic conversation. Close, resume, close, delete, list and new all succeeded. |
| Codex CLI 0.179.0, [adapter][codex] 2.16.1 | Yes | Yes | Yes | Yes | Listing returned `-32000` (authentication required). Signed-in history remains unverified. |
| Kimi Code 2.10.1, `kimi acp` | Yes | Yes | Yes | Yes | Empty list succeeded. New required authentication. |
| Grok 2.0.25, `grok agent stdio` | Yes | Yes | Yes | No | Empty list succeeded. New required authentication. |
| ZCode, [bridge][zcode] 0.118.3 | Yes | Yes | Yes | No | Source inspection only. The desktop bundle was present but the bridge was absent from PATH. |

The Claude test placed a two-message, CLI-format fixture in a temporary
Claude project store before starting the adapter. `session/list` returned its
ID. `session/load` emitted `user_message_chunk` and `agent_message_chunk` before
success. After closing, `session/resume` restored the ID without duplicating
those messages. Deleting only that fixture left zero listed sessions.
`session/new` returned a different ID. This tests adapter behavior outside the
IDE. A real authenticated follow-up and persistence across a CLI restart still
need verification.

**Coverage varies even when listing works.** The inspected Claude adapter
uses the SDK's directory filter with sibling worktrees excluded. The
[Codex adapter documentation][codex-index] describes exclusions including
ephemeral threads, subagents and threads without a first user message.
The [ZCode handler][zcode-handler] asks its backend for workspace sessions and
filters hidden entries. Avoid promising every conversation or scanning private
provider JSONL and SQLite stores to fill gaps. For read-only previews, the
[Codex adapter][codex] documents an optional `_session/read` extension. A
standard load opens a session, so reserve it for explicit Resume.

## What already works and what needs to change

- [AgentHistoryStore][store] saves private, per-project JSON records with a
  local ID, agent ID, agent session ID, transcript, checkpoints and review
  state. Its list reads local files. Its remove operation suppresses I/O
  errors. Return a result before reporting success or clearing navigation.
- [AgentSessionViewModel][vm] already selects the saved agent, calls
  `session/load` for known IDs, and falls back to a local transcript on
  failure. It ignores replayed user messages and accepts normal message
  updates only while streaming. That avoids duplicates for local restores
  but would leave an external conversation blank. A local copy can also
  be stale after a terminal follow-up.
- [AcpClient][client] already waits for earlier notifications before returning
  from load. Use that boundary to finish a replay. The current [wire
  methods][methods] and [capability model][caps] lack listing, deletion and
  replay-free resume. Adding buttons alone would leave these gaps.

### Wire behavior for the current client

| Operation | Gate and request | Handling |
| --- | --- | --- |
| [List][list] | Require `agentCapabilities.sessionCapabilities.list`. Send `session/list` with absolute `cwd`, then the previous `nextCursor` as `cursor`. | Keep opaque cursors in memory. Stop on absent cursor, detect repeats, and allow an empty page with a next cursor. |
| [Load][setup] | Require `agentCapabilities.loadSession == true`. Send `session/load` with `sessionId`, `cwd` and the current approved `mcpServers`. | Collect replay until the response. Apply returned session configuration. |
| [Resume][setup] | Require `sessionCapabilities.resume`. Send `session/resume` with the same inputs as load. | ACP v1 omits replay. Prefer load for external history. If only resume is available, label missing or potentially stale messages before continuing. |
| [New][setup] | Use `session/new` with the current `cwd` and approved `mcpServers`. | Use the returned ID. Never silently replace a failed resume with a new chat. |
| [Delete][delete] | Require `sessionCapabilities.delete`. Send `session/delete` with only `sessionId`. | Refresh on success or `-32002` (already absent). The guarantee concerns future listings. Providers may archive or erase data. |

For optional object capabilities, `{}` means supported, missing or null means
unsupported. Recheck on each connection. Keep [ACP v2][v2] separate because
its resume and replay lifecycle differs. No protocol upgrade is needed for
this proposal.

## Implementation order and acceptance checks

1. **List on demand.** Add list types to `acp:protocol` and a typed request to
   `acp:client`. Extend [History][history] with separate external summaries.
   Opening a project or local History must launch no agents. Distinguish
   loading, authentication required, unsupported, empty and failed states.
   Reject rows outside the canonical checkout. Cancel stale requests on
   agent or worktree switch. Keep external titles and IDs out of logs.
2. **Restore one selected conversation.** Add a replay collector scoped to
   connection, session ID and load attempt. Assemble user and assistant
   chunks in order and render historical tools as inert entries. Never turn
   replay into executable approvals, terminal commands, file writes or
   rollback checkpoints. Commit the new transcript only after success.
   Preserve the old view and draft on timeout, cancellation or rejection.
   For an external-only failure offer retry, with no fabricated local chat.
3. **Link local state deliberately.** Match on agent, profile when available,
   canonical checkout and opaque session ID. Keep the local UUID for drafts,
   pins and review state. Never use a provider ID as a file path. Cache
   summaries in memory and save a local copy only on explicit save or first
   follow-up. For linked rows, refresh from replay without appending duplicate
   messages. If history diverges, retain the previous local snapshot and
   keep its checkpoints separate until message identity can be verified.
4. **Add removal last.** Implement provider deletion independently of local
   removal. Test unsupported deletion, active sessions, rejected requests,
   already missing sessions and failed local writes. On an ambiguous timeout
   refresh the list before offering a retry. Never infer deletion from one
   missing page or automatically delete both copies.

Extend [AgentSessionRestorationTest][tests] with a scripted peer covering
pagination, mixed capabilities, equal IDs on different agents, late chunks,
partial replay failure and an external follow-up to a local record. Verify
the same actions in both layouts and across main and linked checkouts.
Before rollout, start a disposable chat in each signed-in CLI, resume it in
JetaProg, send one follow-up, and reopen it in the CLI. Check that the
conversation continues once and that a fresh chat has independent context.

[usage]: ../../../README.md#ai-integration
[kimi-list]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/agent/KimiSessionList.kt
[popup-tests]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/ui/agent/AgentHistoryPopupUiTest.kt
[discovery]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/agent/AgentDiscovery.kt
[store]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/agent/AgentHistoryStore.kt
[vm]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/AgentSessionViewModel.kt
[history]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/agent/AgentSurface.kt
[client]: ../../../acp/client/src/commonMain/kotlin/su/kidoz/jetaprog/acp/client/AcpClient.kt
[methods]: ../../../acp/protocol/src/commonMain/kotlin/su/kidoz/jetaprog/acp/protocol/AcpMethod.kt
[caps]: ../../../acp/protocol/src/commonMain/kotlin/su/kidoz/jetaprog/acp/protocol/AcpInitialize.kt
[tests]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/viewmodel/AgentSessionRestorationTest.kt
[list]: https://agentclientprotocol.com/protocol/v1/session-list
[setup]: https://agentclientprotocol.com/protocol/v1/session-setup
[delete]: https://agentclientprotocol.com/protocol/v1/session-delete
[v2]: https://agentclientprotocol.com/protocol/v2/session-setup
[claude]: https://github.com/agentclientprotocol/claude-agent-acp
[codex]: https://github.com/agentclientprotocol/codex-acp
[codex-index]: https://github.com/agentclientprotocol/codex-acp/blob/main/docs/air-extensions.md
[zcode]: https://github.com/william0wang/zcode-acp/blob/365d5a0748b163c379b61d7f7cd427bcca598b8e/src/server.ts
[zcode-handler]: https://github.com/william0wang/zcode-acp/blob/365d5a0748b163c379b61d7f7cd427bcca598b8e/src/handlers/session.ts
