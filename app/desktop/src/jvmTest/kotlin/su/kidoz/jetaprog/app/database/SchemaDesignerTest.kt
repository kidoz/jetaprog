package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.ui.database.foreignLinks
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class SchemaDesignerTest {
    private val profile = DatabaseConnectionProfile.create()
    private val accounts = DatabaseTable("accounts", "TABLE", listOf(DatabaseColumn("id", "int8", false, 1)))
    private val schema = DatabaseSchema(null, "sales", listOf(accounts))
    private val source = TableStructure(profile, schema, accounts)
    private val create = DesignChange(DesignAction.TABLE, "order\"items")
    private val add = DesignChange(DesignAction.COLUMN, "owner", type = "bigint")
    private val index = DesignChange(DesignAction.INDEX, "idx_owner", field = "owner")
    private val reference = DesignChange(DesignAction.REFERENCE, "owner_fk", "owner", parent = "accounts", key = "id")

    @Test
    fun proposedTableAndDependenciesFollowUndoAndRedo() {
        val design =
            SchemaDesign(source)
                .stage(create)
                .stage(add)
                .stage(index)
                .stage(reference)
        assertEquals(listOf("id", "owner"), design.table.columns.map { it.name })
        assertEquals("""CREATE TABLE "sales"."order""items" ("id" bigint PRIMARY KEY);""", design.steps.first().forward)
        assertEquals(4, design.reverse.lines().size)
        assertTrue(design.reverse.startsWith("""ALTER TABLE "sales"."order""items" DROP CONSTRAINT "owner_fk";"""))
        assertTrue(design.reverse.endsWith("""DROP TABLE "sales"."order""items";"""))
        assertEquals(design.forward, design.undo().redo().forward)
        val start =
            design
                .undo()
                .undo()
                .undo()
                .undo()
        assertEquals(accounts, start.table)
        assertTrue(start.canRedo)
        assertFalse(start.stage(add).canRedo)
        assertEquals("""ALTER TABLE "sales"."accounts" ADD COLUMN "owner" bigint;""", start.stage(add).forward)
    }

    @Test
    fun invalidChangesNeverEnterHistory() {
        val plan = SchemaDesign(source)
        val invalid =
            listOf(
                add.copy(name = "id"),
                add.copy(name = "é".repeat(32)),
                add.copy(name = "\n"),
                add.copy(type = "text; SELECT 1"),
                create.copy(name = "accounts"),
                index,
                reference,
            )
        invalid.forEach { assertFailsWith<IllegalArgumentException> { plan.stage(it) } }
        assertNotNull(plan.stage(add.copy(type = "text")).problem(reference))
        val next = plan.stage(add).stage(index)
        assertNotNull(next.problem(create))
        assertNotNull(next.problem(index))
        assertNotNull(next.problem(reference.copy(parent = "missing")))
        assertNotNull(next.problem(reference.copy(key = "missing")))
        assertNull(next.problem(reference))
    }

    @Test
    fun eligibilityUsesCurrentProfileAndMetadata() {
        val state =
            DatabaseState(
                profiles = listOf(profile),
                loads = mapOf(profile.id to SchemaLoad("12:31", false)),
                schemasByProfileId = mapOf(profile.id to listOf(schema)),
            )
        assertNull(state.designBlock(source))
        assertNotNull(state.designBlock(source.copy(profile = profile.copy(readOnly = true))))
        assertNotNull(state.designBlock(source.copy(schema = schema.copy(isSystem = true))))
        assertNotNull(state.copy(profiles = listOf(profile.copy(database = "other"))).designBlock(source))
        assertNotNull(state.copy(schemasByProfileId = emptyMap()).designBlock(source))
        for (load in listOf(SchemaLoad("12:31", true), SchemaLoad("12:31", false, true))) {
            assertNotNull(state.copy(loads = mapOf(profile.id to load)).designBlock(source))
        }
    }

    @Test
    fun filesUseDistinctNamesAndNeverReplaceAnExistingMigration() =
        runBlocking {
            assertNull(migrationFilename("2", "../outside", false))
            assertNull(migrationFilename("version", "add_owner", false))
            assertEquals("U2__add_owner.sql", migrationFilename("2", "add_owner", true))
            val folder = Files.createTempDirectory("designer").toFile()
            try {
                val file = folder.resolve(checkNotNull(migrationFilename("2", "add_owner", false)))
                val plan = SchemaDesign(source).stage(add)
                saveMigration(file, plan.forward)
                assertFailsWith<FileAlreadyExistsException> { saveMigration(file, plan.reverse) }
                assertFailsWith<IllegalArgumentException> { saveMigration(folder.resolve("file.kt"), plan.reverse) }
                assertEquals(plan.forward + "\n", file.readText())
                assertEquals(listOf(file), folder.listFiles()?.toList())
            } finally {
                folder.deleteRecursively()
            }
        }

    @Test
    fun generatedScriptsRoundTripOnDisposablePostgres() =
        runBlocking {
            val port = System.getenv("JETAPROG_TEST_PG_PORT")?.toIntOrNull()
            assumeTrue(port != null)
            val name = "jp10_" + UUID.randomUUID().toString().replace("-", "")
            val pg =
                profile.copy(
                    host = "127.0.0.1",
                    port = checkNotNull(port),
                    username = "jetaprog_test",
                    database = "jetaprog_test",
                    includedSchemas = setOf(name),
                )
            val password = DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_PG_PASSWORD")))
            val driver = JvmDatabaseExecutionService()

            suspend fun execute(sql: String) = driver.execute(pg, password, sql)

            suspend fun snapshot() = driver.introspect(pg, password).single { it.name == name }
            try {
                execute("CREATE SCHEMA $name")
                execute("CREATE TABLE $name.accounts (id bigint PRIMARY KEY)")
                execute("INSERT INTO $name.accounts VALUES (1)")
                val before = snapshot()
                val target = TableStructure(pg, before, before.tables.single())
                val plan =
                    SchemaDesign(target)
                        .stage(create)
                        .stage(add)
                        .stage(index)
                        .stage(reference)
                plan.forward.lines().forEach { execute(it) }
                val after = snapshot()
                val table = after.tables.single { it.name == create.name }
                assertEquals(listOf("id", "owner"), table.columns.map { it.name })
                val child = TableStructure(pg, after, table)
                val links = driver.executeCommand(pg, password, child.diagramCommand(), 500)
                assertEquals("accounts", foreignLinks(links).single().to.name)
                val details = driver.executeCommand(pg, password, child.detailsCommand(), 500)
                assertTrue(details.rows.any { it[0] == "Index" && index.name in it[1].orEmpty() })
                plan.reverse.lines().forEach { execute(it) }
                assertEquals(before, snapshot())
                val existing = SchemaDesign(target).stage(add).stage(index)
                existing.forward.lines().forEach { execute(it) }
                assertNull(execute("SELECT owner FROM $name.accounts").rows.single().single())
                existing.reverse.lines().forEach { execute(it) }
                assertEquals(before, snapshot())
                assertEquals("1", execute("SELECT id FROM $name.accounts").rows.single().single())
            } finally {
                try {
                    execute("DROP SCHEMA IF EXISTS $name CASCADE")
                } finally {
                    driver.dispose()
                }
            }
        }
}
