package su.kidoz.jetaprog.platform.process

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeoutException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JvmProcessExecutorTest {
    private val executor = JvmProcessExecutor()
    private val tempDir = Files.createTempDirectory("jetaprog-process-test").toFile()

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun closingAttachedJobsPreservesAChildInItsOwnUnixSession(): Unit =
        runBlocking {
            val python = File("/usr/bin/python3")
            if (!python.canExecute()) return@runBlocking
            val pid = File(tempDir, "detached.pid")
            val script =
                """
                import subprocess
                child = subprocess.Popen(['/bin/sleep', '30'], start_new_session=True)
                with open('detached.pid', 'w') as f:
                    print(child.pid, file=f)
                child.wait()
                """.trimIndent()
            val parent = ProcessBuilder(python.path, "-c", script).directory(tempDir).start()
            try {
                awaitPidFile(pid)
                val child = ProcessHandle.of(pid.readText().trim().toLong()).orElseThrow()
                try {
                    terminateAttachedProcesses(parent.toHandle()) { parent.destroy() }
                    assertTrue(parent.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
                    assertTrue(child.isAlive)
                } finally {
                    child.destroyForcibly()
                }
            } finally {
                if (parent.isAlive) parent.destroyForcibly()
            }
        }

    @Test
    fun stopTimeoutAndCancellationTerminateTheWholeTree() =
        runBlocking {
            for (mode in listOf("stop", "timeout", "cancel")) {
                val child = File(tempDir, "$mode-child")
                val leaf = File(tempDir, "$mode-leaf")
                val script = "sh -c 'sleep 15 & echo \$! > \"\$1\"; wait' sh \"\$2\" & echo \$! > \"\$1\"; wait"
                val config = ProcessConfig(listOf("sh", "-c", script, "sh", child.path, leaf.path))
                try {
                    when (mode) {
                        "stop" -> {
                            val running = executor.start(config).getOrThrow()
                            awaitPidFile(leaf)
                            running.kill()
                        }

                        "timeout" -> {
                            assertIs<TimeoutException>(
                                executor.executeRaw(config.copy(timeoutMillis = 500)).exceptionOrNull(),
                            )
                        }

                        else -> {
                            val running = async { executor.executeRaw(config) }
                            awaitPidFile(leaf)
                            running.cancelAndJoin()
                        }
                    }
                    withTimeout(2_000) {
                        assertProcessExits(child)
                        assertProcessExits(leaf)
                    }
                } finally {
                    listOf(leaf, child).filter { it.isFile }.forEach { pid ->
                        ProcessHandle.of(pid.readText().trim().toLong()).ifPresent { it.destroyForcibly() }
                    }
                }
            }
        }

    @Test
    fun cancellingOutputWhileBackpressuredClosesReadersAndProcess() =
        runBlocking {
            val pid = File(tempDir, "producer.pid")
            val script = "echo \$\$ > \"$1\"; while :; do echo output; done"
            val running = executor.start(ProcessConfig(listOf("sh", "-c", script, "sh", pid.path))).getOrThrow()
            val read = async { running.output.collect { delay(30_000) } }
            awaitPidFile(pid)
            delay(100)
            withTimeout(2_000) {
                read.cancelAndJoin()
                assertProcessExits(pid)
            }
        }

    @Test
    fun slowConsumerReceivesEveryLineBeforeExit() =
        runBlocking {
            val command = listOf("sh", "-c", "i=0; while [ \$i -lt 100000 ]; do echo \$i; i=$((i+1)); done")
            val process = executor.start(ProcessConfig(command = command)).getOrThrow()
            var lines = 0
            var exits = 0
            withTimeout(30_000) {
                process.output.collect { event ->
                    when (event) {
                        is ProcessOutput.Stdout -> {
                            if (lines == 0) delay(150)
                            assertEquals(0, exits)
                            assertEquals(lines++.toString(), event.line)
                        }

                        is ProcessOutput.Stderr -> {
                            error(event.line)
                        }

                        is ProcessOutput.Exited -> {
                            assertEquals(0, event.exitCode)
                            exits++
                        }
                    }
                }
            }
            assertEquals(100_000, lines)
            assertEquals(1, exits)
        }

    @Test
    fun rawExecutionPreservesOutputExactly() =
        runBlocking {
            val result =
                executor
                    .executeRaw(
                        ProcessConfig(
                            command =
                                listOf(
                                    "sh",
                                    "-c",
                                    "printf 'first\\r\\nsecond \\n'; printf 'error\\r\\nlast \\t' >&2",
                                ),
                        ),
                    ).getOrThrow()

            assertEquals(0, result.exitCode)
            assertEquals("first\r\nsecond \n", result.stdout)
            assertEquals("error\r\nlast \t", result.stderr)
        }

    @Test
    fun rawExecutionStreamsInputWhileDrainingBothOutputPipes() =
        runBlocking {
            val text = "π = '世界'  \n".repeat(30000)
            val config =
                ProcessConfig(
                    command = listOf("sh", "-c", "tee /dev/stderr"),
                    standardInput = text,
                    timeoutMillis = 10000,
                )
            val result = executor.executeRaw(config).getOrThrow()
            assertEquals(text, result.stdout)
            assertEquals(text, result.stderr)
        }

    @Test
    fun capturedExecutionClosesStandardInput() =
        runBlocking {
            val result =
                executor
                    .executeRaw(
                        ProcessConfig(
                            command =
                                listOf(
                                    "sh",
                                    "-c",
                                    "if IFS= read -r line; then printf 'unexpected:%s' \"\$line\"; " +
                                        "else printf 'stdin-eof'; fi",
                                ),
                        ),
                    ).getOrThrow()

            assertEquals("stdin-eof", result.stdout)
        }

    @Test
    fun timeoutDestroysProcessAndReturnsFailure() =
        runBlocking {
            val pidFile = File(tempDir, "timeout.pid")
            val result =
                withTimeout(5_000) {
                    executor.executeRaw(
                        ProcessConfig(
                            command = waitingProcessCommand(pidFile),
                            timeoutMillis = 100,
                        ),
                    )
                }

            val error = result.exceptionOrNull()
            assertIs<TimeoutException>(error)
            assertTrue(error.message.orEmpty().contains("100ms"))
            assertProcessExits(pidFile)
        }

    @Test
    fun cancellationDestroysProcessAndPropagatesCancellation() =
        runBlocking {
            val pidFile = File(tempDir, "cancellation.pid")
            val execution =
                async {
                    executor.executeRaw(ProcessConfig(command = waitingProcessCommand(pidFile)))
                }
            awaitPidFile(pidFile)

            withTimeout(5_000) {
                execution.cancelAndJoin()
            }

            assertFailsWith<CancellationException> { execution.await() }
            assertProcessExits(pidFile)
        }

    @Test
    fun runningProcessOutputCompletesAfterExit() =
        runBlocking {
            val process =
                executor
                    .start(ProcessConfig(command = listOf("sh", "-c", "printf 'ready\\n'")))
                    .getOrThrow()

            val output = withTimeout(5_000) { process.output.toList() }

            assertEquals(listOf(ProcessOutput.Stdout("ready"), ProcessOutput.Exited(0)), output)
            assertEquals(0, process.waitFor())
        }

    private fun waitingProcessCommand(pidFile: File): List<String> =
        listOf(
            "sh",
            "-c",
            "printf '%s' \"\$\$\" > \"$1\"; while :; do :; done",
            "sh",
            pidFile.absolutePath,
        )

    private suspend fun awaitPidFile(pidFile: File) {
        withTimeout(5_000) {
            while (!pidFile.isFile || pidFile.length() == 0L) {
                delay(10)
            }
        }
    }

    private suspend fun assertProcessExits(pidFile: File) {
        awaitPidFile(pidFile)
        val processHandle = ProcessHandle.of(pidFile.readText().trim().toLong()).orElse(null)
        withTimeout(5_000) {
            while (processHandle?.isAlive == true) {
                delay(10)
            }
        }
        assertFalse(processHandle?.isAlive == true, "process ${pidFile.readText()} is still running")
    }
}
