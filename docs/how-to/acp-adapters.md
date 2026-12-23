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
| ZCode preview | Built-in adapter for `zcode app-server --stdio` | Set up a working model in ZCode. See the bundle requirements below. |

Claude Code and Codex stream replies and tool progress, accept images, forward
stdio and HTTP MCP settings, and support cancellation. They use the CLI's login.
Versions checked include Claude Code 2.1.357, Codex CLI 0.180.0, Kimi Code
2.10.2 and Grok 2.0.25. Available operations depend on the installed version.

## Upgrading from external adapters

Remove old `JETAPROG_CLAUDE_ADAPTER=npm` or `JETAPROG_CODEX_ADAPTER=npm`
settings before starting JetaProg. These overrides disable the affected row
until cleared. An installed `claude-agent-acp` no longer takes priority.
To use it explicitly, set `JETAPROG_CLAUDE_ADAPTER=standalone`. For a legacy
ZCode session that uses a bridge-specific ID, set `JETAPROG_ZCODE_ADAPTER=bridge`
with `zcode-acp-server` already installed. Restart JetaProg after setting or
clearing overrides. A missing provider leaves its saved transcript in History.

## Kimi and Grok

JetaProg checks the capabilities reported by each CLI at connection time.
Kimi History also checks the selected CLI for terminal conversations in this
checkout. Grok 2.0.25 supports loading sessions and omits provider deletion.

## ZCode preview

Use the ZCode CLI on `PATH` or set `ZCODE_BIN` to an absolute CLI or
`zcode.cjs` path. Avoid pointing it to the graphical launcher. JetaProg
also checks the standard macOS desktop bundle, `/opt/ZCode` on Linux and
the Programs or Program Files installation on Windows. The desktop bundle
needs Node.js on `PATH` and the matching bundled provider configuration.
The tested setup used macOS arm64, ZCode Desktop 4.2.1, CLI 0.18.4 and
Node.js 26.15.1.

Select a model in ZCode. The adapter verifies **Build** permissions at
creation, resume and before each prompt. ZCode executes tools under its own
policy and forwards requests for approval to the IDE. An IDE approval grants
one use. Existing ZCode rules can affect which actions prompt. If a chat uses
another mode, switch it to Build in ZCode or start a new chat. The adapter
never requests unrestricted execution.

The preview supports text, file links, streaming, Stop, tool progress, MCP
and replay of visible messages from persisted sessions in this checkout.
ZCode can discard empty sessions on exit. Images, provider deletion and
account-specific runtime header requests are unavailable. If your account
requires additional authorization through the desktop host, use a CLI-compatible
provider configuration. Check your MCP settings after connecting as ZCode can
use the supplied servers in place of its own list.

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
  "$app/MacOS/ZCode" "$app/Resources/glm/zcode.cjs"
```
