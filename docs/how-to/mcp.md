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
   execution. Both presets also disable all database tools. Read-only tools
   can still read project files and unsaved buffers.
3. Use **Show individual tools and resources** to adjust the selection.
   **All** removes restrictions at the current scope. Restrictions in other
   scopes still apply. Click **Apply**, then refresh the client's tool list.
   The IDE checks each call against the active restrictions.
4. Under **Show individual tools and resources**, choose **Ask for** on
   any sensitive tool that should require review even with automatic edits
   or full access. The IDE combines requirements across IDE, user and
   workspace settings. A required review respects a **Never** policy.
   Selecting a run configuration uses the Edit policy. Listing configurations
   and reading debugger status do not prompt. Pending decisions wait in order.

The loopback HTTP endpoint accepts the 2025-06-18 initialization flow and
2026-07-28 requests with per-request metadata. The newer flow supports
`server/discover` and direct calls. Both flows provide usage instructions
for the enabled catalog. Modern discovery, lists and resource reads return
`cacheScope: "private"` and `ttlMs: 0`. Refresh before relying on live state.
Use `server/discover` for modern health checks. The IDE's connection test
uses the legacy ping.

## Open a project from the command line

Pass `--open-project` and an existing project directory to the packaged
desktop executable. For example, on macOS you can run this command from
the project root.

```sh
/Applications/JetaProg.app/Contents/MacOS/JetaProg --open-project "$PWD"
```

This opens the IDE and restores the project's saved permissions. The OS
assigns an available port so the window can run alongside another IDE.
Open each project in only one instance. The bridge looks up the current
endpoint by the canonical directory. Keep `--mcp-stdio` as the client
command and supply the same directory. Password-protected database
connections can require [resuming sharing](#restore-sharing-when-a-project-opens).

## Set up the project's `.mcp.json`

After the embedded server starts, JetaProg checks `.mcp.json` in the
project root. Choose **Create** for a missing file, **Add** for a missing
`jetaprog` entry or **Update** for a stale connection. **Not now** leaves
the file alone. The check runs again when you reopen the project or
restart the server. It never starts commands from the file.

- **stdio** is the recommended option for local clients such as
  [Claude Code](https://code.claude.com/docs/en/mcp). Start the client
  in the project root and approve the JetaProg executable when prompted.
  The client launches the packaged IDE with `--mcp-stdio` in the background.
  Keep the project open in the IDE. The bridge reads the current address
  and token from private storage for each request. After a restart, retry
  interrupted requests and reopen subscriptions. The executable path is
  specific to your machine.
- **HTTP** is available even when JetaProg runs from Gradle without a
  packaged launcher. Use a client that expands `Bearer ${JETA_TOKEN}` in
  HTTP headers. Set `JETA_TOKEN` in that client's environment to the token
  from the private file shown under **Settings → Tools → MCP Servers**.
  Refresh the variable after reopening the project. If the port changes,
  accept the update and reload the client.

Both options preserve other servers and tool filters. Changing transports
replaces connection fields, including old headers and command arguments.
The IDE reformats the JSON on save. It skips malformed files, duplicate
keys, symbolic links and files over 256 KiB. If the file changes while
the prompt is open, review the edits and reopen the project to check again.

[Codex](https://learn.chatgpt.com/docs/extend/mcp?surface=cli) uses
`.codex/config.toml` in a trusted project. To use the bridge there,
set `command` to the absolute JetaProg executable path from the stdio
entry and `args = ["--mcp-stdio"]` under `[mcp_servers.jetaprog]`.
For clients that launch in a different directory, pass the absolute
project root as the second argument. Verify the target with `project_info`.

## Connect a local coding agent

Use the client running on the same machine as the IDE. If JetaProg already
sent its server to the agent over ACP, check the agent's tool list before
adding another entry. A remote runner's loopback address points to that
runner.

For a direct HTTP connection, open the private file shown in **Settings → Tools**.
The entry under `mcpServers.jetaprog` contains the current URL and
`Authorization` header. Keep both together for the same project. Avoid
putting a token in a shell command, a shared config or a chat message.
When using a bearer token variable, supply only the value after `Bearer `
to the client process. For a literal header, include the prefix once.

| Client | Connect and verify |
| --- | --- |
| [Claude Code](https://code.claude.com/docs/en/cli-reference) | Launch `claude --mcp-config "/absolute/path/to/mcp.json"` with the actual private file path. Check `/mcp` in the session. |
| [Codex CLI](https://learn.chatgpt.com/docs/extend/mcp?surface=cli) | In your private `config.toml`, set `url` and `bearer_token_env_var = "JETA_TOKEN"` under `[mcp_servers.jetaprog]`. Start Codex with the variable set and check `/mcp`. The default 60-second tool timeout can expire during IDE review. For longer reviews, consider `tool_timeout_sec = 135` in that section. The IDE still stops waiting after 120 seconds. |
| [Kimi Code CLI](https://moonshotai.github.io/kimi-code/en/customization/mcp) | In your user `mcp.json`, add a `jetaprog` entry under `mcpServers` with `url` and `"bearerTokenEnvVar": "JETA_TOKEN"`. Start Kimi with the variable set. Check `/mcp`. Tools load on demand by default. |
| [Grok Build](https://docs.grok.com/build/features/mcp-servers) | In your private `~/.grok/config.toml`, set `url` and `headers = { Authorization = "Bearer ${JETA_TOKEN}" }` under `[mcp_servers.jetaprog]`. With the variable set, run `grok mcp list-tools jetaprog`. |

Use a private client profile scoped to the intended project. A user-wide
entry can expose the same IDE project to unrelated sessions. After a
restart check the URL, and after reopening the project refresh the token
too. Restart the client if it inherited an old environment variable.
Verify the project with `project_info` if enabled before requesting an edit.

## Use optional features with a 2026-07-28 client

- **Catalog and resource changes.** POST `subscriptions/listen` with
  `notifications` in the request parameters. Set `toolsListChanged`,
  `resourcesListChanged` or `promptsListChanged` to true, or include
  `resourceSubscriptions` with up to 64 enabled URIs. The server acknowledges
  the subscription first on the HTTP event stream. The subscription ID
  matches the request ID. Re-list or re-read on notification. Resource
  updates identify the URI and omit the contents. Changes to the active
  document and project context are sampled once per second and can be
  grouped. Close the stream to unsubscribe. Up to four streams can run
  alongside regular requests. Clients without streams can poll for changes.
- **Configuration choices.** When a client advertises form elicitation,
  calling `run_configurations` with `action: "select"` and no ID can return
  `resultType: "input_required"`. Retry the original request with a new
  JSON-RPC ID and `inputResponses.choice` containing the answer. The server
  checks the selection against the current list and applies IDE approval
  policy. Other clients can list configurations and send the ID directly.
- **Java workflow.** When enabled, the server advertises
  `io.modelcontextprotocol/skills`. Use `skills/list` or `skills/get` and
  verify the size and digest of the Markdown returned by `resources/read`
  for `skill://jetaprog/jetaprog-java-validation/SKILL.md`. This is a
  bundled guide. The IDE never publishes local skill directories. Disable
  its resource in Settings to remove it from discovery and block reads.
- **Asynchronous Gradle.** With both Gradle tools enabled, a client that
  declares `io.modelcontextprotocol/tasks` in its per-request capability
  extensions can receive `resultType: "task"`. Use the returned `taskId`
  with `tasks/get` at the suggested interval of two seconds. Check the
  nested build status even when the task is completed. Failed tests are a
  build outcome. `tasks/cancel` checks the current run and run policy.
  These tasks need no mid-run input. The open project retains up to 16
  task handles for one hour each. When all slots are occupied, or the
  client lacks the extension, use the regular `runId` result instead.
  Closing the project clears both task handles and build history.

## Share a database connection

1. In [Database](database-console.md), save and test a connection using an
   account with the minimum permissions the agent needs. Use **Verify Full**
   for remote servers. Set **Schemas to load** or **Databases to load** to
   restrict SQL browsing and generated reads. An empty scope allows all
   eligible names.
2. Select the connection and click **MCP**. Sharing gives every client of this
   project's embedded server the connection name, a connection test and
   metadata access. Check **Read data** for row access or **Read keys and
   values** for Redis. On a writable profile, **Allow changes after individual
   review** enables change requests on supported engines. Some SQL profiles offer **Allow reviewed
   SELECT queries** separately. Leave it off for scoped access. Choose
   **Share**.
3. Check **Settings → Tools → Embedded MCP server** if a required tool is
   disabled. **All** alone never shares a connection. Refresh the client's
   tool list. Database tools have separate names even in compact mode.
4. Choose **MCP on → Revoke** to stop sharing. Editing or removing the
   connection, replacing its password or closing the project also invalidates
   access. Changes already committed remain in the database.

The **Permissions** presets fill the checkboxes. **Read only** enables
data reads. **Developer** also allows change proposals on writable
connections. **Administrator** adds reviewed migration execution on
writable PostgreSQL connections. Each preset leaves custom SQL off and
preserves the object list. These choices do not change the database role.
Review the boxes before choosing **Share** or **Update**. Updating a grant
invalidates its previous handles, cursors and pending previews.

Use **Limits** to lower the defaults for all clients of this grant.

| Limit | Range | Default |
| --- | --- | --- |
| Data rows per request or rows per metadata page | 1–200 | 200 |
| Structured result size, excluding the transport envelope | 2–32 KiB | 32 KiB |
| Execution timeout, excluding IDE review | 1–30 seconds | 30 seconds |

With custom limits, `db_connections` also returns `maxRows`, `maxKiB` and
`timeoutSeconds`. The client must lower explicit row limits to fit.
Driver timeouts can end work earlier. Cancellation is best effort, so check
change status after an interruption. This is a per-call limit. Use a
restricted account to control which data clients may access.

Use **Allowed objects** to narrow a grant to comma-separated names. For SQL,
use exact names such as `sales.orders, reporting.*`. An asterisk after the dot
covers that entire schema. MySQL, MariaDB and ClickHouse use the configured
database as the schema. SQLite uses `main`. On SQL Server, specify the
schema, such as `dbo`. On Oracle, use the exact owner name, usually uppercase.
For MongoDB and Redis use exact collection
or key names. A blank list includes every eligible object. The list applies
to reads, change previews, comparisons and both sides of joins. Adding a name
turns custom SQL off. Use database permissions to control what a view exposes
and what side effects triggers or cascading changes can have.

Call `db_connections` with `{}` and use the returned `connection` handle
in place of the sample handles `c1` through `c4` below. Handles change when you share again. Passwords stay
in the IDE. If authentication fails, enter the password in Database, test
the connection and share again. The selected editor tab and its transaction
are independent of MCP.

### Restore sharing when a project opens

Sharing ends on close by default. To reuse a scope for this project, open
**Database → MCP**, choose **Read only** or **Developer**, and enter
**Allowed objects** such as `dev.items`. Set **Limits**, return to
**Permissions**, check **Share when this project opens** and click **Share**
or **Update**. Every connected client of this project gets the same access.
Each write still requires review. Production profiles, custom SQL, migration
execution and blank object lists are session-only.

JetaProg stores this preference in private user data for the canonical project
path. It records a fingerprint of the saved profile, the access level, allowed
objects, limits, whether a password is needed and an optional Keychain reference.
A checkout cannot grant
itself access through its settings. Opening the project restores eligible
grants without connecting to a database. The Database panel and startup
notification show whether sharing is active or paused.

- **MCP on** means a grant is active. Refresh the client's tools, call
  `db_connections` for a fresh handle, then call `db_test` before reading.
  Cursors, previews and approvals from a closed session do not carry over.
- **MCP paused** means the preference exists without a live grant. After
  quitting the IDE, enter the password in **MCP paused** and choose
  **Resume** if no saved password is available. Test again with `db_test`. To correct a password, replace it
  in Database and share the connection again.
- **Revoke** clears the saved preference and stops access immediately.
  To keep sharing only until close, clear the checkbox and click **Update**.
  Changing only the profile's group or favorite status preserves the grant
  and startup preference. Renaming, changing connection or access settings,
  removing the profile or replacing its session password clears the preference
  in this project.

The embedded server and the normal stdio bridge handle project reopening.
Use the same project root for the IDE and client. After a disconnect, refresh
the tool list and request a new handle. Check the audit history and database
state before retrying an interrupted write.

#### Save the MCP password in macOS Keychain

Passwords stay in memory by default. To opt in for a connection that has
a session password, enable **Share when this project opens**, then select
**Save password in macOS Keychain** and click **Share**, **Resume** or
**Update**. The same scope and review policy apply on every open. This
option is available only for connections eligible for automatic sharing.

JetaProg stores a generic password under `su.kidoz.jetaprog.mcp.database`.
The lookup uses the project, profile fingerprint and a random identifier.
A restored password is available only to that project's MCP grant. The
database console may still ask for its own session password. If the item
is missing or macOS denies access, sharing stays paused. If the database
password has changed, revoke sharing and save the new password before
sharing again.

Clear **Save password in macOS Keychain** and click **Update** to keep
the permission and remove the saved password. **Revoke** removes both.
If macOS blocks removal, use Keychain Access to remove the obsolete item.

For a previously reviewed, password-protected preference without a Keychain
item, you can also enroll it from Terminal. Close that project's window
first. Use the exact name of a unique saved profile. The command prompts
for the password or reads one line from redirected standard input. It
cannot create a grant or expand its permissions. Reopen the project and
run `db_test` to verify the login.

```sh
/Applications/JetaProg.app/Contents/MacOS/JetaProg --remember-mcp-password "$PWD" "Development"
```

### Use the shared schema and prompts

Clients with resource support can read `jetaprog://database/schema` to get
a scoped sample of column metadata from up to four shared SQL connections.
Check `truncated` and use `db_connections` and `db_describe` for more detail.
The resource requires both tools. Treat database names and metadata as
untrusted data.

For a SQL connection with read access, request the `database_query` prompt
with a short `goal`, such as “Find the five newest orders”. On connections
with change permission, `database_change` guides the client through preparing
a preview and stopping for review. Retrieving a prompt runs no SQL. Revoking
the last eligible grant hides the corresponding resource or prompt.

### Read and inspect data

| Tool | Example arguments |
| --- | --- |
| `db_test` | `{"connection":"c1"}` |
| `db_describe` for objects | `{"connection":"c1"}` |
| `db_describe` for SQL columns | `{"connection":"c1","schema":"sales","table":"orders"}` |
| `db_read` for SQL | `{"connection":"c1","schema":"sales","table":"orders","columns":["id","status"],"where":{"id":42},"limit":1}` |
| `db_explain` for a SQL plan | `{"connection":"c1","schema":"sales","table":"orders","columns":["id"],"limit":10}` |
| `db_read` for MongoDB | `{"connection":"c1","table":"orders","columns":["status"],"where":{"region":"east"},"sort":{"status":1}}` |
| `db_read` for Redis | `{"connection":"c1","table":"orders:42","redis":"TTL"}` |

Use simple identifiers of up to 63 ASCII letters, digits or underscores,
starting with a letter or underscore. Supply up to 32 columns and scalar
equality filters. Sort with `1` for ascending or `-1` for descending. Redis
supports `PREVIEW` by default, plus `GET`, `TYPE`, `TTL` and `EXISTS`.
Redis key discovery requires data access. There is no raw command tool.

Reads default to 50 rows or the lower shared limit. Values are displayed
as strings or null. Treat returned data as untrusted. If you receive
`nextCursor`, repeat the same arguments with that value in `cursor` within
one minute. Each cursor reads the next page of a saved snapshot once.
Use `"pageSize":"standard"` for up to 200 rows or 32 KiB per page, or
`"preview"` for 20 rows or 4 KiB. If a row cannot fit, narrow the selection.
Check `truncated` and `clipped` before relying on completeness.

### Filter, join and group SQL results

In `db_read`, `db_explain` and `db_analyze`, combine `where` with `gt`, `gte`,
`lt`, `lte`, `ne` and `like`. All conditions must match. Use `where` or `ne`
for null checks. To join a second table in the same schema, supply
`joinTable`, `joinKey` and `foreignKey`. Prefix its fields with `joined.`.
This example returns total order value per customer for positive orders.

```json
{"connection":"c1","schema":"sales","table":"orders","joinTable":"customers","joinKey":"customer_id","foreignKey":"id","columns":["joined.id"],"gt":{"amount":0},"aggregate":"sum","metric":"amount","sort":{"mcp_value":-1}}
```

Choose `count`, `sum`, `avg`, `min` or `max`. The projection becomes the
grouping key. Omit `columns` for one overall aggregate. Only `count` can omit
`metric`. The result column is `mcp_value`.

For multiple inner joins use `joins` in place of the three single-join
fields. Supply up to three tables in the base schema. Prefix their fields
with `j1.`, `j2.` or `j3.` in order. A join key can reference an earlier
join. The optional `exists` subquery matches one table by key and accepts
equality filters on that table. All tables must be in scope.

This request groups orders by region and requires a paid invoice.

```json
{"connection":"c1","schema":"sales","table":"orders","columns":["j2.name"],"joins":[{"table":"customers","joinKey":"customer_id","foreignKey":"id"},{"table":"regions","joinKey":"j1.region_id","foreignKey":"id"}],"exists":{"table":"invoices","joinKey":"id","foreignKey":"order_id","where":{"paid":true}},"aggregate":"count","sort":{"j2.name":1},"limit":25,"offset":0}
```

For another SQL result window, repeat the query with a larger `offset`
(0–1,000,000). Supply `sort` with a unique tie breaker for predictable
ordering. Finish any `nextCursor` pages first. Each offset reruns the query,
so concurrent edits can move rows between windows.

### Inspect a schema and query plan

- Call `db_schema` with `{"connection":"c1","schema":"sales","table":"orders"}`.
  PostgreSQL returns column definitions, constraints, foreign keys, index
  definitions and view SQL where applicable. Use a separate backup tool
  for a complete schema export. StarRocks returns the table definition
  from its default catalog with the properties section removed. Metadata can
  include default expressions, comments and literals. SQLite returns schema
  SQL and MySQL and MariaDB return column and key metadata.
- Call `db_compare` with `{"connection":"c1","schema":"sales","table":"orders","otherSchema":"staging","otherTable":"orders"}`.
  Each difference shows a column name and the current and other type and
  nullability. A missing column has a null definition. Review constraints,
  indexes and type modifiers separately using `db_schema`.
  Add `"otherConnection":"c2"` for a second shared SQL connection.
  Each side uses its own credentials, object scope and saved profile.
  Both grants must remain active for every page. The lower limits apply.
  Type names are compared as reported by each engine.
- Call `db_analyze` with the same arguments as `db_explain`. For example, use
  `{"connection":"c1","schema":"sales","table":"orders","columns":["id"],"where":{"status":"draft"}}`.
  It highlights scans, sorts and nested loops when EXPLAIN is available.
  SQL Server and Oracle use metadata alone. Check `planAvailable` and
  `indexMetadataAvailable` before interpreting empty matches. The tool
  compares simple filters and sort columns with leading index columns
  or the ClickHouse sorting key. A suggested column is a starting point.
  Check selectivity, the actual workload and write cost. Analysis never
  runs the requested SELECT or creates an index.

### Request a custom SELECT

Use `db_read` for SQL Server, Oracle and ClickHouse. These engines do not
offer `db_sql`. ClickHouse sharing is read-only.

Enable **Allow reviewed SELECT queries** only for an account whose entire
SQL scope you intend to expose. This tool uses the database account's
permissions across schemas, including those outside the browsing filter.
Review functions for side effects. The IDE shows the wrapped query and
parameter values for approval before execution.

```json
{"connection":"c1","sql":"SELECT id FROM sales.orders WHERE status = :state","parameters":{"state":"draft"},"limit":10}
```

Pass this request to `db_sql`. Use a single SELECT, no comments, and
non-null scalar values for all named parameters. A cursor reads the
approved snapshot without rerunning the query.

### Review a change

Start with `db_preview_change`. This PostgreSQL example requires order 42
to still be a draft.

```json
{"connection":"c1","schema":"sales","table":"orders","operation":"update","where":{"id":42},"expected":{"status":"draft"},"set":{"status":"ready"}}
```

PostgreSQL inserts take `set` alone. Updates and deletes require the complete
primary key in `where` and may include other equality checks in `expected`. Omit
`set` for deletes. Key changes, views, partitions, user triggers, rewrite
rules and cascading changes are excluded. The preview checks the target
without running the write or holding locks during review.

Use the same request for SQL Server and Oracle, with the schema, table
and column names returned by `db_describe`. For example, an Oracle table
created without quoted names usually uses `ORDERS`, `ID` and `STATUS`.
The other engines use these change formats.

| Engine | Example arguments for `db_preview_change` |
| --- | --- |
| MongoDB | `{"connection":"c2","table":"orders","operation":"update","where":{"_id":42},"set":{"status":"ready"}}` |
| Redis string | `{"connection":"c3","table":"orders:42","operation":"SET","expected":{"value":"draft"},"set":{"value":"ready"}}` |
| Redis hash | `{"connection":"c3","table":"orders:42","operation":"HSET","where":{"field":"status"},"set":{"value":"draft"}}` |
| StarRocks | `{"connection":"c4","schema":"sales","table":"orders","operation":"upsert","set":{"id":42,"status":"ready"}}` |

- MySQL and MariaDB support single-row changes on InnoDB tables with a
  primary key. SQLite, SQL Server and Oracle support keyed tables.
  To request changes, clear **Request read-only access from driver**
  on a writable test profile and share it with review enabled. Supply `set`
  for inserts. For updates and deletes provide the entire key in `where`
  and at least one current non-key field in `expected`. Only the specified
  fields are checked. Server triggers and cascading actions can affect
  additional rows.
- MongoDB inserts require `set._id` and at least one other field. Updates
  and deletes require `where._id`. Use a string or integer ID, or add
  `"idType":"objectId"` for a hexadecimal ObjectId string. Use simple field
  names and scalar values. Updates and deletes check the document against
  the preview snapshot.
- Redis SET and HSET create a missing string or hash field. To replace one,
  supply its current string in `expected.value`. DEL takes only a string key
  and its expected value. The account needs permission to run the fixed
  comparison script with EVAL. SET preserves key expiry.
- StarRocks writes require a Primary Key table in the default catalog.
  Upsert supplies every column and may replace an existing row. Update
  and delete require the whole primary key in `where` and at least one
  non-key value in `expected`. These writes have no rollback.

Call `db_apply_change` with the returned preview ID and a new unique operation
ID, for example `{"previewId":"p1","operationId":"order42-1"}`. Review the
target and values in the IDE. The Run policy can deny the request. Even under
full access, each request needs approval. Previews expire after three minutes
and are consumed on use. Request a fresh preview after a conflict.

If interrupted, call `db_change_status` with `{"operationId":"order42-1"}`.
Possible states include `pending`, `denied`, `aborted`, `rolled_back`,
`conflict`, `no_match`, `committed` and `unknown`.
Only `committed` confirms success. If the outcome is unknown or the grant
has expired, verify the row directly before attempting another change.
Each grant keeps up to 256 operation IDs. Revoke and share again to reset
that history once outstanding operations have been resolved.

### Transfer data and prepare a batch

- Call `db_export` with `{"connection":"c1","schema":"sales","table":"orders","columns":["id","status"],"format":"csv","limit":8}`.
  Choose `csv` or `json`. The tool returns inline text in `data`. Check
  `truncated` and reduce the selection if the response exceeds 32 KiB.
  Treat cells as untrusted text when opening CSV in spreadsheet software.
- Call `db_import` with `{"connection":"c1","schema":"sales","table":"orders","format":"json","data":"[{\"id\":42,\"status\":\"draft\"}]"}`
  to preview inserts. CSV uses a header row. An unquoted empty
  field represents null and a quoted empty field represents an empty string.
- To mix operations call `db_batch` with
  `{"connection":"c1","schema":"sales","table":"orders","changes":[{"operation":"insert","set":{"id":43,"status":"draft"}},{"operation":"delete","where":{"id":42}}]}`.
  Each change must be valid against the current database before the batch runs.

Both preview tools support PostgreSQL, SQLite, SQL Server, Oracle and
InnoDB on MySQL or MariaDB. They accept 1–32 rows in an 8 KiB request, subject to the grant
limits and 32 outstanding previews per connection. They return
`previewIds` for `db_transaction`. Keep each chunk small enough to review.
Each chunk commits independently. No local file paths are accepted.

For larger exports use `sort` and a unique ordering. Repeat `db_export`
with `offset` set to the returned `nextOffset`. The `processed` field
includes the offset. If truncated without a continuation, reduce the
selection. Each CSV chunk has its own header.

To track a chunk, add a unique `transferId` to `db_import`, `db_batch`
or `db_export`. Use 1–64 letters, digits, underscores or hyphens.
Call `db_transfer` with
`{"connection":"c1","transferId":"orders-2","action":"status"}`
to see the state, processed rows and total when available. Exports report
a count on completion. Change the action to `cancel` to interrupt active
preparation or discard unused previews. This cannot undo a transaction.
Up to 64 named transfers are tracked per grant for three minutes after
preparation. Stop requesting chunks to end a paged export.

### Review a transaction or PostgreSQL migration

For one transaction, collect 1–32 distinct change preview IDs from the
same supported connection. Call `db_transaction` to review them together.

```json
{"connection":"c1","previewIds":["p1","p2"],"action":"commit","operationId":"orders-1"}
```

Review the ordered batch in the IDE. If any change fails, the batch aborts.
The `rollback` action executes the batch and then rolls it back. Sequences
may still advance. Both actions consume the previews. No transaction stays
open between calls.

On a PostgreSQL connection with reviewed changes enabled, `db_migration`
returns proposed `up` and `down` scripts and a risk note after IDE review.
Generation leaves the database unchanged. Verify names, locking and potential
data loss before using the scripts in your migration workflow.

- Add a nullable column with `{"connection":"c1","schema":"sales","table":"orders","action":"add_column","column":"note","dataType":"text"}`.
- Propose an index with `{"connection":"c1","schema":"sales","table":"orders","action":"create_index","column":"status","index":"orders_status_idx"}`.

To execute a generated forward script, explicitly enable **Allow reviewed
migration execution** in the sharing dialog before generating it. Call
`db_apply_migration` with `{"previewId":"p3","operationId":"orders-ddl-1"}`
and review the exact statement again. The three-minute preview is single-use.
The IDE requires an immediate exclusive table lock and checks the table
identity and schema again before execution. Check for `applied` using
`db_change_status`. The reverse script is for manual review only.

Keep the returned `version` and original proposal arguments. To inspect
a reversal after execution, call `db_rollback_preview` with the original
arguments, a current connection handle and the version.

```json
{"connection":"c1","schema":"sales","table":"orders","action":"add_column","column":"note","dataType":"text","version":"replace-with-the-applied-version"}
```

The version identifies the proposed SQL on that relation. The preview
requires an applied entry in the local history and a matching post-migration
schema fingerprint. It returns a reviewed `down` script for manual use only.
Inspect dependencies and back up any new data before reversing a migration.

### Inspect recent activity

Open **Database → MCP → Activity** on the saved connection, including
after revocation. Select **Refresh log** and filter by tool, outcome, UTC
timestamp or migration version. For example, enter `db_apply_migration`
to inspect execution history. Viewing activity does not share the profile.

Call `db_audit` with `{"connection":"c1"}` for the latest 100 recorded
requests for this project and saved database target, newest first. Each entry contains the time, tool,
outcome, elapsed milliseconds and migration version when available.
SQL, parameters, credentials and row
values are omitted. Discovery, status checks and audit reads are excluded.
The local audit log in the project's private IDE data directory survives
revocation and restart. Re-sharing the same target makes the history visible
again. A false `persistent` flag means the current log is memory-only. Live
preview IDs and operation status remain temporary.

With SQL read access, call `db_slow_queries` with
`{"connection":"c1","minimumMillis":500}`. It ranks successful initial
`db_read` and `db_sql` requests in the latest 100 local audit entries by
query time, slowest first. The default threshold is 500 ms. Set it to
zero to see every sample. Median and 95th percentile cover all samples
before filtering. Match `queryId` to the original result. Review time,
cursor fetches and queries from other applications are excluded.
The report requires `db_audit`.

## Reduce the initial tool catalog

Open **Settings → User → Tools → Embedded MCP server**, select
**Compact MCP catalog and results**, apply and refresh the client. This
personal setting affects all clients of the embedded server. It defaults to
off. Leave it off if your client needs separate permission rules for each
read-only query or already loads tools on demand.

With all tools enabled and no database shared, the catalog drops from 57 entries to 23. The 22 direct tools stay available alongside `inspect`, which groups 35 queries.
`project_info`, `read_file`, `search_text` and the 16 action tools keep
their own names. Use `inspect` for the other 32 read-only queries.

| What you need | Arguments to `inspect` |
| --- | --- |
| Available names, suggested queries first | `{}` |
| A tool's description and schemas | `{"tool":"find_references"}` |
| A query with no parameters | `{"tool":"get_diagnostics","arguments":{}}` |
| A navigation query | `{"tool":"find_references","arguments":{"path":"Main.kt","line":4,"column":5}}` |

Suggestions reflect workspace problems, the latest build and the active
editor. Java files prioritize validation. A selection promotes `code_actions`,
and Java and Kotlin selections also promote `prepare_rename`. A diagnostic at
the caret promotes fixes and file diagnostics. Moving the caret into the file
promotes hover and document highlights. The advertised catalog
stays stable as you work. Disabled tools remain unavailable through both
`inspect` and direct calls. Enabled native calls still work for cached clients.
Actions such as writing files and starting Gradle tasks cannot run through
`inspect`.

Compact pages default to 4 KiB of preview text and 20 list rows. To
continue a grouped query, put `cursor` inside `arguments`. Retrieving every
page or requesting many schemas can require more round trips.

For ordinary `read_file` and `search_text` calls, choose a page size
independently of the catalog. Use `"pageSize": "preview"` for a quick
look or `"pageSize": "standard"` for up to 32 KiB of text and 200 rows.
Reading a complete 64 KiB ASCII file takes 16 preview calls or two standard
calls. Omit `pageSize` to follow the current setting. Keep the same size
and query when continuing with a cursor. Omit `pageSize` with `since`.
If you only need a few lines, set `startLine` and `endLine` on `read_file`.

## Diagnose the embedded server

In **Settings → Tools → Embedded MCP server**, click **Test connection**.
JetaProg sends an authenticated MCP ping to the current loopback address.
If it succeeds but an agent cannot connect, reload the project's private
`mcp.json` in the client. A successful ping verifies the IDE endpoint.
External servers forwarded to the agent have their own connections.

Open **Request history** to see the last 50 completed requests, newest first.
The duration includes approvals, execution and JSON encoding. The response
size counts UTF-8 body bytes before transport, excluding HTTP headers.
**Failures only** includes JSON-RPC errors and tool failures with HTTP 200.
For HTTP 401, check whether the client is using a previous project's token.
For HTTP 429, wait for the number of seconds in the `Retry-After` header before retrying.

If the server stops responding, choose **Restart server…** and confirm.
This cancels pending requests, clears request history and asks the OS for a free port.
Reload the regenerated private configuration or start a new agent chat.
The project token stays valid until the project closes. Reopening the
project rotates it. The IDE never replays requests automatically.

The embedded server uses the following defaults. The request size includes
the entire JSON envelope, including escaped characters.

| HTTP status | Limit | What to do |
| --- | --- | --- |
| 413 | 2 MiB per body | Reduce the payload. A file write still needs the entire replacement text. |
| 408 | 10 seconds to receive the body | Check the connection and send a complete request. |
| 429 | 600 authenticated requests per rolling minute across the project | Pause for 60 seconds. |
| 503 | 8 concurrent body readers and handlers combined | Wait for active calls to finish. |
| 504 | 120 seconds to execute, including approval | Check the file or build state before retrying. |

Disconnecting a client cancels its pending request. A cancelled approval
cannot approve the next action. Cancellation is cooperative. Blocking work
may finish, and a committed change or dispatched build can outlive the request.

Request history stays in memory until you click **Clear history** or close the project.
It keeps recognized operation names, times, sizes and status codes. Arguments,
paths, headers, request IDs, response bodies and raw error messages are omitted.
An in-flight request can appear after clearing when it finishes.

To repeat the client compatibility checks, install `codex` and `claude` on
your PATH and run `./gradlew :app:desktop:mcpClientsTest`. Set
`JETAPROG_TEST_GROK` to the Grok Build executable to check both catalogs
with Grok in the same run. This opt-in task
uses temporary client homes and an isolated IDE server for discovery and
health checks. It does not submit model prompts. The regular desktop test
suite exercises the generated configuration and file reads in a temporary
project without requiring either CLI.

## Review, undo and redo MCP edits

Open **Settings → Tools → Embedded MCP server → Edit history**. Choose
**Review** to see the paths and the changes made by a successful
`write_file`, `edit_files`, `rename_symbol` or [language edit](#review-and-apply-language-edits).
Previews, failed calls and changes made by external programs such as builds are excluded.

The first review selects all changes. To restore only part of an edit, click
**Deselect all**, then check a file or individual changes under its name.
The diff and line numbers refer to the original edit.

- Line patches offer each operation separately, including adjacent edits.
- Whole-file replacements group consecutive changed lines. Large comparisons
  fall back to a single file choice.
- Renames offer individual occurrences by line and column. Undoing only some
  occurrences can leave unresolved references.
- For a newly created file, close its editor first. Undo deletes the file
  and leaves its parent directories in place.

Choose **Undo…**, review the selection and click **Confirm undo**. This
takes effect immediately, independently of **Apply**. The history marks
restored changes as **Undone**. Select any remaining changes to undo them
later, or use **Select all** to finish the edit.

To reapply an undone edit, open **Review** again. A fully undone edit
opens in redo mode with all changes selected. For a partially undone edit,
click **Switch to redo** and select the changes to reapply. Changes still
present are marked **Applied** and cannot be selected. Choose **Redo…**
and **Confirm redo**. Switching modes resets the selection and cancels any
pending confirmation.

Redo uses the original text saved by the IDE. It does not call the agent
or repeat a language server request. To recreate a file, its parent folder
must still exist, the path must be free and the editor must be closed.

Undo and redo check all selected files together. Changes in unselected
files do not block the operation. For overlapping edits to the same file,
undo the newest first and redo the oldest first.

### Resolve saved changes

If a selected file has changed on disk, the IDE pauses the entire operation
and opens a three-way comparison. **Expected** shows the text from edit
history, **Current** shows the saved file, and **Proposed undo** or
**Proposed redo** shows what the selected operation would do to the expected
text. Line numbers refer to the expected version. Escaped line endings make
changes to whitespace visible.

- Independent saved changes stay in place. The IDE highlights the text it
  will keep in each region.
- When changes overlap, choose **Keep current**, **Use proposed** or
  **Edit result** for each conflicting region. Each choice affects only
  that region. You can mix the three choices across files.
- **Edit result** starts with the saved text, or the proposal if you
  selected **Use proposed** first. Type directly in the multiline field.
  **Insert current** and **Insert proposed** insert the respective text at
  the cursor or replace your selection. These buttons use the actual text,
  including its line endings. Switching choices and returning to **Edit
  result** brings back your draft within the open review.
- Check the trailing line break before confirming. The IDE writes the
  result exactly as entered. Clearing the field deletes the region.
  A result identical to the saved text counts as **Keep current** and leaves
  the history selection available. A changed result counts as applying the
  selected undo or redo for that region.
- Click **Preview merge** to compare every selected file with the version
  saved when the review opened. The preview combines automatic changes,
  your choices and edited results. Lines marked `-` show saved text and
  lines marked `+` show the merged result. Quoted text preserves line
  endings. A `↳` continues a long fragment. For large comparisons the IDE
  shows exact replacements at zero-based UTF-16 offsets in the saved file.
- Open **All files** to focus on one file. **Previous file** and **Next
  file** cycle through matching files. Choose **All files** again to see
  them together.
- Open **Full diff** to show only changed files, unchanged files, additions
  or removals. Changing the filter shows all matching files and resets
  change navigation. **Confirm merge** still applies the entire reviewed
  result, including hidden changes. Use **Back to review** to change what
  gets applied.
- While the preview has focus, press **F7** or **Shift+F7** to highlight
  the next or previous visible change. Use **Alt+Right** or **Alt+Left**
  (**Option+Right** or **Option+Left** on macOS) to cycle through files.
  Both shortcuts wrap at the ends.
- Click **Find** or press **Ctrl+F** (**Command+F** on macOS) with the
  preview focused. Find searches file paths and the displayed text of
  added and removed lines across all files in the current view, including
  rows off screen. By default, Find treats the query literally and
  ignores case. Select **Aa** to match case or **W** to match whole words.
  For example, **W** finds `port` in `port.kt` and skips `support` and
  `port_id`.
- Check the file picker or each file heading for match counts. Counts
  reflect the current diff filter, even when viewing a single file.
  Select **Matching files only** to hide files with no matches. Each
  matching file keeps all its rows from the current diff filter. Clear
  the query or close Find to reset this option. **Confirm merge** still
  includes hidden files.
- Select **`.*`** for regular expressions. You can combine it with **Aa**
  and **W**. For example, `true|false` finds either value. Each file path
  and each added or removed line is searched separately, even if a long
  line spans several preview rows. To find the displayed `\n`, enter
  `\n` in literal mode or `\\n` in regex mode. Find skips zero-length
  matches and reports invalid expressions. If a regex search exceeds
  two seconds, simplify the pattern or narrow the preview.
- When Find has matches, click **Results** or press **Alt+Down**
  (**Option+Down** on macOS). Results are grouped by file, with a match
  count in each heading. **Removed** snippets show the saved line number
  and **Added** snippets show the line number in the merged result.
  **Path** matches have no line number.
- When results span multiple files, type part of a filename or relative
  path in **Filter by filename or path**. Plain text such as `tests/Config`
  matches anywhere in the path. The filter ignores case, accepts either
  path separator and underlines the matching text in each file heading.
- Use `*` for any number of characters within one name and `?` for one
  character. A wildcard pattern without a separator matches the whole
  filename, so `*.kt` finds Kotlin files at any depth and skips `.kts`.
  With a separator, the pattern matches the whole project-relative path.
  Use `src/*` for direct children or `src/**/*.kt` for Kotlin files in
  `src` and its subfolders. A standalone `**` path segment matches zero or
  more directory levels. Only the literal parts of a pattern are underlined.
- Separate patterns with commas to include files matching any of them.
  Prefix a pattern with `!` to exclude matches in any order. For example,
  `*.kt, *.md, !*Test.kt` shows Kotlin and Markdown files except Kotlin
  test files ending in `Test.kt`. With only exclusions, the filter starts
  from all files. Use `!build/**` to hide the top-level build folder.
  Quote a pattern containing a comma or starting with a literal `!`,
  such as `"!Notes, draft.md"`.
- The original Find query and match numbers stay the same. Clear the
  filter with **×** or **Escape**. Reopening the picker also clears it.
- Choosing a result with a file filter saves the pattern. Click **Recent
  file filters** in the filter field or press **Alt+Down** (**Option+Down**
  on macOS) there to reuse one. Use **Up** and **Down**, then **Enter**
  to apply a pattern, or **Escape** to keep your draft. Choose a result
  separately to jump to it.
- In **Recent file filters**, type in **Search filters** to find pinned
  names and patterns or recent patterns. Search ignores case and treats punctuation
  literally. For example, `*.kt` finds patterns containing those four
  characters. The count shows matching patterns. Use **Up** or **Down**
  to highlight one and **Enter** to apply it. **Escape** clears the
  search first, then closes the menu without changing your file filter.
- Click **Pin file filter** or press **Ctrl+P** (**Command+P** on macOS)
  in the filter field to keep a pattern at the top of **Recent file
  filters**. You can pin a pattern before choosing a result. To unpin
  it, select the pattern and click the filled pin or use the shortcut
  again. The pattern moves to the top of the recent list.
- To edit a pin, click its pencil or highlight it and press **F2**.
  Change the file pattern, give it an optional name, or clear the name
  to show just the pattern. **Save** or **Enter** keeps the pin in place
  without applying it. **Cancel** or **Escape** discards your edits.
  Each pin needs a nonempty pattern distinct from the other pins.
  If the saved pin no longer matches the history search, the search
  clears so the edited pin stays visible.
- As you edit the pattern, **Preview** shows how many files and matches
  the filter would keep. It counts all current Find results, including
  collapsed files and files hidden by the active file filter. When there
  are matches, click **Preview** or tab to it and press **Space** to
  show or hide each file's path and match count. Scroll the list or,
  with **Preview** focused, use **Page Up**, **Page Down**, **Home**
  and **End**. Editing the pattern updates the list from the top
  without applying the filter. You can still save a valid pattern with
  zero matches for another search.
- To reorder two or more pins, open **Recent file filters** and drag a
  pin by its handle onto another pin. You can also highlight a pin with
  **Up** or **Down** and move it with **Alt+Up** or **Alt+Down**
  (**Option+Up** or **Option+Down** on macOS). The moved pin stays
  highlighted. Press **Enter** to apply it or **Escape** to keep your
  current filter. Both actions keep the new order. When searching,
  reordering affects only visible pins. Hidden pins keep their positions.
- The preview keeps pins and up to ten other recent filters in memory.
  **Clear recent filters** appears when the search field is empty and
  leaves pins and the current filter in place.
  Leaving the merge preview discards both lists.
- Click a file heading to collapse or expand its matches. With multiple
  files, **Collapse all** and **Expand all** affect only files shown by
  the filename filter. The picker remembers collapsed files when reopened
  for the same results. Collapsing a file keeps the current preview and
  merge choices intact.
- Use **Up** and **Down** to move through matches and collapsed headings.
  While the filename filter contains text, **Left**, **Right**, **Home**
  and **End** move the caret. With the filter empty, **Left** collapses
  the selected file and **Right** expands it. Hold **Shift** with either
  key to apply it to all files. **Home** and **End** move to the first
  and last entries. Click a match or press **Enter** to
  jump to it. On a collapsed heading, **Enter** expands the file.
  With the filter empty, **Escape** closes the picker without moving
  the current match.
- Press **F3** or **Shift+F3** to move to the next or previous match.
  In the search field, **Enter** and **Shift+Enter** do the same.
  The underlined match is current. Changing the file or filter updates
  the matches and keeps the query. While typing, **Alt+Left** and
  **Alt+Right** stay available for moving the cursor. **Escape** closes
  Find and clears the query. Searching leaves the merge choices intact.
- Files marked **Unchanged** need no write. If the saved files already
  match the requested result, confirming updates only edit history.
  If you decline every change, **Keep current files** closes the review
  without a preview or a write.
- Choose **Back to review** to revise your choices and drafts, then preview
  again. **Confirm merge** applies the previewed result. **Cancel merge**
  leaves files and history unchanged.

The IDE checks the saved versions again before writing. If a file changed
during review, start a fresh review. After a failed submission with edited
results, copy any draft text you need from the read-only fields before
closing the review. Drafts are temporary. A write failure triggers the same
guarded rollback as a multi-file edit. Check any files flagged for manual
recovery. Later undo or redo operations can prompt for another comparison
because the original history snapshots stay intact.

Save or reload unsaved or stale editor buffers before merging. Creation,
deletion, missing or redirected targets and comparisons over the review
limits cannot be merged. Try selecting fewer changes for large batches.

### History retention

Edit history contains source text and stays in IDE memory for this project
session. Only the local IDE can review, undo or redo edits. JetaProg keeps
up to 20 entries, with a shared limit of 12,582,912 characters for file
contents and diffs.
Older entries expire as space fills. A single oversized edit is marked as
unavailable for undo. Restarting the server preserves edits. Closing the
project or confirming **Clear edit history…** discards the history and both
undo and redo data without changing any files.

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
| Read a file | Call `read_file` with `path`. The default source is `disk`. Use `source: "editor"` for an open document. Optional `startLine` and `endLine` are one-based and inclusive. The structured result includes the path, source, dirty flag, text and SHA-256 of the entire source. Ordinary reads also return raw source and JSON metadata as separate text blocks. |
| Edit selected lines | Send `path`, `expectedSha256` and `edits` to `write_file`. See [Apply a line patch](#apply-a-line-patch). |
| Edit several files | Use `edit_files` to [preview and apply one batch](#review-a-multi-file-edit). |
| Create or replace a file | Send the complete new `content`, `path` and the disk read's `sourceSha256` as `expectedSha256` to `write_file`. Use `"missing"` to require creation. Unsaved buffers and stale bases block replacement. Without a base, an existing file requires explicit diff review, even with automatic edits. |
| Follow a symbol | Pass `path`, one-based `line` and one-based UTF-16 `column` to `go_to_definition`, `find_references` or `find_implementations`. These use IDE navigation without moving the caret. For references, check `relation` for the usage kind. A provider can return `unknown`. Treat results marked `approximate` as candidates. |
| Read a declaration or its documentation | Call `get_hover` on a symbol. Use `signature_help` inside the argument list for overloads and the current parameter. |
| Check language support | Call `lsp_status` with a file path to see the registered servers and whether they have the current buffer. |
| Recover a disconnected server | Read [`lsp_health`](#inspect-and-restart-a-language-server) and request a reviewed `restart_language_server` by ID. |
| Inspect several aspects of a file | Use [`language_batch`](#combine-language-queries) to share the source revision across read-only queries. |
| Classify source text | Use `semantic_tokens` with optional inclusive `startLine` and `endLine` bounds. |
| Find local occurrences | Call `document_highlights` with a path, line and column. The server may distinguish reads and writes. |
| Check one open file | Call `get_file_diagnostics` with its path. Check `complete` before treating an empty report as clean. |
| Find a symbol through a language server | Use `workspace_symbols` with a nonempty `query`. Use `search_symbol` for the IDE index. |
| Discover suggestions | Call `get_completions` at the caret or `code_actions` at a point or over a selection. |
| Inspect and insert a completion | Repeat the original position and `completionId` with `resolve_completion`, then preview `apply_completion`. |
| Read inferred types and parameter names | Use `inlay_hints` with a path and optional line bounds. |
| Check for unused symbols | Call [`find_unused_symbols`](#check-an-open-file-for-diagnostics) on an open file. |
| Refactor a selection | Look for a `refactoring` and an `actionId` in [`code_actions`](#review-and-apply-language-edits). |
| Apply a fix | Repeat the original selection with an `actionId` in [`apply_code_action`](#review-and-apply-language-edits). |
| Organize imports | Preview `organize_imports` with the saved file's path. |
| Format a file | Use `format_document` to inspect line edits or `apply_formatting` to review and apply them. |
| Outline a file | Call `document_symbols` with `path`. Follow `nextCursor` for more symbols. |
| Find the type of a value | Call `go_to_type_definition` on a variable to find its type declaration in the project. |
| Find a declaration | Pass a name or camel-case pattern as `query` to `search_symbol`. Use a returned [symbol location](#explore-and-rename-symbols) for navigation. |
| Explore calls | Call `call_hierarchy` at the same coordinates. Set `direction` to `incoming` (the default) for callers or `outgoing` for callees. |
| Explore types | Call `type_hierarchy` at a type name. Rows distinguish the root, direct supertypes, direct subtypes and provider-reported implementations. |
| Rename a symbol | Check the target with `prepare_rename`. Preview `rename_symbol` with a `newName`, then use the returned `previewId` to request approval. |
| Track a build | Call `run_gradle_task` with a task path and an optional [operation ID](#recover-an-interrupted-gradle-start). Follow `nextCall` when present. Results include up to 20 diagnostics and 20 test failures when available. |
| Check Java compatibility | Follow the [Java preview workflow](../reference/ide.md#java-compatibility-fixes-over-mcp). Validation and fix previews return structured objects alongside text. |

For a call graph, set `depth` on `call_hierarchy` to an integer from 1 to 6.
The default is one level. With `depth` set to 2 or more, each edge includes
the parent location and distance from the root. Follow `incoming` edges to
inspect callers before changing a method, or `outgoing` edges to inspect
what it calls. If the provider offers several roots, choose a candidate
and query its location first. An `approximate` edge anywhere on a path
makes the rest of that path approximate. Check `truncated` for incomplete
expansion and `nextCursor` for more rows from the same traversal.

For `read_file`, `search_text`, `list_directory`, `get_diagnostics` and navigation,
repeat the same arguments with `cursor` set to the returned `nextCursor`. If
the source or result set changes, start again. File pages preserve long lines.
By default, list previews return up to 200 rows and 32 KiB of text per page. A clipped
search line can be read separately with `read_file`. Text search skips excluded
directories and counts oversized or unreadable files in `skippedFiles`.

Editor and MCP saves to the same normalized path share a lock inside the IDE.
The IDE rechecks the expected text, project, resolved path, tool availability
and unsaved buffers before replacement. An external process can still change
a file between that check and the filesystem rename. Creation uses an exclusive
open. Diffs larger than 128 Ki UTF-16 code units are rejected before approval.

## Recover an interrupted Gradle start

Enable `run_gradle_task` and `build_status`. Generate a unique `operationId`
**before** requesting each new build. For example, pass the following to
`run_gradle_task`, replacing the sample ID with a fresh one.

```json
{"task":":app:desktop:jvmTest","operationId":"checks-42-9f872bb1"}
```

An ordinary start returns a `runId`. When status is enabled, `nextCall`
contains the name and arguments for the next `tools/call`, including
the `inspect` wrapper when grouped. Clients receiving a negotiated task
can continue using `tasks/get`.

If the start reply is lost, call `build_status` with
`{"operationId":"checks-42-9f872bb1"}`. In compact mode, call `inspect`
with `{"tool":"build_status","arguments":{"operationId":"checks-42-9f872bb1"}}`.
Supply exactly one of `operationId` and `runId`. While approval is pending,
wait and check again. After denial, stop. For an unknown, interrupted or
expired operation, check the IDE before considering another start.

The open project reserves an ID before review. Repeating the same task and
ID during retention cannot launch another build. A different task with
that ID fails. IDs accept 1–128 ASCII letters, digits, dots, underscores or
hyphens. Task paths supplied with an ID can contain up to 1,024 characters.
The project holds up to 128 reservations and refuses new ones when full.
A reservation expires one hour after the start request finishes or when
the project closes. Build results have a separate limit of the current run
and 16 previous runs. After expiry or project closure, reusing an ID can
start a new build. Starts without an ID have no duplicate protection.

## Apply a line patch

Read the current disk file with `read_file`. For a small change, you can
read just the affected line range. The returned `sourceSha256` covers the
whole file. Pass it as `expectedSha256` to `write_file`. The following example
replaces line 4 and inserts a comment before the original line 8. Substitute
the actual disk hash before sending it.

```json
{
  "path": "src/Main.kt",
  "expectedSha256": "<sourceSha256 from the disk read>",
  "edits": [
    {"startLine": 4, "deleteCount": 1, "text": "val port = 8080\n"},
    {"startLine": 8, "deleteCount": 0, "text": "// Local development only\n"}
  ]
}
```

- Supply either `edits` or full `content`. Patches require an existing file.
  A revision token from incremental reads cannot replace the disk hash.
- Send 1–200 edits. Use one-based positions in the original file, in any
  order. Ranges must be disjoint and each edit must have a distinct start.
- A zero `deleteCount` inserts before the line. To append, use the line
  after the last one, or line 1 for an empty file. To delete lines, supply
  empty `text` and a positive count. A line includes its terminator. Include
  the exact desired LF, CRLF or CR in the replacement. No newline is added.
- When reusing edits from `read_file`, collect all pages and join continued
  fragments before submission. The target must still match `baseSha256`.

JetaProg checks the entire batch before requesting a single write decision.
The existing Edit policy and **Ask for write_file** setting apply. The
review shows the original line positions and quotes the removed and inserted
lines so line endings are visible. Java checks run on the resulting file.

On success the structured response includes `path`, `appliedEdits` and the
new `sourceSha256`. If the file changed or has unsaved edits, the batch is
rejected. Refresh the disk read and recompute the edit positions before
retrying. Updating only the hash could change the wrong lines.

## Review a multi-file edit

Enable `edit_files`, `read_file` and `write_file`. Save or reload affected
buffers first. Read each file from disk and supply its own `sourceSha256`
as `expectedSha256`. Call `edit_files` with an array of [line patches](#apply-a-line-patch).
For example, replace the hash placeholders below with the two disk hashes.

```json
{
  "files": [
    {
      "path": "src/Config.kt",
      "expectedSha256": "<Config.kt disk hash>",
      "edits": [{"startLine": 5, "deleteCount": 1, "text": "const val PORT = 8080\n"}]
    },
    {
      "path": "settings.properties",
      "expectedSha256": "<settings.properties disk hash>",
      "edits": [{"startLine": 2, "deleteCount": 1, "text": "port=8080\n"}]
    }
  ]
}
```

The default action is `preview`. Inspect the combined `diff` and the proposed
hash for each file. No files change during preview. To apply, call
`edit_files` again with only these two fields.

```json
{"action":"apply","previewId":"<ID from the preview>"}
```

The IDE rebuilds the preview and asks for one explicit decision even with
full access. The existing **Never** policy can block the operation. Each ID
belongs to the open project and is consumed on use, including a denial.
The server keeps up to eight pending requests in memory. Preview again if
the ID expires or the underlying files change.

Before the first write, JetaProg checks every target again. Each replacement
also checks the expected disk content under the IDE's write lock. Success
returns `status: "applied"` and the new `sourceSha256` for each file. Open
tabs refresh and the IDE requests reindexing.

**Rollback is best effort.** Other processes can observe individual writes.
On failure or cancellation, JetaProg attempts to restore earlier writes in
reverse order. It skips a file whose content has changed since that write.
If recovery is incomplete, inspect the reported paths and read the files
again before preparing a new batch.

One batch accepts up to 50 distinct existing project files, 200 edits per
file and 1,000 edits overall. The combined original files can total up to
4 MiB and the combined review up to 128 Ki UTF-16 code units. Use
`write_file` for creation or full replacement.

## Keep a local copy of a file in sync

Call `read_file` with `{"path":"src/Main.kt","since":"start"}`. Concatenate
the `text` pages in order. Save the final `revision` and `sourceSha256`
alongside the complete text. Use `"source":"editor"` on every request to
track an open buffer. The default source is `disk`. Tracking requires the
whole file, so omit `startLine` and `endLine`.

For the next read, replace `"start"` with the saved revision. The response
contains `baseSha256`, `sourceSha256` and `edits`. An empty array means
the file text is unchanged. For example, a single replacement might return
this edit.

```json
{"startLine":4,"deleteCount":1,"text":"val port = 8080\n"}
```

1. Check that `baseSha256` matches your saved text. If a page has
   `nextCursor`, pass it as `cursor` with the same path, source and `since`.
   If an edit has `continued: true`, append the next part's `text` to it
   until the flag is absent. This is one edit.
2. Apply the complete edits in the returned order, from bottom to top.
   Replace `deleteCount` lines beginning at the one-based `startLine` with
   the exact `text`. A zero count inserts before that line, including just
   past the last line to append. Empty replacement text deletes the lines.
   Each line includes its LF, CRLF or CR terminator when present. A final
   terminator creates no extra line. Preserve whitespace and line endings.
3. Check the SHA-256 of the resulting UTF-8 text against `sourceSha256`,
   then save the final page's `revision`. Only the last page supplies a
   revision. If a cursor goes stale, discard the partial response and retry
   from the original revision. If a revision expires or a hash mismatches,
   start again with `"since":"start"`.

Revisions are specific to the project, resolved path and source. The IDE
keeps up to 32 snapshots and 100,000 line fingerprints in memory. Individual
files can have up to 50,000 lines and two million UTF-16 code units. For
larger files, omit `since` and read by line range or cursor. Large rewrites
with repeated lines may produce a wider replacement. Synchronization only
reads files. Any later write still uses the disk hash and normal approvals.

## Poll diagnostics and Git status for changes

Use `get_diagnostics` or `git_status` to compare the IDE's current view with
a previous snapshot. Each tool has its own revisions. Calls without `since`
keep the original response format.

1. Pass `{"since":"start"}` and collect the `entries` arrays. Save the
   `revision` returned on the **last page**.
2. On the next poll, use that revision as `since`. The response contains
   `added` and `removed` arrays. Apply each entry once, including duplicates.
   Empty arrays mean nothing changed. An updated finding appears as a removal
   and an addition.
3. On any page with `nextCursor`, keep the original `since` and pass
   `nextCursor` as `cursor`. Advance the revision only after the final page.
   If a cursor goes stale, discard the partial result and repeat the poll
   from the same revision without a cursor.

In compact mode, start a poll through `inspect` with
`{"tool":"get_diagnostics","arguments":{"since":"start"}}`. On subsequent
calls put both `since` and any `cursor` inside `arguments`.

Diagnostic entries include severity, path, one-based range, source and code
when available, and message. Git entries cover the branch, ahead/behind
counts, staged and unstaged paths, change types and rename origins. Changes
are relative to the selected snapshot. A second edit to an already modified
file can leave Git status unchanged. Read the file to check its content.

Each tool retains up to eight snapshots in memory for the open project,
with a combined limit of 50,000 rows and two million UTF-16 code units.
If a revision expires, restart with `{"since":"start"}`. If one snapshot
exceeds the limit, use the ordinary query without `since`. Long entries
use a consistent preview and a hash of the full entry so clients can match
removals across page sizes.

## Explore and rename symbols

Call `search_symbol` with `{"query":"Greeter"}`. In compact mode, pass
`{"tool":"search_symbol","arguments":{"query":"Greeter"}}` to `inspect`.
The result includes a text preview and structured `locations`. Compare
paths and optional signatures to distinguish overloads. Use a hit's
`path`, `line` and `column` as navigation arguments. Both coordinates
start at one and columns count UTF-16 code units.

The IDE checks the indexed name against the open buffer or disk within a
bounded read budget. A missing column means the position could not be
verified. Read the indicated line and confirm the declaration before using
it. Follow `nextCursor` for more rows. When `truncated` is true, the index
had more than 200 hits. Narrow the query to find additional declarations.

### Inspect a file with language support

Call `lsp_status` with `{}` to list registered language servers. To check a
file, pass `{"path":"main.cpp"}`. The response includes the language,
whether the file is open, and matching servers with their running state,
synchronization state and advertised LSP methods. This check leaves idle
servers stopped. An empty list can mean a server has yet to start or that
the IDE uses native language support. An advertised capability does not
guarantee a result for a particular position.

Use `workspace_symbols` with `{"query":"twice"}` to search running
servers. The IDE checks up to 200 hits for existing project files and
returns one-based `locations`. Narrow the query when `truncated` is true.
Confirm the location against the current source before editing.

Start with `document_symbols` and `{"path":"main.cpp"}`. Each entry in
`locations` has a name, kind, position and nesting `depth` starting at zero.
An index can provide an outline for a closed file. For language server
results, open the file in the IDE and wait for the server to initialize.
These queries leave the caret in place and never open or save a file.

Try these queries with this two-line `main.cpp` file.

```cpp
int twice(int x) { return x * 2; }
int caller() { return twice(21); }
```

Pass `{"path":"main.cpp","line":2,"column":23}` to `get_hover` for the
declaration and documentation of `twice`, if available. The optional
`range` has an exclusive end. Use column 29, inside the argument list,
for `signature_help`. Its `signatures` list contains overload labels.
`activeSignature` and `activeParameter` are zero-based when present.
The `clipped` flag indicates a shortened result. For a variable,
`go_to_type_definition` returns one project location for its type.
In compact mode use the same arguments through `inspect`.

### Inspect suggestions and preview formatting

| Tool | Example arguments | Result |
| --- | --- | --- |
| `get_completions` | `{"path":"main.cpp","line":2,"column":25}` | `items` with labels, kinds and optional details. If `isIncomplete` is true, refine the prefix in the editor and query again. |
| `code_actions` | `{"path":"main.cpp","line":2,"column":23,"endLine":2,"endColumn":32}` | `actions` with titles, optional kinds and preferred flags. Omit both end fields to query a point. The selection end is exclusive. No action runs. |
| `inlay_hints` | `{"path":"main.cpp","startLine":2,"endLine":2}` | `hints` with labels and positions. Line bounds are inclusive and default to the entire file. |
| `format_document` | `{"path":"main.cpp"}` | A read-only preview with line `edits` and `proposedSha256`. A `no_edits` response can also mean no formatter was available. |

For paged results, pass `nextCursor` as `cursor` with the original arguments
until it is absent. If a formatting edit has `continued: true`, concatenate
its text with the continuation on the next page and remove the flag.
To format a saved file in one review, use [`apply_formatting`](#review-and-apply-language-edits).
To include the formatting in a larger batch, verify that the disk hash
matches `sourceSha256`, then pass the path, that hash as `expectedSha256`
and the collected edits to `edit_files`.

Document queries use the open editor buffer, including unsaved edits, or
disk for a closed file. Check `source`, `dirty` and `sourceSha256`. To
require a particular revision, pass its hash as `expectedSha256`. When
reading an open file with `read_file`, specify `"source":"editor"` to get
the matching hash. If the source or server changes during a query, reread
the source and retry. Restart pagination after changes. A missing
result can mean the provider is unavailable or still indexing.

### Check symbol impact and related tests

Call `symbol_context`, `impact_analysis` or `related_tests` with the same
one-based position. In compact mode, use `inspect` with a request like this one.

```json
{"tool":"symbol_context","arguments":{"path":"Answer.kt","line":1,"column":14}}
```

- `symbol_context` combines hover and definition with direct callers,
  references, implementations and candidate test paths.
- `impact_analysis` focuses on direct dependencies and candidate tests.
- `related_tests` returns the test paths found among references and direct
  callers. File and directory names are hints. An empty list cannot rule
  out coverage through indirect calls.

All three require `read_file` and use enabled navigation queries. Independent
requests run concurrently. The selected source is checked again before the
reply. Pass `expectedSha256` to bind a request to an earlier read.
Each response fits in 8 KiB and includes at most seven locations per query
and twelve test paths. `partial` flags approximate, omitted or unavailable
results. Check `unavailable` and page the individual queries to investigate.
These tools also work inside an explicit `language_batch`.

### Combine language queries

Open the file and wait for synchronization. For example, on the `twice`
call above, send the following to `language_batch`. In compact mode, send
the same object as the `arguments` of `inspect` with `tool` set to `language_batch`.

```json
{
  "path": "main.cpp",
  "queries": [
    {"tool": "get_hover", "arguments": {"line": 2, "column": 23}},
    {"tool": "document_highlights", "arguments": {"line": 2, "column": 23}},
    {"tool": "prepare_rename", "arguments": {"line": 2, "column": 23}},
    {"tool": "semantic_tokens", "arguments": {"startLine": 2, "endLine": 2}}
  ]
}
```

To let JetaProg choose the queries, send this smaller request.

```json
{"path":"main.cpp","line":2,"column":23,"auto":true}
```

Omit both coordinates to use the active file's caret. Automatic mode requires
`read_file`. It reads one line at the position and asks for hover information,
a definition and references where enabled. A diagnostic or active selection
also prompts a lookup of available actions. The reply includes up to three
action titles and one line from each of up to four other project files.
Definitions take priority. Inspect `context` for the path, source, hash, line
and text of each excerpt. An approximate reference can need additional
verification. Unavailable suggestions are omitted. Use explicit queries for
complete results. Each excerpt is limited to 512 UTF-8 bytes and the reply
to 8 KiB. Omit `brief` and `queries` in automatic mode.

For an explicit batch, send one to eight enabled document language queries. Supply the path and
optional `expectedSha256` once at the top level. The ordered `results` share
one path, source, dirty flag and hash. An unavailable query or a changed
source fails the batch. Narrow the ranges or split the request if the
result exceeds 32 KiB (8 KiB in compact mode). Continue a paged result
using that query's `nextCursor`. Workspace queries, nested batches and
actions are excluded.

For a smaller response, add `"brief":true`. Each nonempty token or highlight
result includes `columns` in field order. Zip each row with those names and
omit null fields to reconstruct the objects. For example, with
`"columns":["line","column","length","type"]`, the row
`[2,23,5,"function"]` describes a five-unit function token at line 2,
column 23. Missing `clipped` and `skippedFiles` mean false and zero.

Read-only language queries accept an optional integer `timeoutMs` from 1
to 120000. For example, `"timeoutMs":3000` on a batch budgets three seconds
across all its calls. A smaller nested budget can expire first. Existing
server and transport timeouts still apply. Cancellation abandons pending
LSP requests and sends `$/cancelRequest` on a best-effort basis.

Repeated token and highlight queries may reuse the last nonempty result
for up to one second. Edits, saves, file opens and closes, routing changes,
settings changes and server replacement invalidate reuse. Highlights also
require the same position. Concurrent diagnostic pulls for a document
share the result for up to one second. Changes to open files, saves,
settings changes and server refreshes invalidate that result. A new
pull can send the previous result ID so the server can report that
findings are unchanged. Push-only servers still require the matching
document version. Edits always recheck the selected action.

`document_highlights` returns ranges with an exclusive end and a kind of
`Text`, `Read` or `Write`. Each semantic token has a one-based line and
column, UTF-16 length, type and optional modifiers decoded using the
server's legend. Token queries require full-document semantic token support.
`prepare_rename` returns the old name and range. The subsequent rename
preview checks the proposed name and affected files separately.

### Track changes in language reports

Use `since` on `semantic_tokens`, `get_file_diagnostics` or `find_unused_symbols`
to reduce repeated MCP responses for an open file. JetaProg compares current
reports locally. When the language server advertises semantic token
deltas and returns a result ID, the IDE can also request edits to the
previous token stream. A rejected or malformed delta triggers a full
request. The server may return a complete report at any time.

1. Request `{"path":"main.cpp","since":"start"}`. For tokens you can also
   restrict the inclusive line range. Collect all `entries` arrays. Keep
   the `revision` from the last page.
2. On the next poll, use that revision as `since` with the same tool, file
   and line bounds. Collect `added` and `removed`. Each item is an object.
   Remove one matching occurrence per removal, then insert the additions.
   Sort by line and column if display order matters.
3. For each continuation, keep the same arguments and pass `nextCursor`
   as `cursor`. Only advance the saved revision after the final page. If a
   cursor goes stale, restart the poll from the previous revision.

An unchanged report has empty change arrays. Diagnostic rows omit the
document version so an edit elsewhere does not repeat every finding.
Check `sourceSha256` for the current text. Incomplete diagnostics cannot
advance a snapshot. Wait for synchronization and retry. Each tool retains
up to eight snapshots across files in the project, limited to 50,000 rows
and two million UTF-16 code units in total. Restart with `"since":"start"`
if a revision expires. For oversized reports, narrow the token range or
omit `since` and `cursor`. Brief batches preserve incremental rows as objects.

### Inspect and restart a language server

Call `lsp_health` with `{}` or a project-relative `path`. It reports startup
state, initialization error type and the current process's request timeout
count without launching a server. Use `lsp_status` to check capabilities
and document synchronization. A timeout count records past requests and
can remain positive after a server recovers.

If a running server disconnects, a trusted workspace with a matching open
file can restart it automatically. JetaProg waits half a second and limits
attempts to one per registration per minute. Check `automaticRestarts` for
the attempt count and `advice` for installation or configuration checks.
Initial failures and repeated crashes can require manual intervention.

To inspect one enabled tool, pass `{"tool":"get_hover"}` to `lsp_health`
on its own. The response includes completed calls, failures, cancellations,
`meanMs` and `maxMs` for this tool registry. Calls made through `inspect`
and batches count toward the underlying tool. The timer includes provider
work and any review wait. Statistics retain no arguments or results.

For a registered server in a trusted project, call `restart_language_server`
directly with `{"serverId":"<ID from lsp_health>"}`. Enable both tools.
The IDE requires approval and reuses the existing launch configuration.
Open buffers, including unsaved edits, are sent to the replacement process.
The old ID expires. Recheck health and synchronization before retrying a
query. A startup failure without an ID requires fixing the provider setup
and reopening the file.

### Check an open file for diagnostics

Use `get_diagnostics` for the IDE's workspace snapshot. For a report on a
specific editor revision, open the file, check synchronization with
`lsp_status` and call `get_file_diagnostics` with `{"path":"main.cpp"}`.
Optionally supply the editor's `sourceSha256` as `expectedSha256`.

JetaProg requests a fresh report from servers that support diagnostic
pulls. For push servers it uses a report matching the current document
version or waits up to two seconds for one. If no server supplies a current
report, the call returns an error. When `complete` is false, check
`missingReports` and `invalidRanges` and retry after synchronization.
Only a complete report with `total: 0` means the reporting servers found
no problems. Follow `nextCursor` for additional pages.

Each diagnostic includes its server, version, mode (`pull` or `publish`),
message and one-based range with UTF-16 columns and an exclusive end.
For example, save this line as `main.cpp` and open it with clangd.

```cpp
int main(){ int value = 42 return value; }
```

In the tested clangd version the missing semicolon is reported at line 1,
column 28. Use the actual diagnostic's position to query `code_actions`
with `{"path":"main.cpp","line":1,"column":28}`. In compact mode, send
both read queries through `inspect`.

To look for unused declarations and imports, call `find_unused_symbols`
with `{"path":"main.cpp"}`. The paged `findings` include positions and the
original diagnostic codes. JetaProg recognizes a subset of compiler and
linter codes, including clangd, TypeScript, Eclipse JDT, Roslyn and Ruff
codes. Enable the relevant warnings in your build. `complete` describes
report delivery and valid ranges. Even a complete empty report cannot
establish that a deletion is safe.

### Review and apply language edits

Save all affected files first. Enable `read_file`, `write_file`, the desired
edit tool and its provider tool. Call the edit tool directly in either
catalog mode. The default action is `preview`. You can add `expectedSha256`
to require a particular disk revision.

| Edit tool | Provider tool | Preview arguments |
| --- | --- | --- |
| `extract_method`, `extract_variable`, `inline_variable`, `change_signature`, `safe_delete`, `extract_interface`, `introduce_parameter`, `move_symbol` | `code_actions` | Repeat the original selection with its `actionId` using the returned `refactoring` name. |
| `apply_code_action` | `code_actions` | `{"path":"main.cpp","line":1,"column":28,"actionId":"<returned actionId>"}` |
| `apply_completion` | `get_completions` and `resolve_completion` | `{"path":"main.cpp","line":2,"column":25,"completionId":"<returned completionId>"}` |
| `organize_imports` | `code_actions` | `{"path":"main.py"}` |
| `apply_formatting` | `format_document` | `{"path":"main.cpp"}` |

For example, select an expression with `code_actions`. If the result has
`"refactoring":"extract_variable"`, send the same path, start and exclusive
end plus the returned `actionId` to `extract_variable`. The provider chooses
the edit, including names and any signature changes. JetaProg recognizes
specific provider kinds such as `refactor.extract.function` regardless of
the display language. For broad kinds, it recognizes selected titles in
English, Russian, German, Spanish, French, Chinese and Japanese. Other
text edits can still be previewed through `apply_code_action`. A server
action that needs a command or an interactive dialog cannot be previewed.

### Compile a Java or Kotlin refactoring

When a provider lacks a matching edit, JetaProg can use javac or Kotlin K2
to analyze self-contained integer functions. Select a name or a complete
returned expression. Supported expressions include integer literals,
parentheses, unary signs, addition, subtraction and multiplication.
Extraction can use integer parameters in the returned expression.

| Selection | Local edit |
| --- | --- |
| Local integer immediately followed by a return | Inline the local when returned directly, or remove it when the function returns another constant expression. |
| Arithmetic expression returned by an integer function | Extract `extractedValue` or a helper named `extractedMethod` where allowed. |
| Constant-returning function or its only integer parameter | Remove an unused parameter and side-effect-free arguments from resolved calls. |
| Name of a public Java instance method or a Kotlin method with default visibility in a simple class | `extract_interface` adds a top-level contract in the same file and makes the class implement it. |
| Name of a parameterless function returning a constant expression | `introduce_parameter` moves the expression to resolved calls and introduces an integer parameter named `value`. |
| Name of a parameterless constant function and a `destinationPath` | `move_symbol` moves a Java package-private static method with qualified calls to another plain class, or a Kotlin internal top-level function to another function file in the same package. |

For caller discovery, put the caret on the declared method name and
enable `search_text` and `read_file`. For example, for
`internal fun answer(): Int { return 7 * 6 }` in `Answer.kt`, call
`code_actions` with this input.

```json
{"path":"Answer.kt","line":1,"column":14,"discoverCallers":true}
```

Repeat the arguments with the chosen `actionId` for preview. To move a
function, include the existing destination file in `destinationPath` on
both requests. JetaProg checks saved Java and Kotlin files under the
workspace, excluding hidden directories, build outputs and dependency
caches. It rechecks content hashes and reuses identifier matches from
unchanged files. The compiler resolves calls in the candidate files.
A new matching file or a changed caller invalidates the preview.

Discovery checks up to 8,192 other sources, 64 MiB total, and 1,000,000
bytes per file. An incomplete scan, a potential mixed-language caller or
too many matching files stops automatic discovery. A name in a comment
can add an unnecessary candidate. Generated code, reflection, callers in
other languages and external projects need separate review.

Alternatively, include **all callers** in `contextPaths` when you request
`code_actions`. For example, given
`internal fun answer(skip: Int): Int { return 6 * 7 }` in `Answer.kt`
and a call in `Use.kt`, send this request.

```json
{"path":"Answer.kt","contextPaths":["Use.kt"],"line":1,"column":21}
```

Repeat the same arguments with the returned `actionId` when previewing
`change_signature`. The selection and context hashes bind the preview to
the saved sources. A change to a caller requires fresh discovery. As with
other edits, apply by preview ID, review the diff and use undo if necessary.

Use up to seven additional saved project files of the same language with
`read_file` enabled. The combined limit is 262,144 UTF-16 code units.
Signature changes support private methods and, with caller files,
Java package-private static methods and Kotlin internal top-level functions.
The compiler resolves overloads within these files. References outside
the compilation are **not checked**. Find references before selecting
files and run the project's build after applying changes.

JetaProg compiles the proposed local edit before preview and again during
review in a temporary directory. It uses the JDK and Kotlin standard
library without project dependencies, build scripts or annotation
processors. Java uses the file's build level and preview flag. A stale
level disables the fallback. Without a known level, the isolated check
uses Java 8. Functions with effectful arguments or unsupported references
are excluded. Include `contextPaths` to compile provider-supplied actions
too. Use `[]` for one file. Every affected file must be included. Omit
the field to use the provider's existing review path without this check.

### Review completions and fixes

For a completion, pass the same path, position and `completionId` to
`resolve_completion` to inspect documentation and edits. The first edit
inserts the suggestion. Additional edits can add imports. Snippets use
the editor's plain-text expansion. Request a fresh list if the source or
selection changes. The IDE recomputes the edits for review.

For a fix, repeat the original selection, including `endLine` and
`endColumn` if used. Only candidates for text edits receive an `actionId`.
JetaProg can resolve a deferred edit and will refuse actions that require
a command. Import organization requires a single or uniquely preferred
`source.organizeImports` edit affecting only the selected file. The
provider determines which imports change. Formatting uses project settings.

Inspect the preview's `diff` and each file's `proposedSha256`. Call the
**same edit tool** again with only these fields.

```json
{"action":"apply","previewId":"<single-use ID from the preview>"}
```

JetaProg regenerates the edit before and after the required IDE review,
even with full access. If the source or proposed changes differ, start
again with a new preview. The [batch limits and best-effort rollback](#review-a-multi-file-edit)
apply. On success, use the file's new `sourceSha256` as `expectedSha256`
in `get_file_diagnostics` to verify the result after synchronization.

### Explore hierarchies and rename symbols

Hierarchy queries return one level at a time. Repeat the query at a returned
location to expand it. Navigation responses include a text preview and
structured `locations` for complete rows, with project-relative paths and
one-based coordinates. Hierarchy rows also include a `relation` such as
`incoming` or `supertype`. For methods, `super` and `override` describe the
direction of a member relationship. A script class can point back to its
implemented `interface`. When the provider has no type hierarchy, an
`implementation` row can identify an implementation in Go, Rust, Java, C#
or C/C++. It does not imply a direct subtype or method override.
A `candidate` row identifies a possible starting
symbol. Query its location to explore it. The optional `callSites` field
counts known call sites. Rows marked `approximate`
come from a local fallback. Only project files are shown. For semantic
results, open the source in the IDE and wait for the language server to
initialize. A provider can support incoming calls without supporting
outgoing calls.

For a rename, first save all affected files. Both `rename_symbol` and
`write_file` must be enabled to apply changes. The first call previews the
diff without writing. For example, on a line containing `int twice(int x)`,
place the column inside `twice`.

```json
{"path":"main.cpp","line":3,"column":6,"newName":"doubleValue"}
```

Inspect the diff and repeat the same arguments with `"action":"apply"` and
the exact `previewId` from the response. The IDE requires explicit review,
including under full access. If the proposed edits or file contents change,
start again. The IDE attempts to roll back earlier writes if a later file
changes. A multi-file rename is not a single filesystem transaction.

Kotlin uses the project's semantic analyzer and requires a ready classpath.
Other languages require an open, synchronized source and a server that
supports preparing and computing a rename. The tool accepts plain ASCII
identifier replacements. It rejects file moves, additional edits, overlapping
ranges, unsaved buffers and targets outside the project. A preview is limited
to 50 files, 1,000 edits, 4 MiB per file, 4,194,304 UTF-16 code units of
combined source and 32,768 code units of diff.

With `clangd` on PATH, run `./gradlew :app:desktop:mcpSemanticTest` to exercise
navigation, diagnostics, restart and reviewed edits in temporary C++ projects.

Run `./gradlew :app:desktop:mcpCrossLanguageTest` for live highlight checks
with `kotlin-language-server`, `jdtls`, `roslyn-language-server`, `gopls` and
`typescript-language-server` on PATH. The fixtures need a compatible JDK,
the .NET 10 SDK or newer, Go and a TypeScript installation with
`tsserver.js`. The test uses disposable projects and approves .NET sync
only for its own generated solution.
