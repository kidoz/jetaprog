package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class MigrationLifecycleTest {
    private val profile = DatabaseConnectionProfile.create().copy(database = "billing", production = true)
    private val schema = "sales"
    private val forward = """ALTER TABLE "sales"."orders" ADD COLUMN "label" text;"""
    private val rollback = """ALTER TABLE "sales"."orders" DROP COLUMN "label";"""
    private val file = MigrationScript("2", "label", forward, rollback)
    private val catalog = MigrationCatalog(listOf(listOf("orders", "r", "id", "int8", "yes", "")))

    @Test
    fun projectFilesAreBoundedPairedAndOrderedNumerically() {
        val root = Files.createTempDirectory("migration-files").toFile()
        try {
            assertTrue(projectMigrations(root).isEmpty())
            val dir = root.resolve(MIGRATION_FOLDER)
            dir.mkdirs()
            dir.resolve("V10__note.sql").writeText(forward)
            dir.resolve(file.file).writeText(forward + "\r\n")
            dir.resolve(file.undoFile).writeText(rollback)
            val files = projectMigrations(root)
            assertEquals(listOf("2", "10"), files.map { it.version })
            assertEquals(file, files.first())
            for (name in listOf("V02__dup.sql", "U3__stray.sql", "U10__wrong.sql", "invalid.sql")) {
                val path = dir.resolve(name)
                path.writeText(forward)
                assertFails { projectMigrations(root) }
                path.delete()
            }
            val large = dir.resolve("V3__large.sql")
            large.writeText("a".repeat(262145))
            assertFails { projectMigrations(root) }
            large.delete()
            Files.createSymbolicLink(large.toPath(), dir.resolve(file.file).toPath())
            assertFails { projectMigrations(root) }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun parserOnlyAcceptsGeneratedStatementsAndAnExactInverse() {
        assertEquals(rollback, file.parse(schema).single().reverse)
        assertFails { file.parse("other") }
        assertFails { file.copy(rollback = "DROP TABLE orders;").parse(schema) }
        for (invalid in listOf(
            "COMMIT;",
            "SELECT 1;",
            "$forward DELETE FROM orders;",
            "$forward\nEND;",
            forward.replace("text;", "text DEFAULT 1;"),
            forward.replace("orders", MIGRATION_HISTORY),
        )) {
            assertFails { file.copy(forward = invalid, rollback = null).parse(schema) }
        }
        val quoted = forward.replace("orders", "a\"\"b")
        assertEquals(
            "a\"b",
            file
                .copy(forward = quoted, rollback = null)
                .parse(schema)
                .single()
                .table,
        )
    }

    @Test
    fun preflightRejectsConflictsMissingKeysAndUnreviewedProductionChanges() {
        val input = MigrationInventory(listOf(file, file.copy(version = "3")), catalog, emptyList(), null, false)
        val board = MigrationBoard(profile, schema, input)
        val first = board.entries.first()
        assertNull(first.problem)
        assertNotNull(board.entries.last().problem)
        val request = MigrationIntent.Execute(board, first, true, "billing")
        assertTrue(request.confirmed())
        assertFalse(request.copy(productionName = "other").confirmed())
        assertFalse(request.copy(reviewed = false).confirmed())
        assertFalse(request.copy(entry = first.copy()).confirmed())
        val readOnly = MigrationBoard(profile.copy(readOnly = true), schema, input)
        assertNotNull(readOnly.entries.first().problem)
        val steps = first.steps
        assertFails { catalog.validate(steps + steps) }
        val fk =
            """ALTER TABLE "sales"."orders" ADD CONSTRAINT "fk" FOREIGN KEY ("id") """ +
                """REFERENCES "sales"."orders" ("missing");"""
        assertFails { catalog.validate(file.copy(forward = fk, rollback = null).parse(schema)) }
        val changed = MigrationBoard(profile, schema, input.copy(expected = mapOf("old" to "removed")))
        assertEquals(2, changed.drift.size)
        assertTrue(changed.entries.all { it.problem != null })
    }

    @Test
    fun lifecycleUsesDisposablePostgresAndPreservesTheCurrentEditor() =
        runBlocking {
            val port = System.getenv("JETAPROG_TEST_PG_PORT")?.toIntOrNull()
            assumeTrue(port != null)
            val name = "jp11_" + UUID.randomUUID().toString().replace("-", "")
            val pg =
                profile.copy(
                    host = "127.0.0.1",
                    port = checkNotNull(port),
                    database = "jetaprog_test",
                    username = "jetaprog_test",
                    includedSchemas = setOf(name),
                )
            val password = DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_PG_PASSWORD")))
            val root = Files.createTempDirectory("migration-project").toFile()
            val folder = root.resolve(MIGRATION_FOLDER)
            folder.mkdirs()
            val store =
                object : DatabaseProfileStore {
                    override suspend fun load(): Result<List<DatabaseConnectionProfile>> = Result.success(listOf(pg))

                    override suspend fun save(profiles: List<DatabaseConnectionProfile>): Result<Unit> =
                        error("No persistence")
                }
            val credentials = SessionDatabaseCredentialStore()
            credentials.put(pg.id, password)
            val driver = JvmDatabaseExecutionService()
            var trusted = false
            val vm = DatabaseViewModel(store, credentials, driver, migrationRoot = root, migrationTrusted = { trusted })

            suspend fun sql(text: String) = driver.execute(pg, password, text)

            suspend fun perform(intent: DatabaseIntent): DatabaseState {
                vm.perform(intent)
                return withTimeout(15000) {
                    while (vm.state.value.isBusy) delay(10)
                    vm.state.value
                }
            }

            suspend fun inspect(): MigrationBoard {
                val state = perform(MigrationIntent.Inspect(pg, name))
                return assertNotNull(state.migrationBoard, state.error)
            }

            fun review(
                board: MigrationBoard,
                index: Int = 0,
            ) = MigrationIntent.Execute(board, board.entries[index], true, pg.database)
            try {
                sql("CREATE SCHEMA $name")
                sql("CREATE TABLE $name.accounts (id bigint PRIMARY KEY)")
                sql("CREATE TABLE $name.orders (owner bigint)")
                sql("INSERT INTO $name.orders VALUES (5)")
                val initial = perform(DatabaseIntent.RefreshSchema)
                val model = initial.schemas.single { it.name == name }
                val target = TableStructure(pg, model, model.tables.single { it.name == "orders" })
                val plan =
                    SchemaDesign(target)
                        .stage(DesignChange(DesignAction.COLUMN, "label"))
                        .stage(DesignChange(DesignAction.INDEX, "idx_label", "label"))
                        .stage(
                            DesignChange(DesignAction.REFERENCE, "owner_fk", "owner", parent = "accounts", key = "id"),
                        )
                saveMigration(folder.resolve(file.file), plan.forward)
                saveMigration(folder.resolve(file.undoFile), plan.reverse)
                val pending = inspect()
                assertFalse(pending.inventory.initialized)
                assertNull(pending.entries.first().problem)
                assertSame(pending, perform(review(pending).copy(productionName = "")).migrationBoard)
                assertTrue(perform(review(pending)).error.orEmpty().contains("Trust"))
                trusted = true
                val stale = inspect()
                folder.resolve(file.file).appendText("\nSELECT 1;")
                assertTrue(perform(review(stale)).error.orEmpty().contains("changed"))
                folder.resolve(file.file).writeText(plan.forward)
                val checked = inspect()
                assertFalse(checked.inventory.initialized)
                val failure = perform(review(checked))
                val failed = assertNotNull(failure.migrationBoard, failure.error)
                assertEquals("Failed", failed.entries.first().status)
                assertTrue("23503" in failed.history.single().detail)
                assertEquals(1, sql("SELECT * FROM $name.orders").columns.size)
                sql("INSERT INTO $name.accounts VALUES (5)")
                val applied = perform(review(failed))
                val live = assertNotNull(applied.migrationBoard, applied.error)
                assertEquals("Applied", live.entries.first().status)
                assertTrue(live.drift.isEmpty())
                assertTrue(applied.loads.getValue(pg.id).stale)
                assertEquals(2, sql("SELECT * FROM $name.orders").columns.size)
                assertSame(live, perform(review(failed)).migrationBoard)
                val child = SchemaDesign(target).stage(DesignChange(DesignAction.TABLE, "order\"items"))
                saveMigration(folder.resolve("V10__child.sql"), child.forward)
                saveMigration(folder.resolve("U10__child.sql"), child.reverse)
                val second = perform(review(inspect(), 1))
                val both = assertNotNull(second.migrationBoard, second.error)
                assertNotNull(both.entries.first().problem)
                assertEquals("Applied", both.entries.last().status)
                sql("CREATE SCHEMA ${name}x")
                sql("""CREATE VIEW ${name}x.dependencies AS SELECT id FROM $name."order""items" """)
                val dependency = inspect().entries.last()
                assertTrue(dependency.problem.orEmpty().contains("dependencies"))
                sql("DROP VIEW ${name}x.dependencies")
                sql("""CREATE TABLE ${name}x.related (parent bigint REFERENCES $name."order""items")""")
                assertTrue(
                    inspect()
                        .entries
                        .last()
                        .problem
                        .orEmpty()
                        .contains("related"),
                )
                sql("DROP TABLE ${name}x.related")
                val reverted = perform(review(inspect(), 1))
                assertEquals(
                    "Reverted",
                    reverted.migrationBoard
                        ?.entries
                        ?.last()
                        ?.status,
                    reverted.error,
                )
                val previouslyChecked = inspect()
                sql("ALTER TABLE $name.orders ADD COLUMN manual text")
                assertNotNull(perform(review(previouslyChecked)).error)
                val drift = inspect()
                assertTrue("Changed object · orders" in drift.drift)
                assertTrue(drift.entries.all { it.problem != null })
                sql("ALTER TABLE $name.orders DROP COLUMN manual")
                folder.resolve(file.file).writeText(plan.forward + "\n" + plan.forward)
                assertTrue("Changed file · V2" in inspect().drift)
                folder.resolve(file.file).writeText(plan.forward)
                val result = perform(review(inspect()))
                val final = assertNotNull(result.migrationBoard, result.error)
                assertEquals(
                    listOf("Failed", "Applied", "Applied", "Reverted", "Reverted"),
                    final.history.map { it.status },
                )
                assertTrue(final.drift.isEmpty())
                assertEquals(checked.inventory.catalog, final.inventory.catalog)
                assertEquals("5", sql("SELECT * FROM $name.orders").rows.single().single())
                assertEquals(initial.query, result.query)
                assertEquals(initial.history, result.history)
                assertEquals(initial.result, result.result)
            } finally {
                try {
                    sql("DROP SCHEMA IF EXISTS ${name}x CASCADE")
                    sql("DROP SCHEMA IF EXISTS $name CASCADE")
                } finally {
                    vm.dispose()
                    credentials.dispose()
                    root.deleteRecursively()
                }
            }
        }
}
