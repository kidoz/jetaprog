package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import su.kidoz.jetaprog.settings.model.TerminalProfile
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

@EnabledOnOs(OS.WINDOWS)
class WindowsTerminalTest {
    private val system32 = File(System.getenv("SystemRoot"), "System32")
    private val directory = System.getProperty("user.dir")

    @Test
    fun namedProfilePassesArgumentsAndEnvironmentToCommandPrompt() =
        runBlocking {
            val profile =
                TerminalProfile(
                    id = "test",
                    name = "Test",
                    executable = File(system32, "cmd.exe").absolutePath,
                    arguments = "/d\n/c\necho %JP_TEST_VALUE%",
                    environment = "JP_TEST_VALUE=abc xyz=42",
                )
            val backend = PtyTerminalBackend.start(directory, profile = profile).getOrThrow()
            try {
                val events = withTimeout(15_000) { backend.output.toList() }
                val output = events.filterIsInstance<TerminalBackendOutput.Text>().joinToString("") { it.value }
                assertTrue("abc xyz=42" in output, output)
                assertEquals(TerminalBackendOutput.Exited(0), events.last())
            } finally {
                backend.dispose()
            }
        }

    @Test
    fun cmdFallbackReturnsItsExitCodeWithoutOpeningAnotherShell() =
        runBlocking {
            val cmd = File(system32, "cmd.exe").absolutePath
            val commands = listOf(listOf("missing.exe"), listOf(cmd, "/d", "/c", "exit 7"), listOf("unused.exe"))
            val attempts = mutableListOf<String>()
            val result =
                PtyTerminalBackend.startFirstAvailable(commands) { command ->
                    attempts += command.first()
                    if (command.first() == cmd) {
                        PtyTerminalBackend.start(command, directory)
                    } else {
                        Result.failure(IOException("Unavailable"))
                    }
                }
            val backend = result.getOrThrow()
            try {
                assertEquals("cmd.exe", backend.shellName)
                val events = withTimeout(15_000) { backend.output.toList() }
                assertEquals(TerminalBackendOutput.Exited(7), events.last())
                assertTrue(events.none { it is TerminalBackendOutput.Error })
                assertFalse(backend.isAlive)
                assertEquals(listOf("missing.exe", cmd), attempts)
            } finally {
                backend.dispose()
            }
        }

    @Test
    fun integratedPowerShellReportsItsDirectoryAndKeepsThePromptVisible() =
        runBlocking {
            val powershell = File(system32, "WindowsPowerShell/v1.0/powershell.exe")
            val profile = TerminalProfile("ps", "PowerShell", powershell.path, "-NoLogo\n-NoProfile")
            val backend = PtyTerminalBackend.start(directory, profile = profile).getOrThrow()
            try {
                withTimeout(15_000) {
                    val screen = WindowsScreen(backend, backend.output.produceIn(this))
                    screen.awaitLine("PS $directory>")
                    assertEquals(File(directory), screen.snapshot.directory?.let(::File))
                    assertTrue(screen.snapshot.isCursorVisible)
                    assertEquals("PS $directory> ".length, screen.snapshot.cursorColumn)
                    backend.kill()
                    screen.awaitExitAfterKill()
                }
            } finally {
                backend.dispose()
            }
        }

    @Test
    fun powerShellSupportsUnicodeTrueColorResizeAndHistory() =
        runBlocking {
            val powershell = File(system32, "WindowsPowerShell/v1.0/powershell.exe")
            val setup =
                "Import-Module PSReadLine; Set-PSReadLineOption -HistorySaveStyle SaveNothing; " +
                    "function global:prompt { 'JP> ' }"
            val command = listOf(powershell.absolutePath, "-NoLogo", "-NoProfile", "-NoExit", "-Command", setup)
            val backend = PtyTerminalBackend.start(command, directory).getOrThrow()
            try {
                withTimeout(20_000) {
                    val screen = WindowsScreen(backend, backend.output.produceIn(this))
                    screen.awaitLine("JP>")
                    screen.resize(100, 25)
                    screen.send("[Console]::WindowWidth; [Console]::WindowHeight\r")
                    screen.awaitLine("100")
                    screen.awaitLine("25")
                    screen.send(
                        "Write-Host ([char]27+'[38;2;123;45;67m'+[char]::ConvertFromUtf32(128578)+[char]27+'[0m')\r",
                    )
                    val emoji = screen.awaitLine("🙂")
                    val style = emoji.segments.first().style
                    assertEquals(TerminalColor(123, 45, 67), style.foreground)
                    val history = "echo 'JP_HISTORY_42'"
                    screen.send("$history\r")
                    screen.awaitLine("JP_HISTORY_42")
                    screen.send("\u001b[A")
                    screen.awaitLine("JP> $history", current = true)
                    screen.send("\u001b[B")
                    screen.awaitLine("JP>", current = true)
                    // Right accepts the reverse search match without depending on the localized search prompt.
                    screen.send("\u0012JP_HISTORY_42\u001b[C")
                    screen.awaitLine("JP> $history", current = true)
                    screen.send("\u0003")
                    screen.awaitLine("JP>", current = true)
                    screen.send("exit 9\r")
                    screen.awaitExit(9)
                }
            } finally {
                backend.dispose()
            }
        }
}

private class WindowsScreen(
    private val backend: TerminalBackend,
    private val events: ReceiveChannel<TerminalBackendOutput>,
) {
    private val emulator = TerminalEmulator(120, 30)
    val snapshot: TerminalScreenSnapshot get() = emulator.snapshot()

    fun resize(
        columns: Int,
        rows: Int,
    ) {
        backend.resize(columns, rows)
        emulator.resize(columns, rows)
    }

    suspend fun send(text: String) {
        backend.write(text.encodeToByteArray())
    }

    suspend fun awaitLine(
        text: String,
        current: Boolean = false,
    ): TerminalStyledLine {
        while (true) {
            val snapshot = emulator.snapshot()
            val lines = snapshot.styledLines
            val candidates = if (current) lines.takeLast(1) else lines
            candidates.firstOrNull { it.plainText.trimEnd() == text }?.let { return it }
            readEvent()?.let { fail("PowerShell exited with $it before displaying $text") }
        }
    }

    suspend fun awaitExit(expected: Int) {
        while (true) readEvent()?.let { return assertEquals(expected, it) }
    }

    suspend fun awaitExitAfterKill() {
        while (true) {
            if (readEvent() != null) return
        }
    }

    private suspend fun readEvent(): Int? {
        when (val event = events.receive()) {
            is TerminalBackendOutput.Text -> {
                emulator.accept(event.value)
                emulator.drainResponses().forEach { send(it) }
                return null
            }

            is TerminalBackendOutput.Error -> {
                fail(event.message)
            }

            is TerminalBackendOutput.Exited -> {
                return event.exitCode
            }
        }
    }
}
