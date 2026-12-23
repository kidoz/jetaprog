# Choose an ACP adapter for Claude or Codex

Install and sign in to the provider CLI, then open the agent menu in JetaProg.
Both built-in adapters run without npm. The menu shows the discovered path.
Set an override **before launching JetaProg** and start a new chat. Remove it
to restore automatic selection. JetaProg never retries a submitted prompt on a
different adapter.

| Agent | Automatic selection | Override |
|---|---|---|
| Claude | Installed `claude-agent-acp`, then built-in adapter for `claude` | `JETAPROG_CLAUDE_ADAPTER=native`, `text` or `npm` |
| Codex | Built-in App Server adapter for `codex` | `JETAPROG_CODEX_ADAPTER=native` or `npm` |

Both built-in adapters stream replies and tool progress, accept images, forward
stdio and HTTP MCP settings, and support cancellation. They use the CLI's login.
Use the terminal to resolve login errors. The tested versions were Claude Code
2.1.357 and Codex CLI 0.180.0. If your CLI rejects a flag or protocol method,
update it or select the corresponding npm adapter.

## Claude Code

The built-in adapter starts Claude Code in stream JSON mode. It asks the CLI for
available models and passes MCP settings during initialization over stdin.
Claude Code executes the tools. The adapter forwards approval requests to the
IDE, which applies your configured permission policies.

**Manual** is the initial mode. **Plan** asks the CLI to plan changes and
**Accept edits** lets it edit without prompting. IDE Full Access can authorize
IDE approvals. The built-in adapter does not enable Claude's permission bypass.

Session recovery reads visible conversation records from the current checkout's
Claude Code JSONL files under `$CLAUDE_CONFIG_DIR/projects` or
`~/.claude/projects`. It resumes using the CLI session ID. Missing transcripts,
custom storage layouts and changes in the CLI storage format can prevent
recovery. The adapter does not delete Claude Code history.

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

**Read only** is the initial sandbox. **Workspace** enables checkout writes
while keeping network restrictions. **Full Access** allows unrestricted file,
network and command access without provider approval. Switch modes between
turns. Each turn sends the selected policy again. Command and file approvals
apply once. Additional permission grants expire at the end of the turn.

## Upstream adapters

For standalone Claude, download the [upstream 0.119.2 archive](https://github.com/agentclientprotocol/claude-agent-acp/releases/tag/v0.119.2)
for your OS and CPU. Verify the archive against the published checksum. Extract
both executables into a dedicated trusted directory on the IDE's `PATH`.
Keep the bundled CLI beside the adapter. If discovery finds a `claude`
executable, JetaProg passes its path as `CLAUDE_CODE_EXECUTABLE`.

The `npm` overrides use `npx` with `@agentclientprotocol/claude-agent-acp@0.119.2`
or `@agentclientprotocol/codex-acp@2.17.0`. The Claude npm adapter needs
Node.js 22+ and, when using a local CLI, Claude Code 2.1.327+. If no Claude
executable or standalone adapter is installed, the menu retains the legacy
Claude npm fallback with a warning.

## Run the Kotlin adapters from another ACP v1 client

Build the standalone classpaths from the repository root with Gradle.

```sh
./gradlew :acp:adapters:codex:installAdapter :acp:adapters:claude:installAdapter
```

Use Java 27 and start the process in the checkout used for ACP sessions. Replace
the repository prefix below with its absolute path. The last argument can be
omitted if the CLI is on `PATH`.

```sh
java -cp '/path/to/jetaprog/acp/adapters/codex/build/adapter/lib/*' \
  su.kidoz.jetaprog.acp.adapters.codex.CodexAdapterKt /path/to/codex

java -cp '/path/to/jetaprog/acp/adapters/claude/build/adapter/lib/*' \
  su.kidoz.jetaprog.acp.adapters.claude.ClaudeAdapterKt /path/to/claude
```

The desktop uses the same servers in memory. Only the provider CLI runs in a
child process. Both standalone commands reserve stdout for ACP JSON messages.
