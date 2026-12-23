package su.kidoz.jetaprog.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File

internal enum class TrustDecision { UNKNOWN, RESTRICTED, TRUSTED }

/** Serialize the first project-code decision across all services in this window. */
internal class WorkspaceTrust(
    root: String,
    private val prompt: suspend () -> Boolean,
    private val data: File = projectUserData(root),
) {
    private val file = data.resolve("trust").canonicalFile.takeUnless { it.startsWith(File(root).canonicalFile) }
    private val mutex = Mutex()
    private val decision =
        MutableStateFlow(
            runCatching { TrustDecision.valueOf(file?.readText().orEmpty()) }.getOrDefault(TrustDecision.UNKNOWN),
        )
    val state = decision.asStateFlow()
    val trusted: Boolean get() = state.value == TrustDecision.TRUSTED

    suspend fun allow(reconsider: Boolean = false): Boolean =
        mutex.withLock {
            if (decision.value == TrustDecision.UNKNOWN || (reconsider && !trusted)) {
                val next = if (prompt()) TrustDecision.TRUSTED else TrustDecision.RESTRICTED
                file?.let { JvmFileSystem(privateStorage = true).writeText(it.path, next.name) }
                decision.value = next
            }
            trusted
        }

    suspend fun awaitTrusted() {
        if (!allow()) state.first { it == TrustDecision.TRUSTED }
    }
}

/** All process entry points used by project services share the same trust decision. */
internal class ProjectProcesses(
    private val delegate: ProcessExecutor,
    private val trust: WorkspaceTrust,
) : ProcessExecutor {
    private suspend fun <T> guarded(
        command: List<String>,
        directory: String?,
        run: suspend () -> Result<T>,
    ): Result<T> {
        // Probing an ordinary folder for Git should not trigger a trust dialog.
        val probe =
            command.firstOrNull() == "git" && "--is-inside-work-tree" in command &&
                directory != null && !File(directory, ".git").exists()
        if (!trust.trusted && (probe || !trust.allow())) {
            return Result.failure(IllegalStateException("Project tools are disabled in restricted mode."))
        }
        return run()
    }

    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> =
        guarded(config.command, config.workingDirectory) { delegate.executeRaw(config) }

    override suspend fun execute(
        command: List<String>,
        workingDirectory: String?,
        environment: Map<String, String>,
        timeoutMillis: Long,
    ): Result<ProcessResult> =
        guarded(command, workingDirectory) {
            delegate.execute(command, workingDirectory, environment, timeoutMillis)
        }

    override suspend fun executeShell(
        command: String,
        workingDirectory: String?,
        environment: Map<String, String>,
        timeoutMillis: Long,
    ): Result<ProcessResult> =
        guarded(emptyList(), workingDirectory) {
            delegate.executeShell(command, workingDirectory, environment, timeoutMillis)
        }

    override suspend fun start(config: ProcessConfig): Result<RunningProcess> =
        guarded(config.command, config.workingDirectory) { delegate.start(config) }
}
