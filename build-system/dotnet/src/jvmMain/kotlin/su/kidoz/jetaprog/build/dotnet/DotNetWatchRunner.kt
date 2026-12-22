package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File

/** A live `dotnet watch` session with streaming output and clean process-tree shutdown. */
public class DotNetWatchSession internal constructor(
    private val process: RunningProcess,
    private val collectorJob: Job?,
) : AutoCloseable {
    /** True while the watch host process is alive. */
    public val isRunning: Boolean get() = process.isAlive

    /** Stop watching and terminate the child application/test processes as well. */
    override fun close() {
        collectorJob?.cancel()
        process.kill()
    }
}

/** Starts `dotnet watch` commands and streams merged output lines. */
public class DotNetWatchRunner(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain,
) {
    /**
     * Start `dotnet watch` for a runnable or test project.
     * The child process tree is terminated on close.
     */
    public suspend fun start(
        entry: String,
        projectPath: String,
        test: Boolean,
        framework: String? = null,
        extraArgs: List<String> = emptyList(),
        scope: CoroutineScope,
        onLine: (String) -> Unit,
    ): Result<DotNetWatchSession> {
        val root = File(entry).canonicalFile.let { if (it.isDirectory) it else it.parentFile ?: File(".") }
        val args =
            buildList {
                add("watch")
                add("--project")
                add(projectPath)
                if (test) add("test") else add("run")
                framework?.let { addAll(listOf("--framework", it)) }
                if (extraArgs.isNotEmpty()) {
                    if (!test) add("--")
                    addAll(extraArgs)
                }
            }
        val config =
            ProcessConfig(
                command = listOf(tools.cli) + args,
                workingDirectory = root.absolutePath,
                environment = tools.environment + mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
                timeoutMillis = 0,
                killDescendants = true,
            )
        val started = processes.start(config)
        val handle = started.getOrElse { return Result.failure(it) }
        val job =
            scope.launch(Dispatchers.IO) {
                handle.output.collect { output ->
                    when (output) {
                        is ProcessOutput.Stdout -> onLine(output.line)
                        is ProcessOutput.Stderr -> onLine(output.line)
                        is ProcessOutput.Exited -> onLine("[dotnet watch exited with code ${output.exitCode}]")
                    }
                }
            }
        return Result.success(DotNetWatchSession(handle, job))
    }

    /** Command line description used in UI labels and tests. */
    public fun watchCommandDescription(
        projectPath: String,
        test: Boolean,
    ): String = "dotnet watch --project $projectPath " + (if (test) "test" else "run")
}
