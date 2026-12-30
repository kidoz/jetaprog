package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.BrowseConnection
import su.kidoz.jetaprog.app.database.ConnectionTestState
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseLayout
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SchemaLoad
import su.kidoz.jetaprog.app.remote.PortForwards
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionInfo
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseEnvironment
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class ConnectionManagerUiTest {
    private val stage =
        DatabaseConnectionProfile.create().copy(
            name = "Orders",
            host = "staging.internal",
            username = "analyst",
            database = "sales",
            environment = DatabaseEnvironment.STAGING,
            favorite = true,
        )
    private val live =
        stage.copy(
            id = "other",
            name = "Billing",
            host = "primary.internal",
            production = true,
            environment = DatabaseEnvironment.UNSPECIFIED,
            favorite = false,
            readOnly = true,
        )
    private val local =
        DatabaseConnectionProfile
            .create(
                DatabaseDialect.REDIS,
            ).copy(name = "Cache", environment = DatabaseEnvironment.LOCAL)
    private val state =
        DatabaseState(
            profiles = listOf(stage, live, local),
            selectedProfileId = stage.id,
            recentConnections = listOf(live.id, stage.id),
        )

    @Test
    fun managerGroupsSearchAndDiscardKeepDraftIsolated() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                var next: DatabaseConnectionProfile? = null
                val result = mutableStateOf<ConnectionTestState>(ConnectionTestState.Idle)
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        DatabaseConnectionDialog(stage, false, true, result.value, { profile, _, _ ->
                            result.value =
                                ConnectionTestState.Success(
                                    DatabaseConnectionInfo("PostgreSQL", "17", "driver"),
                                    profile.targetSummary(),
                                    24,
                                )
                        }, {
                            result.value = ConnectionTestState.Idle
                        }, { _, _, _ -> }, {}, manager = state, onChoose = { next = it })
                    }
                }
                onNodeWithText("Test connection").performClick()
                onNodeWithText("Test passed · 24 ms", substring = true).assertIsDisplayed()
                onNode(
                    isRoot() and hasAnyDescendant(hasText("Edit database connection")),
                ).saveUiArtifacts("database-manager-$dark")
                onNodeWithContentDescription("Connection view, All connections, collapsed").performClick()
                onNodeWithText("Favorites").performClick()
                onNodeWithText("PROD · Billing").assertDoesNotExist()
                onNodeWithContentDescription("Connection view, Favorites, collapsed").performClick()
                onNodeWithText("Recent").performClick()
                onNodeWithContentDescription("Search saved connections").performTextReplacement("bill")
                onNodeWithText("STAGE · Orders").assertDoesNotExist()
                onNodeWithContentDescription("Connection name").performTextReplacement("Orders staging")
                onNodeWithText("Test passed", substring = true).assertDoesNotExist()
                onNodeWithText("PROD · Billing").performClick()
                assertNull(next)
                onNodeWithText("Discard").performClick()
                assertEquals(live, next)
            }
        }
    }

    @Test
    fun importedDraftCanBeEditedBeforeAnyNetworkAccess() =
        runComposeUiTest {
            var saved: DatabaseConnectionProfile? = null
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseConnectionDialog(
                        stage,
                        false,
                        true,
                        ConnectionTestState.Idle,
                        { _, _, _ -> error("Unexpected connection") },
                        {},
                        { value, secret, clear ->
                            saved = value
                            assertNull(secret)
                            assertTrue(clear)
                        },
                        {},
                    )
                }
            }
            onNodeWithContentDescription("Find database engine").performClick()
            onNodeWithContentDescription("Find database engine").performTextReplacement("red")
            onNodeWithText("Redis").assertIsDisplayed().performClick()
            onNodeWithText("Import URL").performClick()
            onNodeWithText("Save").assertIsNotEnabled()
            val address = onNodeWithContentDescription("Connection URL")
            address.performTextReplacement("postgresql://login:example@localhost/app")
            onNodeWithText("Apply URL").performClick()
            onNodeWithText("Check the address.", substring = true).assertIsDisplayed()
            address.performTextReplacement("jdbc:postgresql://localhost:5544/app?currentSchema=store")
            onNodeWithText("Apply URL").performClick()
            onNodeWithContentDescription("Port").assertTextContains("5544")
            onNodeWithContentDescription("Username").performTextReplacement("report")
            onNodeWithContentDescription("Password").performTextReplacement("fixture")
            onNodeWithText("Keep password for this session").performClick()
            onNodeWithText("Discovery").performClick()
            onNodeWithContentDescription("Schemas to load").performTextReplacement("sales, orders")
            onNodeWithText("Advanced").performClick()
            onNodeWithContentDescription("Timeout (s)").performTextReplacement("301")
            onNodeWithText("Save").performClick()
            assertNull(saved)
            onNodeWithContentDescription("Timeout (s)").performTextReplacement("14")
            onNodeWithText("Save").performClick()
            assertEquals(14, saved?.connectTimeoutSeconds)
            assertEquals("store", saved?.defaultSchema)
            assertEquals(setOf("sales", "orders"), saved?.includedSchemas)
        }

    @Test
    fun largeTextManagerCanSearchAndRecoverFromFailure() =
        runComposeUiTest {
            val many =
                state.copy(
                    profiles =
                        state.profiles + List(1500) { stage.copy(id = "s$it", name = "Service $it") },
                )
            var selected: DatabaseConnectionProfile? = null
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                        DatabaseConnectionDialog(
                            live,
                            false,
                            false,
                            ConnectionTestState.Failure("Connection timed out"),
                            { _, _, _ -> },
                            {},
                            { _, _, _ -> },
                            {},
                            manager = many,
                            onChoose = { selected = it },
                        )
                    }
                }
            }
            onNodeWithText("Advanced").performClick()
            onNodeWithText("Check network access", substring = true).assertIsDisplayed()
            onNodeWithText("Save").assertIsDisplayed()
            onNodeWithText("Test connection").assertIsDisplayed()
            onNode(
                isRoot() and hasAnyDescendant(hasText("Edit database connection")),
            ).saveUiArtifacts("database-manager-large")
            onNodeWithText("Saved").performClick()
            onNodeWithContentDescription("Search saved connections").performTextReplacement("SERVICE 1499")
            onNodeWithText("STAGE · Service 1499").performClick()
            assertEquals("s1499", selected?.id)
        }

    @Test
    fun securityTabBindsOnlyAnExplicitProjectListener() =
        runComposeUiTest {
            val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            lateinit var ports: PortForwards
            setContent {
                val scope = rememberCoroutineScope()
                ports =
                    androidx.compose.runtime.remember {
                        PortForwards(scope, command = { _, _ -> listOf("cat") }) { true }
                    }
                JetaProgTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalDatabaseForwards provides ports) {
                        DatabaseConnectionDialog(
                            stage,
                            false,
                            true,
                            ConnectionTestState.Idle,
                            { _, _, _ -> error("Unexpected connection") },
                            {},
                            { _, _, _ -> },
                            {},
                            manager = state,
                        )
                    }
                }
            }
            onNodeWithText("Security").performClick()
            onNodeWithText("Start").assertIsNotEnabled()
            onNodeWithContentDescription("SSH host").performTextReplacement("db-gateway")
            onNodeWithContentDescription("Local port").performTextReplacement(port.toString())
            onNodeWithText("Start").performClick()
            waitUntil(timeoutMillis = 5000) { ports.state.value[port]?.listening == true }
            onNodeWithText("Use port").assertIsDisplayed().performClick()
            onNodeWithContentDescription("Host").assertTextContains("127.0.0.1")
            onNodeWithContentDescription("Port").assertTextContains(port.toString())
            onNodeWithText("Security").performClick()
            onNodeWithText("Stop").performClick()
            waitUntil(timeoutMillis = 5000) { ports.state.value.isEmpty() }
        }

    @Test
    fun savedTreeRestoresOnLoadAndKeyboardActionsStayBound() =
        runComposeUiTest {
            val key = "schema:null:public/table:orders"
            val layout = DatabaseLayout(startFilter = "", startExpanded = setOf(key), openBranch = true)
            val memory = DatabaseWorkspace()
            assertTrue(key in memory.explorer(stage, layout).expanded)
            val schema =
                DatabaseSchema(
                    null,
                    "public",
                    listOf(
                        DatabaseTable("orders", "TABLE", listOf(DatabaseColumn("id", "int4", false, 1))),
                        DatabaseTable("latest", "VIEW", emptyList()),
                    ),
                )
            val model =
                state.copy(
                    layouts = mapOf(stage.id to layout),
                    schemasByProfileId = mapOf(stage.id to listOf(schema)),
                    explorerSessions = mapOf(stage.id to DatabaseConnectionInfo("PostgreSQL", "17", "driver")),
                )
            val calls = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseToolWindow(
                        model,
                        { calls.add(it) },
                        {},
                        Modifier.requiredSize(330.dp, 620.dp).testTag("saved"),
                    )
                }
            }
            onNodeWithText("Explorer open · PostgreSQL 17").assertIsDisplayed()
            onNodeWithContentDescription("Browse all connections").performClick()
            waitUntil(timeoutMillis = 5000) { onNodeWithText("orders").isAvailable() }
            onNodeWithText("Views").assertIsDisplayed()
            onNodeWithText("orders").requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
            onNodeWithText("id: int4").assertIsDisplayed()
            onNodeWithTag("saved").saveUiArtifacts("database-restored-tree")
            onNodeWithText("orders").performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("id: int4").assertDoesNotExist()
            onNodeWithContentDescription("Explorer actions for Orders").performClick()
            onNodeWithText("Reconnect explorer").performClick()
            onNodeWithContentDescription("Explorer actions for Orders").performClick()
            onNodeWithText("Disconnect explorer").performClick()
            onNodeWithContentDescription("Explorer actions for Billing").performClick()
            onNodeWithText("Connect explorer").performClick()
            assertEquals(
                listOf<DatabaseIntent>(
                    DatabaseIntent.ConnectExplorer(stage),
                    DatabaseIntent.DisconnectExplorer(stage),
                    DatabaseIntent.ConnectExplorer(live),
                ),
                calls,
            )
        }

    @Test
    fun expandingAndSearchingConnectionsOnlyReadsTheCache() =
        runComposeUiTest {
            val calls = mutableListOf<DatabaseIntent>()

            fun schema(name: String) =
                listOf(
                    DatabaseSchema(
                        null,
                        "public",
                        listOf(
                            DatabaseTable(name, "TABLE", listOf(DatabaseColumn("invoice_id", "int4", false, 1))),
                        ),
                    ),
                )
            val model =
                state.copy(
                    schemasByProfileId = mapOf(stage.id to schema("orders"), live.id to schema("invoices")),
                    loads = mapOf(stage.id to SchemaLoad("12:00", false), live.id to SchemaLoad("12:01", true)),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseToolWindow(
                        model,
                        { calls.add(it) },
                        {},
                        Modifier.requiredSize(330.dp, 620.dp).testTag("tree"),
                    )
                }
            }
            onNodeWithContentDescription("Browse all connections").performClick()
            waitUntil(timeoutMillis = 5000) { onNodeWithContentDescription("Expand Billing").isAvailable() }
            onNodeWithContentDescription("Expand Billing").performClick()
            onNodeWithContentDescription("Expand Orders").performClick()
            onNodeWithText("invoices").assertIsDisplayed()
            onNodeWithText("orders").assertIsDisplayed()
            val field = onNodeWithContentDescription("Search all connections")
            field.requestFocus()
            onNodeWithTag("tree").saveUiArtifacts("database-all-connections")
            field.performTextReplacement("invoices")
            waitUntil(timeoutMillis = 5000) { onNodeWithContentDescription("Reveal invoices in Billing").isAvailable() }
            onNodeWithText("orders").assertDoesNotExist()
            onNodeWithContentDescription("Clear search").performClick()
            waitUntil(timeoutMillis = 5000) { onNodeWithText("orders").isAvailable() }
            assertTrue(calls.isEmpty())
            onNodeWithContentDescription("Reveal invoices in Billing").performClick()
            assertEquals(listOf<DatabaseIntent>(BrowseConnection(live, filter = "invoices")), calls)
        }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.isAvailable(): Boolean =
        runCatching { fetchSemanticsNode() }.isSuccess
}
