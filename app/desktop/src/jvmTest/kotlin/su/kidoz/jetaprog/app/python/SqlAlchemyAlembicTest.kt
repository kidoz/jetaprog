package su.kidoz.jetaprog.app.python

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SqlAlchemyUrlTest {
    @Test
    fun parsesPostgresDriversPercentEncodingAndSslMode() {
        val parsed = parseDatabaseUrl("postgresql+psycopg2://user:p%40ss+word@db.example.com:5433/mydb?sslmode=require")
        assertNotNull(parsed)
        assertEquals(DatabaseDialect.POSTGRESQL, parsed.dialect)
        assertEquals("db.example.com", parsed.host)
        assertEquals(5433, parsed.port)
        assertEquals("mydb", parsed.database)
        assertEquals("user", parsed.username)
        assertEquals("p@ss+word", parsed.password)
        assertEquals(DatabaseSslMode.REQUIRE, parsed.sslMode)

        val (profile, credential) = databaseProfileFor(parsed)
        assertEquals("user", profile.username)
        assertEquals("mydb", profile.database)
        assertEquals(
            "DatabaseCredential(***)",
            credential.toString(),
            "Password must never appear in credential toString",
        )

        val shortPg = parseDatabaseUrl("postgres://alice@localhost/app")
        assertNotNull(shortPg)
        assertEquals(5432, shortPg.port)
        assertEquals(null, shortPg.password)

        val starrocks = parseDatabaseUrl("mysql+pymysql://root@sr.local:9030/analytics")
        assertNotNull(starrocks)
        assertEquals(DatabaseDialect.STARROCKS, starrocks.dialect)
        assertEquals(9030, starrocks.port)
        assertEquals("analytics", starrocks.database)

        assertNull(parseDatabaseUrl("sqlite:////tmp/app.db"))
        assertEquals("a+b c@", decodePercentEscapes("a+b%20c%40"))
    }

    @Test
    fun detectsSingleMultipleAndMergedAlembicHeads() {
        val f1 = "rev1.py" to "revision = 'r1'\ndown_revision = None\n"
        val f2 = "rev2.py" to "revision = 'r2'\ndown_revision = 'r1'\n"
        val f3 = "rev3.py" to "revision: str = 'r3'\ndown_revision: Union[str, None] = 'r1'\n"
        val branch = analyzeAlembicRevisions(mapOf(f1, f2, f3))
        assertEquals(3, branch.totalRevisions)
        assertEquals(listOf("r2", "r3"), branch.headIds)
        assertTrue(branch.hasMultipleHeads)
        assertEquals("rev2.py", branch.filesByHead["r2"]?.path)

        val merge = "merge.py" to "revision = 'm1'\ndown_revision = ('r2', 'r3')\n"
        val merged = analyzeAlembicRevisions(mapOf(f1, f2, f3, merge))
        assertEquals(listOf("m1"), merged.headIds)
        assertEquals(false, merged.hasMultipleHeads)
    }
}

class SqlAlchemyAlembicLiveTest {
    @Test
    fun realAlembicInitUpgradeAndHeadAnalysisWorkTogether() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val root = Files.createTempDirectory("jp-alembic-live").toRealPath().toFile()
        try {
            runBlocking {
                val executor = JvmProcessExecutor()
                val init =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(python, "-m", "alembic", "init", "alembic"),
                                workingDirectory = root.path,
                                standardInput = "",
                            ),
                        ).getOrThrow()
                assertEquals(0, init.exitCode, init.stderr)
                val iniFile = File(root, "alembic.ini")
                val dbFile = File(root, "test.db")
                iniFile.writeText(
                    iniFile.readText().replace(
                        Regex("(?m)^sqlalchemy\\.url\\s*=.*"),
                        "sqlalchemy.url = sqlite:///" + dbFile.absolutePath,
                    ),
                )

                File(root, "alembic/versions/0001_create.py").writeText(
                    """
                    from alembic import op
                    import sqlalchemy as sa
                    revision = 'r0001'
                    down_revision = None
                    branch_labels = None
                    depends_on = None
                    def upgrade():
                        op.create_table('widgets', sa.Column('id', sa.Integer, primary_key=True), sa.Column('name', sa.String(40)))
                    def downgrade():
                        op.drop_table('widgets')
                    """.trimIndent(),
                )
                File(root, "alembic/versions/0002_add_flag.py").writeText(
                    """
                    from alembic import op
                    import sqlalchemy as sa
                    revision = 'r0002'
                    down_revision = 'r0001'
                    branch_labels = None
                    depends_on = None
                    def upgrade():
                        op.add_column('widgets', sa.Column('enabled', sa.Boolean(), server_default=sa.text('1')))
                    def downgrade():
                        op.drop_column('widgets', 'enabled')
                    """.trimIndent(),
                )

                val files =
                    File(root, "alembic/versions")
                        .listFiles { f -> f.extension == "py" }
                        .orEmpty()
                        .associate { it.absolutePath to it.readText() }
                val summary = analyzeAlembicRevisions(files)
                assertTrue(
                    summary.totalRevisions >= 2,
                    "Expected our two migrations plus template if any: ${summary.totalRevisions}",
                )
                assertTrue("r0002" in summary.headIds, "r0002 must be a head: ${summary.headIds}")

                val env = pythonToolEnvironment(python, root.path)
                val upgrade =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(python, "-m", "alembic", "upgrade", "head"),
                                workingDirectory = root.path,
                                environment = env,
                                standardInput = "",
                            ),
                        ).getOrThrow()
                assertEquals(0, upgrade.exitCode, upgrade.stdout + "\n" + upgrade.stderr)
                assertTrue(dbFile.isFile)

                val checkScript =
                    File(root, "verify_db.py").apply {
                        writeText(
                            """
                            import sqlite3
                            c = sqlite3.connect(${pyStr(dbFile.absolutePath)})
                            rows = sorted(r[0] for r in c.execute("select name from sqlite_master where type = ?", ("table",)))
                            print("TABLES=" + ",".join(rows))
                            """.trimIndent(),
                        )
                    }
                val verify =
                    executor
                        .executeRaw(ProcessConfig(listOf(python, checkScript.absolutePath), standardInput = ""))
                        .getOrThrow()
                assertEquals(0, verify.exitCode, verify.stderr)
                assertTrue("TABLES=" in verify.stdout && "widgets" in verify.stdout, verify.stdout)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}

private fun pyStr(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

@androidx.compose.ui.test.ExperimentalTestApi
class SqlAlchemyAlembicUiTest {
    @org.junit.jupiter.api.Test
    fun panelDispatchesOpenDatabaseAndUpgradeIntents() =
        androidx.compose.ui.test.v2.runComposeUiTest {
            val dispatched = mutableListOf<PythonDbToolsIntent>()
            val state =
                PythonDbToolsState(
                    databaseUrl = "postgresql://u:p@localhost:5432/db",
                    multipleHeads = true,
                    headIds = listOf("a"),
                )
            setContent {
                su.kidoz.jetaprog.app.ui.theme.JetaProgTheme {
                    PythonDatabaseToolsContent(state, { intent -> dispatched.add(intent) })
                }
            }
            onNodeWithText("Open in Database tool").assertIsDisplayed().performClick()
            onNodeWithText("upgrade head").performClick()
            assertTrue(PythonDbToolsIntent.OpenDatabaseTool in dispatched)
            assertTrue(PythonDbToolsIntent.UpgradeHead in dispatched)
        }
}
