package su.kidoz.jetaprog.app.terminal

import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.CommandResolver
import su.kidoz.jetaprog.platform.process.terminateAttachedProcesses
import su.kidoz.jetaprog.settings.model.TerminalProfile
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

private val logger = KotlinLogging.logger {}

internal interface TerminalProcessHandle {
    val inputStream: InputStream
    val outputStream: OutputStream
    val errorStream: InputStream?
    val isAlive: Boolean

    fun waitFor(): Int

    fun destroyForcibly()

    fun setWinSize(
        columns: Int,
        rows: Int,
    )
}

private class Pty4JProcessHandle(
    private val process: PtyProcess,
) : TerminalProcessHandle {
    override val inputStream: InputStream
        get() = process.inputStream
    override val outputStream: OutputStream
        get() = process.outputStream
    override val errorStream: InputStream?
        get() = process.errorStream
    override val isAlive: Boolean
        get() = process.isAlive

    override fun waitFor(): Int = process.waitFor()

    override fun destroyForcibly() {
        // Pty4J exposes a PID but does not implement Process.toHandle on every backend.
        val shell = runCatching { ProcessHandle.of(process.pid()).orElse(null) }.getOrNull()
        terminateAttachedProcesses(shell) { process.destroyForcibly() }
    }

    override fun setWinSize(
        columns: Int,
        rows: Int,
    ) {
        process.setWinSize(WinSize(columns, rows))
    }
}

/**
 * Pty4J-backed interactive terminal backend.
 */
public class PtyTerminalBackend internal constructor(
    private val process: TerminalProcessHandle,
    override val shellName: String? = null,
    override val shellPid: Long? = null,
) : TerminalBackend {
    private val outputEvents = Channel<TerminalBackendOutput>(Channel.BUFFERED)

    // Each PTY can block in read and waitFor for its entire lifetime. An elastic IO view per
    // session keeps those jobs out of the shared IO quota and leaves room for the serial writer.
    private val terminalIo = Dispatchers.IO.limitedParallelism(3)
    private val backendScope = CoroutineScope(SupervisorJob() + terminalIo)
    private val terminationRequested = AtomicBoolean()
    private val streamsClosed = AtomicBoolean()
    private val disposed = AtomicBoolean()

    override val output: Flow<TerminalBackendOutput> = outputEvents.receiveAsFlow()

    override val isAlive: Boolean
        get() = !terminationRequested.get() && process.isAlive

    init {
        val readJob = backendScope.launch { readOutput() }
        backendScope.launch {
            try {
                val exitCode =
                    try {
                        process.waitFor()
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        readJob.cancel()
                        terminateProcess()
                        outputEvents.send(
                            TerminalBackendOutput.Error(errorMessage("Failed to wait for terminal process", error)),
                        )
                        return@launch
                    }
                readJob.join()
                closeStreams()
                outputEvents.send(TerminalBackendOutput.Exited(exitCode))
            } finally {
                closeStreams()
                outputEvents.close()
            }
        }
    }

    private suspend fun readOutput() {
        try {
            val buffer = CharArray(READ_BUFFER_SIZE)
            InputStreamReader(process.inputStream, Charsets.UTF_8).use { reader ->
                while (currentCoroutineContext().isActive) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        outputEvents.send(TerminalBackendOutput.Text(buffer.concatToString(endIndex = read)))
                    }
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            if (!terminationRequested.get() && !disposed.get()) {
                outputEvents.send(TerminalBackendOutput.Error(errorMessage("Failed to read terminal output", error)))
                terminateProcess()
            }
        }
    }

    override suspend fun write(bytes: ByteArray) {
        if (!isAlive) return
        try {
            withContext(terminalIo) {
                process.outputStream.write(bytes)
                process.outputStream.flush()
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            terminateProcess()
            throw IOException(errorMessage("Failed to write terminal input", error), error)
        }
    }

    override fun resize(
        columns: Int,
        rows: Int,
    ) {
        if (columns <= 0 || rows <= 0 || !isAlive) return
        try {
            process.setWinSize(columns, rows)
        } catch (error: IllegalStateException) {
            // ConPTY may close between the liveness check and the native resize.
            if (isAlive) logger.warn(error) { "Failed to resize terminal" }
        }
    }

    override fun kill() {
        terminateProcess()
    }

    override fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        try {
            terminateProcess()
        } finally {
            backendScope.cancel()
            outputEvents.close()
        }
    }

    private fun terminateProcess() {
        if (!terminationRequested.compareAndSet(false, true)) return
        try {
            if (process.isAlive) process.destroyForcibly()
        } finally {
            closeStreams()
        }
    }

    private fun closeStreams() {
        if (!streamsClosed.compareAndSet(false, true)) return
        closeQuietly(process.inputStream)
        closeQuietly(process.outputStream)
        closeQuietly(process.errorStream)
    }

    private fun closeQuietly(stream: Closeable?) {
        try {
            stream?.close()
        } catch (_: IOException) {
        }
    }

    public companion object {
        /**
         * Start an interactive shell attached to a PTY. [avoidDaemons] applies the terminal's
         * Gradle and Codex defaults only to this launch.
         */
        public fun start(
            workingDirectory: String,
            columns: Int = DEFAULT_COLUMNS,
            rows: Int = DEFAULT_ROWS,
            profile: TerminalProfile = TerminalProfile(),
            useConPty: Boolean = true,
            shellIntegration: Boolean = true,
            avoidDaemons: Boolean = false,
        ): Result<TerminalBackend> {
            val environment = TerminalProcessConfiguration.environment(overrides = profile.environment)
            val arguments = profile.arguments.lines().filter { it.isNotBlank() }
            val executable = profile.executable.trim().removeSurrounding("\"")
            val commands =
                if (executable.isNotEmpty()) {
                    // Never pass a named profile's arguments or queued input to a different shell.
                    listOf(listOf(CommandResolver.resolve(executable, environment)))
                } else {
                    TerminalProcessConfiguration.shellCommands(
                        configuredShell = System.getenv("JETAPROG_TERMINAL_SHELL"),
                        resolve = { CommandResolver.resolve(it, environment) },
                    )
                }
            return startFirstAvailable(commands) { command ->
                val env = environment.toMutableMap()
                val args = command + arguments
                val integrated = if (shellIntegration) integrateShell(args, env) else args
                val launch =
                    try {
                        if (avoidDaemons) avoidTerminalDaemons(integrated, env) else integrated
                    } catch (error: IOException) {
                        return@startFirstAvailable Result.failure(error)
                    }
                start(launch, workingDirectory, columns, rows, env, useConPty)
            }
        }

        internal fun startFirstAvailable(
            commands: List<List<String>>,
            launch: (List<String>) -> Result<TerminalBackend>,
        ): Result<TerminalBackend> {
            for ((command, next) in commands.zipWithNext()) {
                val result = launch(command)
                val error = result.exceptionOrNull() ?: return result
                logger.warn { "Failed to start ${command.first()}: ${error.message}. Trying ${next.first()}" }
            }
            return launch(commands.last())
        }

        internal fun start(
            command: List<String>,
            workingDirectory: String,
            columns: Int = DEFAULT_COLUMNS,
            rows: Int = DEFAULT_ROWS,
            environment: Map<String, String> = TerminalProcessConfiguration.environment(),
            useConPty: Boolean = true,
        ): Result<TerminalBackend> =
            runCatching {
                val windows = TerminalProcessConfiguration.isWindows()
                val builder =
                    PtyProcessBuilder()
                        .setCommand(command.toTypedArray())
                        .setEnvironment(environment)
                        .setDirectory(File(workingDirectory).absolutePath)
                        .setInitialColumns(columns)
                        .setInitialRows(rows)
                val process =
                    try {
                        builder.setUseWinConPty(windows && useConPty).start()
                    } catch (error: IOException) {
                        if (!windows || !useConPty) throw error
                        logger.warn { "ConPTY launch failed for ${command.first()}: ${error.message}. Trying WinPTY" }
                        builder.setUseWinConPty(false).start()
                    }
                val shellName = if (windows) File(command.first()).name else null
                val shellPid =
                    when (shellName?.lowercase()?.removeSuffix(".exe")) {
                        "powershell", "pwsh", "cmd", "bash" -> runCatching { process.pid() }.getOrNull()
                        else -> null
                    }
                PtyTerminalBackend(Pty4JProcessHandle(process), shellName, shellPid)
            }

        private const val DEFAULT_COLUMNS = 120
        private const val DEFAULT_ROWS = 30
        private const val READ_BUFFER_SIZE = 8192
    }
}

private fun errorMessage(
    action: String,
    error: Exception,
): String = "$action: ${error.message ?: error.javaClass.simpleName}"

internal object TerminalProcessConfiguration {
    fun shellCommands(
        osName: String = System.getProperty(OS_NAME_PROPERTY),
        shell: String? = System.getenv(SHELL_ENV),
        comspec: String? = System.getenv(COMSPEC_ENV),
        systemRoot: String? = System.getenv("SystemRoot"),
        resolve: (String) -> String = { CommandResolver.resolve(it) },
        configuredShell: String? = null,
    ): List<List<String>> {
        if (!isWindows(osName)) {
            return listOf(loginShellCommand(shell?.takeIf { it.isNotBlank() } ?: UNIX_DEFAULT_SHELL))
        }

        val system32 = systemRoot?.takeIf { it.isNotBlank() }?.let { "$it\\System32" }
        val cmd = system32?.let { "$it\\$WINDOWS_DEFAULT_SHELL" } ?: WINDOWS_DEFAULT_SHELL
        val processor = comspec?.trim()?.removeSurrounding("\"")?.replace('/', '\\')

        // PSReadLine provides persistent history and Ctrl+R. Keep cmd available if PowerShell cannot start.
        return buildList {
            configuredShell?.trim()?.removeSurrounding("\"")?.takeIf { it.isNotBlank() }?.let {
                add(listOf(if (it.equals(WINDOWS_DEFAULT_SHELL, ignoreCase = true)) cmd else resolve(it)))
            }
            if (!processor.isNullOrBlank() &&
                !processor.equals(WINDOWS_DEFAULT_SHELL, ignoreCase = true) &&
                !processor.equals(cmd, ignoreCase = true)
            ) {
                add(listOf(processor))
            }
            val pwsh = resolve("pwsh.exe")
            if (pwsh != "pwsh.exe") add(listOf(pwsh, "-NoLogo"))
            if (system32 != null) {
                add(listOf("$system32\\WindowsPowerShell\\v1.0\\powershell.exe", "-NoLogo"))
            }
            add(listOf(cmd))
        }.distinctBy { it.first().lowercase() }
    }

    fun environment(
        source: Map<String, String> = System.getenv(),
        osName: String = System.getProperty(OS_NAME_PROPERTY),
        overrides: String = "",
    ): Map<String, String> =
        source.toMutableMap().apply {
            val term = this[TERM_ENV]
            if (term.isNullOrBlank() || term == DUMB_TERM) {
                this[TERM_ENV] = DEFAULT_TERM
            }
            if (!isWindows(osName)) this[PATH_ENV] = augmentedPath(this[PATH_ENV])
            // Codex 0.180 checks TERM_PROGRAM for "kitty" even when launched from a regular shell.
            if (isWindows(osName)) keys.removeAll { it.equals(TERM_PROGRAM_ENV, ignoreCase = true) }
            this[TERM_PROGRAM_ENV] = TERM_PROGRAM_VALUE
            this[COLORTERM_ENV] = TRUE_COLOR_VALUE
            for (entry in overrides.lineSequence()) {
                if ('=' !in entry) continue
                val name = entry.substringBefore('=').trim()
                if (name.isEmpty()) continue
                val key = keys.firstOrNull { it.equals(name, ignoreCase = isWindows(osName)) } ?: name
                this[key] = entry.substringAfter('=')
            }
        }

    private fun loginShellCommand(shell: String): List<String> =
        when (File(shell).name) {
            ZSH_SHELL, BASH_SHELL -> listOf(shell, LOGIN_FLAG)
            FISH_SHELL -> listOf(shell, FISH_LOGIN_FLAG)
            else -> listOf(shell)
        }

    private fun augmentedPath(path: String?): String {
        val existingEntries =
            path
                ?.split(File.pathSeparatorChar)
                ?.filter { it.isNotBlank() }
                .orEmpty()
        return (existingEntries + DEVELOPER_PATH_ENTRIES)
            .distinct()
            .joinToString(File.pathSeparator)
    }

    fun isWindows(osName: String = System.getProperty(OS_NAME_PROPERTY)): Boolean =
        osName.startsWith(WINDOWS_OS_PREFIX, ignoreCase = true)

    private const val OS_NAME_PROPERTY = "os.name"
    private const val SHELL_ENV = "SHELL"
    private const val COMSPEC_ENV = "COMSPEC"
    private const val TERM_ENV = "TERM"
    private const val PATH_ENV = "PATH"
    private const val TERM_PROGRAM_ENV = "TERM_PROGRAM"
    private const val COLORTERM_ENV = "COLORTERM"
    private const val DEFAULT_TERM = "xterm-256color"
    private const val DUMB_TERM = "dumb"
    private const val WINDOWS_OS_PREFIX = "win"
    private const val WINDOWS_DEFAULT_SHELL = "cmd.exe"
    private const val UNIX_DEFAULT_SHELL = "/bin/sh"
    private const val ZSH_SHELL = "zsh"
    private const val BASH_SHELL = "bash"
    private const val FISH_SHELL = "fish"
    private const val LOGIN_FLAG = "-l"
    private const val FISH_LOGIN_FLAG = "--login"
    private const val TERM_PROGRAM_VALUE = "JetaProg-kitty-graphics"
    private const val TRUE_COLOR_VALUE = "truecolor"

    private val DEVELOPER_PATH_ENTRIES =
        listOf(
            "/opt/homebrew/bin",
            "/opt/homebrew/sbin",
            "/usr/local/bin",
            "/usr/local/sbin",
            "/usr/bin",
            "/bin",
            "/usr/sbin",
            "/sbin",
        )
}
