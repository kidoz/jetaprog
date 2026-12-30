# Run database commands and compare results

Open **Database → Add connection** and choose PostgreSQL, StarRocks, MySQL, MariaDB, SQLite,
SQL Server, Oracle, ClickHouse, MongoDB or Redis. For SQLite enter the absolute path to an existing local file.
SQLite starts read-only and uses the schema name `main`. MySQL and MariaDB
use port 3306 by default and browse the database named in the profile.
Enter the server and any required credentials. **Test connection** checks the draft before
you save it. Changing a field clears feedback for the previous settings.
**Last test passed** records a successful check. Ordinary queries open a fresh
connection. Console passwords stay in memory for the session. Use **Connection actions**
to test, edit, delete or **Duplicate without password**.

## Manage database connections

Open **Database → Connection actions → Manage connections…**. Select a saved
profile on the left. When space is tight, choose **Saved** to open the list
and **Back** to return to the draft. Switching profiles with unsaved edits
asks whether to discard the draft. **Cancel** closes the dialog without saving.

- **General** sets the engine, destination and login. Use the magnifier to
  find an engine by name or abbreviation. Choose an **Environment** to
  label the connection. Set **Group** to put it in a named folder, or
  leave the field blank to group by environment.
- **Favorite** adds the saved profile to **Favorites**. **Recent** lists up
  to 12 connections selected, saved or used in this project session.
  Search by name, group, environment, engine, host or database.
- **Security** includes the engine's TLS modes and project SSH forwarding.
  **Discovery** sets the scope for the next metadata load on SQL servers
  and explains the browsing limit for MongoDB and Redis. SQLite uses
  a local file and omits these two tabs.
- **Advanced** shows the destination and connection timeout. Changing
  the timeout here leaves statement execution limits unchanged.

**Test connection** tries the draft without saving it. Check the target,
server version and elapsed time. The timer starts after credential approval.
With **Keep password for this session** cleared, the draft can still be
tested. Saving then clears the profile's cached password. Changing the engine,
host, port, user, authentication source or TLS mode also prevents reuse
of a cached login. Enter a new password if needed.

**Save** stores the profile without a console password. Changing only **Group**
or **Favorite** keeps the current explorer session, cached objects, connection
test and MCP grants. Renaming a profile, changing other connection settings
or replacing or clearing a password resets its metadata and revokes sharing.
Review the new settings before sharing the connection again.

### Connect and disconnect the explorer

For occasional browsing, choose **Load** or **Refresh**. By default each
request opens and releases its own database client.

For repeated metadata refreshes, use the link icon beside **MCP** or
**Connection actions → Connect explorer**. **Explorer open** identifies the
server that accepted the connection and the time it took to open the client.
This excludes the password prompt. After an unsuccessful connection attempt,
**Retry explorer** tries again. In **Browse all connections**, use the
menu on a connection row. Several profiles can have open explorers.

- **Reconnect explorer** replaces the metadata client. If a password is
  required, use the session password prompt. Check the destination before
  approving an unverified connection.
- **Disconnect explorer** releases this profile's metadata client. Its cached
  objects remain available for searching. Subsequent loads use a fresh client.
- A failed refresh closes the failed client and marks the previous snapshot
  stale. Reconnect and refresh to update it. An open session indicator records
  local ownership. There is no background polling to detect a server timeout.

These controls leave query execution, manual transactions, SSH listeners
and MCP grants independent. Close the project to release all explorer sessions.
Sessions are never reopened automatically.

### Import a connection URL

Choose **Import URL**, enter an address without credentials and choose
**Apply URL**. For example, try `postgresql://localhost:5432/orders?currentSchema=store`.
Check the new destination in **General** and enter the login again. Applying
replaces the draft destination and resets the login and discovery scope.
It makes no network request. Use **New connection** first to keep the current
saved profile when saving the imported settings.

Only recognized formats and fields are accepted. Examples include
`jdbc:mysql://localhost/shop`, `rediss://cache/4` and `jdbc:sqlite:/tmp/orders.db`.
For PostgreSQL, `sslmode` and `currentSchema` are supported. MongoDB accepts
`authSource`. Remove credentials, fragments and unsupported driver options.

### Use a project SSH forward

In a trusted project, open **Security**. Enter an OpenSSH host alias or
`user@host`, a free local port from 1024 through 65535 and the database port
on the remote host's loopback interface. Choose **Start**. The project
uses OpenSSH keys and known hosts. **Listening** confirms the local port
is bound. The first client triggers SSH and the remote connection.

Choose **Use port** to set the draft to `127.0.0.1` and the selected local
port. Verify the destination and TLS settings, then test. A certificate
for the original hostname may fail verification against the loopback address.
Only the local database address is saved. Check the forward before each use
and restart it after reopening the project. **Stop** ends the project listener.
Closing the connection dialog leaves it running.

### Browse several connections

Choose **Browse all connections** in the Database toolbar. Expand folders
and connections independently. **Load** or **Refresh** fetches metadata for
one connection. Expanding and searching use only saved profiles and loaded
objects. Search includes schema, table and column names. A missing match
can mean the connection has not been loaded or the object lies outside the
loaded scope. **Partial** indicates a limited load. **Stale** warns that a
refresh failed and the previous snapshot is still visible.

Use the configured **Find** action to focus the search field. With a branch
focused, Right expands it and Left folds it. Up and Down move focus.
The connection menu also offers **New console**.

Choose a connection name to return to its explorer, or use **Reveal** on a
table to filter that explorer by name. Check the schema for duplicate table
names. Clearing search restores the unfiltered tree's expansion and scroll
position within the project session. Existing SQL editors keep their bindings.

### Share a connection with MCP

Use **MCP** on a selected connection to [share it with this project's MCP
clients](mcp.md#share-a-database-connection). Access starts disabled.
Choose a preset under **Permissions**, then check the
allowed objects and individual permissions. **Limits** bounds the rows,
result size and execution time. **Activity** filters the local audit log.
Custom SELECT requests require a separate opt-in on supported SQL connections.
For a non-production profile with an explicit object list, use **Share when
this project opens** to [restore permissions](mcp.md#restore-sharing-when-a-project-opens).
Use **MCP paused** to resume with a session password or **Revoke** to remove
the saved preference. On macOS, you can also [save a password in Keychain](mcp.md#save-the-mcp-password-in-macos-keychain)
for the project's MCP grant. This option is off by default.

### Engine and login settings

SQL Server, Oracle and ClickHouse profiles start read-only. Use an account
with matching database permissions. MCP accepts generated queries for all
three. SQL Server and Oracle also support individually reviewed changes
on writable profiles. ClickHouse stays read-only over MCP.

| Engine | Connection settings |
| --- | --- |
| SQL Server | Enter the database and TCP port (default 1433). Use a schema name such as `dbo` to narrow browsing. |
| Oracle | Use the service name (default `FREEPDB1`). Enter the listener port for TCPS with Verify Full. For a local TCP fixture, choose Disable and port 1521. Browsing defaults to the uppercased login. Enter exact schema names for other owners. |
| ClickHouse | Choose the database and HTTPS port (default 8443). For a local HTTP fixture, choose Disable and port 8123. Only the configured database is listed. |

For a remote database, choose **Verify Full** to check the server identity.
With another TLS mode, the IDE asks before sending a nonempty password.
**Connect once** approves only the current connection attempt. Cancel to
return to the connection settings.

For a **StarRocks** account configured with an empty password, enter the
username and leave **Password** blank. If the dialog shows **Saved for session**,
select **Use empty password**. **Test connection** tries the empty password once.
**Save** clears the previously cached password.

## Browse MongoDB and Redis

Each profile targets one MongoDB database or Redis database index. Choose
**Load** to list up to 500 collections or keys. Expand the database and use
the play button on an object to preview it. **Console** opens a command tab.
The grid, row limit, history, pinning and CSV export work with both engines.
History retains command text for the session, so enter credentials only in
the connection dialog.

New MongoDB and Redis profiles start read-only. For writes, clear **Read-only
session** and save. Writable profiles ask you to review console commands.
Changes take effect immediately. Use an account with the appropriate server
permissions.

### MongoDB

The default port is 27017. Choose the database to browse and set
**Authentication database** to the database that owns the user (default
`admin`). Leave both credentials blank for an unauthenticated server.

Run one JSON object at a time, selecting the object if the tab contains
several. Put the operation first. For example, to find the ten most recent
orders in a region, run the following command.

```json
{
  "find": "orders",
  "filter": {"region": "east"},
  "sort": {"createdAt": -1},
  "limit": 10
}
```

- `find` also accepts `projection` and `skip`. Each result row contains a JSON document.
- Use `{"listCollections": 1}`, `{"ping": 1}` or `{"count": "orders", "query": {"region": "east"}}`.
- For single-document writes, use `insertOne` with `document`, `updateOne`
  with `filter` and `update`, or `deleteOne` with `filter`. The operation's
  value is the collection name. This console accepts these JSON commands only.

### Redis

Use a standalone server (default port 6379) and a nonnegative database index
(default 0). Supply an ACL username when needed. For password-only
authentication, leave **Username** blank.

Run one command per line. Use JSON double quotes for arguments containing
whitespace or escapes.

```text
SCAN 0 MATCH "orders:*"
GET "orders:latest"
HGETALL "orders:123"
LRANGE "orders:queue" 0 9
```

- `SCAN 0` follows cursors up to the grid limit. The explorer uses the same
  incremental scan. Filtering the explorer searches only loaded keys.
  If a filter misses in a capped list, **Prepare SCAN** opens a new command tab
  with an editable, case-sensitive pattern. Review it before choosing **Run**.
  The key's action menu also prepares `TYPE` and `TTL` commands for review.
- Other reads include `PING`, `DBSIZE`, `TYPE`, `TTL`, `EXISTS`, `HGET`, `HLEN`,
  `LLEN`, `SCARD`, `SMEMBERS`, `ZCARD`, `ZRANGE` and `XRANGE key - +`.
  Use a nonnegative start and an inclusive stop or `-1` for list and sorted
  set ranges. The console displays text values.
- Writes support `SET key value`, `HSET key field value` and `DEL key`.

## Choose a SQL target

The filled connection row is the selected target. The outline shows
keyboard focus. Moving focus leaves the selection unchanged. With a row
focused, press Enter to select it or Tab to reach its edit button. Editing
is unavailable during database operations and manual transactions.

1. Select the connection and choose **Load** to fetch metadata. Use **Refresh**
   for later loads. On PostgreSQL and StarRocks, **Connection actions** →
   **Include system schemas** reveals system objects. To limit the load, edit the connection and enter
   exact comma-separated names under **Discovery** in **Schemas to load** or **Databases to load**.
   Leave the field empty to load all eligible names within the metadata limits.
2. **Filter loaded objects** searches the cache. A partial load means a
   metadata limit was reached. Narrow the scope before concluding an object is
   missing. A failed refresh leaves the previous tree marked stale.
3. Choose **Console** or use the terminal button on a schema row to open a
   console scoped to that schema. For an existing SQL file, choose a connection
   in the editor toolbar. Changing the explorer selection leaves the tab bound
   to its own profile. If the connection is removed, explicitly choose another.
4. To find the identifier at the caret, use **Find in loaded objects**. It filters the loaded
   tree for the attached profile. Check the schema if several tables match.

PostgreSQL uses the configured default schema or the server search path.
StarRocks uses a catalog and an optional database. For StarRocks use the
frontend MySQL protocol port. A connection with a database set only browses
that database.

## Customize the workspace

Choose **Connection actions** → **Workspace layout…**. Increase row spacing
in the explorer and result grid or keep object actions visible without
hovering. Hide the connect button or the preview button beside each object
to save space. Their actions remain in the connection and object menus.
For SQL connections, you can also hide column types or start
with tables and views grouped. Choose **Save layout** to remember these
settings on this computer for the selected connection. To reset them,
choose **Restore defaults**, then **Save layout**.

JetaProg remembers your object filter and view separately for each connection
while the project is open. To start future sessions with the current SQL
explorer settings, check **Save filter, view and expanded object names on this
computer**. Review the search text before saving. Every **Save layout** with
the option checked captures the filter, view, unfiltered expansion choices
and this connection's branch in **Browse all connections**. After reopening
the project, load metadata to see the saved objects. The saved text and
object names stay in local preferences. Clear the option and save again to
remove them. Very large snapshots can exceed the local preference limit.
A session-only warning means the previous saved layout remains on disk.

## Find a table or collection

With focus in the object tree, use the **Find** binding from your keymap to
focus the object filter. Escape clears a nonempty search.

Search by name, `table.column` or `schema.table.column`. For StarRocks
you can include the catalog. Search narrows the tree while **Table structure…**
and **Filter at source…** keep the complete loaded column list.

Focus or hover an object, open its actions and choose **Add to favorites**.
Use **Object view** beside the search field to see favorites on this connection.
On SQL targets you can also show only tables, only views or group them by
type. **Show all** restores all types and keeps the search text. Favorites
are local to this computer. Renaming an object changes its identity.

In **Group by type**, expand and collapse **Tables** and **Views** with
the mouse or arrow keys. With the search field clear, PostgreSQL, MySQL,
MariaDB and SQLite also offer **Indexes**, **Keys** and **Triggers**.
The first three also offer **Routines**. Expanding one of these extra
folders reads up to 200 entries from the server and replaces the previous
folder listing. Clear any pending SQL review and finish manual transactions
before loading a folder. A stale connection needs a refresh first.

Choose an index, key or trigger to open its table if loaded. Routine names
show the signature or type. For more detail use the database administration
tools. The search field filters cached tables, views and columns only.

MongoDB collection actions can prepare **find** and **count** commands.
Redis key actions can prepare **TYPE** and **TTL**. Check the draft in the
new console before running it.

## Inspect a statement

Place the caret on a table, alias or column in one SQL statement. Choose
**Statement actions** → **Inspect SQL…**. The inspector uses loaded metadata
and shows a sample of the table's column names and types. A question mark
indicates a nullable field. Use **Definition** to see the full structure.

Local checks flag a missing outer `WHERE` on an update or delete, a missing
row limit on a query and common uses of `SELECT *`. They can miss complex
SQL. Review the statement and target before running it. **Open formatted copy**
opens a new console on the same connection and scope with outer clauses
on separate lines. The original stays unchanged. Neither action runs SQL.

For simple SELECTs, the inspector checks qualified fields against loaded
columns and flags unqualified fields that occur in multiple joined tables.
With a complete, current metadata snapshot the editor underlines these
fields in a single active statement up to 64,000 characters long. Select
the SQL warning count for details. For a mistyped qualified field with a
single close match, the inspector suggests a spelling. The query stays
unchanged. Completion includes field types and
nullability. For duplicate field names in a recognized join, choosing a
suggestion inserts the table or alias qualifier.

These are hints from cached metadata. Nested SELECTs, some quoted names,
self-joins and unfamiliar SQL constructs may need manual review.

For a simple single-table `SELECT *` or `SELECT alias.*`, choose **Expand \*
to loaded columns** to preview an explicit list in column order. The option
requires a complete, current load. Review the list before choosing **Open
formatted copy**. Changing the projection does not correct any other errors
in the statement.

## Check the range and run

The SQL toolbar shows **Auto-commit** when space permits. A manual transaction
shows its own status, local changes and pending updates. On narrow screens
use the transaction button. **Console actions → Target details** shows the
database, access mode, transaction owner and any open explorer session.

The editor highlights the current statement. You can also select SQL directly.
The toolbar shows the line range and the active **Run SQL Statement** binding
from [Settings → Keymap](change-keymap.md). If the caret is between statements
or the selection contains several, review and choose one. JetaProg sends one
statement at a time. In narrow editors, use **Console actions** for **Target
details** and **Statement actions** for history and object search.

For example, try this in a PostgreSQL console.

```sql
SELECT :region::text AS region, :quantity::integer AS quantity;
```

Choose **Run**, enter a region and an integer, and review the target. Named
parameters use JDBC bindings. Repeated names share a value. Use placeholders
for values only. Keep identifiers in the SQL. Strings, quoted identifiers,
comments and PostgreSQL dollar-quoted bodies are skipped.

**Explain** requests a plan without PostgreSQL execution analysis. **Run**
executes the SQL you supply, including any explicit analysis options. Check
the target before running writes. A review prompt catches common write
keywords. For read-only work use a database account with the appropriate
permissions. The profile's read-only option requests driver support.

When editing a connection, choose **General → Environment → Production**
to require explicit review even for a normal read. Check the marked target,
scope and transaction mode before continuing. A result keeps the production
marker it had when it ran. The setting applies to console **Run**, including
native commands. **Explain**, generated previews, metadata requests and
MCP actions have separate paths. Use server permissions to enforce access.

## Navigate and design a table

Use **Definition** in the SQL toolbar, or **Go to definition** under
**Statement actions**. The IDE checks the current statement and loaded
metadata for a table, alias or column. Choose a schema when several objects
match. Complex nested queries can require a manual search.

Focus or hover a table and open its action menu. **Open in result tab**
runs a bounded preview and retains it. **Table structure…** shows cached
column names, types and nullability. For PostgreSQL, **Load details** in
**Indexes & keys** or **Relationships** fetches indexes, constraints and
direct foreign keys. Choose the related table to navigate within the
loaded scope. Finish any manual transaction before fetching details.

### Browse an object and prepare changes

**Structure** is the initial tab in **Table structure…**. Choose **Data**
to see the current unpinned preview for this exact connection and object.
**Load rows** replaces the current unpinned result. You can filter and sort
the loaded cells, choose **Filter at source…** or page through supported
tables with stable keys. **Reload unfiltered** removes source conditions.
To edit a PostgreSQL table, begin a manual transaction in its console first,
then load the rows again. Review staged edits in the grid and finish the
transaction in its owning console.

For PostgreSQL, SQLite, MySQL and MariaDB, **DDL → Load DDL** reads metadata
without replacing the grid. **Copy DDL** copies the visible script to the
clipboard. The IDE hides the script if the result exceeds the row limit,
a value was shortened or the driver reported a warning.

For ordinary PostgreSQL tables, the preview reconstructs columns, defaults,
identity and generated expressions, collations, constraints, storage options
and valid indexes. Foreign keys appear after the table and indexes so they
can refer to those keys. PostgreSQL views use the server's view query.
Materialized view scripts use `WITH NO DATA`.

Review the script before using it. It can refer to existing types, sequences,
functions, tablespaces or other tables. The preview excludes grants, ownership,
policies, triggers and comments. Use a schema export to preserve those details
or to recreate inherited, partitioned, temporary or foreign tables.

For these four engines, use the action menu beside a user schema to
**Create table…** with an integer primary key. Regular table menus offer
**Add column…**, **Rename table…**, **Duplicate table…** and **Drop table…**.
The preview quotes identifiers and limits new names to 63 bytes. Duplicate
creates an empty table. SQLite copies only columns. Check keys, defaults
and sequence references on other engines. Drop requires typing the original
name before opening the draft. Read-only connections allow preview only.

**Open SQL in console** opens a draft for the selected profile. Check the
server, database and SQL before choosing Run. Refresh after changing a table.

On a regular PostgreSQL table, **Design DDL** can add or rename a column,
create an index or add a unique constraint. Check the generated SQL, choose
**Open DDL in console** and review the target before running. Refresh the
explorer after a schema change.

## Design a PostgreSQL migration

1. Load a complete user schema on a writable PostgreSQL connection. Open
   **Table structure…** on a regular table and choose **Schema designer**.
   Finish any pending review, operation or manual transaction first.
2. Select a field in the proposed structure to choose the target for an
   index or foreign key. Use **Change** to add a nullable column, create
   an index or link a field to a compatible column in the same schema.
   To start a new table instead, choose **New table** as the first change.
   It starts with an `id` bigint primary key. Supply IDs when inserting rows.
3. Enter a name and choose **Stage change**. A plus marks new columns.
   Review the index names and foreign key arrows under each field.
   **Undo** and **Redo** step through the plan. Starting another change
   after undo replaces the undone steps. The draft stays local to the
   open table window.
4. Choose **Review migration** to read the statements in order.
   Check the endpoint, existing index and constraint names, lock impact,
   referenced key uniqueness and existing rows. The designer uses cached
   column types and cannot verify these checks against the server.
5. **Save SQL…** exports the displayed direction as UTF-8. Edit the numeric
   version and name to match your project. Suggested filenames use
   `V<version>__<name>.sql` for forward changes and `U<version>__<name>.sql`
   for rollback. Save each separately. **Save to project** writes to
   `db/migration` for the [project migration workflow](#run-project-migrations).
   Existing files are preserved.
6. **Open migration in console** opens the forward script for review on
   the source connection. Nothing executes during design or export.
   Refresh metadata after running changes.

**Rollback SQL** reverses steps in dependency order. Use it only after
the full forward script succeeded and you verified the objects still
belong to this migration. Dropping a column or table destroys its data.
If the forward script stopped partway, inspect the database before
deciding which statements to reverse.

## Run project migrations

Use **Connection actions → Project migrations…** on a PostgreSQL connection.
Load a user schema first. The panel reads saved project files and the
server only when you choose **Refresh status**. It does not open a
connection on startup or run scripts when you open a project.

1. Save a forward script from the PostgreSQL designer or comparison
   preview with **Save to project**. A matching rollback file is optional.
   Use one target schema per set of files. The panel reads the project's
   `db/migration` directory directly, including files added outside the IDE.
   Save any editor changes before refreshing.
2. Check the connection, host, database and selected schema. Choose
   **Refresh status**. **Files** lists versions in numeric order.
   Select one to read its SQL. **History** shows recorded attempts,
   including failures. **Drift** compares tracked objects and forward files
   with the last successful state recorded by JetaProg.
3. Review the oldest pending change. Preflight checks table and column
   names, index conflicts, referenced field types and single-column unique
   keys. Existing data, permissions, locks or other dependencies can still
   prevent execution. Finish any manual transaction or pending SQL review.
4. Use a trusted project and writable connection. Check the SQL and target
   box. On a production connection, also type the exact database name.
   Choose **Apply** for that version. Each run checks the files, history
   and catalog again under a migration lock before executing SQL.
5. Check the outcome and **History**, then refresh the database explorer.
   If a connection drops during commit, inspect server history and objects
   before retrying. Do not assume the transaction failed.

The first run creates `jetaprog_migration_history` in the selected schema.
A successful change and its history entry commit together. PostgreSQL
statement errors roll the script back to a savepoint. When the transaction
remains usable, the IDE records a failed attempt with the step and SQLSTATE.
Preflight rejections create no database records. A console run outside
this workflow has no JetaProg history entry.

### Rollback and drift

Select the latest applied version with a matching `U` file. Inspect its
inverse SQL, dependencies and backups. **Roll back** can drop columns,
indexes, constraints or entire tables. Lost data cannot be recovered by
applying the forward script again. The IDE checks that the tracked
structure would return to the pre-migration state before committing.
Later versions must be reverted first. The review also checks for dependent
views and incoming foreign keys, including references from other schemas.
PostgreSQL enforces remaining dependencies during execution.

Missing or modified applied scripts and changes to tracked relations
block execution. Restore the reviewed files from version control, or
investigate the schema with **Compare schemas…** and reconcile the
differences before refreshing. The catalog check covers relation names,
column metadata, index definitions and constraints. It does not compare
row values, grants, routines, trigger bodies or view queries. There is
no drift baseline until a migration succeeds.

### Supported project files

Use UTF-8 files named `V12__add_region.sql` and `U12__add_region.sql`.
Use 1–20 version digits and 1–64 ASCII letters, digits or underscores for
the description. Each version has one forward file. The optional rollback
must have the same version and description and match the exact generated
inverse in reverse order. Newlines are normalized and trailing whitespace
at the end of the file is ignored.

The runner accepts up to 100 generated PostgreSQL statements per file,
one per line, with quoted, schema-qualified names. It supports the
designer's new tables, nullable columns, single-column indexes and foreign
keys. Other SQL, cross-schema references and transaction control are
rejected. Files are limited to 256 KiB each, 200 SQL files and four
million characters per folder. Linked files and migration directories
are rejected. This workflow does not import history from external tools.

## Build a SELECT visually

1. Open a table’s **Table structure…** menu item and select **Build query**.
   The first loaded column is selected initially. Choose output fields in
   the order you want them returned.
2. For an optional **Inner join** or **Left join**, choose another loaded
   table in the same schema and set the two matching columns. The base
   table uses alias `a` and the joined table uses `b`. Check the join keys
   before running. Changing the joined table resets field choices.
3. Choose an optional filter and comparison, a sort field, direction and
   row limit. For a comparison that needs a value, enter it at the console
   prompt when running. The draft keeps the `:value` placeholder.
4. Check the generated SQL and choose **Open query in console**. This opens
   an editable statement on the connection. Review the target before Run.

## Trace direct dependencies

In **Table structure…** choose **Dependencies** → **Load dependencies**.
**Uses** lists referenced objects. **Used by** lists dependents, including
triggers. Filter by direction or search loaded entries. Choose **Open
structure** to inspect a related table or view within the loaded scope.

PostgreSQL and MySQL 8 support direct view references, foreign keys and
triggers. MariaDB and SQLite cover foreign keys and triggers. The list
includes up to 500 visible entries. Privileges, limits, indirect references
and dynamic SQL can leave dependencies undiscovered. An empty list cannot
establish that removing an object is safe.

## Follow foreign keys

Diagrams support PostgreSQL, MySQL, MariaDB and SQLite (main database).

Choose **Schema diagram…** on a table or **Diagram** in its structure
window. Finish any manual transaction, then choose **Load links**. This
reads up to 500 declared foreign keys touching the schema. A partial diagram
can omit relationships. Use **Refresh links** after a change.

The left card shows the focused table and a sample of its fields. Arrows
point from the referencing table to the referenced table. Select a related
card to read the constraint definition. Drag a card to move it freely, or
drag the background to pan the diagram. With keyboard focus on a card or
the background, use the arrow keys to move it. **Reset layout** restores the starting positions.
Changing focus or page also resets the positions. **Focus related** moves to another
table in the same schema using the loaded graph. **Reset focus** takes you
back. **Open structure** also works across schemas when both tables are
loaded. Use **Previous** and **Next** for more than three links.

## Compare schemas and preview a migration

1. Load both SQL schemas. They can be on different connections. Open
   **Connection actions** → **Compare schemas…**.
2. Choose the desired **Reference** and the **Destination** to change.
   Check the endpoint, schema and load time. **Swap** reverses the comparison
   and clears your selections.
3. Filter by table or column name and difference type. A dash means that
   the object is absent from that snapshot. For matching tables the comparison
   checks column type names and nullability. It does not compare defaults,
   lengths, precision, indexes, constraints, column order or row data.
4. Choose **Include** beside each supported addition, then **Preview
   migration**. The preview includes selected changes even when you hide
   them with a filter. Use **Back** to revise your choices.
5. **Save SQL…** exports the selected additions as a versioned forward
   script. **Open migration in console** creates a draft bound to the destination.
   Check the fully qualified names, effects on existing rows and locking
   before running SQL. Refresh and compare again after any changes.

Drafts require complete, current snapshots from the same engine and a
writable destination outside system schemas. PostgreSQL, MySQL, MariaDB
and SQLite support drafts. They cover adding nullable columns
of supported plain types to existing tables. Other differences stay
marked **Manual**. A renamed object can appear as two differences.
Comparison and preview never apply a change.

## Filter before loading rows

Use a SQL table or view's **Filter at source…** action, or find the same
option under **Grid actions** on its preview. For example, to see the newest
orders in two regions, add two conditions on `region`, enter one value in
each, choose **Match any · OR**, then sort by `created_at` descending.

- Combine up to five conditions with one **AND** or **OR** setting. You
  can also sort without adding conditions. **Contains** and **Starts with**
  treat `%` and `_` literally. Case matching depends on the database.
- An empty value means an empty string. Choose **IS NULL** to match NULL.
- Check the connection, qualified table and SQL, then choose **Run preview**.
  The database applies conditions and sort order before returning at most
  100 rows or the lower configured row limit. Finish a manual transaction
  first. Refresh stale metadata before using this action.
- Reopen the current preview to adjust its conditions. History stores the
  SQL placeholders. Supply values again when rerunning from history.

The grid's ordinary search and header sorting work on rows already loaded.

## Browse server pages

For a PostgreSQL, MySQL, MariaDB or SQLite main table, open a read-only
preview or run **Filter at source…**. Finish any manual transaction first.

1. Choose **Browse server pages** below the toolbar on a full preview,
   or use **Grid actions → Browse server pages**. This requests a fresh
   first page. It checks for a usable primary key and preserves the source
   conditions and sort. The database breaks ties using the remaining key
   columns. Without a source sort it orders by the primary key.
2. Use **Previous** or **Next** to request a different page. **First**
   returns to the start. In a narrow panel use **Grid actions → First
   server page**. **Reload server page** refreshes the current position.
   The server page number and range refer to the rows fetched before local
   filtering. A disabled **Next** on an idle last page means there were
   no additional rows when that page loaded.
3. Choose **Stop** to cancel a fetch. The last successful page stays visible
   on cancellation or failure. Refresh metadata and start a new preview if
   the key changes. Views, tables without a verified non-null primary key
   and PostgreSQL inheritance parents do not support this navigation.

Each request displays up to 100 rows or the lower configured limit. SQL
requests one extra row to check whether another page exists. Each page
uses a new read, so concurrent inserts, deletes or changes in sort order
can shift rows between pages. Large offsets can take longer to load.

**Filter loaded rows**, header sorting, copy and export apply to the
current page. A new server page starts with its own local grid state.
Use **Filter at source…** to change the database query across pages.
**Pin** captures just the loaded page. Return to the numbered **Run**
tab to continue browsing. A pinned server page cannot be used to
synchronize rows. Page navigation leaves the SQL draft and session
history intact.

## Organize a result grid

With focus in the grid, press Tab to reach the column headers. Click a
header or press Enter on it to cycle through ascending, descending and
original order. Focus stays on the header. Shift+Tab from the first header
returns to the grid.

The arrow and **Local** mark the sorted column. This sorts only loaded rows,
compares common numeric types by value and puts nulls last. To order a
table before fetching a page, use **Filter at source…**. The focused grid
reports SQL NULL, the text “NULL” and an empty string separately to
assistive technology.

Drag a header edge to resize. Open **Grid actions → Columns…** or choose
**Manage result columns** on a wide grid. Find a column by name or type.
Move, hide or freeze one field on the left. **Show all** restores hidden
fields while keeping the order and widths. The grid temporarily releases
the frozen position if the window becomes too narrow.

Choose **Compact** or **Roomy** for the result, or **Workspace density** to
follow the connection's row spacing. **Save layout** remembers the density,
widths, order, visibility and frozen field for a matching connection and
result shape on this computer.
**Reset** followed by **Save layout** restores the defaults.

For an ordinary result with more than 500 loaded rows, use **Previous** and **Next** to change
pages. The row numbers continue across pages. Sorting and filtering work
across the loaded result, and return you to the first page. **Copy CSV**
and **Export visible data…** include matching rows from every loaded page.
Paging runs locally. It cannot retrieve rows beyond the query limit.

Select a cell and extend the rectangle with Shift and the arrow keys or
Shift-click. **Copy selected cells** copies the displayed rectangle as
tab-separated text. A range stays within one page. SQL NULL copies as the
text `NULL`, which is indistinguishable from a literal string in this format.

## Navigate the results panel

Select a run or pin, then choose a view. With focus on a view tab, use
Left and Right to switch or Home and End to jump to the first and last
views. In a narrow panel open **Result actions** and choose a view.
**Results** returns to the grid.

| View | What it shows |
| --- | --- |
| Results | Loaded rows and any edits staged on the current grid |
| Output | The selected run’s SQL or command, target, time, outcome and available warnings |
| Plan | A searchable execution plan after a successful Explain |
| History | Recent statements in this project session |
| Changes | The active manual transaction, its owning console, local edits and activity awaiting commit |

**Changes** follows the current transaction even when you select an older pin.
Use **Review in grid** to return to its staged edits. Applying a change sends it
to the manual transaction. Commit and rollback remain separate decisions.

## Compare runs

- Choose **Pin** on a result, run another statement, then switch between
  the numbered **Pinned** and **Run** tabs. Each keeps its own filter,
  selection, page, scroll position and selected view when you hide and reopen
  the panel. This lasts while the project and snapshot remain open. Closing
  the project clears these values and releases the pinned rows. Up to four pins
  share a 16 MiB estimated cell budget per project. **Unpin** releases the
  selected snapshot. In **Result actions**, use **Compare results…** to
  compare two snapshots side by side. The ≠ marker shows differences by
  original row and column position. Use a stable ORDER BY for comparable rows.
  Filters and unsubmitted edits are excluded.
- With focus in the grid, use the current **Find** binding to focus
  **Filter loaded rows**. Escape returns focus to the grid and keeps the
  filter. This searches the loaded result locally, including
  `NULL`. **More available** means the result is incomplete. Copying CSV
  includes the filtered rows. Check the warning before copying shortened values.
- Select a cell and choose **Record** to read the entire row by field.
  **Expand JSON** formats a complete JSON value. **Show raw** restores the
  original representation.
- Use **View source** for the captured statement and **Open copy** to edit it
  in a new console. **Go to statement** returns to the original editor when
  its revision still matches. In compact layouts, check **Result actions**
  for additional commands.
- After **Explain**, open **Plan** or **Grid actions → Execution plan…**.
  PostgreSQL bars show relative estimated subtree costs. The displayed
  duration measures the Explain request. Select a step to inspect its source.
  Use the arrows to fold a branch. Search also finds hidden descendants.
  Clear the search to restore the previous folds or choose **Expand all**.
  SQLite uses its parent identifiers. MySQL and MariaDB display one step
  per plan record with row estimates when available.
- **History** searches up to 20 recent entries by SQL or connection name.
  A completed run of one second or more is marked **Slow**.
  Opening an entry creates a new console for review. Plans and grid edits
  are excluded. History keeps the SQL text for the session, including any
  literals you type. Parameter values are excluded from history but may
  appear in query results.
- **SQL** or **Command** opens the bottom input. **Resume draft** returns to
  your text, selection and connection after a preview or another run.
  If that connection was removed, choose a new one before running. Drafts
  last for the current project session.

## Compare execution plans

Choose **Explain**, pin the plan, then explain the second statement.
Open **Result actions** → **Compare plans…** and select a baseline and
candidate. The comparison uses the captured plans without sending SQL.

The table aligns operations by label, depth and order, up to 500 steps
per plan. **Differences only** hides unchanged steps. Select a row to
read both raw records. A changed access method can appear as a removal
and an addition. Repeated labels can match ambiguously. A cost delta is
the candidate estimate minus the baseline estimate for a matched step.
Deltas appear only on the same connection and scope when both costs are
available. Use query timings to check actual performance.

## Find slow or frequent SQL statements

Choose **Connection actions** → **Database tools…** → **Query profile**.
Sort by total time, peak time or run count. The top bars compare total
elapsed time. Choose a statement to inspect its mean, 95th percentile,
peak and ten most recent samples. A plus sign marks a limited row count.
These are driver timings. Use **Explain** to investigate the execution plan.

Choose **Slowdowns** to rank groups by the increase in median driver time.
A group needs at least six runs. The latest three runs must have a median
at least twice the previous three-run median and at least 100 ms higher.
For example, a rise from 112 ms to 320 ms shows **+208 ms**. Groups below
the thresholds remain in the list without a flagged increase. Check the
parameter values and result sizes before attributing a change to the plan.

The project keeps timings for its last 100 successful SQL runs in memory,
excluding Explain and grid edits. The view shows only the selected connection.
It groups trimmed SQL by target, schema, row limit and transaction mode.
Different bound parameter values can contribute to the same group. Timing
samples contain no statement text, parameter values or result cells. The
first line comes from existing statement history when available. Opening
the profile never runs SQL. **Clear timings** clears this connection’s
samples and leaves history and results intact.

## Monitor database activity

For PostgreSQL, MySQL or MariaDB, open **Connection actions** →
**Database tools…** → **Monitor**. Check the endpoint above the tabs.
Finish any manual transaction or pending review before sampling.

1. Choose **Sample now** for a snapshot of visible sessions. Take a second
   sample to see rates and changes since the first. A dash means the metric
   is unavailable, including when a counter resets or there are no cache
   requests to measure.
2. Select **Active**, **Lock waits**, the throughput metric or **Cache hit**
   to change the chart. Choose **Sample history** for exact displayed values
   by time. Changing the view sends no queries.
3. Filter by **Slow activity** to see active sessions at or above the selected
   threshold (30 seconds by default). For PostgreSQL, **Blocking chains**
   follows each waiting session to its blocker. Read the arrows from left
   to right. Check **Idle in transaction** for transactions still open while
   their session is idle.
4. For repeated sampling, choose **Start live**. Each refresh waits 5, 15,
   30 or 60 seconds after the last sample, with 15 seconds as the default.
   **Pause** stops future refreshes. If sampling fails, the last successful
   snapshot stays visible. Retry with **Sample now** before restarting live
   refresh. Connections requiring password approval each time are manual only.

The monitor keeps up to 60 samples in memory and session details only for
the latest one. **Clear samples** or leaving **Monitor** stops live refresh
and clears the timeline. Sampling uses a separate read-only connection.
It omits SQL text and the sampling session from the list. Its own requests
can still affect the counters, especially on quiet systems.

| Engine | Throughput and cache | Session interpretation |
|---|---|---|
| PostgreSQL | Commits plus rollbacks per second and shared buffer hits for the current database | Elapsed time covers the active query or time in the current state. Transaction age is separate. A chain stops at multiple blockers, a cycle, a prepared transaction or a missing session. |
| MySQL and MariaDB | Server-wide Questions per second and InnoDB buffer pool hit ratio | Elapsed time comes from the process list. Lock waits are inferred from state text. Blocker IDs are unavailable. |

Session counts cover up to 200 visible sessions on the current database.
Permissions can hide sessions or details. Zero visible waits cannot rule out
contention between samples or in other databases. Use **Query profile** to
check your own timings and **Compare plans…** to investigate plan changes.

## Inspect sessions, routines and triggers

Open **Connection actions** → **Database tools…** on PostgreSQL, MySQL
or MariaDB. SQLite supports **Triggers** in the main database. Finish any
manual transaction or pending review before loading metadata.

- In **Sessions**, choose **Load sessions** to see other visible connections to the
  current database. Check state and elapsed seconds, then **Refresh sessions**
  to take a new snapshot. This view omits SQL text and the monitor’s own
  connection. It cannot terminate sessions.
- For **Routines** or **Triggers**, first load objects in the explorer.
  Choose a schema and load the list. Select a row to inspect its definition
  or body. Visibility depends on the database account. A body alone may
  lack information needed to recreate the object.

Each snapshot shows up to 200 entries. Filtering searches the displayed
columns of those entries locally. Loading metadata preserves the last SQL
result, statement history and timings.

On a writable PostgreSQL connection, preview a function or procedure
rename or toggle an ordinary trigger between enabled and disabled.
On MySQL and MariaDB, **Preview removal** prepares a drop statement for
the selected routine or trigger. SQLite offers removal for triggers.
Save the full definition and check dependencies before considering removal.
**Open draft in console** opens editable SQL on the selected connection
and schema. Nothing changes until you run it. Refresh after making changes.

## Inspect table maintenance information

Choose **Connection actions** → **Database tools…** → **Maintenance**,
select a loaded schema and choose **Load tables**. PostgreSQL shows
estimated live and dead rows and recorded analyze and vacuum times.
MySQL and MariaDB show engine, estimated rows and storage statistics.
SQLite shows column and index counts and the table definition.

On a writable user schema, choose a table and **Preview ANALYZE**.
**Open draft in console** prepares an engine-specific statement. Executing
it updates optimizer statistics and can affect workloads and future plans.
Check permissions and timing before running. Refresh the list afterwards.

## Stage a PostgreSQL table edit

Ordinary runs use a fresh connection with automatic commit. For a manual
transaction use a writable PostgreSQL profile and an editor tab.

1. Select **Begin**. Keep the owning tab open. Only one manual transaction
   can be open in a project. Its tab is marked **Manual**. Other editors offer
   a shortcut back to that tab. In a narrow editor, open **Manual** to see
   pending work and the commit and rollback commands.
2. In **Database**, preview a regular table on that connection. Select a cell
   and choose **Edit…**. Enter a value or choose **NULL**, then **Stage edit**.
   For an insert, choose **Add row**. Leave a field on **Default** to let the
   server supply its value. To remove a row, select a cell in it and choose
   **Grid actions → Stage row deletion**. Staging a deletion replaces local
   edits on that row.
3. **Review changes…** shows the SQL, quoted input values and unquoted
   SQL NULL. If sorting or filtering changes a row’s position, the review
   includes its original row number. Hidden changes stay in the batch.
   **Undo** removes one row change. **Discard local edits** clears the
   local batch. No SQL is sent by staging or undoing. A batch can include
   up to 500 rows.
4. Choose **Apply to transaction** to send the batch. Updates to one row
   share a statement. Updates and deletes check the original PostgreSQL row
   location and version even after sorting, hiding columns or filtering.
   A conflict or failed statement ends the session and discards all pending
   work, including earlier changes in that transaction. Use **Preview again**
   after success to read the new row versions.
5. **Rollback…** and **Commit…** both ask for confirmation. Each affects the
   entire transaction. Apply or discard local edits before committing.
   Finish promptly to release the connection and locks.

Arbitrary queries, pinned snapshots, views and other engines stay read-only
in the grid. Shortened values cannot be edited. For a table opened as a pin,
switch to the current **Run** tab to edit the live manual preview.

Stopping a manual query, closing its tab or leaving the project asks you to
confirm discarding all pending changes. Cancel to keep working. If a transaction
statement fails, the manual session ends. Stopping an automatic write cannot
guarantee reversal. If a connection fails during commit, verify the
outcome on the server before retrying.

## Synchronize selected rows from a pin

1. Run and **Pin** a source query. Include the same column names and
   PostgreSQL types as the destination, in any order. Keep the source
   at or below 500 rows.
2. Begin a manual transaction on the writable PostgreSQL destination.
   Preview a regular table and stay on its current **Run** tab. Finish or
   discard any other staged grid edits first.
3. Choose **Result actions** → **Synchronize rows…**. Check both endpoints
   and the original source statement. Pick the pinned source and a single
   unique, non-null key. The comparison uses exact displayed values from
   the original snapshots, independent of local sorting and filtering.
4. Select individual updates or inserts and choose **Stage selected**.
   A changed key can appear as an insert. Destination-only rows are left
   alone. Review the grid changes before applying them. Commit or roll back
   separately. **Undo edit** reverses the staging step before application.

This workflow is for small tables. The destination must return fewer rows
than the current preview limit (at most 100). A preview at its limit,
truncation, warnings, shortened values, duplicate labels or ambiguous keys
block staging. Supported driver type names are `int2`, `int4`, `int8`,
`numeric`, `text`, `varchar`, `bpchar`, `bool`, `uuid` and `date`.
Use a real unique key enforced by the database. A unique value in a
snapshot does not guarantee database uniqueness. Check generated columns
and constraints before applying inserts.

## Edit several cells

In an editable PostgreSQL preview, select a single-line cell and press
Enter or click it again. The inline editor shows the original value below
the grid. Press Enter to stage the change, or Escape to cancel. Stage the
value before moving to another cell. The **Stage a special value** menu
distinguishes **Stage NULL** from **Stage empty string**. Typing the word
`NULL` stages text. Use **Edit…** for multiline input. Review the staged
changes before applying them to the transaction.

To paste spreadsheet data, select the starting cell or a rectangle of the
same size and choose **Paste cells** in the inspector or **Grid actions**.
One value fills the selected rectangle. Tabs and line breaks separate
columns and rows. Double quotes protect tabs and line breaks inside a field.
Blank fields paste as empty strings and `NULL` pastes as text. The whole
paste is rejected if it would extend outside the visible grid or replace
a shortened value or a row staged for deletion. Pasting changes existing
rows. Use **Import rows…** to add rows.

**Undo edit** and **Redo edit** step through local changes, including a
whole paste in one step. History is limited to 30 actions and a memory
budget. Applying or discarding the batch clears that history. The results
header counts grid changes still awaiting commit. The count excludes
other SQL statements in the transaction.

If applying fails, **Failed edits…** shows the failed operation first,
followed by the rest of the batch. The report can contain row values.
Preview again and check records by key before re-entering changes.
Nothing is replayed automatically. **Copy report** copies the text to the
system clipboard. **Forget report** clears the in-memory copy. Only the
last failed batch is kept for the project session. Long reports are
shortened. A lost commit response requires separate verification on the
server.

## Transfer rows

### Choose the export scope

| Grid action | Included rows and columns |
| --- | --- |
| **Export visible data…** | Loaded rows after grid search and sorting, in the visible column order. On a server page this includes only that page. Shortened values stay shortened. |
| **Export all matching rows…** | A fresh read of every matching row and all table columns. Uses the source conditions and sort, including primary key tie-breakers from server paging. Ignores grid search, hidden columns and the preview limit. |

Full export is available from the active read-only table or view preview
on PostgreSQL, MySQL, MariaDB and SQLite. Finish any manual transaction
first. Return from a pin to the current run. Check the target and generated
SQL and confirm the scope. A full export can differ from a preview if the
database has changed. Use **Filter at source…** to narrow the read.

Choose CSV, JSON or XLSX, review the sample and choose **Export…**. Use
a new filename. Progress stays in the results panel while the export runs.
**Cancel transfer** stops the operation. JetaProg writes a temporary file
beside the destination and publishes the completed file without overwriting
an existing one.

- CSV supports comma, semicolon, tab and pipe delimiters. Choose UTF-8,
  UTF-16LE or Windows-1252. Double quotes protect embedded line breaks,
  delimiters and quotes. Choose **Always** to quote all text. The default
  reads blank fields as empty strings. Select a NULL marker to preserve
  SQL NULL separately. Only the unquoted marker represents SQL NULL.
  CSV is raw text. Use XLSX when values must be literal spreadsheet text.
- JSON writes a UTF-8 array of objects containing strings or nulls.
  Column labels must be distinct.
- XLSX has one sheet of literal text, up to 1,048,575 records plus the header.
  A cell may contain up to 32,767 characters. Choose CSV or JSON for larger data.

### Validate and import

In an editable PostgreSQL preview, choose **Grid actions → Import rows…**.
Set CSV options before choosing a file. Use a header row, a JSON array
of objects with matching fields, or an XLSX workbook with one data sheet.
The importer accepts up to 8 MiB, 256 columns, 100,000 data rows and
500,000 data cells. Worksheet XML is also limited to 8 MiB. Convert Excel
formulas to values. Numeric dates are imported as raw serials.

Check the examples and map each input field to one destination column.
**Skip** omits the field, allowing server defaults. The preview checks
duplicate destinations, row shape, explicit NULL in known required fields
and common integer, boolean and UUID values. It reports the first invalid
record, counting data rows from one. The database checks constraints,
defaults and other types when applying changes.

- For up to 500 records use **Stage inserts**, then review and apply the
  grid changes. Existing local changes count toward the 500-row limit.
- For more than 500 records, first apply or discard local edits. Review
  the target, mapping and row count. **Apply inserts** writes batches of
  256 to the current manual transaction. Commit explicitly to keep the rows.
  A failed batch reports the affected input range and SQL state when available.
  Failure or cancellation rolls back the entire transaction, including
  earlier uncommitted changes. Start a fresh transaction to isolate an import.

### Reuse transfer settings

**Save settings** stores the selected format and CSV options on this computer
for the current connection, target and transfer type. With an input file
open it also saves the mapping for matching source and destination headers.
Use **Forget settings** with the corresponding file open to remove both.

**Grid actions → Transfer history…** lists the last 20 operations in this
project session. **Reuse settings** opens a new review on a compatible
current result. Choose the file again. History does not retain file paths,
row values or passwords. **Clear history** leaves saved preferences intact.
