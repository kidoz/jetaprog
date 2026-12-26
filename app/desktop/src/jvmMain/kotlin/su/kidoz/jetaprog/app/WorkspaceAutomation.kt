package su.kidoz.jetaprog.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import su.kidoz.jetaprog.app.viewmodel.AgentSessionViewModel
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import java.io.File
import java.util.UUID

private const val HISTORY_LIMIT = 20
private const val LOG_LIMIT = 16000
private const val LOG_INTERVAL_NS = 200_000_000L
private const val COMMAND_TIMEOUT_MS = 30 * 60 * 1000L

@Serializable
internal data class WorkflowTemplate(
    val name: String = "",
    val instructions: String = "",
    val layout: String? = null,
    val setup: String = "",
    val checks: String = "",
    val automatic: Boolean = false,
    val review: Boolean = true,
) {
    fun draft(issue: String?): String? =
        listOfNotNull(issue, instructions).filter(String::isNotBlank).joinToString("\n\n").ifBlank { null }
}

internal class WorkflowBinding(
    val template: WorkflowTemplate,
    val verify: () -> Unit,
)

@Serializable
internal enum class WorkflowStatus(
    val label: String,
) {
    RUNNING("Running"),
    PASSED("Passed"),
    FAILED("Failed"),
    CANCELLED("Cancelled"),
}

@Serializable
internal data class WorkflowRun(
    val name: String,
    val path: String,
    val setup: Boolean,
    val started: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
    val status: WorkflowStatus = WorkflowStatus.RUNNING,
    @Transient val log: String? = null,
    @Transient val template: WorkflowTemplate? = null,
) {
    val title: String get() = name + if (setup) " · Setup" else " · Checks"
}

/** Only explicit template selections arm a live checkout. Restoring history never starts a process. */
internal class WorkspaceAutomation(
    private val scope: CoroutineScope,
    private val recovery: MutableStateFlow<WorkspaceRecovery>,
    private val processes: ProcessExecutor,
    private val trusted: () -> Boolean,
    private val ownerAt: (String) -> AgentSessionViewModel?,
    private val reportFailure: (String) -> Unit,
) {
    private val jobs = mutableMapOf<String, Job>()
    private val waiting = mutableMapOf<String, WorkflowBinding>()
    private var closed = false
    val running = MutableStateFlow<List<WorkflowRun>>(emptyList())

    @Synchronized
    fun apply(
        owner: AgentSessionViewModel,
        template: WorkflowTemplate,
        newTree: Boolean,
    ) {
        val path = owner.state.value.workspacePath
        if (closed || ownerAt(path) !== owner || path in jobs) return
        owner.workflow.value = null
        if (template.automatic && template.checks.isNotBlank() && trusted()) {
            lateinit var binding: WorkflowBinding
            binding = WorkflowBinding(template) { verify(owner, binding) }
            owner.workflow.value = binding
        }
        if (newTree && template.setup.isNotBlank()) start(path, template, setup = true)
    }

    @Synchronized
    private fun verify(
        owner: AgentSessionViewModel,
        binding: WorkflowBinding,
    ) {
        val path = owner.state.value.workspacePath
        if (owner.workflow.value !== binding || ownerAt(path) !== owner || closed) return
        if (path in jobs) {
            waiting[path] = binding
        } else {
            start(path, binding.template)
        }
    }

    @Synchronized
    fun start(
        path: String,
        template: WorkflowTemplate,
        setup: Boolean = false,
    ): Boolean {
        val owner = ownerAt(path) ?: return false
        val commands = (if (setup) template.setup else template.checks).lines().filter(String::isNotBlank)
        if (closed || path in jobs || commands.isEmpty() || !trusted()) return false
        val run = WorkflowRun(template.name, path, setup, template = template)
        val generation = owner.workflowGeneration
        running.update { listOf(run) + it }
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                val log = StringBuilder()
                var last = 0L

                fun publish(line: String) {
                    log.appendLine(line.takeLast(LOG_LIMIT))
                    if (log.length > LOG_LIMIT) log.delete(0, log.length - LOG_LIMIT)
                    val now = System.nanoTime()
                    if (last == 0L || now - last >= LOG_INTERVAL_NS) {
                        updateLog(run, log.toString())
                        last = now
                    }
                }
                try {
                    for (command in commands) {
                        currentCoroutineContext().ensureActive()
                        check(ownerAt(path) === owner && trusted()) { "Checkout unavailable or restricted." }
                        publish("$ " + command)
                        val exit = withTimeoutOrNull(COMMAND_TIMEOUT_MS) { execute(path, command, ::publish) }
                        check(exit != null) { "Command timed out after 30 minutes." }
                        check(exit == 0) { "Exited with code $exit." }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    publish(error.message ?: "Command failed.")
                    updateLog(run, log.toString(), WorkflowStatus.FAILED)
                } finally {
                    updateLog(run, log.toString())
                }
            }
        jobs[path] = job
        job.invokeOnCompletion { finish(run, owner, generation, it != null) }
        job.start()
        return true
    }

    private fun updateLog(
        run: WorkflowRun,
        output: String,
        status: WorkflowStatus? = null,
    ) {
        running.update { rows ->
            rows.map { if (it.id == run.id) it.copy(log = output, status = status ?: it.status) else it }
        }
    }

    @Synchronized
    private fun finish(
        run: WorkflowRun,
        owner: AgentSessionViewModel,
        generation: Int,
        cancelled: Boolean,
    ) {
        val live = running.value.first { it.id == run.id }
        val status =
            when {
                cancelled -> WorkflowStatus.CANCELLED
                live.status == WorkflowStatus.FAILED -> WorkflowStatus.FAILED
                else -> WorkflowStatus.PASSED
            }
        val result = live.copy(status = status)
        jobs.remove(run.path)
        running.update { rows -> rows.filterNot { it.id == run.id } }
        recovery.update { it.copy(workflowHistory = (listOf(result) + it.workflowHistory).take(HISTORY_LIMIT)) }
        val pending = waiting.remove(run.path)
        if (closed || ownerAt(run.path) !== owner) return
        if (run.setup && status != WorkflowStatus.PASSED) owner.workflow.value = null
        if (cancelled) return
        val summary = "${run.title} · ${status.label}"
        if (status == WorkflowStatus.FAILED) reportFailure("$summary in ${run.path}")
        if (pending != null && pending === owner.workflow.value) {
            verify(owner, pending)
        } else if (!run.setup && run.template?.review == true) {
            owner.showWorkflowReview(generation, summary)
        }
    }

    @Synchronized
    fun cancel(
        path: String,
        runId: String? = null,
    ): Job? {
        if (runId != null && running.value.none { it.id == runId && it.path == path }) return null
        waiting.remove(path)
        return jobs[path]?.also { it.cancel() }
    }

    suspend fun shutdown() {
        val active =
            synchronized(this) {
                closed = true
                jobs.values.toList()
            }
        active.forEach { it.cancel() }
        active.joinAll()
    }

    private suspend fun execute(
        path: String,
        line: String,
        emit: (String) -> Unit,
    ): Int {
        val shell = if (File.separatorChar == '\\') listOf("cmd.exe", "/d", "/c") else listOf("/bin/sh", "-c")
        val config = ProcessConfig(shell + line, workingDirectory = path, redirectErrorStream = true)
        val process = withContext(NonCancellable) { processes.start(config).getOrThrow() }
        try {
            process.closeStdin()
            var exit: Int? = null
            process.output.collect {
                when (it) {
                    is ProcessOutput.Stdout -> emit(it.line)
                    is ProcessOutput.Stderr -> emit(it.line)
                    is ProcessOutput.Exited -> exit = it.exitCode
                }
            }
            return exit ?: process.waitFor()
        } finally {
            if (process.isAlive) process.kill()
        }
    }
}
