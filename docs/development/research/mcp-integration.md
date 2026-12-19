# Improving MCP connections, edits and tool results

Research and proposal · 18 December 2026 · Working tree based on `79c8a8b8`

> **Implementation update, 19 December 2026.** The findings, measurements
> and test counts below describe the original review. See the
> [MCP guide](../../how-to/mcp.md) for implemented behavior and limitations.

**Start with two user-visible problems.** A server added in Settings never
reaches the agent through JetaProg. An approved file replacement can overwrite
a newer disk edit. Both matter more than expanding the 15-tool catalog.

## What works today

JetaProg participates in two different connections.

- **An external client calls the IDE.** [Project startup][app] creates a
  loopback HTTP server, rotates a bearer credential per project and writes
  `mcp.json` in private user storage. Closing the project stops the server
  and removes the generated file. Keep the checkout's `.mcp.json` untouched.
  The [transport][http] rejects browser origins and limits request frequency.
  [Approval policy][policy] covers writes, breakpoint changes, debugger
  control and Gradle execution.
- **The IDE starts or restores an agent session.** JetaProg can tell an agent
  about MCP servers via the Agent Client Protocol (ACP). Today it passes
  only its own endpoint, and only to agents advertising HTTP support.
  An agent may independently load its own configuration.

The [desktop catalog][tools] includes file access, search, inspections,
Git, debugging, run configurations, Gradle and Java compatibility tools.
It also exposes two resources and the `self_host` prompt. The
[Java preview workflow][java] already supports draft hashes, pages and
verification without writing. Reuse these patterns.

## Product comparisons

| Source | Observed behavior | What to adopt in JetaProg |
| --- | --- | --- |
| [Zed][zed] | Forwards configured MCP servers to external agents over ACP. Agents can also have native configuration. | Show which entries JetaProg actually sent. Distinguish those from connections managed by the agent. |
| [VS Code][vscode] | Provides server management and troubleshooting, with trust decisions that depend on the configuration source. | Show the effective command, source, trust decision and reason for exclusion. Allow revocation. |
| [IntelliJ IDEA][idea] | Exposes per-tool controls and optional routing. Its call hierarchy supports bounded expansion and continuation. | Offer explicit tool sets and let agents request the next part of a result. Measure before adding a router. |
| [Chrome DevTools MCP, Internet Archive][chrome] | The 11 March 2026 README includes a three-tool slim mode and category switches. | Test a compact inspection set with optional language tools. A smaller set can still contain powerful operations. |
| [Playwright MCP, Internet Archive][playwright] | The 11 March 2026 README describes opt-in capabilities and incremental, full or omitted snapshots. | Return small summaries first. Let clients request detail or changes since a known revision. |

The last two sources are preserved repository descriptions retrieved through
the [Internet Archive metadata API][ia]. They document those snapshots.
The comparison uses published behavior, with no live benchmark of the other products.

## Recommended implementation order

### 1. Make Settings match the agent session

[ToolsPanel][settings] offers an enable switch, command, arguments, working
directory and auto-start. [SettingsViewModel][settingsvm] saves the entries.
Both `session/new` and `session/load` use [ideMcpServers][agent], which
returns either an empty list or one embedded HTTP server. The existing
[ACP model][acpmodel] can already represent stdio and HTTP. The
[settings model][settingsmodel] instead offers stdio, SSE and WebSocket.

Build one resolver for [both ACP operations][acp]. Keep the embedded endpoint
and external entries separate in Settings.

1. Start with explicitly trusted, enabled stdio entries. Show the executable,
   argument boundaries and source before forwarding. Require review of existing
   saved commands on first use and after material changes. Never start a
   previously inert command just because the user upgraded.
2. Preserve each argument as a separate value. The current space split breaks
   paths such as `/Projects/My App/server.js`. Reserve the IDE server name,
   reject duplicates and keep credentials out of previews and logs.
3. Gate HTTP entries independently by agent support. Add a URL and secret
   reference before enabling external HTTP. Explain unsupported transports
   and options. ACP stdio has no per-server working directory or auto-start
   field in this model. Remove those promises from the forwarding UI.
4. Report **sent to agent**, **disabled**, **needs approval** or **unsupported**.
   Only report **connected** when there is evidence of a successful connection.
   Offer a session restart when changes need one.

**Acceptance test.** Capture both outgoing ACP requests with a fake agent.
With HTTP disabled, a trusted stdio entry still arrives with exact arguments.
With HTTP enabled, the IDE endpoint is present once. Disabled, changed and
untrusted commands never arrive. Restoring a conversation uses current credentials.

### 2. Protect edits made while an agent is working

[`read_file`][read] reads disk. [`run_inspection`][inspect] can inspect the
active unsaved buffer. [`write_file`][write] checks the project and path again
after approval, then writes the whole file without comparing its previous text.
For example, if a terminal formatter saves a change during the approval dialog,
the approved replacement can discard it. An unsaved tab can also disagree with
the text the agent reviewed.

- Return a project-relative path, source (`disk` or `editor`), dirty state
  and SHA-256 of the UTF-8 text used for a read. Keep disk as the existing default.
- For replacements, accept an expected base hash and show the relative path
  and diff in the approval. Refuse stale bases and dirty-buffer conflicts.
  A legacy caller without a base hash should get an explicit review of the
  current diff. Recheck that reviewed version immediately before writing.
- Reuse the editor's [expected-text replacement][fs] through a suitable
  filesystem interface. It narrows the race, but the comparison and rename
  are separate operations. Use create-only semantics for new files.

**Acceptance test.** Change the disk file during approval, edit an open buffer
and create a supposedly new file from a second process. Each conflict must
preserve the newer work. An unchanged approved edit should succeed once.

### 3. Test the HTTP contract by protocol revision

The server [declares 2025-06-18][types]. Its [dispatcher][dispatcher] returns
that version on initialization. A single supported version is valid under the
[legacy handshake][lifecycle]. The gaps are in subsequent requests and error handling.

| Priority | Current evidence | Proposed test and change |
| --- | --- | --- |
| First | [HTTP][http] ignores `MCP-Protocol-Version` and appends the same session ID across clients. | Reject explicitly unsupported versions with HTTP 400 before dispatch. Omit the optional ID for stateless operation. Preserve JSON responses, notification 202 and GET 405, all allowed by the [2025 transport][legacy]. |
| First | Non-object arguments become an empty object. [Unknown tools][registry] become ordinary execution failures. | For [2025 tools][toolsspec], reject malformed arguments and unknown names as protocol errors. Keep execution failures such as a denied write in `result.isError`. Test that rejected calls never invoke a handler. |
| First | The [configuration][config] advertises transport and capability switches. Only the SSE-named switch creates HTTP. [Startup][server] can mark the server running with no transport. | Test disabled transport and capability combinations. Require a bound endpoint for running status, and enforce disabled features in both discovery and dispatch. |
| Next | There is no `server/discover` or per-request protocol metadata handling. | Add a separate [2026-07-28 compatibility path][version]. Test discovery, direct calls without initialization, [HTTP header and body validation][modern], and legacy clients on the same endpoint. Changing the version constant alone would break the contract. |

Also distinguish a busy port from a failed private-config write in the status
UI. The current [startup handler][app] groups both as unavailable. Offer retry
on an OS-assigned port when the default is busy. The transport already resolves
port zero. Publish the actual endpoint only after binding.

### 4. Return useful results within a predictable size

[`search_text`][search] stops at 200 matches with no continuation or indication
that more may exist. It skips files over 2 MiB. File reads, directory listings
and workspace diagnostics have no comparable response budget.

1. Add line ranges for reads, a byte budget for previews, and a continuation
   tied to the query and source revision for search and diagnostics. Distinguish
   incomplete coverage from zero matches. Verify that 201 matches can be
   retrieved once each and a very long line cannot defeat the byte limit.
2. Start structured results with the [Java quick fixes][fixes]. Return the same
   object as `structuredContent` and serialized text, validate it against
   `outputSchema`, and preserve existing text clients. Both [2025][toolsspec]
   and [2026][newtools] support this. Give `validate_java` a consistent object
   for every successful format before declaring an output schema.
3. Expose read-only hints for pure queries. Split status from actions or keep
   mixed tools out of a read-only profile. [`run_configurations`][select]
   can change the active selection and `debug` can change execution state.
   Enforce the selected policy on direct calls and resource reads too.
   Hints and hidden list entries cannot enforce access.

#### Compact discovery measurements

With all operations enabled, the desktop server now offers two discovery
modes. `McpCompactTest` compares the serialized `tools/list` responses,
checks every deferred schema against the original and verifies that the
compact catalog stays below half the original size in bytes.

| Mode | Advertised entries | UTF-8 bytes | Tokens with `o200k_base` |
| --- | ---: | ---: | ---: |
| Full (default) | 23 | 14,060 | 3,121 |
| Compact | 10 | 6,037 | 1,335 |

The input was `{"jsonrpc":"2.0","id":1,"method":"tools/list"}`. Count the
entire single-line JSON response with `tiktoken.get_encoding("o200k_base").encode(response)`
and take the length. The 57% reduction applies to the initial payload.
Client preprocessing, follow-up schema requests and pagination affect
actual model usage. See the [compact mode guide](../../how-to/mcp.md#reduce-the-initial-tool-catalog).

#### Incremental diagnostic responses

`McpChangesTest` sends JSON-RPC requests through the dispatcher for 100
synthetic diagnostics, then repeats the query through compact `inspect`.
The initial tracked snapshot used 18,148 UTF-8 bytes. An unchanged poll
used 287 bytes. Removing one diagnostic produced a 456-byte response.
These sizes include both text and structured content. The test keeps the
same revision across the mode switch and checks that unchanged findings
are absent. The [polling guide](../../how-to/mcp.md#poll-diagnostics-and-git-status-for-changes)
covers pagination, expiry and Git status.

#### Incremental file reads

`McpEndpointTest` reads a 400-line UTF-8 file through the authenticated
loopback HTTP endpoint. The initial tracked `read_file` response measured
8,736 bytes, an unchanged poll measured 716 bytes and replacing line 250
produced an 839-byte response. These are JSON-RPC response bodies including
both text and structured content. The server reads and hashes the current
source on each poll. The savings apply to the response sent to the client.
See [file synchronization](../../how-to/mcp.md#keep-a-local-copy-of-a-file-in-sync)
for edit ordering, continuation and recovery.

#### Targeted file writes

`McpFilePatchTest` compares serialized `write_file` requests for replacing
line 5,000 in a synthetic 10,000-line file. Both requests specify the same
base hash and produce the same intended text. The complete replacement
body measured 209,090 UTF-8 bytes. The [line patch](../../how-to/mcp.md#apply-a-line-patch)
body measured 259 bytes. The test sends the patch over authenticated HTTP,
checks that the review omits unrelated lines, verifies the saved file and
returned hash, and confirms that replaying the old request fails.

#### Original 15-tool measurements

| Catalog | Tools | UTF-8 bytes | Reduction |
| --- | ---: | ---: | ---: |
| Original desktop | 15 | 6,379 | — |
| Inspection plus Java previews | 11 | 4,982 | 22% |
| Inspection only | 8 | 2,062 | 68% |

Measured in memory with the compiled desktop `registerIdeTools` and
`McpDispatcher.handle`. Serialize the compact response to
`{"jsonrpc":"2.0","id":1,"method":"tools/list"}` and count UTF-8 bytes.
For the second row, unregister `write_file`, `debug`, `run_configurations` and
`run_gradle_task` in the test registry. For the third, also remove
`validate_java`, `java_quick_fix` and `java_quick_fix_batch`.
No tool handler or network connection was needed. These are simulated
catalogs and exclude HTTP headers. Token usage, latency and task success
remain unmeasured. Keep Java previews available to Java users.

### 5. Add IDE capabilities where they reduce repeated work

- **Build results first.** [`run_gradle_task`][build] reports dispatch, while
  the project resource summarizes the latest run. Return a run ID and provide
  a bounded status query with failure locations and test counts. Verify that a
  later build cannot be mistaken for the requested one. Keep execution approval.
- **Semantic navigation next.** Follow `search_symbol` with go-to-definition
  and find-references queries. Call `getDefinition` and `findUsages` on the
  [project navigation service][navigation] with explicit coordinates so
  calls do not move the user's caret. Return file,
  range and resolution source. Distinguish unavailable indexing from no matches.

## Verification

The focused run passed 71 tests across the MCP server (12), ACP serialization
(3) and desktop integration (56), with none skipped. The initial incremental
compile failed in `:dap:service` while calculating Kotlin classpath changes.
The retry used the following command.

```sh
./gradlew -Pkotlin.incremental=false :mcp:server:jvmTest \
  :acp:protocol:jvmTest --tests '*McpServerTest' \
  :app:desktop:jvmTest --tests '*Mcp*Test' --tests '*JavaQuickFixToolTest'
```

The proposed acceptance tests are future work. This review did not run a
third-party client against the IDE or change runtime behavior.

[app]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/JetaProgApplication.kt#L278
[http]: ../../../mcp/server/src/jvmMain/kotlin/su/kidoz/jetaprog/mcp/server/transport/HttpMcpTransport.kt#L35
[policy]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/McpActionAuthorizer.kt
[java]: ../../../README.md#java-compatibility-fixes-over-mcp
[zed]: https://zed.dev/docs/ai/mcp
[vscode]: https://code.visualstudio.com/docs/agents/run/manage-mcp-servers
[idea]: https://www.jetbrains.com/help/idea/mcp-server.html
[chrome]: https://archive.org/details/github.com-ChromeDevTools-chrome-devtools-mcp_-_2026-03-11_13-41-33
[playwright]: https://archive.org/details/github.com-microsoft-playwright-mcp_-_2026-03-11_02-12-24
[ia]: https://archive.org/metadata/github.com-ChromeDevTools-chrome-devtools-mcp_-_2026-03-11_13-41-33
[settings]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/dialogs/settings/panels/ToolsPanel.kt#L102
[settingsvm]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/SettingsViewModel.kt#L460
[agent]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/AgentSessionViewModel.kt#L5779
[acpmodel]: ../../../acp/protocol/src/commonMain/kotlin/su/kidoz/jetaprog/acp/protocol/McpServer.kt
[settingsmodel]: ../../../core/settings/src/commonMain/kotlin/su/kidoz/jetaprog/settings/model/ToolsSettings.kt#L186
[acp]: https://agentclientprotocol.com/protocol/v1/session-setup
[fs]: ../../../core/platform/src/jvmMain/kotlin/su/kidoz/jetaprog/platform/filesystem/JvmFileSystem.kt#L77
[types]: ../../../mcp/server/src/commonMain/kotlin/su/kidoz/jetaprog/mcp/server/protocol/McpProtocolTypes.kt#L9
[dispatcher]: ../../../mcp/server/src/commonMain/kotlin/su/kidoz/jetaprog/mcp/server/protocol/McpDispatcher.kt#L40
[lifecycle]: https://modelcontextprotocol.io/specification/2025-06-18/basic/lifecycle
[legacy]: https://modelcontextprotocol.io/specification/2025-06-18/basic/transports
[registry]: ../../../mcp/server/src/commonMain/kotlin/su/kidoz/jetaprog/mcp/server/tools/ToolsRegistry.kt
[toolsspec]: https://modelcontextprotocol.io/specification/2025-06-18/server/tools
[config]: ../../../mcp/server/src/commonMain/kotlin/su/kidoz/jetaprog/mcp/server/McpServerConfig.kt
[server]: ../../../mcp/server/src/commonMain/kotlin/su/kidoz/jetaprog/mcp/server/EmbeddedMcpServer.kt
[version]: https://modelcontextprotocol.io/specification/2026-07-28/basic/versioning
[modern]: https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http
[newtools]: https://modelcontextprotocol.io/specification/2026-07-28/server/tools
[fixes]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/JavaQuickFixTool.kt
[navigation]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt#L485
[tools]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt#L69
[read]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt#L82
[inspect]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt#L259
[write]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt#L146
[search]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt#L336
[select]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt#L633
[build]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt#L388
