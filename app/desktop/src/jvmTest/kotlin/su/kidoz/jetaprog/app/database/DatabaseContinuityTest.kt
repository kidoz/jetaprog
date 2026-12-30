package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.JvmDatabaseProfileStore
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class DatabaseContinuityTest {
    @Test
    fun productionRequiresReviewBeforeExecutionAndRetainsNoUnapprovedRun() =
        runBlocking {
            val dir = Files.createTempDirectory("workspace-profile").toFile()
            val path = dir.resolve("profiles.json")
            val store = JvmDatabaseProfileStore(path)
            val profile =
                DatabaseConnectionProfile
                    .create(
                        DatabaseDialect.SQLITE,
                    ).copy(database = dir.resolve("missing.db").absolutePath, production = true)
            val credentials = SessionDatabaseCredentialStore()
            val vm = DatabaseViewModel(store, credentials, JvmDatabaseExecutionService())
            try {
                store.save(listOf(profile)).getOrThrow()
                assertTrue(
                    store
                        .load()
                        .getOrThrow()
                        .single()
                        .production,
                )
                vm.perform(DatabaseIntent.ExecuteSql("SELECT 1", profile.id))
                val review = assertNotNull(vm.state.value.review)
                assertEquals(profile, review.profile)
                assertNull(vm.state.value.run)
                vm.perform(SqlIntent.CancelReview)
                assertNull(vm.state.value.review)
                assertNull(vm.state.value.result)
                assertTrue(
                    vm.state.value.history
                        .isEmpty(),
                )
                assertFalse(SqlChoice("SELECT 1").needsReview(profile.copy(production = false), false))
                assertTrue(SqlChoice("ANALYZE items").needsReview(profile.copy(production = false), false))
                assertFalse(SqlChoice("SELECT 1").needsReview(profile, true))
            } finally {
                vm.dispose()
                credentials.dispose()
                dir.deleteRecursively()
            }
        }

    @Test
    fun savedFilterIsScopedAndResettable() =
        runBlocking {
            val dir = Files.createTempDirectory("workspace-filter").toFile()
            val store = JvmDatabaseProfileStore(dir.resolve("profiles.json"))
            val a = DatabaseConnectionProfile.create().copy(name = "A")
            val b = DatabaseConnectionProfile.create().copy(name = "B")
            val layout =
                DatabaseLayout(
                    startFilter = "invoice",
                    startView = "TABLES",
                    startExpanded = setOf("schema:null:billing/table:invoice"),
                    openBranch = true,
                    branchObjects = setOf("schema:null:billing/table:records"),
                )
            val credentials = SessionDatabaseCredentialStore()

            fun session() = DatabaseViewModel(store, credentials, JvmDatabaseExecutionService())
            val first = session()
            val second = session()
            try {
                store.save(listOf(a, b)).getOrThrow()
                first.perform(SqlIntent.SetLayout(a.id, layout))
                second.perform(DatabaseIntent.LoadProfiles)
                assertEquals(layout, second.state.value.layouts[a.id])
                assertEquals("invoice", second.state.value.schemaFilter)
                second.perform(DatabaseIntent.UpdateSchemaFilter("private session search"))
                second.perform(DatabaseIntent.SelectProfile(b.id))
                assertEquals("", second.state.value.schemaFilter)
                second.perform(DatabaseIntent.UpdateSchemaFilter("billing"))
                second.perform(DatabaseIntent.SelectProfile(a.id))
                assertEquals("private session search", second.state.value.schemaFilter)
                assertEquals("invoice", DatabaseLayouts.read(a.id).startFilter)
                assertNull(DatabaseLayouts.read(b.id).startFilter)
                second.perform(SqlIntent.SetLayout(a.id, DatabaseLayout()))
                assertEquals(DatabaseLayout(), DatabaseLayouts.read(a.id))
            } finally {
                first.dispose()
                second.dispose()
                credentials.dispose()
                DatabaseLayouts.write(a.id, DatabaseLayout())
                dir.deleteRecursively()
            }
        }
}
