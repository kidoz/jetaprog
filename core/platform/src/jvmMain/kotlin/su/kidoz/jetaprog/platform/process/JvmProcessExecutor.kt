package su.kidoz.jetaprog.platform.process

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val STREAM_JOIN_TIMEOUT_MILLIS = 1_000L
private const val PROCESS_STOP_TIMEOUT_MILLIS = 1_000L

/**
 * JVM implementation of ProcessExecutor using Java ProcessBuilder.
 */
public class JvmProcessExecutor : ProcessExecutor {
    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> = executeCaptured(config, raw = true)

    override suspend fun execute(
        command: List<String>,
        workingDirectory: String?,
        environment: Map<String, String>,
        timeoutMillis: Long,
    ): Result<ProcessResult> =
        executeCaptured(ProcessConfig(command, workingDirectory, environment, timeoutMillis), raw = false)

    private suspend fun executeCaptured(
        config: ProcessConfig,
        raw: Boolean,
    ): Result<ProcessResult> =
        withContext(Dispatchers.IO) {
            var process: Process? = null
            var capturedOutput: CapturedOutput? = null
            try {
                val processBuilder = ProcessBuilder(config.command.withResolvedExecutable(config.environment))
                config.workingDirectory?.let { processBuilder.directory(File(it)) }
                config.unsetEnvironment.forEach { processBuilder.environment().remove(it) }
                processBuilder.environment().putAll(config.environment)
                processBuilder.redirectErrorStream(config.redirectErrorStream)

                val startedProcess = processBuilder.start()
                process = startedProcess

                val output = CapturedOutput(startedProcess, raw, config.standardInput)
                capturedOutput = output

                val exitCode = awaitProcessExit(startedProcess, config.timeoutMillis)
                if (!output.join()) {
                    throw IOException("Timed out while reading process output streams.")
                }
                output.rethrowFailure()

                Result.success(
                    ProcessResult(
                        exitCode = exitCode,
                        stdout = output.stdout.toString().let { if (raw) it else it.trimEnd() },
                        stderr = output.stderr.toString().let { if (raw) it else it.trimEnd() },
                    ),
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                Result.failure(error)
            } finally {
                process?.let { cleanupProcess(it, config.killDescendants) }
                capturedOutput?.join()
            }
        }

    override suspend fun executeShell(
        command: String,
        workingDirectory: String?,
        environment: Map<String, String>,
        timeoutMillis: Long,
    ): Result<ProcessResult> {
        val shellCommand =
            if (System.getProperty("os.name").lowercase().contains("win")) {
                listOf("cmd", "/c", command)
            } else {
                listOf("sh", "-c", command)
            }
        return execute(shellCommand, workingDirectory, environment, timeoutMillis)
    }

    override suspend fun start(config: ProcessConfig): Result<RunningProcess> =
        withContext(Dispatchers.IO) {
            try {
                val processBuilder = ProcessBuilder(config.command.withResolvedExecutable(config.environment))
                config.workingDirectory?.let { processBuilder.directory(File(it)) }
                config.unsetEnvironment.forEach { processBuilder.environment().remove(it) }
                processBuilder.environment().putAll(config.environment)
                processBuilder.redirectErrorStream(config.redirectErrorStream)

                val process = processBuilder.start()
                Result.success<RunningProcess>(JvmRunningProcess(process, config.killDescendants))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                Result.failure(error)
            }
        }
}

private class CapturedOutput(
    process: Process,
    raw: Boolean,
    input: String?,
) {
    val stdout = StringBuilder()
    val stderr = StringBuilder()

    private val failure = AtomicReference<IOException?>()
    private val stdoutThread = captureThread(process.inputStream, stdout, raw)
    private val stderrThread = captureThread(process.errorStream, stderr, raw)

    private val inputThread =
        input?.let {
            Thread.ofVirtual().unstarted {
                try {
                    process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(it) }
                } catch (error: IOException) {
                    failure.compareAndSet(null, error)
                }
            }
        }

    init {
        stdoutThread.isDaemon = true
        stderrThread.isDaemon = true
        stdoutThread.start()
        stderrThread.start()
        inputThread?.start() ?: process.outputStream.close()
    }

    fun join(): Boolean {
        val stdoutJoined = stdoutThread.joinBounded()
        val stderrJoined = stderrThread.joinBounded()
        return stdoutJoined && stderrJoined && inputThread?.joinBounded() != false
    }

    fun rethrowFailure() {
        failure.get()?.let { throw it }
    }

    private fun captureThread(
        stream: InputStream,
        destination: StringBuilder,
        raw: Boolean,
    ): Thread =
        Thread {
            try {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                    if (raw) {
                        destination.append(reader.readText())
                    } else {
                        reader.lineSequence().forEach { destination.appendLine(it) }
                    }
                }
            } catch (error: IOException) {
                failure.compareAndSet(null, error)
            }
        }
}

private suspend fun awaitProcessExit(
    process: Process,
    timeoutMillis: Long,
): Int {
    val exitCode =
        if (timeoutMillis > 0) {
            withTimeoutOrNull(timeoutMillis) { process.awaitExit() }
        } else {
            process.awaitExit()
        }
    return exitCode ?: throw TimeoutException("Process timed out after ${timeoutMillis}ms")
}

private suspend fun Process.awaitExit(): Int =
    suspendCancellableCoroutine { continuation ->
        onExit().whenComplete { _, failure ->
            if (failure != null) {
                continuation.resumeWithException(failure)
            } else {
                continuation.resume(exitValue())
            }
        }
    }

private const val GRACE_MILLIS = 200L

private fun terminate(
    process: Process,
    killDescendants: Boolean,
) {
    if (!process.isAlive) return
    val children = if (killDescendants) process.descendants().use { it.toList().asReversed() } else emptyList()
    val handles = children + process.toHandle()
    handles.forEach { it.destroy() }
    finishTermination(handles)
}

internal fun finishTermination(handles: List<ProcessHandle>) {
    try {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(GRACE_MILLIS)
        while (handles.any { it.isAlive } && System.nanoTime() < deadline) Thread.sleep(10)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    } finally {
        handles.filter { it.isAlive }.forEach { it.destroyForcibly() }
    }
}

private fun cleanupProcess(
    process: Process,
    killDescendants: Boolean,
) {
    terminate(process, killDescendants)
    closeProcessStreams(process)
    try {
        process.waitFor(PROCESS_STOP_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }
}

private fun closeProcessStreams(process: Process) {
    listOf(process.inputStream, process.errorStream, process.outputStream).forEach { stream ->
        try {
            stream.close()
        } catch (_: IOException) {
            // The process may already have closed the stream.
        }
    }
}

private fun Thread.joinBounded(): Boolean =
    try {
        join(STREAM_JOIN_TIMEOUT_MILLIS)
        !isAlive
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

/**
 * JVM implementation of RunningProcess.
 */
private class JvmRunningProcess(
    private val process: Process,
    private val killDescendants: Boolean,
) : RunningProcess {
    override fun ownsProcess(pid: Int): Boolean =
        process.isAlive && (
            process.pid() == pid.toLong() ||
                process.descendants().use { children ->
                    children.anyMatch { it.pid() == pid.toLong() && it.isAlive }
                }
        )

    private val stdinWriter = OutputStreamWriter(process.outputStream)

    override val inputStream: InputStream
        get() = process.inputStream

    override val outputStream: OutputStream
        get() = process.outputStream

    override suspend fun writeStdin(text: String) {
        withContext(Dispatchers.IO) {
            stdinWriter.write(text)
            stdinWriter.flush()
        }
    }

    override suspend fun closeStdin() {
        withContext(Dispatchers.IO) {
            stdinWriter.close()
        }
    }

    override fun kill() = terminate(process, killDescendants)

    override suspend fun waitFor(): Int =
        try {
            awaitProcessExit(process, timeoutMillis = 0)
        } catch (cancelled: CancellationException) {
            kill()
            throw cancelled
        }

    override val isAlive: Boolean get() = process.isAlive

    override val output: Flow<ProcessOutput> =
        callbackFlow {
            val stdoutThread =
                outputThread(process.inputStream, { ProcessOutput.Stdout(it) }) { trySendBlocking(it).isSuccess }
            val stderrThread =
                outputThread(process.errorStream, { ProcessOutput.Stderr(it) }) { trySendBlocking(it).isSuccess }

            stdoutThread.isDaemon = true
            stderrThread.isDaemon = true
            stdoutThread.start()
            stderrThread.start()

            val waitThread =
                Thread {
                    try {
                        val exitCode = process.waitFor()
                        // Readers may still be delivering buffered lines to a slow consumer.
                        stdoutThread.join()
                        stderrThread.join()
                        trySendBlocking(ProcessOutput.Exited(exitCode))
                        close()
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        close()
                    }
                }
            waitThread.isDaemon = true
            waitThread.start()

            awaitClose {
                // A blocking send can outlive the collector until the channel finishes cancellation.
                waitThread.interrupt()
                stdoutThread.interrupt()
                stderrThread.interrupt()
                kill()
                closeProcessStreams(process)
                stdoutThread.joinBounded()
                stderrThread.joinBounded()
                waitThread.joinBounded()
            }
        }

    private fun outputThread(
        stream: InputStream,
        event: (String) -> ProcessOutput,
        send: (ProcessOutput) -> Boolean,
    ): Thread =
        Thread {
            try {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                    reader.lineSequence().forEach { line ->
                        if (!send(event(line))) return@Thread
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: IOException) {
                // Stream closed while the process was stopping.
            }
        }
}
