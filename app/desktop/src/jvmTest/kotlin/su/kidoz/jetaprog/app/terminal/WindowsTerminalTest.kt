package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import su.kidoz.jetaprog.settings.model.TerminalOptions
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import su.kidoz.jetaprog.settings.model.TerminalTabTitle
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
    fun powerShellDetectsAProgramWithoutShellIntegrationOrApplicationTitle() =
        runBlocking {
            val powershell = File(system32, "WindowsPowerShell/v1.0/powershell.exe")
            val setup = "Import-Module PSReadLine; Set-PSReadLineOption -HistorySaveStyle SaveNothing"
            val profile = TerminalProfile("ps", "Shell", powershell.path, "-NoProfile\n-NoExit\n-Command\n$setup")
            val options = TerminalOptions(shellIntegration = false, tabTitle = TerminalTabTitle.RUNNING_PROGRAM)
            val model = TerminalViewModel(directory, settings = { TerminalSettings(options = options) })
            try {
                withTimeout(20_000) {
                    model.dispatch(TerminalIntent.CreateTerminal(profile = profile))
                    model.state.first {
                        it.activeTab
                            ?.lines
                            ?.lastOrNull()
                            ?.startsWith("PS ") == true
                    }
                    val command = "cmd.exe /d /c \"powershell -NoProfile -Command Start-Sleep 2\"\r"
                    model.dispatch(TerminalIntent.SendInput(command))
                    model.state.first { it.activeTab?.displayName == "Command Prompt" }
                    val restored = model.state.first { it.activeTab?.displayName == "Shell 1" }
                    assertTrue(restored.activeTab?.isRunning == true)
                }
            } finally {
                withContext(Dispatchers.Main) { model.dispose() }
            }
        }

    @Test
    fun commandPromptShowsChildAndTaskThenRestoresFolder() =
        runBlocking {
            val cmd = TerminalProfile("cmd", "Command Prompt", File(system32, "cmd.exe").path)
            val model = TerminalViewModel(directory)
            try {
                withTimeout(20_000) {
                    model.dispatch(TerminalIntent.CreateTerminal(profile = cmd))
                    val idle = model.state.first { it.activeTab?.reportedDirectory != null }.activeTab!!
                    val command =
                        "powershell.exe -NoProfile -Command \"\$Host.UI.RawUI.WindowTitle='Fix tests'; Start-Sleep 3\"\r"
                    model.dispatch(TerminalIntent.SendInput(command))
                    val running =
                        model.state.first {
                            it.activeTab?.runningProgram != null && it.activeTab?.terminalTitle == "Fix tests"
                        }
                    assertEquals("PowerShell · Fix tests", running.activeTab?.displayName)
                    model.state.first { it.activeTab?.displayName == idle.displayName }
                    assertTrue(
                        model.state.value.activeTab
                            ?.isRunning == true,
                    )
                }
            } finally {
                withContext(Dispatchers.Main) { model.dispose() }
            }
        }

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
                    assertTrue(screen.promptRevision > 0)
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
    val promptRevision: Long get() = emulator.promptRevision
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
