# MCP priorities for coding agents

Research and proposal · 21 December 2026 · JetaProg `9fc4fd33`

> **Implementation update, 21 December 2026.** The [MCP guide][guide]
> describes the changes now in the working tree, including optional
> subscriptions, form input, Gradle tasks and the Java skill. The measurements
> and missing fields below describe the original review before those changes.

**Fix discovery first. Then make it easier for an agent to read the right
source, apply a reviewed edit and verify the result.** The installed Codex
and Claude Code clients used different protocol revisions. Both can benefit
from better instructions, tool results and error messages today.

This review covers the [embedded IDE server][guide]. An agent that receives
other servers through ACP manages those connections itself.

## What changed in MCP

The [current revision][version] is **2026-07-28**. The maintainers
[target 30 March 2027][cycle] for the next release. The [July changes][changes]
move version and capability information onto each request. Servers implement
`server/discover`, but clients can call a tool directly. HTTP headers mirror
the method and, where applicable, the requested name or URI. Ordinary results
carry `resultType: "complete"`. Servers can ask for more input, expose change
streams and negotiate extensions.

JetaProg already implements the two entry paths, [HTTP metadata checks][metadata],
direct calls and complete results. It has a stable tool catalog, optional
compact discovery, file hashes, edit previews, diagnostic and Git deltas,
and Gradle run IDs. These cover much of the agent workflow already.

## What the clients actually used

I ran discovery in disposable client homes against an isolated loopback
instance of `EmbeddedMcpServer` with a synthetic resource. A local forwarding
probe recorded methods, versions and advertised capabilities. No project,
model prompt or user credentials were needed.

| Client on macOS | Observed requests | Implication |
| --- | --- | --- |
| Codex CLI 0.179.0, app-server status | `initialize` negotiated `2025-06-18`, then initialized, listed tools, templates and resources | Preserve legacy initialization and test it separately. |
| Claude Code 2.1.353, MCP connection check | `server/discover` and `tools/list` used `2026-07-28` | Validate modern results even when the CLI reports a successful connection. |

Both advertised form and URL elicitation. Neither advertised Tasks or Skills
in these requests. A discovery check cannot establish what a client will
advertise during a later tool call. Use the actual request capabilities
for each decision. These observations cover the tested versions and commands.

## Recommended order

### 1. Make modern discovery pass strict validation

All six cacheable methods returned HTTP 200 but omitted **both** required
fields, `ttlMs` and `cacheScope`. I validated each result against its named
definition in the [published JSON Schema][json]. Adding the two fields to
copies of the responses made all six pass. A strict client could reject
discovery before seeing a single tool.

| Modern results | Proposed initial policy |
| --- | --- |
| `server/discover`, `tools/list`, `prompts/list`, `resources/list`, `resources/templates/list` | Use `cacheScope: "private"` and `ttlMs: 0`. Consider a short positive lifetime for stable catalogs after testing settings changes. |
| `resources/read` | Keep private and immediately stale. The active editor can contain unsaved changes. |

Apply these fields only to the six modern result types in the
[dispatcher][dispatch]. Zero indicates immediate staleness and provides no
cache speedup. Preserve deterministic ordering and check permissions on every
call. A cached entry must never restore access to a disabled tool.

The probe also received a successful modern `ping`. July removed this method.
Keep the [IDE health check][ping] on the legacy path. Use discovery for a
modern probe and return HTTP 404 with `-32601` for an unsupported modern
method, following the [HTTP binding][http].

**Regression test.** Extend [revision coverage][revision] to validate all six
result shapes, including empty lists. Also exercise direct calls without
discovery, legacy initialization and a tool disabled after listing.

### 2. Help agents choose and complete the right operation

- **Discovery.** Add concise, policy-aware `instructions` to both
  [legacy initialization][legacy] and [modern discovery][schema].
  Mention project-relative paths, one-based UTF-16 columns, disk versus
  editor reads and the preview/apply sequence. Mention `inspect` only when
  advertised. Keep essential details on the tool itself for direct callers.
  [Claude Code's tool search][claude] can load server instructions before
  individual tool definitions.
- **Safe edits.** A normal [file read][read] puts `sourceSha256`, `source`
  and `dirty` in structured data while the text preview contains the file
  and possibly a cursor. An agent shown only text can miss the hash needed
  for `expectedSha256`. Test a separate text block with the serialized
  result per [MCP tool guidance][tools]. Preserve raw source boundaries,
  measure duplication and verify text-only clients can complete the edit.
- **Predictable results.** Extend the [Java tools' output schema pattern][ide]
  to `read_file`, `edit_files` and `build_status`. Cover paged reads,
  changes since a revision, preview and apply, and terminal build states.
  Keep the compact `inspect` path consistent with native calls.
- **Recovery.** For invalid tool arguments, return `isError: true` with
  the field path and the expected value or range. For example, tell the
  agent that `line` starts at 1. Keep malformed envelopes and unknown tools
  as protocol errors. Distinguish stale input, a denied action and an
  uncertain outcome. Re-read after a conflict, stop after denial and check
  state before repeating an interrupted write or build.

Keep compact mode opt-in. The [catalog test][compact] measured **14,060
to 6,037 UTF-8 bytes** for the legacy list response, about 57% smaller.
That measures serialized bytes. Client-side tool search, extra schema
lookups and additional pages can change model token use and latency.

### 3. Preserve build results across subsequent runs

The [current lookup][build] rejects a `runId` once another build replaces it.
An agent can finish editing and lose the test failures it needs to verify
its work. Retain a bounded set of completed summaries per project. Return
an explicit expiry error and document retention. Test that run A remains
readable after run B starts and that closing the project clears the history.

Then consider the [Tasks extension][tasks] for compatible callers. Return a
task handle only when negotiated, support polling via `tasks/get` and honor
cancellation where supported. Keep `run_gradle_task` and `build_status` for
other clients. A failed test run is a completed invocation with failing
tests. The agent still needs its diagnostics.

### 4. Pilot optional features against a concrete workflow

| Feature | First useful experiment | Fallback or constraint |
| --- | --- | --- |
| [Multi-round input][mrtr] and [form elicitation][form] | Ask which of two plausible run configurations to use before starting anything. | On a capable modern request, return `input_required`. Recheck state and IDE approvals on retry. Otherwise return the choices. Never use a form answer as write approval. |
| [Skills over MCP][skills] | Offer one curated Java validation and quick-fix workflow through `skills/list`, `skills/get` and resource reads. | Keep normal tools usable. Publish explicitly selected instructions only. Leave skill activation and trust to the host. |
| [Subscriptions][subscriptions] | Refresh the catalog after settings changes. Later notify interested clients when a diagnostics resource changes. | Requires a long-lived HTTP response stream and separate capacity planning. Keep `get_diagnostics` with `since` for polling. Request progress belongs on the originating response stream. |

The [official extension registry][extensions] lists Tasks, Skills, Events and
Server Cards as beta. MCP Apps is stable and could display diffs in a chat
host. The IDE already has review UI. Defer those UI changes, upstream event
delivery and public server discovery until a client workflow needs them.
Avoid new dependencies on deprecated Roots, Sampling and Logging.

## Verification and next experiment

All 36 repository checks passed. The six schema comparisons and client
version observations were separate temporary probes. No runtime code changed.

```sh
./gradlew :mcp:server:jvmTest
./gradlew :app:desktop:mcpClientsTest
./gradlew :app:desktop:jvmTest --tests '*McpCompactTest' --tests '*McpWorkflowTest'
```

The checks cover 23 server tests, three CLI checks and ten compact catalog
and workflow tests. For a future agent evaluation, run the same tasks with
full and compact catalogs, holding the client, model and project fixed.
Try a stale edit, a multi-file rename and retrieval of a failed test after
another build starts. Record completion, incorrect calls, retries, bytes and
elapsed time. Require zero unauthorized writes or duplicate build starts.
These are proposed measurements. No model performance gain was measured.

[guide]: ../../how-to/mcp.md
[version]: https://modelcontextprotocol.io/docs/2026-07-28/learn/versioning
[cycle]: https://blog.modelcontextprotocol.io/posts/mcp-release-cycle/
[changes]: https://modelcontextprotocol.io/specification/2026-07-28/changelog
[json]: https://github.com/modelcontextprotocol/modelcontextprotocol/blob/main/schema/2026-07-28/schema.json
[http]: https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http
[legacy]: https://modelcontextprotocol.io/specification/2025-06-18/schema
[schema]: https://modelcontextprotocol.io/specification/2026-07-28/schema
[tools]: https://modelcontextprotocol.io/specification/2026-07-28/server/tools
[claude]: https://code.claude.com/docs/en/mcp#scale-with-mcp-tool-search
[tasks]: https://tasks.extensions.modelcontextprotocol.io/
[mrtr]: https://modelcontextprotocol.io/specification/2026-07-28/basic/patterns/mrtr
[form]: https://modelcontextprotocol.io/specification/2026-07-28/client/elicitation
[skills]: https://skills.extensions.modelcontextprotocol.io/specification/beta/skills
[subscriptions]: https://modelcontextprotocol.io/specification/2026-07-28/basic/patterns/subscriptions
[extensions]: https://modelcontextprotocol.io/extensions/overview
[metadata]: ../../../mcp/server/src/jvmMain/kotlin/su/kidoz/jetaprog/mcp/server/transport/RequestMetadata.kt
[dispatch]: ../../../mcp/server/src/commonMain/kotlin/su/kidoz/jetaprog/mcp/server/protocol/McpDispatcher.kt
[revision]: ../../../mcp/server/src/jvmTest/kotlin/su/kidoz/jetaprog/mcp/server/transport/McpRevisionTest.kt
[ping]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/McpProbe.kt
[read]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/McpFiles.kt
[ide]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt
[compact]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/mcp/McpCompactTest.kt
[build]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/McpQueries.kt
