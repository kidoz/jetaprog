package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import kotlin.time.TimeSource

private const val CHECK_TIMEOUT_MS = 660000L
private const val OUTPUT_LIMIT = 16384

internal data class MergeCheck(
    val id: String,
    val command: RemoteCommand,
) {
    val label get() = command.label

    fun matches(other: MergeCheck): Boolean =
        id == other.id && label == other.label && command.preview == other.command.preview
}

internal fun checkPresets(directory: String): List<MergeCheck> =
    RemoteBuild.entries.flatMap { tool ->
        val test =
            when (tool) {
                RemoteBuild.NPM -> listOf("npm", "test")
                RemoteBuild.GO -> listOf("go", "test", "./...")
                RemoteBuild.CMAKE -> listOf("ctest", "--test-dir", "build", "--output-on-failure")
                else -> listOf(tool.arguments.first(), "test")
            }
        listOf(
            MergeCheck("build.${tool.name}", RemoteCommand("${tool.label} · build", directory, tool.arguments)),
            MergeCheck("test.${tool.name}", RemoteCommand("${tool.label} · test", directory, test)),
        )
    }

internal fun ProjectWindow.mergeVerifier(): MergeVerifier {
    fun session(target: MergeCheckout) =
        workspaceWindows
            .mapNotNull { it.app.session.value }
            .singleOrNull { it.projectPath == target.copy.path }

    return MergeVerifier(app.processExecutor, { target ->
        val project = session(target) ?: return@MergeVerifier emptyList()
        val remote = target.copy.checkout()
        val configs = project.configurationViewModel.state.value.configurations
        val saved =
            configs.filterNot { it.useAsTemplate }.mapNotNull { config ->
                try {
                    val command = project.executionOrchestrator.remoteCommand(config, project.projectPath, remote)
                    MergeCheck("saved.${config.id.value}", command)
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        saved + checkPresets(remote.folder)
    }) { target ->
        val project = session(target)
        project != null && project.workspaceTrust.allow(reconsider = true) && session(target) === project
    }
}

@Serializable
private data class VerificationRequest(
    val root: String,
    val resolved: String,
    val ref: String,
    val head: String,
    val directory: String,
    val arguments: List<String>,
    val maxBytes: Int,
)

@Serializable
internal data class CheckResult(
    val exitCode: Int? = null,
    val output: String = "",
    val truncated: Boolean = false,
    val error: String? = null,
) {
    val passed get() = exitCode == 0 && error == null
}

internal data class CheckAttempt(
    val label: String,
    val result: CheckResult,
    val elapsedMs: Long,
    val interrupted: Boolean = false,
) {
    val summary: String get() =
        buildList {
            add(label)
            add(
                if (interrupted) {
                    "Interrupted"
                } else if (result.passed) {
                    "Passed"
                } else {
                    "Failed"
                },
            )
            result.exitCode?.let { add("exit $it") }
            add("$elapsedMs ms")
        }.joinToString(" · ")
}

internal data class MergeReceipt(
    val source: MergeCheckout,
    val head: String,
    val attempts: List<CheckAttempt> = emptyList(),
) {
    val failed get() = attempts.lastOrNull()?.result?.passed == false
    val passed get() = attempts.count { it.result.passed }
}

@Immutable
internal data class Verification(
    val selected: List<MergeCheck> = emptyList(),
    val choices: List<MergeCheck>? = null,
    val receipts: List<MergeReceipt> = emptyList(),
    val running: String? = null,
    val reporting: Boolean = false,
) {
    val failed get() = receipts.lastOrNull()?.failed == true

    fun record(attempt: CheckAttempt): Verification {
        val current = receipts.last()
        return copy(
            receipts = receipts.dropLast(1) + current.copy(attempts = current.attempts + attempt),
            running = null,
        )
    }
}

internal fun GuidedMerge.mergeStatus(
    index: Int,
    receipt: MergeReceipt?,
): String =
    when {
        receipt?.attempts?.lastOrNull()?.interrupted == true -> "Check interrupted"
        receipt?.failed == true -> "Verification failed"
        receipt != null && receipt.attempts.isEmpty() -> "Merged without checks"
        receipt != null -> "Verified"
        index < completed -> "Already included · not verified here"
        index == completed && paused -> "Paused"
        else -> "Pending"
    }

/** Copyable summary excludes command lines and diagnostic output, which can contain private data. */
internal fun GuidedMerge.report(): String =
    buildString {
        val destination = checkNotNull(target)
        appendLine("Integration report · ${destination.branch}")
        appendLine(destination.copy.target.label)
        appendLine("Target commit · ${destination.head}")
        appendLine("$completed of ${sources.size} integrated")
        sources.forEachIndexed { index, source ->
            val receipt = verification.receipts.singleOrNull { it.source == source }
            val status = mergeStatus(index, receipt)
            appendLine("${index + 1}. ${source.branch} · ${source.head} · $status")
            if (receipt != null) {
                appendLine("   Result · ${receipt.head}")
                receipt.attempts.forEach { appendLine("   ${it.summary}") }
            }
        }
    }

internal sealed interface VerificationIntent : GuideIntent {
    data object Configure : VerificationIntent

    data class Toggle(
        val id: String,
    ) : VerificationIntent

    data object Done : VerificationIntent

    data object Report : VerificationIntent

    data object Retry : VerificationIntent

    data object Stop : VerificationIntent
}

internal class MergeVerifier(
    private val processes: ProcessExecutor,
    val choices: (MergeCheckout) -> List<MergeCheck>,
    private val trusted: suspend (MergeCheckout) -> Boolean,
) {
    suspend fun authorize(
        target: MergeCheckout,
        selected: List<MergeCheck>,
    ) {
        if (selected.isEmpty()) return
        check(trusted(target)) { "Open and trust the target project before running checks." }
        val available = choices(target)
        check(selected.all { check -> check.command.agent == null && available.any(check::matches) }) {
            "A selected configuration changed. Review the checks in the target project."
        }
    }

    suspend fun execute(
        target: MergeCheckout,
        check: MergeCheck,
    ): CheckAttempt {
        val started = TimeSource.Monotonic.markNow()
        val request =
            VerificationRequest(
                target.copy.target.folder,
                target.copy.resolved,
                target.ref,
                target.head,
                check.command.directory,
                check.command.arguments,
                MAX_FILE_BYTES,
            )
        val config =
            ProcessConfig(
                command = target.copy.target.verificationCommand(),
                timeoutMillis = CHECK_TIMEOUT_MS,
                standardInput = Json.encodeToString(request),
            )
        val result =
            try {
                val reply = processes.executeRaw(config).getOrThrow()
                check(reply.isSuccess)
                Json.decodeFromString<CheckResult>(reply.stdout).also {
                    require(it.output.length <= OUTPUT_LIMIT && (it.exitCode != null || it.error != null))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CheckResult(error = "Check result unavailable. Inspect the host before retrying.")
            }
        return CheckAttempt(check.label, result, started.elapsedNow().inWholeMilliseconds)
    }
}
