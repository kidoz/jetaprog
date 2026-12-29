package su.kidoz.jetaprog.app.ui.database

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.database.ConnectionTestState
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseSslMode
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DatabaseConnectionDialogUiTest {
    @Test
    fun starRocksCanOverrideACachedPasswordForTestAndSave() =
        runComposeUiTest {
            val initial = DatabaseConnectionProfile.create(DatabaseDialect.STARROCKS).copy(username = "root")
            var testEmpty = false
            var saveEmpty = false
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseConnectionDialog(
                        initialProfile = initial,
                        isNew = false,
                        hasStoredCredential = true,
                        testState = ConnectionTestState.Idle,
                        onTestConnection = { _, credential, empty -> testEmpty = credential == null && empty },
                        onClearTestState = {},
                        onSave = { _, credential, clear -> saveEmpty = credential == null && clear },
                        onDismiss = {},
                    )
                }
            }
            onNodeWithText("Use empty password").performClick()
            onNodeWithText("Test connection").performClick()
            onNodeWithText("Save").performClick()
            runOnIdle {
                assertEquals(true, testEmpty)
                assertEquals(true, saveEmpty)
            }
        }

    @Test
    fun newSqlEnginesUseSecureDefaults() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val initial = DatabaseConnectionProfile.create()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        DatabaseConnectionDialog(
                            initialProfile = initial,
                            isNew = true,
                            hasStoredCredential = false,
                            testState = ConnectionTestState.Idle,
                            onTestConnection = { _, _, _ -> },
                            onClearTestState = {},
                            onSave = { _, _, _ -> },
                            onDismiss = {},
                        )
                    }
                }
                var previous = "PostgreSQL"
                for (dialect in listOf(DatabaseDialect.SQLSERVER, DatabaseDialect.ORACLE, DatabaseDialect.CLICKHOUSE)) {
                    onNodeWithContentDescription("Database engine, $previous, collapsed").performClick()
                    onNodeWithText(dialect.displayName).performClick()
                    onNodeWithContentDescription("Port").assertTextContains(dialect.defaultPort.toString())
                    if (dialect == DatabaseDialect.ORACLE) {
                        onNodeWithContentDescription("Service name").assertTextContains("FREEPDB1")
                    }
                    onNode(isRoot() and hasAnyDescendant(hasText("New database connection")))
                        .saveUiArtifacts("database-${dialect.name}-$dark")
                    previous = dialect.displayName
                }
            }
        }
    }

    @Test
    fun nativeProfilesShowTheirOwnFieldsAndDefaults() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                var tested: DatabaseConnectionProfile? = null
                val initial = DatabaseConnectionProfile.create()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        DatabaseConnectionDialog(
                            initialProfile = initial,
                            isNew = true,
                            hasStoredCredential = false,
                            testState = ConnectionTestState.Idle,
                            onTestConnection = { profile, _, _ -> tested = profile },
                            onClearTestState = {},
                            onSave = { _, _, _ -> },
                            onDismiss = {},
                        )
                    }
                }
                onNodeWithContentDescription("Database engine, PostgreSQL, collapsed").performClick()
                onNodeWithText("MongoDB").performClick()
                onNodeWithContentDescription("Port").assertTextContains("27017")
                onNodeWithContentDescription("Authentication database").assertTextContains("admin")
                onNode(isRoot() and hasAnyDescendant(hasText("New database connection")))
                    .saveUiArtifacts("database-mongo-${if (dark) "dark" else "light"}")
                onNodeWithText("Test connection").performClick()
                runOnIdle { assertEquals(DatabaseDialect.MONGODB, tested?.dialect) }
                onNodeWithContentDescription("Database engine, MongoDB, collapsed").performClick()
                onNodeWithText("Redis").performClick()
                onNodeWithContentDescription("Port").assertTextContains("6379")
                onNodeWithContentDescription("Database index").assertTextContains("0")
                onNodeWithContentDescription("Authentication database").assertDoesNotExist()
                onNodeWithText("Test connection").performClick()
                runOnIdle {
                    assertEquals(DatabaseDialect.REDIS, tested?.dialect)
                    assertEquals(true, tested?.readOnly)
                }
                onNode(isRoot() and hasAnyDescendant(hasText("New database connection")))
                    .saveUiArtifacts("database-redis-${if (dark) "dark" else "light"}")
            }
        }
    }

    @Test
    fun engineMenuChangesDefaultsAndPreservesCustomFields() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val initial = DatabaseConnectionProfile.create().copy(username = "analyst")
                var tested: DatabaseConnectionProfile? = null
                var saved: DatabaseConnectionProfile? = null
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        DatabaseConnectionDialog(
                            initialProfile = initial,
                            isNew = true,
                            hasStoredCredential = false,
                            testState = ConnectionTestState.Idle,
                            onTestConnection = { profile, _, _ -> tested = profile },
                            onClearTestState = {},
                            onSave = { profile, _, _ -> saved = profile },
                            onDismiss = {},
                        )
                    }
                }
                onNode(isRoot() and hasAnyDescendant(hasText("New database connection")))
                    .saveUiArtifacts("database-connection-${if (dark) "dark" else "light"}")
                onNodeWithContentDescription("Database engine, PostgreSQL, collapsed").performClick()
                onNodeWithText("StarRocks").performClick()
                onNodeWithContentDescription("FE Port").assertTextContains("9030")
                onNodeWithContentDescription("Catalog").assertIsDisplayed()
                onNodeWithText("Test connection").performClick()
                runOnIdle {
                    assertEquals(DatabaseDialect.STARROCKS, tested?.dialect)
                    assertEquals("StarRocks", tested?.name)
                    assertEquals(DatabaseSslMode.DISABLE, tested?.sslMode)
                }

                onNodeWithContentDescription("Connection name").performTextReplacement("Warehouse")
                onNodeWithContentDescription("FE Port").performTextReplacement("19030")
                onNodeWithContentDescription("Database engine, StarRocks, collapsed").performClick()
                onNodeWithText("PostgreSQL").performClick()
                onNodeWithContentDescription("Catalog").assertDoesNotExist()
                onNodeWithText("Save").performClick()
                runOnIdle {
                    assertEquals(initial.copy(name = "Warehouse", port = 19030), saved)
                }
            }
        }
    }
}
