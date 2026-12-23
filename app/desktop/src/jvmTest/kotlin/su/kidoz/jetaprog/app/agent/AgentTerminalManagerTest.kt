package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.acp.protocol.EnvVariable
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers managed JVM process execution, UTF-8 tail truncation, session ownership, and teardown. */
class AgentTerminalManagerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager = JvmAgentTerminalManager(scope)
    private val workDir: File = Files.createTempDirectory("agent-terminal-test").toFile()

    @AfterTest
    fun tearDown() {
        manager.releaseAll()
        scope.cancel()
        workDir.deleteRecursively()
    }

    @Test
    fun highVolumeOutputBatchesSnapshotsAndDeliversFinalTail() =
        runBlocking {
            val count =
                java.util.concurrent.atomic
                    .AtomicInteger()
            val (cmd, args) =
                shellCommand(
                    "awk 'BEGIN { for (i=0;i<3276800;i++) print \"abcdefghijklmnop\" }'; printf done",
                )
            val id = manager.create("s1", cmd, args, workDir.path, emptyList(), 128) { count.incrementAndGet() }
            assertEquals(0, manager.waitForExit("s1", id)?.exitCode)
            val snapshot = assertNotNull(manager.snapshot(id))
            assertTrue(snapshot.output.endsWith("done"))
            assertEquals(128, snapshot.output.length)
            assertFalse(snapshot.running)
            assertTrue(count.get() < 100)
        }

    @Test
    fun trimUtf8TailRespectsCharacterBoundaries() {
        val text = "a😀b"
        val bytes = text.toByteArray(Charsets.UTF_8) // [0x61, 0xF0, 0x9F, 0x98, 0x80, 0x62]
        assertEquals("a😀b", trimUtf8Tail(bytes, 10).toString(Charsets.UTF_8))
        assertEquals("😀b", trimUtf8Tail(bytes, 5).toString(Charsets.UTF_8))
        // Cutting inside the 4-byte emoji drops its partial continuation bytes and keeps valid UTF-8.
        assertEquals("b", trimUtf8Tail(bytes, 3).toString(Charsets.UTF_8))
        assertEquals("b", trimUtf8Tail(bytes, 1).toString(Charsets.UTF_8))
        assertEquals("", trimUtf8Tail(bytes, 0).toString(Charsets.UTF_8))
    }

    @Test
    fun commandDisplayPreservesAllArgumentBoundaries() {
        val arguments =
            listOf(listOf("a b"), listOf("a", "b"), listOf("a", ""), listOf("a"), listOf("a\\\"b"), listOf("a\nb"))
        val rendered = arguments.map { formatTerminalCommand("demo", it) }
        assertEquals(arguments.size, rendered.distinct().size)
        assertTrue(rendered.none { '\n' in it })
    }

    @Test
    fun formatTerminalCommandQuotesWhitespaceArguments() {
        assertEquals(
            "git commit -m \"fix parser\"",
            formatTerminalCommand("git", listOf("commit", "-m", "fix parser")),
        )
    }

    @Test
    fun runsCommandCapturesOutputExitCodeAndEnforcesSessionOwnership() =
        runBlocking {
            val updates = mutableListOf<AgentTerminalSnapshot>()
            val (cmd, args) = shellCommand("echo hello && echo err >&2 && echo \$AGENT_TEST_VAR")
            val id =
                manager.create(
                    sessionId = "s1",
                    command = cmd,
                    args = args,
                    cwd = workDir.path,
                    env = listOf(EnvVariable("AGENT_TEST_VAR", "from-env")),
                    outputByteLimit = null,
                    onUpdate = { updates += it },
                )

            // Another session cannot inspect, kill, or release this terminal.
            assertNull(manager.output("other", id))
            assertFalse(manager.kill("other", id))
            assertFalse(manager.release("other", id))

            val exit = assertNotNull(manager.waitForExit("s1", id))
            assertEquals(0, exit.exitCode)
            assertNull(exit.signal)

            val output = assertNotNull(manager.output("s1", id))
            assertTrue(output.output.contains("hello"))
            assertTrue(output.output.contains("err"))
            assertTrue(output.output.contains("from-env"))
            assertFalse(output.truncated)
            assertEquals(0, output.exitStatus?.exitCode)
            assertTrue(updates.any { !it.running && it.exitCode == 0 })

            assertTrue(manager.release("s1", id))
            assertNull(manager.output("s1", id))
            assertNull(manager.snapshot(id))
        }

    @Test
    fun retainsTailWhenOutputExceedsByteLimit() =
        runBlocking {
            val (cmd, args) = shellCommand("printf '0123456789ABCDEF'")
            val id =
                manager.create(
                    sessionId = "s1",
                    command = cmd,
                    args = args,
                    cwd = workDir.path,
                    env = emptyList(),
                    outputByteLimit = 6,
                )

            val exit = assertNotNull(manager.waitForExit("s1", id))
            assertEquals(0, exit.exitCode)

            val output = assertNotNull(manager.output("s1", id))
            assertTrue(output.truncated)
            assertEquals("ABCDEF", output.output)
        }

    @Test
    fun killTerminatesALongRunningCommandAndReportsSignal() =
        runBlocking {
            val (cmd, args) = shellCommand("sleep 30")
            val id =
                manager.create(
                    sessionId = "s1",
                    command = cmd,
                    args = args,
                    cwd = workDir.path,
                    env = emptyList(),
                    outputByteLimit = null,
                )

            assertTrue(manager.kill("s1", id))
            val exit = assertNotNull(manager.waitForExit("s1", id))
            assertEquals("SIGKILL", exit.signal)
            val snapshot = assertNotNull(manager.snapshot(id))
            assertFalse(snapshot.running)
        }

    private fun shellCommand(script: String): Pair<String, List<String>> =
        if (System.getProperty("os.name").lowercase().contains("win")) {
            "cmd.exe" to listOf("/c", script)
        } else {
            "/bin/sh" to listOf("-c", script)
        }
}
