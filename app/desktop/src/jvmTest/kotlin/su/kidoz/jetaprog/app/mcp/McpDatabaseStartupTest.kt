package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.app.database.DatabaseSharingStore
import su.kidoz.jetaprog.app.database.DatabaseStartup
import su.kidoz.jetaprog.app.database.DatabaseViewModel
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.JvmDatabaseProfileStore
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal class McpDatabaseStartupTest {
    private val profile = DatabaseConnectionProfile.create().copy(name = "Private server", username = "private_login")
    private val scope = DatabaseScope("dev.items", maxRows = 50, maxKiB = 16, timeoutSeconds = 10)

    @Test
    fun reopeningUsesFreshGrantsOnlyForTheRightProject() =
        runBlocking<Unit> {
            val root = Files.createTempDirectory("sharing").toRealPath().toFile()
            val other = root.resolve("other").apply { mkdir() }
            val app = JetaProgApplication(mcpPort = 0)
            val target =
                DatabaseConnectionProfile.create(DatabaseDialect.SQLITE).copy(
                    database = Files.createFile(root.resolve("private.sqlite").toPath()).toString(),
                    readOnly = false,
                )
            val service = JvmDatabaseExecutionService()
            val read = scope.copy(objects = "main.orders")

            suspend fun open(path: String): DatabaseViewModel {
                app.openProject(path)
                return assertNotNull(app.session.value).databaseViewModel
            }

            suspend fun call(
                name: String,
                fields: String = "",
            ) = app.mcpServer.tools.execute(name, Json.parseToJsonElement("{$fields}").jsonObject)

            suspend fun handle(): String {
                val data = assertNotNull(assertIs<ToolResult.Success>(call("db_connections")).structuredContent)
                return data
                    .getValue("connections")
                    .jsonArray
                    .single()
                    .jsonObject
                    .text("connection")
            }

            try {
                val create = "CREATE TABLE orders (id INT PRIMARY KEY, label TEXT)"
                service.execute(target, DatabaseCredential.Empty, create)
                service.execute(target, DatabaseCredential.Empty, "CREATE TABLE hidden (id INT PRIMARY KEY)")
                service.execute(target, DatabaseCredential.Empty, "INSERT INTO orders (id) VALUES (42)")
                val first = open(root.path)
                first.perform(DatabaseIntent.SaveProfile(target, null))
                first.perform(DatabaseIntent.ShareWithMcp(target, DatabaseAccess.READ, read, onOpen = true))
                val old = handle()
                val moved = target.copy(group = "Orders", favorite = true)
                first.perform(DatabaseIntent.SaveProfile(moved, null))
                assertEquals(old, handle())
                app.closeProject()
                assertFalse(first.mcpDatabase.visible("db_read"))
                val unrelated = open(other.path)
                assertFalse(unrelated.state.value.profilesLoaded)
                assertFalse(unrelated.mcpDatabase.visible("db_read"))
                app.closeProject()
                val next = open(root.path)
                assertEquals(read, next.state.value.mcpScopes[target.id])
                assertFalse(next.mcpDatabase.visible("db_apply_change"))
                val fresh = handle()
                assertNotEquals(old, fresh)
                val args = """"schema":"main","table":"orders","columns":["id"],"limit":1"""
                assertIs<ToolResult.Error>(call("db_read", """"connection":"$old",$args"""))
                assertIs<ToolResult.Success>(call("db_read", """"connection":"$fresh",$args"""))
                next.perform(DatabaseIntent.ShareWithMcp(moved, DatabaseAccess.REVIEW, read, onOpen = true))
                app.closeProject()
                val reviewed = open(root.path)
                assertTrue(reviewed.mcpDatabase.visible("db_apply_change"))
                val current = handle()
                val database = root.resolve("private.sqlite")
                val offline = root.resolve("offline")
                Files.move(database.toPath(), offline.toPath())
                val connection = """"connection":"$current""""
                assertIs<ToolResult.Error>(call("db_test", connection))
                Files.move(offline.toPath(), database.toPath())
                assertIs<ToolResult.Success>(call("db_test", connection))
                verifyExternalClients(app, "main", current)
                reviewed.perform(DatabaseIntent.ShareWithMcp(target, null))
                assertFalse(reviewed.mcpDatabase.visible("db_read"))
                app.closeProject()
                val last = open(root.path)
                assertFalse(last.mcpDatabase.visible("db_read"))
                last.perform(DatabaseIntent.DeleteProfile(target.id))
            } finally {
                service.dispose()
                app.shutdown()
                projectUserData(root.path).deleteRecursively()
                projectUserData(other.path).deleteRecursively()
                root.deleteRecursively()
            }
        }

    @Test
    fun passwordSharingPausesOnColdStartAndReplacementRevokesIt() =
        runBlocking<Unit> {
            val root = Files.createTempDirectory("credentials").toFile()
            val directory = root.resolve("private")
            val store = JvmDatabaseProfileStore(root.resolve("profiles.json"))
            val secret = "local-test-password"
            val password = DatabaseCredential.fromPassword(secret)
            val intent = DatabaseIntent.ShareWithMcp(profile, DatabaseAccess.REVIEW, scope, onOpen = true)

            suspend fun session(
                cache: SessionDatabaseCredentialStore,
                check: suspend DatabaseViewModel.() -> Unit,
            ) {
                val vm = DatabaseViewModel(store, cache, JvmDatabaseExecutionService(), sharingDirectory = directory)
                try {
                    vm.restoreSharing()
                    vm.check()
                } finally {
                    vm.dispose()
                }
            }

            try {
                val cache = SessionDatabaseCredentialStore()
                session(cache) {
                    perform(DatabaseIntent.SaveProfile(profile, password))
                    perform(intent)
                    assertTrue(mcpDatabase.visible("db_apply_change"))
                }
                val disk = directory.listFiles()!!.single().readText()
                assertFalse(listOf(secret, profile.name, profile.username).any { it in disk })
                session(cache) {
                    assertTrue(mcpDatabase.visible("db_apply_change"))
                    assertFalse(mcpDatabase.visible("db_sql"))
                    assertFalse(mcpDatabase.visible("db_apply_migration"))
                    assertEquals(scope, state.value.mcpScopes[profile.id])
                }
                val cold = SessionDatabaseCredentialStore()
                session(cold) {
                    assertTrue(
                        state.value.mcpStartup
                            .getValue(profile.id)
                            .needsPassword,
                    )
                    assertFalse(mcpDatabase.visible("db_connections"))
                    perform(intent)
                    assertFalse(mcpDatabase.visible("db_read"))
                    perform(intent.copy(password = password))
                    assertTrue(mcpDatabase.visible("db_read"))
                    perform(DatabaseIntent.SubmitSessionPassword(profile.id, DatabaseCredential.Empty))
                    assertFalse(mcpDatabase.visible("db_read"))
                }
                session(cold) { assertFalse(mcpDatabase.visible("db_connections")) }
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun keychainFollowsOnlyTheReviewedProjectAndRevocationDeletesItsItem() =
        runBlocking<Unit> {
            if (System.getenv("JETAPROG_TEST_KEYCHAIN") != "1") return@runBlocking
            val root = Files.createTempDirectory("keychain").toFile()
            val directory = root.resolve("private")
            val store = JvmDatabaseProfileStore(root.resolve("profiles.json"))
            val sharing = DatabaseSharingStore(directory)
            val secret = "local-keychain-fixture"
            val password = DatabaseCredential.fromPassword(secret)
            val intent = DatabaseIntent.ShareWithMcp(profile, DatabaseAccess.REVIEW, scope, true, password, true)

            suspend fun session(
                folder: java.io.File = directory,
                check: suspend DatabaseViewModel.() -> Unit,
            ) {
                val cache = SessionDatabaseCredentialStore()
                val vm = DatabaseViewModel(store, cache, JvmDatabaseExecutionService(), sharingDirectory = folder)
                try {
                    vm.restoreSharing()
                    vm.check()
                    assertEquals(null, cache.get(profile.id))
                } finally {
                    vm.dispose()
                }
            }

            try {
                store.save(listOf(profile)).getOrThrow()
                session {
                    val result = perform(intent)
                    assertEquals(profile, result.profiles.single())
                    assertNotNull(result.mcpStartup[profile.id]?.keychainId, "Keychain enrollment")
                    assertEquals(DatabaseAccess.REVIEW, result.mcpAccess[profile.id])
                    assertTrue(mcpDatabase.visible("db_apply_change"))
                }
                val key = assertNotNull(sharing.load(listOf(profile))[profile.id]?.keychainId)
                assertFalse(
                    directory
                        .listFiles()!!
                        .single()
                        .readText()
                        .contains(secret),
                )
                assertTrue(sharing.load(listOf(profile.copy(host = "localhost2"))).isEmpty())
                val other = root.resolve("other")
                directory.copyRecursively(other)
                session(other) { assertFalse(mcpDatabase.visible("db_connections")) }
                session {
                    assertTrue(mcpDatabase.visible("db_apply_change"))
                    assertFalse(mcpDatabase.visible("db_sql"))
                    assertEquals(scope, state.value.mcpScopes[profile.id])
                    perform(DatabaseIntent.ShareWithMcp(profile, null))
                    assertFalse(mcpDatabase.visible("db_connections"))
                }
                assertEquals(null, sharing.password(profile, key))
                session {
                    assertTrue(state.value.mcpStartup.isEmpty())
                    perform(intent)
                }
                val second = assertNotNull(sharing.load(listOf(profile))[profile.id]?.keychainId)
                assertNotEquals(key, second)
                assertTrue(sharing.removePassword(profile, second))
                session {
                    assertFalse(mcpDatabase.visible("db_connections"))
                    assertTrue(
                        state.value.mcpStartup
                            .getValue(profile.id)
                            .needsPassword,
                    )
                }
            } finally {
                sharing.load(listOf(profile))[profile.id]?.keychainId?.let { sharing.removePassword(profile, it) }
                root.deleteRecursively()
            }
        }

    @Test
    fun previouslyGroupedPreferencesRequireAnExactMatchBeforeUpgrade() =
        runBlocking<Unit> {
            val directory = Files.createTempDirectory("legacy-sharing").toFile()
            val store = DatabaseSharingStore(directory)
            val startup = DatabaseStartup(DatabaseAccess.READ, scope, false)
            val before = profile.copy(group = "Finance", favorite = true)
            val after = before.copy(group = "Sales", favorite = false)
            val json =
                Json {
                    encodeDefaults = true
                    explicitNulls = false
                }
            try {
                assertTrue(store.save(before, startup))
                val saved = directory.listFiles()!!.single()
                val oldTarget =
                    java.security.MessageDigest
                        .getInstance("SHA-256")
                        .digest(json.encodeToString(before).encodeToByteArray())
                        .toHexString()
                val settings = Json.parseToJsonElement(saved.readText()).jsonObject
                saved.writeText(
                    kotlinx.serialization.json
                        .JsonObject(
                            settings + ("target" to kotlinx.serialization.json.JsonPrimitive(oldTarget)),
                        ).toString(),
                )
                assertTrue(store.load(listOf(after)).isEmpty())
                assertEquals(startup, store.load(listOf(before))[before.id])
                val reopened = DatabaseSharingStore(directory)
                assertEquals(startup, reopened.load(listOf(after))[after.id])
                assertTrue(reopened.load(listOf(after.copy(host = "localhost2"))).isEmpty())
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun changedTargetsAndInvalidSettingsCannotRestoreAccess() =
        runBlocking<Unit> {
            val directory = Files.createTempDirectory("startup").toFile()
            val store = DatabaseSharingStore(directory)
            val startup = DatabaseStartup(DatabaseAccess.READ, scope, false)
            try {
                assertFalse(startup.allowed(profile.copy(production = true)))
                assertFalse(startup.copy(scope = DatabaseScope()).allowed(profile))
                assertFalse(startup.copy(access = DatabaseAccess.SQL_READ, scope = DatabaseScope()).allowed(profile))
                val migrations = startup.copy(access = DatabaseAccess.REVIEW, scope = scope.copy(migrations = true))
                assertFalse(migrations.allowed(profile))
                assertTrue(store.save(profile, startup))
                val organized = profile.copy(group = "Sales", favorite = true)
                assertEquals(startup, store.load(listOf(organized))[organized.id])
                assertTrue(store.load(listOf(organized.copy(production = true))).isEmpty())
                assertTrue(store.load(listOf(organized.copy(name = "Other"))).isEmpty())
                assertTrue(store.load(listOf(profile.copy(database = "different"))).isEmpty())
                assertTrue(store.load(listOf(profile, profile)).isEmpty())
                val file = directory.listFiles()!!.single()
                val text = file.readText()
                file.writeText(text.replace("\"maxRows\":50,", ""))
                assertTrue(store.load(listOf(profile)).isEmpty())
                file.writeText(text.replace("dev.items", ""))
                assertTrue(store.load(listOf(profile)).isEmpty())
                file.writeText("{")
                assertTrue(store.load(listOf(profile)).isEmpty())
            } finally {
                directory.deleteRecursively()
            }
        }
}
