# Verify the embedded database tools

Use disposable services bound to loopback. These tests create tables and
collections, modify records, execute generated migrations and drop test
objects. Never point them at a database containing user data. The tests
create their own IDE home and use temporary project directories.

## Prepare fixtures

Set the port variables in the shell that launches Gradle. Each port selects
a service on `127.0.0.1`. Omitted ports skip the corresponding live tests.

| Engine | Variable | Fixture |
| --- | --- | --- |
| PostgreSQL | `JETAPROG_TEST_PG_PORT` | Database and user `jetaprog_test` with permission to create schemas. Set `JETAPROG_TEST_PG_PASSWORD` to the test password. |
| StarRocks | `JETAPROG_TEST_SR_PORT` | FE SQL port, default catalog, local `root` with empty password. Create `jetaprog_test.items(id INT, label VARCHAR(50))` with rows `(1,'West')` and `(2,'East')`. Enable table creation in this database. |
| MongoDB | `JETAPROG_TEST_MONGODB_PORT` | Standalone test server with local access to the `test` database. |
| Redis | `JETAPROG_TEST_REDIS_PORT` | Local test server with logical databases 0 and 2, EVAL and KEEPTTL support. |
| MySQL | `JETAPROG_TEST_MYSQL_PORT` | TLS enabled. Database and user `jetaprog_test` with disposable password `fixture` and permission to manage InnoDB tables, routines and triggers. Start the disposable MySQL container with `--skip-log-bin` so the trigger test can run without global privileges. Set `JETAPROG_TEST_MYSQL_PASSWORD=fixture`. |
| MariaDB | `JETAPROG_TEST_MARIADB_PORT` | Same database, user and disposable password as MySQL. Set `JETAPROG_TEST_MARIADB_PASSWORD=fixture`. The loopback test uses plaintext. |
| SQLite | None | The test creates a temporary file with spaces in the path and deletes it on completion. |
| SQL Server | `JETAPROG_TEST_SQLSERVER_PORT` | Database and user `jetaprog_test` with create and drop access in `dbo`. Set `JETAPROG_TEST_SQLSERVER_PASSWORD`. The loopback test uses encrypted transport with a trusted test certificate setting. |
| Oracle | `JETAPROG_TEST_ORACLE_PORT` | TCP listener for `FREEPDB1`, owner `JETAPROG_TEST` with table creation rights and tablespace quota. Set `JETAPROG_TEST_ORACLE_PASSWORD`. |
| ClickHouse | `JETAPROG_TEST_CLICKHOUSE_PORT` | HTTP port, database and user `jetaprog_test` with permission to create, populate and drop MergeTree tables for setup. Set `JETAPROG_TEST_CLICKHOUSE_PASSWORD`. |

The SQL Server compatibility test always runs using H2 and checks driver
registration separately. Use the live fixture to verify vendor-specific
behavior, including catalog queries and transport.

## Enable external client checks

Install the Codex and Claude Code CLIs on the test machine. Use a temporary
Python environment to exercise all three clients. The example uses uv.

```sh
client_home=$(mktemp -d)
uv venv --python 3.14 "$client_home/venv"
export JETAPROG_TEST_MCP_PYTHON="$client_home/venv/bin/python"
uv pip install --python "$JETAPROG_TEST_MCP_PYTHON" mcp==1.30.0
```

With this variable set, `McpDatabaseStartupTest` runs the external clients
after reopening a SQLite project with saved sharing. With the PostgreSQL
fixture, `McpEndpointTest` also runs `mcp_database_clients.py` against a
reviewed insert. The Python SDK and Codex app server list tools, read a
known row and verify rejection of a second table. The SDK also reads the
schema resource and retrieves a database prompt. Claude Code checks
connection status and tool discovery.

For both fixtures, Codex previews an insert, checks denial and rollback,
then inserts, reads, updates and deletes a disposable row. The test process
answers the review requests and checks that a second request can read the
pending status while a concurrent query is rejected. The SQLite test also
checks recovery when the file becomes available again.

The CLIs run with temporary configuration directories and no model prompt.
Keep the test server configuration private. It contains a session token.
Omitting the variable leaves the external checks out of the endpoint test.

## Verify macOS Keychain

On a Mac with an unlocked test Keychain, set `JETAPROG_TEST_KEYCHAIN=1`
for the commands below. The native round trip and project lifecycle checks
create and delete temporary generic passwords. Leave the variable unset
on other platforms. Check `keychain-dialog.png` in the UI artifacts for
the opt-in control and disabled **Resume** button before password entry.

## Run the checks

Use `--rerun` for the test tasks so cached results do not hide
a change to the environment.

```sh
./gradlew :core:database:jvmTest --rerun \
  :mcp:server:jvmTest --rerun \
  :app:desktop:jvmTest --rerun \
  --tests '*McpDatabase*' --tests '*McpEndpointTest' \
  --tests '*McpWorkflowTest' --tests '*app.database.*' \
  --tests '*McpConcurrencyTest' --tests '*McpStdioBridgeTest' --tests '*ProjectWindowsTest*' \
  --tests '*McpCompactTest' --tests '*McpActionAuthorizerTest' \
  :app:desktop:uiTest --rerun --tests '*ui.database.*'
```

Check `app/desktop/build/test-results/jvmTest` and
`core/database/build/test-results/jvmTest`. Confirm that all engine cases in
`McpDatabaseOperationsTest` ran and that no live suite reports skipped cases.
The HTTP write check inside `McpEndpointTest` requires the PostgreSQL
fixture even when the rest of the endpoint test passes. It opens a real
project session, reads its generated client configuration, approves a write
in the test process and checks both read-back and revocation.

When using external clients, check the Gradle output for each client's
success message and for `Codex reviewed CRUD, denial, rollback and status
checks passed` on both fixtures. Remove the temporary Python environment and
unset `JETAPROG_TEST_MCP_PYTHON` after verification.

Review both theme variants of `database-*.png`, `sharing-dialog-*.png`, `limits-dialog-*.png`
and `activity-dialog-*.png` under
`app/desktop/build/reports/uiTest/artifacts` for permission labels,
the account-wide SQL warning, the separate migration option, the edited
row limit and the filtered activity result.
Remove the disposable services and their volumes after testing.
