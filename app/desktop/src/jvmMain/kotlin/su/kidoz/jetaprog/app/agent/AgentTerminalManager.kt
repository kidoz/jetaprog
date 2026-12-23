package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.acp.protocol.EnvVariable
import su.kidoz.jetaprog.acp.protocol.TerminalExitStatus
import su.kidoz.jetaprog.acp.protocol.TerminalOutputResponse
import su.kidoz.jetaprog.acp.protocol.WaitForTerminalExitResponse
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Default retained output byte cap when the agent does not specify one (256 KiB). */
internal const val DEFAULT_TERMINAL_OUTPUT_BYTE_LIMIT: Int = 256 * 1024

/** Hard upper bound on retained terminal output bytes (4 MiB). */
internal const val MAX_TERMINAL_OUTPUT_BYTE_LIMIT: Int = 4 * 1024 * 1024

/**
 * Point-in-time snapshot of a managed ACP terminal command.
 *
 * @property terminalId Unique terminal identifier returned by `terminal/create`.
 * @property commandLine Human-readable command summary (`command arg1 arg2`).
 * @property output Captured combined stdout/stderr text (tail-truncated if [truncated] is true).
 * @property truncated Whether earlier output bytes were discarded to stay within the byte limit.
 * @property running Whether the process has not yet exited.
 * @property exitCode Process exit code once finished, or null while running or killed by signal.
 * @property signal Terminating signal name when killed, if applicable.
 */
public data class AgentTerminalSnapshot(
    val terminalId: String,
    val commandLine: String,
    val output: String,
    val truncated: Boolean,
    val running: Boolean,
    val exitCode: Int? = null,
    val signal: String? = null,
)

/**
 * Manages agent-requested terminal processes scoped to an ACP session.
 *
 * Callers must validate working directories and execute permissions before invoking [create].
 */
public interface AgentTerminalRunner {
    /** Starts [command] with [args] in [cwd] and invokes [onUpdate] as output or exit status changes. */
    public suspend fun create(
        sessionId: String,
        command: String,
        args: List<String>,
        cwd: String,
        env: List<EnvVariable>,
        outputByteLimit: Int?,
        onUpdate: (AgentTerminalSnapshot) -> Unit = {},
    ): String

    /** Returns the captured output and current exit status of [terminalId] owned by [sessionId]. */
    public fun output(
        sessionId: String,
        terminalId: String,
    ): TerminalOutputResponse?

    /** Suspends until [terminalId] finishes and returns its exit status, or null when unknown. */
    public suspend fun waitForExit(
        sessionId: String,
        terminalId: String,
    ): WaitForTerminalExitResponse?

    /** Terminates a running [terminalId] owned by [sessionId]; returns false when unknown. */
    public fun kill(
        sessionId: String,
        terminalId: String,
    ): Boolean

    /** Terminates if still running and releases resources for [terminalId]; returns false when unknown. */
    public fun release(
        sessionId: String,
        terminalId: String,
    ): Boolean

    /** Returns the latest UI snapshot for [terminalId], regardless of whether it has finished. */
    public fun snapshot(terminalId: String): AgentTerminalSnapshot?

    /** Kills and releases every tracked terminal process. */
    public fun releaseAll()
}

/**
 * JVM [ProcessBuilder]-backed [AgentTerminalRunner] with direct argv execution (no shell
 * interpolation), UTF-8-safe tail truncation, and process-tree cleanup on kill/release.
 */
public class JvmAgentTerminalManager(
    private val scope: CoroutineScope,
    private val nextId: () -> String = { "term-${UUID.randomUUID().toString().take(8)}" },
) : AgentTerminalRunner {
    private val terminals = ConcurrentHashMap<String, ManagedTerminal>()

    override suspend fun create(
        sessionId: String,
        command: String,
        args: List<String>,
        cwd: String,
        env: List<EnvVariable>,
        outputByteLimit: Int?,
        onUpdate: (AgentTerminalSnapshot) -> Unit,
    ): String {
        val byteLimit =
            (outputByteLimit ?: DEFAULT_TERMINAL_OUTPUT_BYTE_LIMIT)
                .coerceIn(1, MAX_TERMINAL_OUTPUT_BYTE_LIMIT)
        val commandLine = formatTerminalCommand(command, args)
        val process =
            withContext(Dispatchers.IO) {
                val builder =
                    ProcessBuilder(listOf(command) + args)
                        .directory(File(cwd))
                        .redirectErrorStream(true)
                val environment = builder.environment()
                env.forEach { variable ->
                    if (variable.name.isNotBlank()) {
                        environment[variable.name] = variable.value
                    }
                }
                builder.start()
            }
        val id = nextId()
        val managed =
            ManagedTerminal(
                id = id,
                sessionId = sessionId,
                commandLine = commandLine,
                process = process,
                byteLimit = byteLimit,
                onUpdate = onUpdate,
            )
        terminals[id] = managed
        onUpdate(managed.snapshot())
        managed.readerJob =
            scope.launch(Dispatchers.IO) {
                pumpTerminal(managed)
            }
        return id
    }

    override fun output(
        sessionId: String,
        terminalId: String,
    ): TerminalOutputResponse? {
        val managed = owned(sessionId, terminalId) ?: return null
        return managed.toOutputResponse()
    }

    override suspend fun waitForExit(
        sessionId: String,
        terminalId: String,
    ): WaitForTerminalExitResponse? {
        val managed = owned(sessionId, terminalId) ?: return null
        val status = managed.exitDeferred.await()
        return WaitForTerminalExitResponse(exitCode = status.exitCode, signal = status.signal)
    }

    override fun kill(
        sessionId: String,
        terminalId: String,
    ): Boolean {
        val managed = owned(sessionId, terminalId) ?: return false
        managed.killProcess()
        return true
    }

    override fun release(
        sessionId: String,
        terminalId: String,
    ): Boolean {
        val managed = owned(sessionId, terminalId) ?: return false
        terminals.remove(terminalId, managed)
        managed.killProcess()
        managed.readerJob?.cancel()
        return true
    }

    override fun snapshot(terminalId: String): AgentTerminalSnapshot? = terminals[terminalId]?.snapshot()

    override fun releaseAll() {
        val all = terminals.values.toList()
        terminals.clear()
        all.forEach { managed ->
            managed.killProcess()
            managed.readerJob?.cancel()
        }
    }

    private fun owned(
        sessionId: String,
        terminalId: String,
    ): ManagedTerminal? = terminals[terminalId]?.takeIf { it.sessionId == sessionId }

    private fun pumpTerminal(managed: ManagedTerminal) {
        val chunk = ByteArray(READ_BUFFER_BYTES)
        var lastUpdate = System.nanoTime() - REFRESH_NANOS
        try {
            managed.process.inputStream.use { stream ->
                while (true) {
                    val read = stream.read(chunk)
                    if (read < 0) break
                    if (read > 0) {
                        managed.appendBytes(chunk, read)
                        val now = System.nanoTime()
                        if (now - lastUpdate >= REFRESH_NANOS) {
                            managed.onUpdate(managed.snapshot())
                            lastUpdate = now
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Stream closes when the process is killed or released; exit wait records final status.
        } finally {
            val status =
                try {
                    val code = managed.process.waitFor()
                    if (managed.wasKilled) {
                        TerminalExitStatus(exitCode = code, signal = "SIGKILL")
                    } else {
                        TerminalExitStatus(exitCode = code, signal = null)
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    TerminalExitStatus(exitCode = null, signal = "SIGKILL")
                }
            managed.markExited(status)
        }
    }

    private companion object {
        const val REFRESH_NANOS = 50_000_000L
        const val READ_BUFFER_BYTES: Int = 4096
    }
}

private class ManagedTerminal(
    val id: String,
    val sessionId: String,
    val commandLine: String,
    val process: Process,
    private val byteLimit: Int,
    val onUpdate: (AgentTerminalSnapshot) -> Unit,
) {
    private val lock = Any()
    private val buffer = ByteArray(byteLimit)
    private var end = 0
    private var size = 0
    private var truncated = false
    private var exitStatus: TerminalExitStatus? = null

    @Volatile
    var wasKilled: Boolean = false
        private set

    var readerJob: Job? = null
    val exitDeferred: CompletableDeferred<TerminalExitStatus> = CompletableDeferred()

    fun appendBytes(
        bytes: ByteArray,
        length: Int,
    ) {
        synchronized(lock) {
            if (size + length > byteLimit) truncated = true
            val count = minOf(length, byteLimit)
            val first = minOf(count, byteLimit - end)
            bytes.copyInto(buffer, end, length - count, length - count + first)
            bytes.copyInto(buffer, 0, length - count + first, length)
            end = (end + count) % byteLimit
            size = minOf(size + count, byteLimit)
        }
    }

    private fun text(): String {
        if (!truncated) return buffer.decodeToString(0, size)
        val bytes = ByteArray(size)
        buffer.copyInto(bytes, 0, end, size)
        buffer.copyInto(bytes, size - end, 0, end)
        return bytes.decodeToString(utf8Start(bytes, 0))
    }

    fun killProcess() {
        if (!process.isAlive) return
        wasKilled = true
        runCatching {
            process.toHandle().descendants().forEach { child ->
                runCatching { child.destroyForcibly() }.onFailure { /* Best effort termination. */ }
            }
        }.onFailure { /* Best effort termination. */ }
        runCatching { process.destroyForcibly() }.onFailure { /* Best effort termination. */ }
    }

    fun markExited(status: TerminalExitStatus) {
        synchronized(lock) {
            if (exitStatus == null) {
                exitStatus = status
            }
        }
        try {
            onUpdate(snapshot())
        } finally {
            exitDeferred.complete(status)
        }
    }

    fun toOutputResponse(): TerminalOutputResponse =
        synchronized(lock) {
            TerminalOutputResponse(
                output = text(),
                truncated = truncated,
                exitStatus = exitStatus,
            )
        }

    fun snapshot(): AgentTerminalSnapshot =
        synchronized(lock) {
            val status = exitStatus
            AgentTerminalSnapshot(
                terminalId = id,
                commandLine = commandLine,
                output = text(),
                truncated = truncated,
                running = status == null,
                exitCode = status?.exitCode,
                signal = status?.signal,
            )
        }
}

/**
 * Retains at most the last [maxBytes] of [bytes], advancing past any leading UTF-8 continuation
 * bytes (`10xxxxxx`) so truncation never splits a multi-byte character.
 */
internal fun trimUtf8Tail(
    bytes: ByteArray,
    maxBytes: Int,
): ByteArray {
    if (maxBytes <= 0) return ByteArray(0)
    if (bytes.size <= maxBytes) return bytes
    return bytes.copyOfRange(utf8Start(bytes, bytes.size - maxBytes), bytes.size)
}

private fun utf8Start(
    bytes: ByteArray,
    offset: Int,
): Int {
    var start = offset
    // UTF-8 continuation bytes match 0b10xxxxxx (0x80..0xBF); skip them to land on a char boundary.
    while (start < bytes.size && (bytes[start].toInt() and UTF8_CONTINUATION_MASK) == UTF8_CONTINUATION_BITS) {
        start++
    }
    return start
}

/** Formats an executable and its arguments into a readable single-line command label. */
internal fun formatTerminalCommand(
    command: String,
    args: List<String>,
): String = (listOf(command) + args).joinToString(" ", transform = ::displayArgument)

private val plainArgument = Regex("[a-zA-Z0-9_./:=+@%-]+")

internal fun displayArgument(value: String): String =
    if (value.matches(plainArgument)) value else JsonPrimitive(value).toString()

private const val UTF8_CONTINUATION_MASK: Int = 0xC0
private const val UTF8_CONTINUATION_BITS: Int = 0x80
