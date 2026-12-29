# Run database commands and compare results

Open **Database** and choose PostgreSQL, StarRocks, MySQL, MariaDB, SQLite,
MongoDB or Redis. For SQLite enter the absolute path to an existing local file.
SQLite starts read-only and uses the schema name `main`. MySQL and MariaDB
use port 3306 by default and browse the database named in the profile.
Enter the server and any required credentials. **Test connection** checks the draft before
you save it. Changing a field clears feedback for the previous settings.
**Last test passed** records a successful check. Ordinary queries open a fresh
connection. Passwords stay in memory for the session. Use **Connection actions**
to test, edit, delete or **Duplicate without password**.

Use **MCP** on a selected connection to [share it with this project's MCP
clients](mcp.md#share-a-database-connection). Access starts disabled. Sharing
is temporary. Choose a preset under **Permissions**, then check the
allowed objects and individual permissions. **Limits** bounds the rows,
result size and execution time. **Activity** filters the local audit log.
Custom SELECT requests require a separate opt-in on SQL connections.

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

1. Select the connection and choose **Load** to fetch metadata. Use **Refresh**
   for later loads. Under **Connection actions**, choose **Include system schemas**
   to see system objects. To limit the load, edit the connection and enter
   exact comma-separated names in **Schemas to load** or **Databases to load**.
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

## Check the range and run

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

On a regular PostgreSQL table, **Design DDL** can add or rename a column,
create an index or add a unique constraint. Check the generated SQL, choose
**Open DDL in console** and review the target before running. Refresh the
explorer after a schema change.

## Organize a result grid

Click a header to cycle through ascending, descending and original order.
The grid sorts loaded rows locally, compares common numeric types by value
and puts nulls last. Drag a header edge to resize. In **Grid actions**,
choose **Columns…** to move, hide or freeze one field on the left. The
grid releases the frozen position temporarily when the window is too
narrow. **Save layout** remembers widths, order, visibility and the frozen
field for a matching connection and result shape on this computer.
**Reset** followed by **Save layout** restores the defaults.

For more than 500 loaded rows, use **Previous** and **Next** to change
pages. The row numbers continue across pages. Sorting and filtering work
across the loaded result, and return you to the first page. **Copy CSV**
and **Export visible data…** include matching rows from every loaded page.
Paging runs locally. It cannot retrieve rows beyond the query limit.

Select a cell and extend the rectangle with Shift and the arrow keys or
Shift-click. **Copy selected cells** copies the displayed rectangle as
tab-separated text. A range stays within one page. SQL NULL copies as the
text `NULL`, which is indistinguishable from a literal string in this format.

## Compare runs

- Choose **Pin** on a result, run another statement, then switch between
  the numbered **Pinned** and **Run** tabs. Each keeps its own filter,
  selection and scroll position while the panel stays open. Up to four pins
  share a 16 MiB estimated cell budget per project. **Unpin** releases the
  selected snapshot. In **Result actions**, use **Compare results…** to
  compare two snapshots side by side. The ≠ marker shows differences by
  original row and column position. Use a stable ORDER BY for comparable rows.
  Filters and unsubmitted edits are excluded.
- **Filter loaded rows** searches the loaded result locally, including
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
  duration measures the Explain request. Other engines show their plan lines.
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

## Edit several cells

In an editable PostgreSQL preview, select a single-line cell and press
Enter or click it again. The inline editor shows the original value below
the grid. Press Enter to stage the change, or Escape to cancel. Stage the
value before moving to another cell. Use **Edit…** for SQL NULL, an empty
string in a null cell or multiline input.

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

From **Grid actions → Export visible data…**, preview the loaded rows and
choose CSV, JSON or XLSX. The export follows the current filter, sort and
visible columns. Choose a new filename. Apply or discard local edits first.
CSV writes raw text and represents both NULL and empty strings as empty
fields. Use XLSX for literal spreadsheet text. JSON exports an array of
objects with string or null values and requires distinct column labels.

In an editable PostgreSQL preview, choose **Grid actions → Import rows…**.
Select a UTF-8 CSV with a header, a JSON array with matching fields, or an XLSX
workbook containing one data sheet. Review example values and mappings.
Each destination column can be used once. **Skip** omits a field.
**Stage inserts** adds the mapped rows to the same review workflow as manual
edits. The importer accepts files up to 8 MiB and 256 columns, subject to
the remaining 500-row batch limit. Excel formulas must be converted to values.
The importer reads raw values, including numeric date serials. JSON nulls
and missing spreadsheet cells become SQL NULL. Blank CSV fields become
empty strings.
