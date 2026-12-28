# Run database commands and compare results

Open **Database** and add a PostgreSQL, StarRocks, MongoDB or Redis connection.
Enter the server and any required credentials. **Test connection** checks the draft before
you save it. Passwords stay in memory for the session. **Duplicate connection**
creates a separate profile without copying the password.

Use **MCP** on a selected connection to [share it with this project's MCP
clients](mcp.md#share-a-database-connection). Access starts disabled. Sharing
is temporary and each PostgreSQL change requires separate review.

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
- Other reads include `PING`, `DBSIZE`, `TYPE`, `TTL`, `EXISTS`, `HGET`, `HLEN`,
  `LLEN`, `SCARD`, `SMEMBERS`, `ZCARD`, `ZRANGE` and `XRANGE key - +`.
  Use a nonnegative start and an inclusive stop or `-1` for list and sorted
  set ranges. The console displays text values.
- Writes support `SET key value`, `HSET key field value` and `DEL key`.

## Choose a SQL target

1. Select the connection and choose **Load** to fetch metadata. Use **Sys** to
   include system schemas. To limit the load, edit the connection and enter
   exact comma-separated names in **Schemas to load** or **Databases to load**.
   Leave the field empty to load all eligible names within the metadata limits.
2. **Filter loaded objects** searches the cache. A partial load means a
   metadata limit was reached. Narrow the scope before concluding an object is
   missing. A failed refresh leaves the previous tree marked stale.
3. Choose **Console** or use the terminal button on a schema row to open a
   console scoped to that schema. For an existing SQL file, choose a connection
   in the editor toolbar. Changing the explorer selection leaves the tab bound
   to its own profile. If the connection is removed, explicitly choose another.
4. To find the identifier at the caret, use **Reveal**. It filters the loaded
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
statement at a time.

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

## Compare runs

- Choose **Pin** on a result, run another statement, then switch between
  **Pinned** and the latest run. One result can be pinned per project within
  a 16 MiB estimated cell budget. **Unpin** releases the retained copy.
- **Filter loaded rows** searches the current result locally, including
  `NULL`. The filtered count refers to loaded rows. A limit indicator means
  more rows were available. **Copy visible** exports filtered rows as CSV.
  A warning identifies results containing shortened values.
- Use the source button to return to the statement. A changed or closed
  source produces a message. The last completed editor query shows its
  execution time while the matching revision is open.
- **History** searches up to 20 recent entries by SQL or connection name.
  Opening an entry creates a new console for review. Plans and grid edits
  are excluded. History keeps the SQL text for the session, including any
  literals you type. Parameter values are excluded from history but may
  appear in query results.
- **SQL** opens the bottom query field. Its connection picker targets the
  next run. The previous result keeps its original connection label.

## Stage a PostgreSQL table edit

Ordinary runs use a fresh connection with automatic commit. For a manual
transaction use a writable PostgreSQL profile and an editor tab.

1. Select **Begin**. Keep the owning tab open. Only one manual transaction
   can be open in a project. Use that tab for statements in the transaction.
2. In **Database**, preview a regular table on the same connection. Select a
   cell and choose **Edit…** in the inspector. Inspect the generated update,
   enter the new value and choose **Apply to transaction**. Preview again to
   verify the change or edit another cell.
3. **Rollback** discards all pending changes. **Commit…** asks for confirmation
   before committing the whole transaction. Finish the transaction promptly
   to release its connection and locks.

Grid updates use PostgreSQL row location and version checks. A stale row
cannot be overwritten by the preview. Only regular table previews support
single-cell updates. Arbitrary query results, pinned snapshots, views,
StarRocks results and shortened values stay read-only. The editor accepts
text representations of values and has no separate SQL NULL control.

Closing the owning tab or project releases the transaction without committing.
A failed or stopped transaction statement closes the manual session and
discards pending work. If the connection fails during commit, verify the
outcome on the server before retrying.
