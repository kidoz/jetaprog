package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import su.kidoz.jetaprog.platform.process.ProcessResult

/** Attaches to a verified test host. Closing the handle releases only this debug session. */
public fun interface DotNetTestDebugger {
    /** Invoke [stop] when the user stops the session from the debugger. */
    public suspend fun attach(
        processId: Int,
        stop: () -> Unit,
    ): AutoCloseable
}

private const val OUTPUT_LIMIT = 4000
private val hostId = Regex("""Process Id:\s*(\d+),\s*Name:""")

internal suspend fun debugTest(
    processes: ProcessExecutor,
    config: ProcessConfig,
    platform: Boolean,
    debugger: DotNetTestDebugger,
): ProcessResult =
    coroutineScope {
        val command =
            config.copy(
                environment = if (platform) config.environment else config.environment + ("VSTEST_HOST_DEBUG" to "1"),
                killDescendants = true,
            )
        val process = processes.start(command).getOrThrow()
        var session: AutoCloseable? = null
        try {
            // Drain output during attachment as well. A busy build must not drop the test host prompt.
            val output = process.output.buffer(Channel.UNLIMITED).produceIn(this)
            val log = StringBuilder()

            suspend fun next(): ProcessOutput {
                val event = output.receive()
                val line =
                    when (event) {
                        is ProcessOutput.Stdout -> event.line
                        is ProcessOutput.Stderr -> event.line
                        is ProcessOutput.Exited -> return event
                    }
                log.appendLine(line)
                if (log.length > OUTPUT_LIMIT) log.delete(0, log.length - OUTPUT_LIMIT)
                return event
            }
            val pid =
                withTimeoutOrNull(config.timeoutMillis) {
                    var waiting = false
                    var id: Int? = null
                    while (id == null) {
                        when (val event = next()) {
                            is ProcessOutput.Exited -> {
                                error("Test host exited before debugger attachment.\n$log")
                            }

                            is ProcessOutput.Stderr -> {
                                continue
                            }

                            is ProcessOutput.Stdout -> {
                                val line = event.line
                                if (line.contains("Host debugging is enabled") ||
                                    line.contains("Waiting for debugger to attach")
                                ) {
                                    waiting = true
                                }
                                if (waiting) {
                                    id =
                                        hostId
                                            .find(line)
                                            ?.groupValues
                                            ?.get(1)
                                            ?.toIntOrNull()
                                }
                            }
                        }
                    }
                    id
                } ?: error("Timed out waiting for the test host to start.\n$log")
            check(process.ownsProcess(pid)) { "The reported test host does not belong to this test run." }
            session = debugger.attach(pid) { this@coroutineScope.cancel() }
            // A breakpoint can remain paused indefinitely. Only startup has a deadline.
            var event = next()
            while (event !is ProcessOutput.Exited) event = next()
            ProcessResult(event.exitCode, log.toString(), "")
        } finally {
            if (process.isAlive) process.kill()
            session?.close()
        }
    }
