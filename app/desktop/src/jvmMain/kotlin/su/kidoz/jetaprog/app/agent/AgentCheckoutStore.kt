package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.nio.file.Path

/** The linked checkouts and selected agent tab for a project. */
@Serializable
public data class AgentCheckoutState(
    /** Legacy single linked checkout; migrated into [worktrees] on load. */
    val worktree: AgentWorktree? = null,
    /** Legacy active flag; migrated into [activeWorktreePath] on load. */
    val worktreeActive: Boolean = false,
    /** Existing linked checkouts; restoring never creates one. */
    val worktrees: List<AgentWorktree> = emptyList(),
    /** Path of the active linked checkout, or null when main is active. */
    val activeWorktreePath: String? = null,
    /** Local labels for kept folders. They never authorize opening a checkout. */
    val keptTaskNames: Map<String, String> = emptyMap(),
) {
    /** All linked worktrees, combining [worktrees] and legacy [worktree] without duplicates. */
    public fun allWorktrees(): List<AgentWorktree> = (worktrees + listOfNotNull(worktree)).distinctBy { it.path }

    /** Resolved active worktree path, honoring legacy [worktreeActive] when [activeWorktreePath] is unset. */
    public fun resolvedActiveWorktreePath(): String? =
        activeWorktreePath ?: if (worktreeActive) worktree?.path else null
}

@Serializable
private data class SavedAgentCheckouts(
    val projectPath: String,
    val state: AgentCheckoutState,
)

/** Persists the tab pair and validates it against Git before another session can use it. */
internal class AgentCheckoutStore(
    private val fileSystem: FileSystem,
    private val processExecutor: ProcessExecutor,
    private val projectPath: String,
) {
    private val directory = "$projectPath/.jetaprog"
    private val path = "$directory/agent-checkouts.json"
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(): Result<AgentCheckoutState?> =
        try {
            if (!fileSystem.exists(path) && !fileSystem.exists("$path.bak")) {
                Result.success(null)
            } else {
                val saved = read(path) ?: read("$path.bak") ?: error("Saved checkout tabs could not be read.")
                check(
                    saved.projectPath == realPath(projectPath),
                ) { "Saved checkout tabs belong to another project location." }
                val candidates = saved.state.allWorktrees()
                if (candidates.isEmpty()) {
                    Result.success(AgentCheckoutState(keptTaskNames = saved.state.keptTaskNames))
                } else {
                    val validated = mutableListOf<AgentWorktree>()
                    var repository: CheckoutRepository? = null
                    var firstError: Exception? = null
                    for (candidate in candidates) {
                        try {
                            check(Path.of(candidate.path).isAbsolute && fileSystem.isDirectory(candidate.path)) {
                                "Saved worktree is missing."
                            }
                            if (repository == null) repository = checkoutRepository()
                            validated += validate(candidate, repository)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            if (firstError == null) firstError = error
                        }
                    }
                    if (validated.isEmpty()) {
                        throw firstError ?: IllegalStateException("Saved worktree is unavailable.")
                    }
                    val activePath =
                        saved.state
                            .resolvedActiveWorktreePath()
                            ?.let { path -> validated.firstOrNull { it.path == path }?.path }
                            ?: if (saved.state.worktreeActive && validated.size == 1) validated.first().path else null
                    Result.success(
                        AgentCheckoutState(
                            worktree = validated.firstOrNull(),
                            worktreeActive = activePath != null && activePath == validated.firstOrNull()?.path,
                            worktrees = validated,
                            activeWorktreePath = activePath,
                            keptTaskNames = saved.state.keptTaskNames,
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(
                IllegalStateException("${error.message ?: "Saved worktree is unavailable."} Main checkout is open."),
            )
        }

    suspend fun save(state: AgentCheckoutState) {
        try {
            val saved = SavedAgentCheckouts(realPath(projectPath), state)
            if (!fileSystem.exists(directory)) fileSystem.createDirectory(directory).getOrThrow()
            read(path)?.let { fileSystem.writeText("$path.bak", json.encodeToString(it)).getOrThrow() }
            fileSystem.writeText(path, json.encodeToString(saved)).getOrThrow()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Tab persistence is best-effort, like the per-checkout conversation stores.
        }
    }

    private suspend fun read(file: String): SavedAgentCheckouts? =
        try {
            json.decodeFromString<SavedAgentCheckouts>(fileSystem.readText(file).getOrThrow())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    /** Shared only by the saved tabs in one load. Each target still proves its own repository membership. */
    private data class CheckoutRepository(
        val root: String,
        val common: String,
        val records: List<String>,
    )

    private suspend fun checkoutRepository(): CheckoutRepository =
        CheckoutRepository(
            root = realPath(git(projectPath, "rev-parse", "--show-toplevel").trimEnd('\r', '\n')),
            common = commonDirectory(projectPath),
            records = git(projectPath, "worktree", "list", "--porcelain", "-z").split("\u0000\u0000"),
        )

    private suspend fun commonDirectory(path: String): String =
        realPath(git(path, "rev-parse", "--path-format=absolute", "--git-common-dir").trimEnd('\r', '\n'))

    private suspend fun validate(
        tree: AgentWorktree,
        repository: CheckoutRepository,
    ): AgentWorktree {
        val target = realPath(tree.path)
        check(target != repository.root) { "Saved worktree points to the main checkout." }
        val entry =
            repository.records.firstOrNull { record ->
                record
                    .split('\u0000')
                    .firstOrNull { it.startsWith("worktree ") }
                    ?.removePrefix("worktree ")
                    ?.let {
                        Path
                            .of(it)
                            .toAbsolutePath()
                            .normalize()
                            .toString()
                    } == target
            } ?: error("Saved path is no longer a linked worktree of this repository.")
        val fields = entry.split('\u0000')
        check(fields.none { it == "bare" || it.startsWith("prunable") }) { "Saved worktree is unavailable." }
        check(repository.common == commonDirectory(target)) { "Saved worktree now belongs to another repository." }
        val branch =
            fields.firstOrNull { it.startsWith("branch ") }?.removePrefix("branch refs/heads/") ?: "detached HEAD"
        return tree.copy(path = target, branch = branch)
    }

    private suspend fun git(
        directory: String,
        vararg args: String,
    ): String {
        val result =
            processExecutor
                .executeRaw(
                    ProcessConfig(
                        command = listOf("git") + args,
                        workingDirectory = directory,
                        timeoutMillis = GIT_TIMEOUT_MS,
                    ),
                ).getOrThrow()
        check(result.isSuccess) { "Git could not validate the saved checkout tabs." }
        return result.stdout
    }

    private suspend fun realPath(value: String): String =
        withContext(Dispatchers.IO) {
            Path.of(value).toRealPath().toString()
        }

    private companion object {
        const val GIT_TIMEOUT_MS = 10_000L
    }
}
