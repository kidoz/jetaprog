# Configure MCP connections and tools

Open a project and go to **Settings → Tools**. JetaProg can serve IDE tools
to external clients and can also send server configurations to the agent in
the main checkout. These are separate connections.

## Let a client use the IDE

1. Find **Embedded MCP server**. Use the private `mcp.json` path shown beside
   the listening address. Its bearer token changes when you reopen the project.
   Keep the file out of version control. If the port is busy, **Retry connection**
   asks the OS for a free port. If only the private file failed, retry recreates
   it without rebinding the server.
2. Select **Inspection** for read-only tools or **Inspection + Java** to also
   allow validation and fix previews. Both presets hide project and active-editor
   resources, writes, debugger control, configuration selection and Gradle
   execution. Read-only tools can still read project files and unsaved buffers.
3. Use **Show individual tools and resources** to adjust the selection.
   **All** removes restrictions at the current scope. Restrictions in other
   scopes still apply. Click **Apply**, then refresh the client's tool list.
   The IDE checks each call against the active restrictions.

The loopback HTTP endpoint accepts the 2025-06-18 initialization flow and
2026-07-28 requests with per-request metadata. The newer flow supports
`server/discover` and direct calls. This server returns JSON over HTTP.
It does not offer a subscription stream.

## Send an external server to the agent

1. Under **External MCP servers**, click **Add MCP Server**. Give the entry
   a unique name. The name `jetaprog` belongs to the IDE.
2. For stdio, enter the executable and use **Add argument** for each argument.
   Enter a path with spaces as a single value without shell quoting. For
   **Streamable HTTP**, enter an HTTPS or loopback HTTP URL. To authenticate,
   provide the name of an environment variable available to JetaProg. The
   selected agent receives the resolved bearer token. Keep secrets out of
   the URL, command, arguments and shared settings.
3. Click **Save**, then **Apply**. Edit the saved entry, review its scope,
   command and arguments or endpoint, and choose **Approve for this project**.
   Review workspace entries as carefully as executable code. JetaProg keeps
   approval in memory for the open checkout. Changed entries require review.
4. Choose **Start new agent chat** when ready to leave the current conversation.
   JetaProg sends approved, enabled entries on session creation and restoration.
   **Sent to agent** confirms delivery to the agent. The agent manages the
   connection to that server. Agents lacking HTTP support can still use stdio.

Use **Revoke approval** or disable an entry to stop future forwarding. Start a
new chat to use the updated list. This does not terminate an external process
already started by the agent or alter the agent's own configuration. Legacy
SSE, WebSocket, custom working directories and auto-start are unsupported.

## Use the IDE tools

| Goal | Calls and result |
| --- | --- |
| Read a file | Call `read_file` with `path`. The default source is `disk`. Use `source: "editor"` for an open document. Optional `startLine` and `endLine` are one-based and inclusive. The structured result includes the path, source, dirty flag, text and SHA-256 of the entire source. |
| Update a file | Send the complete new `content`, `path` and the disk read's `sourceSha256` as `expectedSha256` to `write_file`. Use `"missing"` to require creation. Unsaved buffers and stale bases block replacement. Without a base, an existing file requires explicit diff review, even with automatic edits. |
| Follow a symbol | Pass `path`, one-based `line` and one-based UTF-16 `column` to `go_to_definition` or `find_references`. These use IDE navigation without moving the caret. Unresolved symbols or unavailable navigation return an error. |
| Track a build | Call `run_gradle_task` with a task path, then pass the returned `runId` to `build_status`. It reports the latest invocation only. A superseded ID returns an error. Results include up to 20 diagnostics and 20 test failures when available. |
| Check Java compatibility | Follow the [Java preview workflow](../../README.md#java-compatibility-fixes-over-mcp). Validation and fix previews return structured objects alongside text. |

For `read_file`, `search_text`, `list_directory`, `get_diagnostics` and navigation,
repeat the same arguments with `cursor` set to the returned `nextCursor`. If
the source or result set changes, start again. File pages preserve long lines.
List previews are limited to 200 rows and 32 KiB of text per page. A clipped
search line can be read separately with `read_file`. Text search skips excluded
directories and counts oversized or unreadable files in `skippedFiles`.

The write check compares expected text immediately before replacement. An
external process can still change a file between that check and the filesystem
rename. Creation uses an exclusive open. Diffs larger than 128 Ki UTF-16 code
units are rejected before approval.
