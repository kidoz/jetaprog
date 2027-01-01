package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.app.ui.database.extractEditorSqlStatement
import su.kidoz.jetaprog.app.ui.database.isSqlDocument
import su.kidoz.jetaprog.app.ui.database.resultToCsv
import su.kidoz.jetaprog.app.ui.database.sqlScope
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionInfo
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseExecutionService
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class DatabaseViewModelTest {
    @Test
    fun onlyUnverifiedRemotePasswordsNeedOneTimeConfirmation() =
        runBlocking {
            val prompts = mutableListOf<String>()
            val service = FakeExecutionService(onTest = { _, _ -> DatabaseConnectionInfo("PostgreSQL", "17", "JDBC") })
            val vm =
                DatabaseViewModel(InMemoryProfileStore(emptyList()), SessionDatabaseCredentialStore(), service) {
                    prompts.add(it.host)
                    true
                }
            try {
                val remote = DatabaseConnectionProfile.create().copy(host = "database.example.org", username = "user")
                val password = DatabaseCredential.fromPassword("sample")

                suspend fun test(
                    profile: DatabaseConnectionProfile,
                    secret: DatabaseCredential,
                ) {
                    vm.perform(DatabaseIntent.TestProfileDraft(profile, secret))
                    awaitCondition {
                        vm.state.value.dialogTestState is ConnectionTestState.Success && !vm.state.value.isBusy
                    }
                }
                test(remote.copy(host = "localhost"), password)
                test(remote.copy(sslMode = DatabaseSslMode.VERIFY_FULL), password)
                test(remote, DatabaseCredential.Empty)
                assertTrue(prompts.isEmpty())
                test(remote, password)
                test(remote, password)
                assertEquals(listOf(remote.host, remote.host), prompts)
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun remoteDraftNeedsConfirmationBeforeSendingAPasswordWithoutVerifiedTls(): Unit =
        runBlocking {
            var connections = 0
            val service =
                FakeExecutionService(onTest = { _, _ ->
                    connections++
                    DatabaseConnectionInfo("PostgreSQL", "17", "JDBC")
                })
            val vm = DatabaseViewModel(InMemoryProfileStore(emptyList()), SessionDatabaseCredentialStore(), service)
            try {
                val draft = DatabaseConnectionProfile.create().copy(host = "database.example.org", username = "user")
                val password = DatabaseCredential.fromPassword("sample")
                vm.dispatch(DatabaseIntent.TestProfileDraft(draft, password))
                awaitCondition {
                    vm.state.value.dialogTestState.let {
                        it is ConnectionTestState.Success || it is ConnectionTestState.Failure
                    }
                }
                assertEquals(0, connections)
                assertIs<ConnectionTestState.Failure>(vm.state.value.dialogTestState)
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun `deleting the bound connection never retargets the console`() =
        runBlocking {
            val a = DatabaseConnectionProfile.create()
            val b = DatabaseConnectionProfile.create()
            val vm =
                DatabaseViewModel(
                    InMemoryProfileStore(listOf(a, b)),
                    SessionDatabaseCredentialStore(),
                    FakeExecutionService(),
                )
            val uri = "sql-console://a/1"
            vm.perform(DatabaseIntent.BindDocumentProfile(uri, a.id))
            assertEquals(a, vm.perform(DatabaseIntent.SelectProfile(b.id)).profileForDocument(uri))
            assertNull(vm.perform(DatabaseIntent.DeleteProfile(a.id)).profileForDocument(uri))
            assertEquals(b, vm.perform(DatabaseIntent.BindDocumentProfile(uri, b.id)).profileForDocument(uri))
            vm.dispose()
        }

    @Test
    fun `idle session skips profiles and caches even an empty first read`() =
        runBlocking {
            val store = InMemoryProfileStore(emptyList())
            val vm = DatabaseViewModel(store, SessionDatabaseCredentialStore(), FakeExecutionService())
            withContext(Dispatchers.Main) { Unit }
            assertFalse(vm.state.value.isLoadingProfiles)
            assertFalse(vm.state.value.profilesLoaded)
            assertEquals(0, store.reads)

            assertTrue(vm.ensureProfiles().profilesLoaded)
            vm.ensureProfiles()
            assertEquals(1, store.reads)
            val added = DatabaseConnectionProfile.create()
            store.save(listOf(added))
            assertEquals(added, vm.perform(DatabaseIntent.LoadProfiles).selectedProfile)
            assertEquals(2, store.reads)
            vm.dispose()
        }

    @Test
    fun `first SQL completion shares a read with the panel and uses the saved dialect`() =
        runBlocking {
            val saved = DatabaseConnectionProfile.create(DatabaseDialect.STARROCKS)
            val release = CompletableDeferred<Unit>()
            val store = InMemoryProfileStore(listOf(saved)) { release.await() }
            val service =
                FakeExecutionService(
                    onTest = { _, _ -> error("Completion must not test a connection") },
                    onIntrospect = { _, _, _ -> error("Completion must not fetch schema metadata") },
                    onExecute = { _, _, _, _ -> error("Completion must not run a query") },
                )
            val vm = DatabaseViewModel(store, SessionDatabaseCredentialStore(), service)
            val provider = SqlDatabaseCompletionProvider(vm::ensureProfiles)
            val editor = EditorState(content = "BUC", languageId = LanguageId.SQL)
            val completion =
                async(start = CoroutineStart.UNDISPATCHED) {
                    provider.provideCompletionItems(
                        TextDocumentAdapter(editor),
                        TextPosition(0, 3),
                        CompletionContext(CompletionTriggerKind.Invoked),
                    )
                }
            assertTrue(vm.state.value.isLoadingProfiles)
            val panel = async(start = CoroutineStart.UNDISPATCHED) { vm.ensureProfiles() }
            assertFalse(panel.isCompleted)
            release.complete(Unit)
            assertTrue(completion.await().items.any { it.label == "BUCKETS" })
            assertEquals(saved, panel.await().selectedProfile)
            assertEquals(1, store.reads)
            vm.dispose()
        }

    @Test
    fun `cancelled profile read leaves a later request free to retry`() =
        runBlocking {
            val release = CompletableDeferred<Unit>()
            val store = InMemoryProfileStore(emptyList()) { release.await() }
            val vm = DatabaseViewModel(store, SessionDatabaseCredentialStore(), FakeExecutionService())
            val first = launch(start = CoroutineStart.UNDISPATCHED) { vm.ensureProfiles() }
            first.cancelAndJoin()
            assertFalse(vm.state.value.isLoadingProfiles)
            assertFalse(vm.state.value.profilesLoaded)
            assertNull(vm.state.value.error)
            release.complete(Unit)
            assertTrue(vm.ensureProfiles().profilesLoaded)
            assertEquals(2, store.reads)
            vm.dispose()
        }

    @Test
    fun `a direct save cannot overwrite profiles when the first read fails`() =
        runBlocking {
            val existing = DatabaseConnectionProfile.create().copy(name = "Existing")
            val added = DatabaseConnectionProfile.create().copy(name = "New", username = "postgres")
            val store = InMemoryProfileStore(listOf(existing))
            store.readFailure = IllegalStateException("Profile file unavailable")
            val vm = DatabaseViewModel(store, SessionDatabaseCredentialStore(), FakeExecutionService())
            val save = DatabaseIntent.SaveProfile(added, credential = null)
            val failed = vm.perform(save)
            assertEquals("Profile file unavailable", failed.error)
            assertFalse(failed.isLoadingProfiles)
            assertFalse(failed.profilesLoaded)
            store.readFailure = null
            val retried = vm.perform(save)
            assertEquals(listOf(existing, added), retried.profiles)
            assertNull(retried.error)
            assertEquals(2, store.reads)
            vm.dispose()
        }

    @Test
    fun `preserves cached schemas when switching between PostgreSQL and StarRocks profiles`() =
        runBlocking {
            val pgProfile =
                DatabaseConnectionProfile(
                    id = "pg-1",
                    name = "Prod PG",
                    dialect = DatabaseDialect.POSTGRESQL,
                    host = "localhost",
                    port = 5432,
                    database = "app",
                    username = "postgres",
                )
            val srProfile =
                DatabaseConnectionProfile(
                    id = "sr-1",
                    name = "Analytics SR",
                    dialect = DatabaseDialect.STARROCKS,
                    host = "localhost",
                    port = 9030,
                    catalog = "default_catalog",
                    database = "bi",
                    username = "root",
                )
            val pgSchema = DatabaseSchema("app", "public", listOf(DatabaseTable("users", "TABLE", emptyList())))
            val srSchema =
                DatabaseSchema("default_catalog", "bi", listOf(DatabaseTable("events", "TABLE", emptyList())))
            val store = InMemoryProfileStore(listOf(pgProfile, srProfile))
            val service =
                FakeExecutionService(
                    onIntrospect = { profile, _, _ ->
                        if (profile.dialect == DatabaseDialect.POSTGRESQL) listOf(pgSchema) else listOf(srSchema)
                    },
                )
            val vm = DatabaseViewModel(store, SessionDatabaseCredentialStore(), service)

            vm.dispatch(DatabaseIntent.SelectProfile(pgProfile.id))
            vm.dispatch(DatabaseIntent.RefreshSchema)
            awaitCondition { vm.state.value.schemas == listOf(pgSchema) }

            vm.dispatch(DatabaseIntent.SelectProfile(srProfile.id))
            vm.dispatch(DatabaseIntent.RefreshSchema)
            awaitCondition { vm.state.value.schemas == listOf(srSchema) }

            vm.dispatch(DatabaseIntent.SelectProfile(pgProfile.id))
            awaitCondition { vm.state.value.selectedProfileId == pgProfile.id }
            assertEquals(listOf(pgSchema), vm.state.value.schemas)
            vm.dispose()
        }

    @Test
    fun `tests draft profile in dialog without modifying saved profiles`() =
        runBlocking {
            val store = InMemoryProfileStore(emptyList())
            val service =
                FakeExecutionService(
                    onTest = { _, _ -> DatabaseConnectionInfo("StarRocks", "3.3.0", "StarRocks JDBC") },
                )
            val vm = DatabaseViewModel(store, SessionDatabaseCredentialStore(), service)
            val draft = DatabaseConnectionProfile.create(DatabaseDialect.STARROCKS).copy(username = "root")

            vm.dispatch(DatabaseIntent.TestProfileDraft(draft, DatabaseCredential.Empty))
            awaitCondition { vm.state.value.dialogTestState is ConnectionTestState.Success }

            val success = assertIs<ConnectionTestState.Success>(vm.state.value.dialogTestState)
            assertEquals("StarRocks", success.info.productName)
            assertTrue(
                vm.state.value.profiles
                    .isEmpty(),
            )
            vm.dispose()
        }

    @Test
    fun `prompts for password on auth failure without cached credential and retries after submit`() =
        runBlocking {
            val pgProfile =
                DatabaseConnectionProfile(
                    id = "pg-auth",
                    name = "Protected PG",
                    dialect = DatabaseDialect.POSTGRESQL,
                    host = "localhost",
                    port = 5432,
                    database = "app",
                    username = "postgres",
                )
            var attempts = 0
            val service =
                FakeExecutionService(
                    onTest = { _, credential ->
                        attempts += 1
                        if (attempts == 1) {
                            throw SQLException("FATAL: password authentication failed", "28P01")
                        }
                        assertFalse(credential === DatabaseCredential.Empty)
                        DatabaseConnectionInfo("PostgreSQL", "16.4", "pgJDBC")
                    },
                )
            val vm =
                DatabaseViewModel(InMemoryProfileStore(listOf(pgProfile)), SessionDatabaseCredentialStore(), service)

            vm.dispatch(DatabaseIntent.TestConnection)
            awaitCondition { vm.state.value.pendingPasswordPrompt != null }
            assertTrue(vm.state.value.isAuthError)
            assertEquals(
                PendingDatabaseAction.TEST,
                vm.state.value.pendingPasswordPrompt
                    ?.action,
            )

            vm.dispatch(
                DatabaseIntent.SubmitSessionPassword(
                    profileId = pgProfile.id,
                    credential = DatabaseCredential.fromPassword("secret"),
                ),
            )
            awaitCondition {
                vm.state.value.connectionInfo
                    ?.productName == "PostgreSQL"
            }
            assertNull(vm.state.value.pendingPasswordPrompt)
            assertTrue(vm.state.value.hasSessionCredential(pgProfile.id))
            vm.dispose()
        }

    @Test
    fun `preview and explain execute dialect-specific SQL and record query history`() =
        runBlocking {
            val srProfile =
                DatabaseConnectionProfile(
                    id = "sr-1",
                    name = "SR",
                    dialect = DatabaseDialect.STARROCKS,
                    host = "localhost",
                    port = 9030,
                    catalog = "default_catalog",
                    database = "sales",
                    username = "root",
                )
            val executed = mutableListOf<Pair<String, Int>>()
            val service =
                FakeExecutionService(
                    onExecute = { _, _, sql, limit ->
                        executed += sql to limit
                        DatabaseQueryResult(
                            columns = listOf(DatabaseResultColumn("id", "BIGINT")),
                            rows = listOf(listOf("1")),
                            affectedRows = null,
                            elapsedMillis = 5L,
                            truncated = false,
                            warnings = emptyList(),
                        )
                    },
                )
            val vm =
                DatabaseViewModel(InMemoryProfileStore(listOf(srProfile)), SessionDatabaseCredentialStore(), service)

            val schema = DatabaseSchema("default_catalog", "sales", emptyList())
            val table = DatabaseTable("orders", "TABLE", listOf(DatabaseColumn("id", "BIGINT", false, 1)))
            vm.dispatch(DatabaseIntent.UpdateRowLimit(1_000))
            vm.dispatch(DatabaseIntent.PreviewTable(schema, table))
            awaitCondition { executed.size == 1 && !vm.state.value.isBusy }

            assertEquals("SELECT * FROM `default_catalog`.`sales`.`orders` LIMIT 100;", executed.first().first)
            assertEquals(1_000, executed.first().second)
            assertEquals(
                listOf("SELECT * FROM `default_catalog`.`sales`.`orders` LIMIT 100;"),
                vm.state.value.queryHistory,
            )

            vm.dispatch(DatabaseIntent.ExplainQuery)
            awaitCondition { executed.size == 2 && !vm.state.value.isBusy }
            assertTrue(executed[1].first.startsWith("EXPLAIN\nSELECT * FROM `default_catalog`.`sales`.`orders`"))
            assertNotNull(vm.state.value.result)
            vm.dispose()
        }

    @Test
    fun `exports query results to RFC-4180 CSV with quoting and null cells`() {
        val result =
            DatabaseQueryResult(
                columns = listOf(DatabaseResultColumn("name", "text"), DatabaseResultColumn("note", "text")),
                rows =
                    listOf(
                        listOf("Alice", "hello, \"world\""),
                        listOf("Bob", null),
                    ),
                affectedRows = null,
                elapsedMillis = 3L,
                truncated = false,
                warnings = emptyList(),
            )

        assertEquals("name,note\nAlice,\"hello, \"\"world\"\"\"\nBob,", resultToCsv(result))
    }

    @Test
    fun `opens dialect-bound SQL console tab and binds document to profile`() =
        runBlocking {
            val srProfile =
                DatabaseConnectionProfile(
                    id = "sr-console",
                    name = "Warehouse",
                    dialect = DatabaseDialect.STARROCKS,
                    host = "localhost",
                    port = 9030,
                    catalog = "default_catalog",
                    database = "bi",
                    username = "root",
                )
            val vm =
                DatabaseViewModel(
                    InMemoryProfileStore(listOf(srProfile)),
                    SessionDatabaseCredentialStore(),
                    FakeExecutionService(),
                )

            var consoleEffect: DatabaseEffect.OpenSqlConsole? = null
            val collector =
                launch {
                    consoleEffect =
                        vm.effects.first { it is DatabaseEffect.OpenSqlConsole } as DatabaseEffect.OpenSqlConsole
                }
            delay(20L)
            vm.dispatch(DatabaseIntent.OpenSqlConsole(srProfile.id))
            collector.join()

            val opened = assertNotNull(consoleEffect)
            assertTrue(opened.uri.startsWith(DatabaseViewModel.SQL_CONSOLE_URI_PREFIX))
            assertEquals(DatabaseDialect.STARROCKS, opened.dialect)
            val boundProfile = vm.state.value.profileForDocument(opened.uri)
            assertEquals(srProfile.id, boundProfile?.id)
            assertTrue(isSqlDocument(DocumentUri(opened.uri), LanguageId.STARROCKS))
            vm.dispose()
        }

    @Test
    fun `provides schema-aware completions for bound SQL editor documents and extracts active statement`() =
        runBlocking {
            val pgProfile =
                DatabaseConnectionProfile(
                    id = "pg-comp",
                    name = "Prod PG",
                    dialect = DatabaseDialect.POSTGRESQL,
                    host = "localhost",
                    port = 5432,
                    database = "app",
                    username = "postgres",
                )
            val schema =
                DatabaseSchema(
                    catalog = "app",
                    name = "public",
                    tables =
                        listOf(
                            DatabaseTable(
                                name = "accounts",
                                type = "TABLE",
                                columns = listOf(DatabaseColumn("email", "text", false, 1)),
                            ),
                        ),
                )
            val docUri = DocumentUri.file("/workspace/report.sql")
            val state =
                DatabaseState(
                    profiles = listOf(pgProfile),
                    selectedProfileId = pgProfile.id,
                    schemasByProfileId = mapOf(pgProfile.id to listOf(schema)),
                    documentProfileBindings = mapOf(docUri.value to pgProfile.id),
                    isLoadingProfiles = false,
                )
            val provider = SqlDatabaseCompletionProvider { state }
            val editorState =
                EditorState(
                    tabs = listOf(EditorTab(uri = docUri, name = "report.sql")),
                    activeTabIndex = 0,
                    activeDocumentUri = docUri,
                    content = "SELECT 1;\nSELECT a. FROM public.accounts a;",
                    languageId = LanguageId.POSTGRESQL,
                    cursor = Cursor(position = TextPosition(line = 1, column = 9)),
                )

            val completions =
                provider.provideCompletionItems(
                    document = TextDocumentAdapter(editorState),
                    position = editorState.cursor.position,
                    context = CompletionContext(CompletionTriggerKind.TriggerCharacter, '.'),
                )
            assertTrue(completions.items.any { it.label == "email" })

            val extracted = extractEditorSqlStatement(editorState, DatabaseDialect.POSTGRESQL)
            assertEquals("SELECT a. FROM public.accounts a", extracted?.sql)
        }

    @Test
    fun `CSV keeps trailing spaces and final empty rows`() {
        val result =
            DatabaseQueryResult(
                listOf(DatabaseResultColumn("id", "text")),
                listOf(listOf("end  "), listOf(null)),
                null,
                1L,
                false,
                emptyList(),
            )
        assertEquals("id\nend  \n", resultToCsv(result))
    }

    @Test
    fun `password retry uses the original explain statement and row limit`() =
        runBlocking {
            val profile = DatabaseConnectionProfile.create().copy(name = "Warehouse")
            val calls = mutableListOf<Pair<String, Int>>()
            val service =
                FakeExecutionService { _, _, sql, limit ->
                    calls += sql to limit
                    if (calls.size == 1) throw SQLException("password authentication failed", "28P01")
                    DatabaseQueryResult(emptyList(), emptyList(), 1L, 1L, false, emptyList())
                }
            val vm = DatabaseViewModel(InMemoryProfileStore(listOf(profile)), SessionDatabaseCredentialStore(), service)
            vm.perform(DatabaseIntent.UpdateRowLimit(100))
            vm.perform(DatabaseIntent.ExplainQuery)
            awaitCondition { vm.state.value.pendingPasswordPrompt != null }
            vm.perform(DatabaseIntent.UpdateRowLimit(500))
            vm.perform(DatabaseIntent.UpdateQuery("SELECT 2"))
            vm.perform(DatabaseIntent.SubmitSessionPassword(profile.id, DatabaseCredential.fromPassword("secret")))
            awaitCondition { vm.state.value.result != null }
            assertEquals(2, calls.size)
            assertEquals(calls.first(), calls.last())
            assertEquals(QueryContext(profile.id, profile.name, 100, true), vm.state.value.queryContext)
            assertEquals(500, vm.state.value.rowLimit)
            assertTrue(
                vm.state.value.queryHistory
                    .isEmpty(),
            )
            vm.dispose()
        }

    @Test
    fun `stop rejects late results and busy shortcuts cannot replace a query`() =
        runBlocking {
            val profile = DatabaseConnectionProfile.create().copy(name = "Warehouse")
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val returned = CompletableDeferred<Unit>()
            val service =
                FakeExecutionService { _, _, sql, _ ->
                    if (sql == "first") {
                        started.complete(Unit)
                        withContext(NonCancellable) { release.await() }
                        returned.complete(Unit)
                    }
                    val affected = if (sql == "first") 1L else 2L
                    DatabaseQueryResult(emptyList(), emptyList(), affected, 1L, false, emptyList())
                }
            val vm = DatabaseViewModel(InMemoryProfileStore(listOf(profile)), SessionDatabaseCredentialStore(), service)
            vm.perform(DatabaseIntent.ExecuteSql("missing", "deleted"))
            assertNotNull(vm.state.value.error)
            assertNull(vm.state.value.queryContext)
            vm.perform(DatabaseIntent.ExecuteSql("first"))
            withTimeout(3000) { started.await() }
            vm.perform(DatabaseIntent.ExecuteSql("ignored"))
            assertEquals("first", vm.state.value.query)
            vm.perform(DatabaseIntent.CancelOperation)
            assertTrue(vm.state.value.queryStopped)
            vm.perform(DatabaseIntent.ExecuteSql("second"))
            awaitCondition { !vm.state.value.isBusy }
            release.complete(Unit)
            withTimeout(3000) { returned.await() }
            withContext(Dispatchers.Main) { Unit }
            assertEquals(
                2L,
                vm.state.value.result
                    ?.affectedRows,
            )
            assertFalse(vm.state.value.queryStopped)
            vm.perform(DatabaseIntent.ClearResult)
            assertNull(vm.state.value.queryContext)
            vm.dispose()
        }

    @Test
    fun `switching profiles while a query fails cannot prompt for the wrong connection`() =
        runBlocking {
            val first = DatabaseConnectionProfile.create().copy(name = "Warehouse")
            val second = DatabaseConnectionProfile.create().copy(name = "Reporting")
            val release = CompletableDeferred<Unit>()
            val service =
                FakeExecutionService { _, _, _, _ ->
                    release.await()
                    throw SQLException("password authentication failed", "28P01")
                }
            val profiles = InMemoryProfileStore(listOf(first, second))
            val vm = DatabaseViewModel(profiles, SessionDatabaseCredentialStore(), service)
            vm.perform(DatabaseIntent.ExecuteSql("SELECT 1", first.id))
            vm.perform(DatabaseIntent.SelectProfile(second.id))
            release.complete(Unit)
            awaitCondition { !vm.state.value.isBusy }
            assertEquals(second.id, vm.state.value.selectedProfileId)
            assertEquals(
                first.id,
                vm.state.value.queryContext
                    ?.profileId,
            )
            assertTrue(
                vm.state.value.error
                    .orEmpty()
                    .contains(first.name),
            )
            assertNull(vm.state.value.pendingPasswordPrompt)
            assertNull(vm.state.value.authRetryAction)
            vm.dispose()
        }

    @Test
    fun `highlight and chooser use the same editor offsets including blank gaps and selections`() {
        val uri = DocumentUri("sql-console://test")
        val editor =
            EditorState(
                tabs = listOf(EditorTab(uri, "demo.sql")),
                activeTabIndex = 0,
                activeDocumentUri = uri,
                content = "SELECT ';';\n\nSELECT 2;",
                cursor = Cursor(TextPosition(2, 4)),
            )

        fun scope(cursor: Cursor) = sqlScope(editor.copy(cursor = cursor), DatabaseDialect.POSTGRESQL)
        val current = scope(editor.cursor)
        assertEquals("SELECT 2", editor.content.substring(assertNotNull(current.highlight)))
        assertEquals(
            3,
            current.choices
                .single()
                .source
                ?.line,
        )
        val gap = scope(Cursor(TextPosition(1, 0)))
        assertTrue(gap.ambiguous)
        assertNull(gap.highlight)
        assertEquals(2, gap.choices.size)
        val selected = scope(Cursor(TextPosition(2, 9), TextPosition(0, 0)))
        assertEquals(gap.choices, selected.choices)
        assertNull(selected.highlight)
        assertTrue(scope(Cursor(TextPosition(2, 0), TextPosition(1, 0))).choices.isEmpty())
    }

    @Test
    fun `review runs one statement and rejects a removed target and stale confirmation`() =
        runBlocking {
            val profile = DatabaseConnectionProfile.create()
            val calls = mutableListOf<String>()
            val service =
                FakeExecutionService { _, _, sql, _ ->
                    calls += sql
                    DatabaseQueryResult(emptyList(), emptyList(), 1, 1, false, emptyList())
                }
            val vm = DatabaseViewModel(InMemoryProfileStore(listOf(profile)), SessionDatabaseCredentialStore(), service)
            val review = assertNotNull(vm.perform(DatabaseIntent.ExecuteSql("SELECT 1; SELECT 2")).review)
            assertTrue(calls.isEmpty())
            val confirm = SqlIntent.Confirm(review, review.choices.last(), emptyMap())
            vm.perform(confirm)
            awaitCondition { !vm.state.value.isBusy }
            vm.perform(confirm)
            assertEquals(listOf("SELECT 2"), calls)
            val write = assertNotNull(vm.perform(DatabaseIntent.ExecuteSql("DELETE FROM demo")).review)
            vm.perform(DatabaseIntent.DeleteProfile(profile.id))
            vm.perform(SqlIntent.Confirm(write, write.choices.single(), emptyMap()))
            assertEquals(listOf("SELECT 2"), calls)
            vm.dispose()
        }

    @Test
    fun `pin survives later results and failure and captures original connection`() =
        runBlocking {
            val a = DatabaseConnectionProfile.create().copy(name = "First")
            val b = DatabaseConnectionProfile.create().copy(name = "Second")
            val service =
                FakeExecutionService { _, _, sql, _ ->
                    if (sql == "bad") error("failed")
                    DatabaseQueryResult(emptyList(), emptyList(), 1, 1, false, emptyList())
                }
            val vm = DatabaseViewModel(InMemoryProfileStore(listOf(a, b)), SessionDatabaseCredentialStore(), service)
            vm.perform(DatabaseIntent.ExecuteSql("SELECT 1", a.id))
            awaitCondition { !vm.state.value.isBusy }
            val pinned = assertNotNull(vm.perform(SqlIntent.Pin).pinned)
            vm.perform(DatabaseIntent.ExecuteSql("SELECT 1", b.id))
            awaitCondition { !vm.state.value.isBusy }
            assertFalse(vm.state.value.showPinned)
            assertEquals(
                b.id,
                vm.state.value.run
                    ?.context
                    ?.profileId,
            )
            assertEquals(2, vm.state.value.history.size)
            vm.perform(DatabaseIntent.ExecuteSql("bad", b.id))
            awaitCondition { !vm.state.value.isBusy }
            assertEquals(
                "Failed",
                vm.state.value.history
                    .first()
                    .outcome,
            )
            assertEquals(pinned, vm.perform(SqlIntent.ShowPinned(true)).pinned)
            assertEquals(a.id, pinned.run.context.profileId)
            assertNull(vm.perform(SqlIntent.Unpin).pinned)
            vm.dispose()
        }

    @Test
    fun `failed metadata refresh keeps previous objects marked stale`() =
        runBlocking {
            val profile = DatabaseConnectionProfile.create()
            var fail = false
            val schemas = List(100) { DatabaseSchema(null, "scope$it", emptyList()) }
            val service =
                FakeExecutionService(onIntrospect = { _, _, _ ->
                    if (fail) error("unavailable")
                    schemas
                })
            val vm = DatabaseViewModel(InMemoryProfileStore(listOf(profile)), SessionDatabaseCredentialStore(), service)
            vm.perform(DatabaseIntent.RefreshSchema)
            awaitCondition { !vm.state.value.isBusy }
            assertTrue(
                vm.state.value.loads
                    .getValue(profile.id)
                    .limited,
            )
            fail = true
            vm.perform(DatabaseIntent.RefreshSchema)
            awaitCondition { !vm.state.value.isBusy }
            assertEquals(schemas, vm.state.value.schemas)
            assertTrue(
                vm.state.value.loads
                    .getValue(profile.id)
                    .stale,
            )
            vm.dispose()
        }

    @Test
    fun `panel follows its own target and keeps a removed profile unbound`() =
        runBlocking {
            val first = DatabaseConnectionProfile.create()
            val second = DatabaseConnectionProfile.create()
            val calls = mutableListOf<String>()
            val service =
                FakeExecutionService { profile, _, _, _ ->
                    calls += profile.id
                    DatabaseQueryResult(emptyList(), emptyList(), 1, 1, false, emptyList())
                }
            val store = InMemoryProfileStore(listOf(first, second))
            val vm = DatabaseViewModel(store, SessionDatabaseCredentialStore(), service)
            vm.perform(DatabaseIntent.UpdateQuery("SELECT 1"))
            vm.perform(DatabaseIntent.SelectProfile(second.id))
            vm.perform(DatabaseIntent.ExecuteQuery)
            awaitCondition { !vm.state.value.isBusy }
            assertEquals(listOf(first.id), calls)
            assertNull(vm.perform(DatabaseIntent.DeleteProfile(first.id)).panelProfile)
            vm.perform(DatabaseIntent.ExplainQuery)
            assertEquals(listOf(first.id), calls)
            vm.perform(SqlIntent.BindPanel(second.id))
            vm.perform(DatabaseIntent.ExplainQuery)
            awaitCondition { !vm.state.value.isBusy }
            assertEquals(listOf(first.id, second.id), calls)
            vm.dispose()
        }

    @Test
    fun starRocksCanTestAndSaveAnEmptyPasswordOverACachedPassword() =
        runBlocking {
            val profile = DatabaseConnectionProfile.create(DatabaseDialect.STARROCKS).copy(username = "root")
            val store = SessionDatabaseCredentialStore()
            store.put(profile.id, DatabaseCredential.fromPassword("previous"))
            val calls = mutableListOf<Boolean>()
            val service =
                FakeExecutionService(onTest = { _, credential ->
                    calls += credential.hasPassword
                    DatabaseConnectionInfo("StarRocks", "4", "JDBC")
                })
            val vm = DatabaseViewModel(InMemoryProfileStore(listOf(profile)), store, service)
            try {
                vm.perform(DatabaseIntent.TestProfileDraft(profile, null, useEmptyCredential = true))
                awaitCondition { !vm.state.value.isBusy }
                assertTrue(store.get(profile.id)?.hasPassword == true)
                vm.perform(DatabaseIntent.SaveProfile(profile, null, clearCredential = true))
                assertNull(store.get(profile.id))
                vm.perform(DatabaseIntent.TestConnection)
                awaitCondition { !vm.state.value.isBusy }
                assertEquals(listOf(false, false), calls)
                assertNull(vm.state.value.pendingPasswordPrompt)
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun nativeQueriesBypassSqlBindingAndWritableProfilesRequireReview() =
        runBlocking {
            val redis = DatabaseConnectionProfile.create(DatabaseDialect.REDIS)
            val mongo = DatabaseConnectionProfile.create(DatabaseDialect.MONGODB).copy(readOnly = false)
            val calls = mutableListOf<String>()
            val service =
                FakeExecutionService { _, _, command, _ ->
                    calls += command
                    DatabaseQueryResult(emptyList(), emptyList(), 1, 1, false, emptyList())
                }
            val vm =
                DatabaseViewModel(InMemoryProfileStore(listOf(redis, mongo)), SessionDatabaseCredentialStore(), service)
            try {
                assertEquals("SCAN 0", vm.perform(DatabaseIntent.SelectProfile(redis.id)).query)
                vm.perform(DatabaseIntent.ExecuteSql("GET session:owner", redis.id))
                awaitCondition { !vm.state.value.isBusy }
                assertEquals(listOf("GET session:owner"), calls)
                val write = """{"insertOne":"items","document":{"value":"a;b"}}"""
                val review = assertNotNull(vm.perform(DatabaseIntent.ExecuteSql(write, mongo.id)).review)
                assertEquals(1, calls.size)
                vm.perform(SqlIntent.Confirm(review, review.choices.single(), emptyMap()))
                awaitCondition { !vm.state.value.isBusy }
                assertEquals(write, calls.last())
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun previewPreservesUnsentPanelDraft() =
        runBlocking {
            val profile = DatabaseConnectionProfile.create().copy(name = "A")
            val other = DatabaseConnectionProfile.create().copy(name = "B")
            val vm =
                DatabaseViewModel(
                    InMemoryProfileStore(listOf(profile, other)),
                    SessionDatabaseCredentialStore(),
                    FakeExecutionService(),
                )
            try {
                val draft = "SELECT 12 + 30 AS answer"
                val schema = DatabaseSchema(null, "billing", emptyList())
                val table = DatabaseTable("orders", "TABLE", emptyList())
                assertEquals(draft, vm.perform(DatabaseIntent.UpdateQuery(draft)).query)
                vm.perform(DatabaseIntent.SelectProfile(other.id))
                vm.perform(DatabaseIntent.PreviewTable(schema, table))
                awaitCondition { !vm.state.value.isBusy }
                assertEquals(draft, vm.state.value.query)
                assertEquals(
                    profile.id,
                    vm.state.value.panelProfile
                        ?.id,
                )
                assertEquals(
                    other.id,
                    vm.state.value.run
                        ?.context
                        ?.profileId,
                )
                assertEquals(
                    100,
                    vm.state.value.run
                        ?.previewLimit,
                )
                assertEquals(draft.length, vm.state.value.panelSelection.start)
                vm.perform(DatabaseIntent.InspectTableDdl(schema, table))
                awaitCondition { !vm.state.value.isBusy }
                assertEquals(draft, vm.state.value.query)
                assertTrue(
                    vm.state.value.history
                        .none { it.choice.sql == draft },
                )
            } finally {
                vm.dispose()
            }
        }

    @Test
    fun lateTestFeedbackStaysCleared() {
        checkDismissedTest(fail = false)
        checkDismissedTest(fail = true)
    }

    private fun checkDismissedTest(fail: Boolean): Unit =
        runBlocking {
            val profile = DatabaseConnectionProfile.create().copy(username = "analyst")
            val release = CompletableDeferred<Unit>()
            val started = CompletableDeferred<Unit>()
            val service =
                FakeExecutionService(onTest = { _, _ ->
                    started.complete(Unit)
                    release.await()
                    if (fail) throw SQLException("Connection refused")
                    DatabaseConnectionInfo("PostgreSQL", "17", "JDBC")
                })
            val vm = DatabaseViewModel(InMemoryProfileStore(emptyList()), SessionDatabaseCredentialStore(), service)
            try {
                vm.perform(DatabaseIntent.TestProfileDraft(profile, null))
                started.await()
                assertIs<ConnectionTestState.Idle>(vm.perform(DatabaseIntent.ClearDialogTestState).dialogTestState)
                release.complete(Unit)
                awaitCondition { !vm.state.value.isBusy }
                assertIs<ConnectionTestState.Idle>(vm.state.value.dialogTestState)
            } finally {
                release.complete(Unit)
                vm.dispose()
            }
        }

    @Test
    fun explorerCanReconnectWithoutLosingTheSnapshotOrSharing() =
        runBlocking {
            val file =
                java.nio.file.Files
                    .createTempFile("explorer", ".db")
                    .toFile()
            val profile = DatabaseConnectionProfile.create(DatabaseDialect.SQLITE).copy(database = file.path)
            val store = InMemoryProfileStore(listOf(profile))
            val driver =
                su.kidoz.jetaprog.database
                    .JvmDatabaseExecutionService()
            val vm = DatabaseViewModel(store, SessionDatabaseCredentialStore(), driver)
            try {
                driver.execute(profile.copy(readOnly = false), DatabaseCredential.Empty, "CREATE TABLE items (id INT)")
                vm.perform(DatabaseIntent.ConnectExplorer(profile))
                awaitCondition { !vm.state.value.isBusy }
                assertTrue(profile.id in vm.state.value.explorerSessions)
                vm.perform(DatabaseIntent.RefreshSchema)
                awaitCondition { !vm.state.value.isBusy }
                assertEquals(
                    "items",
                    vm.state.value.schemas
                        .single()
                        .tables
                        .single()
                        .name,
                )
                vm.perform(DatabaseIntent.ShareWithMcp(profile, DatabaseAccess.METADATA))
                val moved = profile.copy(group = "Finance", favorite = true)
                val organized = vm.perform(DatabaseIntent.SaveProfile(moved, null))
                assertEquals(DatabaseAccess.METADATA, organized.mcpAccess[profile.id])
                assertTrue(moved.id in organized.explorerSessions)
                assertTrue(moved.id in organized.loads)
                vm.perform(DatabaseIntent.DisconnectExplorer(profile))
                assertTrue(moved.id in vm.state.value.explorerSessions)
                vm.perform(DatabaseIntent.ConnectExplorer(moved))
                awaitCondition { !vm.state.value.isBusy }
                assertTrue(moved.id in vm.state.value.explorerSessions)
                val offline = vm.perform(DatabaseIntent.DisconnectExplorer(moved))
                assertTrue(offline.explorerSessions.isEmpty())
                assertEquals(organized.schemas, offline.schemas)
                assertEquals(organized.mcpAccess, offline.mcpAccess)
                vm.perform(DatabaseIntent.ConnectExplorer(moved))
                awaitCondition { !vm.state.value.isBusy }
                val changed = vm.perform(DatabaseIntent.SaveProfile(moved.copy(production = true), null))
                assertTrue(changed.explorerSessions.isEmpty())
                assertTrue(changed.schemas.isEmpty())
                assertTrue(changed.mcpAccess.isEmpty())
            } finally {
                vm.dispose()
                file.delete()
            }
            Unit
        }

    @Test
    fun credentialAndDiagnosticsFollowTheExactSavedTarget() =
        runBlocking {
            val profile = DatabaseConnectionProfile.create().copy(username = "analyst")
            val edited = profile.copy(host = "new.example.org")
            val secrets = SessionDatabaseCredentialStore()
            secrets.put(profile.id, DatabaseCredential.fromPassword("fixture"))
            val sent = mutableListOf<Boolean>()
            val service =
                FakeExecutionService(onTest = { _, secret ->
                    sent.add(secret.hasPassword)
                    DatabaseConnectionInfo("PostgreSQL", "17", "JDBC")
                })
            val vm = DatabaseViewModel(InMemoryProfileStore(listOf(profile)), secrets, service)
            try {
                vm.perform(DatabaseIntent.TestProfileDraft(edited, null))
                awaitCondition { !vm.state.value.isBusy }
                assertNotNull(assertIs<ConnectionTestState.Success>(vm.state.value.dialogTestState).elapsedMillis)
                vm.perform(DatabaseIntent.TestConnection)
                awaitCondition { !vm.state.value.isBusy }
                assertEquals(listOf(false, true), sent)
                assertNotNull(vm.state.value.testDurations[profile.id])
                vm.perform(DatabaseIntent.SaveProfile(edited, null))
                assertNull(secrets.get(profile.id))
                assertTrue(
                    vm.state.value.testDurations
                        .isEmpty(),
                )
                assertEquals(edited, vm.perform(BrowseConnection(profile, filter = "ignored")).selectedProfile)
                assertEquals("", vm.state.value.schemaFilter)
                assertEquals("orders", vm.perform(BrowseConnection(edited, filter = "orders")).schemaFilter)
                assertEquals(listOf(edited.id), vm.state.value.recentConnections)
            } finally {
                vm.dispose()
                secrets.dispose()
            }
        }

    @Test
    fun failedTestIsScopedToItsConnectionAndClearedOnRetry() =
        runBlocking<Unit> {
            val profile = DatabaseConnectionProfile.create().copy(username = "analyst")
            val other = profile.copy(name = "Other", id = "other")
            var fail = true
            val vm =
                DatabaseViewModel(
                    InMemoryProfileStore(listOf(profile, other)),
                    SessionDatabaseCredentialStore(),
                    FakeExecutionService(onTest = { _, _ ->
                        if (fail) error("Timed out")
                        DatabaseConnectionInfo("PostgreSQL", "17", "JDBC")
                    }),
                )
            try {
                vm.perform(DatabaseIntent.SelectProfile(profile.id))
                vm.perform(DatabaseIntent.TestConnection)
                awaitCondition { !vm.state.value.isBusy }
                assertEquals(setOf(profile.id), vm.state.value.failedTests)
                vm.perform(DatabaseIntent.SelectProfile(other.id))
                assertNull(vm.state.value.connectionInfo)
                vm.perform(DatabaseIntent.SelectProfile(profile.id))
                fail = false
                vm.perform(DatabaseIntent.TestConnection)
                awaitCondition { !vm.state.value.isBusy }
                assertTrue(
                    vm.state.value.failedTests
                        .isEmpty(),
                )
                assertNull(vm.state.value.testingProfile)
                assertNotNull(vm.state.value.connectionInfo)
            } finally {
                vm.dispose()
            }
        }

    private suspend fun awaitCondition(
        timeoutMs: Long = 3_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(10L)
        }
        assertTrue(predicate(), "Condition was not met within ${timeoutMs}ms")
    }
}

private class InMemoryProfileStore(
    initial: List<DatabaseConnectionProfile>,
    private val beforeRead: suspend () -> Unit = {},
) : DatabaseProfileStore {
    private var profiles = initial
    var reads = 0
        private set
    var readFailure: Throwable? = null

    override suspend fun load(): Result<List<DatabaseConnectionProfile>> {
        reads++
        beforeRead()
        readFailure?.let { return Result.failure(it) }
        return Result.success(profiles)
    }

    override suspend fun save(profiles: List<DatabaseConnectionProfile>): Result<Unit> {
        this.profiles = profiles
        return Result.success(Unit)
    }
}

private class FakeExecutionService(
    private val onTest: suspend (DatabaseConnectionProfile, DatabaseCredential) -> DatabaseConnectionInfo = { _, _ ->
        DatabaseConnectionInfo("PostgreSQL", "16.4", "pgJDBC")
    },
    private val onIntrospect: (
        DatabaseConnectionProfile,
        DatabaseCredential,
        Boolean,
    ) -> List<DatabaseSchema> = { _, _, _ ->
        emptyList()
    },
    private val onExecute: suspend (DatabaseConnectionProfile, DatabaseCredential, String, Int) -> DatabaseQueryResult =
        { _, _, _, _ ->
            DatabaseQueryResult(emptyList(), emptyList(), 0L, 1L, false, emptyList())
        },
) : DatabaseExecutionService {
    override suspend fun testConnection(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): DatabaseConnectionInfo = onTest(profile, credential)

    override suspend fun introspect(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> = onIntrospect(profile, credential, includeSystemSchemas)

    override suspend fun execute(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        sql: String,
        rowLimit: Int,
    ): DatabaseQueryResult = onExecute(profile, credential, sql, rowLimit)

    override fun cancel() = Unit

    override fun dispose() = Unit
}
