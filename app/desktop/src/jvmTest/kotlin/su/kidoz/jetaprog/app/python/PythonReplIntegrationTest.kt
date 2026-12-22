package su.kidoz.jetaprog.app.python

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PythonReplIntegrationTest {
    @Test
    fun replMaintainsNamespaceCapturesStdoutStderrLoadsEnvAndSurvivesExit() =
        runBlocking {
            val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
            assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")

            val root = Files.createTempDirectory("jp-repl-live").toRealPath().toFile()
            File(root, ".env").writeText("JP_REPL_VAR=from_dotenv\n")
            val session = PythonReplSession()
            val replies = CopyOnWriteArrayList<PythonReplEvent.Reply>()
            val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                session.start(python, root.path)
                collectorScope.launch {
                    session.events.collect { if (it is PythonReplEvent.Reply) replies.add(it) }
                }
                delay(200)
                assertTrue(session.isRunning)

                session.execute("e1", "value = 40")
                session.execute("e2", "import os\nprint(value + 2)\n")
                session.execute("e3", "import sys; sys.stderr.write('warn-line\\n')\n")
                session.execute("e4", "value * 2")
                session.execute("e5", "os.environ.get('JP_REPL_VAR')")
                session.execute("e6", "input('give value: ')")
                session.execute("e7", "exit()")
                session.execute("e8", "'after-exit'")

                withTimeout(20_000) {
                    while (replies.map { it.entryId }.toSet().size < 8) {
                        delay(50)
                    }
                }

                assertEquals("42\n", replies.first { it.entryId == "e2" }.stdout)
                assertEquals("80\n", replies.first { it.entryId == "e4" }.stdout)
                assertEquals("'from_dotenv'\n", replies.first { it.entryId == "e5" }.stdout)
                assertTrue("warn-line" in replies.first { it.entryId == "e3" }.stderr)
                assertTrue("input() is not supported" in replies.first { it.entryId == "e6" }.stderr)
                assertEquals("'after-exit'\n", replies.first { it.entryId == "e8" }.stdout)
                assertTrue(session.isRunning, "REPL must still be running after input() error and exit()")

                session.stop()
                assertTrue(!session.isRunning)
            } finally {
                session.close()
                collectorScope.cancel()
                root.deleteRecursively()
            }
        }
}

@OptIn(ExperimentalTestApi::class)
class PythonConsoleUiTest {
    @Test
    fun darkAndLightRenderEntriesAndDispatchRun() =
        runComposeUiTest {
            val dispatched = mutableListOf<PythonConsoleIntent>()
            val state =
                PythonConsoleState(
                    root = "/tmp",
                    entries = listOf(PythonConsoleEntry("1", "1 + 1", stdout = "2\n", pending = false)),
                    input = "value",
                    interpreterRunning = true,
                )
            setContent {
                JetaProgTheme {
                    PythonConsoleContent(state, { intent -> dispatched.add(intent) })
                }
            }
            onNodeWithText(">>> 1 + 1").assertIsDisplayed()
            onNodeWithText("2\n", substring = true).assertIsDisplayed()
            onNodeWithText("Run").performClick()
            assertTrue(PythonConsoleIntent.RunInput in dispatched)
        }
}
