package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.IOException
import java.util.concurrent.TimeoutException

private const val MAX_PLAN_COMMITS = 250
private const val LOCAL_GIT_TIMEOUT_MILLIS = 30_000L
private const val NETWORK_GIT_TIMEOUT_MILLIS = 120_000L

private val NETWORK_GIT_OPERATIONS = setOf("push", "pull")

private val GIT_ENVIRONMENT =
    mapOf(
        "GIT_LITERAL_PATHSPECS" to "1",
        "GIT_TERMINAL_PROMPT" to "0",
        "GIT_SSH_COMMAND" to "ssh -oBatchMode=yes",
        "SSH_ASKPASS_REQUIRE" to "never",
        "GCM_INTERACTIVE" to "never",
    )

// Background status must not rewrite the index and trigger its own watcher.
private val STATUS_ENVIRONMENT = GIT_ENVIRONMENT + ("GIT_OPTIONAL_LOCKS" to "0")

/**
 * Read/write access to a Git working copy: status, diff, staging and commit.
 */
public interface GitService : VcsReview {
    /** Whether [repositoryPath] is inside a Git working tree. */
    public suspend fun isRepository(): Boolean

    /** Stages [paths] (git add). */
    public suspend fun stage(paths: List<String>): Result<Unit>

    /** Unstages [paths] (git reset HEAD). */
    public suspend fun unstage(paths: List<String>): Result<Unit>

    /**
     * Commits the staged changes with [message]; when [amend], folds them into
     * the previous commit instead of creating a new one.
     */
    public suspend fun commit(
        message: String,
        amend: Boolean = false,
    ): Result<String>

    /** Returns the current HEAD commit's full message. */
    public suspend fun headCommitMessage(): Result<String>

    /** Returns the most recent commits, newest first, up to [limit]. */
    public suspend fun log(limit: Int): Result<List<GitCommit>>

    /** Integrates [target] into [currentBranch], checking the checkout before changing it. */
    public suspend fun integrate(
        operation: GitIntegration,
        currentBranch: String,
        target: GitBranch,
    ): Result<String>

    /** Lists a linear range of commits for editing before starting a rebase. */
    public suspend fun planRebase(
        currentBranch: String,
        target: GitBranch,
    ): Result<RebasePlan>

    /** Revalidates [plan] before handing the reviewed sequence to Git. */
    public suspend fun startRebase(plan: RebasePlan): Result<String>

    /** Resumes a paused operation after staging resolutions, or aborts it. */
    public suspend fun finishIntegration(
        operation: GitIntegration,
        abort: Boolean,
    ): Result<String>

    /** Pushes the current branch to its upstream; returns git's output. */
    public suspend fun push(): Result<String>

    /** Fast-forwards the current branch from its upstream; returns git's output. */
    public suspend fun pull(): Result<String>

    /** Returns the local branches. */
    public suspend fun branches(): Result<List<GitBranch>>

    /** Checks out the branch [name]; returns git's output. */
    public suspend fun checkout(name: String): Result<String>

    /** Creates the branch [name] and checks it out; returns git's output. */
    public suspend fun createBranch(name: String): Result<String>

    /** Resets the confirmed local [target] to HEAD and checks it out, preserving working changes. */
    public suspend fun overwriteBranch(target: GitBranch): Result<String>

    /** Creates and checks out a new local branch tracking [remote], without replacing an existing branch. */
    public suspend fun checkoutTrackingBranch(
        remote: GitBranch,
        localName: String,
    ): Result<String>

    /**
     * Reverts the working tree of [paths] to HEAD: tracked modifications are
     * checked out (also unstaging them) and untracked files are removed.
     */
    public suspend fun discard(paths: List<String>): Result<Unit>

    /** Deletes the local branch [name]; fails if it is not fully merged. */
    public suspend fun deleteBranch(name: String): Result<String>

    /** Renames the branch [oldName] to [newName]; returns git's output. */
    public suspend fun renameBranch(
        oldName: String,
        newName: String,
    ): Result<String>

    /**
     * Returns the per-line changes of [path]'s working tree relative to HEAD,
     * with 0-based line indices into the current file contents.
     */
    public suspend fun lineStatus(path: String): Result<List<GitLineChange>>
}

/**
 * [GitService] backed by the `git` CLI via a [ProcessExecutor].
 */
public class DefaultGitService(
    private val processExecutor: ProcessExecutor,
    internal val repositoryPath: String,
) : GitService {
    override suspend fun isRepository(): Boolean {
        val result = run("rev-parse", "--is-inside-work-tree").getOrNull() ?: return false
        return result.isSuccess && result.stdout.trim() == "true"
    }

    override suspend fun status(): Result<GitRepositoryStatus> =
        runRaw(listOf("status", "--porcelain=v1", "-z", "--branch", "--untracked-files=all")).mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git status failed" })
            GitStatusParser.parse(result.stdout)
        }

    override suspend fun diff(
        path: String,
        staged: Boolean,
    ): Result<String> =
        gitCatching {
            val untracked =
                !staged &&
                    status().getOrThrow().unstaged.any {
                        it.path == path && it.type == GitChangeType.UNTRACKED
                    }
            val args =
                buildList {
                    add("diff")
                    add("--no-color")
                    add("--no-ext-diff")
                    add("--no-textconv")
                    if (untracked) add("--no-index")
                    if (staged) add("--cached")
                    add("--")
                    if (untracked) add("/dev/null")
                    add(path)
                }
            runRaw(args)
                .mapCatching { result ->
                    if (!result.isSuccess && !(untracked && result.exitCode == 1)) {
                        error(result.stderr.ifBlank { "git diff failed" })
                    }
                    result.stdout
                }.getOrThrow()
        }

    override suspend fun stage(paths: List<String>): Result<Unit> = mutate("add", paths)

    override suspend fun unstage(paths: List<String>): Result<Unit> = mutate("reset", paths, "-q", "HEAD")

    override suspend fun commit(
        message: String,
        amend: Boolean,
    ): Result<String> {
        val args =
            if (amend) {
                listOf("commit", "--amend", "-m", message)
            } else {
                listOf("commit", "-m", message)
            }
        return run(args).mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { result.stdout.ifBlank { "git commit failed" } })
            result.stdout
        }
    }

    override suspend fun headCommitMessage(): Result<String> =
        run("log", "-1", "--pretty=%B").mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git log failed" })
            result.stdout.trim()
        }

    override suspend fun log(limit: Int): Result<List<GitCommit>> =
        run("log", "-n", limit.toString(), "--pretty=format:${GitLogParser.PRETTY_FORMAT}").mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git log failed" })
            GitLogParser.parse(result.stdout)
        }

    override suspend fun history(
        limit: Int,
        branch: GitBranch?,
        offset: Int,
    ): Result<List<GitCommit>> {
        val revisions =
            if (branch == null) {
                listOf("--branches", "--remotes", "--tags", "--ignore-missing", "HEAD")
            } else {
                listOf(branch.fullRef)
            }
        val args =
            listOf(
                "log",
                "--no-color",
                "--topo-order",
                "--no-show-signature",
                "--skip=$offset",
                "-n",
                limit.toString(),
                "--pretty=format:${GitLogParser.PRETTY_FORMAT}",
            )
        return gitCatching {
            val result = run(args + revisions + "--").getOrThrow()
            if (!result.isSuccess) error(result.stderr.ifBlank { "git log failed" })
            if (result.stdout.isEmpty()) {
                emptyList()
            } else {
                withContext(Dispatchers.Default) {
                    GitLogParser.parse(result.stdout)
                }
            }
        }
    }

    override suspend fun integrate(
        operation: GitIntegration,
        currentBranch: String,
        target: GitBranch,
    ): Result<String> =
        gitCatching {
            verifyIntegration(currentBranch, target)
            val args =
                when (operation) {
                    GitIntegration.MERGE -> listOf("merge", "--no-edit", "--", target.fullRef)
                    GitIntegration.REBASE -> listOf("rebase", "--", target.fullRef)
                }
            runIntegration(args).getOrThrow()
        }

    private suspend fun verifyIntegration(
        currentBranch: String,
        target: GitBranch,
    ): String {
        val status = status().getOrThrow()
        check(status.branch == currentBranch) { "The checked out branch changed. Refresh and try again." }
        check(target.isRemote || target.name != currentBranch) { "Select a different branch." }
        check(status.changes.all { it.type == GitChangeType.UNTRACKED }) {
            "Commit or stash tracked changes before starting a merge or rebase."
        }
        return verifyBranchTip(target)
    }

    private suspend fun verifyBranchTip(target: GitBranch): String {
        val ref = run("show-ref", "--verify", "--hash", target.fullRef).getOrThrow()
        check(ref.isSuccess && (target.sha == null || ref.stdout.trim() == target.sha)) {
            "The selected branch changed. Refresh and try again."
        }
        return ref.stdout.trim()
    }

    override suspend fun planRebase(
        currentBranch: String,
        target: GitBranch,
    ): Result<RebasePlan> =
        gitCatching {
            val upstream = verifyIntegration(currentBranch, target)
            val head = run("rev-parse", "--verify", "HEAD").getOrThrow()
            check(head.isSuccess) { "Commit changes on the current branch before rebasing." }
            val tip = head.stdout.trim()
            val log =
                run(
                    "log",
                    "--no-color",
                    "--no-show-signature",
                    "--reverse",
                    "--topo-order",
                    "-n",
                    (MAX_PLAN_COMMITS + 1).toString(),
                    "--pretty=format:${GitLogParser.PRETTY_FORMAT}",
                    "$upstream..$tip",
                    "--",
                ).getOrThrow()
            check(log.isSuccess) { log.stderr }
            val commits = GitLogParser.parse(log.stdout)
            check(commits.isNotEmpty()) { "No commits to replay. Use ordinary rebase to fast-forward." }
            check(commits.size <= MAX_PLAN_COMMITS) { "Select a range of up to $MAX_PLAN_COMMITS commits." }
            check(commits.none { it.parents.size > 1 }) { "The interactive plan requires a linear commit range." }
            RebasePlan(currentBranch, tip, target.copy(sha = upstream), commits.map { RebaseStep(it) })
        }

    override suspend fun startRebase(plan: RebasePlan): Result<String> =
        gitCatching {
            val current = planRebase(plan.branch, plan.target).getOrThrow()
            val sequence = plan.sequence(current)
            // The editor script is constant. Only verified hashes and enum verbs enter its data.
            val editor = "sh -c 'printf %s \"\$JETAPROG_SEQUENCE\" > \"\$1\"' editor"
            runIntegration(
                listOf(
                    "rebase",
                    "--interactive",
                    "--no-autosquash",
                    "--no-update-refs",
                    "--no-rebase-merges",
                    "--reapply-cherry-picks",
                    "--no-fork-point",
                    "--",
                    requireNotNull(current.target.sha),
                ),
                mapOf("GIT_SEQUENCE_EDITOR" to editor, "JETAPROG_SEQUENCE" to sequence),
            ).getOrThrow()
        }

    override suspend fun finishIntegration(
        operation: GitIntegration,
        abort: Boolean,
    ): Result<String> = runIntegration(listOf(operation.name.lowercase(), if (abort) "--abort" else "--continue"))

    private suspend fun runIntegration(
        args: List<String>,
        extra: Map<String, String> = emptyMap(),
    ): Result<String> =
        run(args, GIT_ENVIRONMENT + ("GIT_EDITOR" to "true") + extra).mapCatching { result ->
            val output = listOf(result.stdout, result.stderr).filter(String::isNotBlank).joinToString("\n").trim()
            if (!result.isSuccess) error(output.ifBlank { "git ${args.first()} failed" })
            output
        }

    override suspend fun push(): Result<String> =
        run("push").mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { result.stdout.ifBlank { "git push failed" } })
            result.stderr.ifBlank { result.stdout }
        }

    override suspend fun pull(): Result<String> =
        run("pull", "--ff-only").mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { result.stdout.ifBlank { "git pull failed" } })
            result.stdout.ifBlank { result.stderr }
        }

    override suspend fun branches(): Result<List<GitBranch>> =
        run("branch", "--format=%(HEAD)%09%(refname:short)").mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git branch failed" })
            result.stdout
                .lineSequence()
                .filter { it.contains('\t') }
                .map { line ->
                    GitBranch(
                        name = line.substringAfter('\t').trim(),
                        isCurrent = line.substringBefore('\t').trim() == "*",
                    )
                }.filter { it.name.isNotEmpty() }
                .toList()
        }

    override suspend fun checkout(name: String): Result<String> =
        // A stale branch name must never be interpreted as a path to restore.
        run("checkout", name, "--").mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { result.stdout.ifBlank { "git checkout failed" } })
            result.stderr.ifBlank { result.stdout }
        }

    override suspend fun createBranch(name: String): Result<String> =
        run("checkout", "-b", name).mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { result.stdout.ifBlank { "git checkout -b failed" } })
            result.stderr.ifBlank { result.stdout }
        }

    override suspend fun overwriteBranch(target: GitBranch): Result<String> =
        gitCatching {
            require(!target.isRemote && target.kind == VcsRefKind.BRANCH) { "Select a local branch." }
            val current = run("symbolic-ref", "-q", "HEAD").getOrThrow()
            // A detached HEAD has no symbolic ref and exits with status 1.
            check(current.isSuccess || current.exitCode == 1) { current.stderr.ifBlank { "Cannot read HEAD." } }
            check(!target.isCurrent && current.stdout.trim() != target.fullRef) { "Select a different branch." }
            verifyBranchTip(target)
            val result = run("checkout", "-B", target.name, "HEAD", "--").getOrThrow()
            if (!result.isSuccess) error(result.stderr.ifBlank { result.stdout.ifBlank { "git checkout -B failed" } })
            result.stderr.ifBlank { result.stdout }
        }

    override suspend fun checkoutTrackingBranch(
        remote: GitBranch,
        localName: String,
    ): Result<String> =
        gitCatching {
            require(remote.isRemote && remote.kind == VcsRefKind.BRANCH) { "Select a remote branch to track." }
            val result = run("checkout", "--track", "-b", localName, remote.fullRef, "--").getOrThrow()
            if (!result.isSuccess) error(result.stderr.ifBlank { result.stdout.ifBlank { "Git checkout failed" } })
            result.stderr.ifBlank { result.stdout }
        }

    override suspend fun discard(paths: List<String>): Result<Unit> {
        if (paths.isEmpty()) return Result.success(Unit)
        return gitCatching {
            val changes = status().getOrThrow().changes
            val selected = changes.filter { it.path in paths }
            val untracked = selected.filter { it.type == GitChangeType.UNTRACKED }.map { it.path }.distinct()
            val added =
                selected
                    .filter {
                        it.staged && it.type in setOf(GitChangeType.ADDED, GitChangeType.RENAMED, GitChangeType.COPIED)
                    }.map { it.path }
                    .distinct()
            val renameSources = selected.filter { it.type == GitChangeType.RENAMED }.mapNotNull { it.originalPath }
            val tracked = (paths + renameSources).distinct() - untracked.toSet() - added.toSet()
            mutate("checkout", tracked, "HEAD").getOrThrow()
            mutate("rm", added, "--cached", "-f").getOrThrow()
            mutate("clean", untracked + added, "-f", "-d", "-q").getOrThrow()
        }
    }

    override suspend fun deleteBranch(name: String): Result<String> =
        run("branch", "-d", name).mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git branch -d failed" })
            result.stderr.ifBlank { result.stdout }
        }

    override suspend fun renameBranch(
        oldName: String,
        newName: String,
    ): Result<String> =
        run("branch", "-m", oldName, newName).mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git branch -m failed" })
            result.stderr.ifBlank { result.stdout }
        }

    override suspend fun lineStatus(path: String): Result<List<GitLineChange>> =
        run("diff", "--no-ext-diff", "--no-textconv", "--no-color", "-U0", "HEAD", "--", path).mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git diff failed" })
            GitDiffLineParser.parse(result.stdout)
        }

    override suspend fun commitDetails(hash: String): Result<GitCommitDetails> =
        gitCatching {
            val messageResult =
                run(
                    "show",
                    "--no-ext-diff",
                    "--no-textconv",
                    "--no-patch",
                    "--pretty=format:%B",
                    hash,
                ).getOrThrow()
            if (!messageResult.isSuccess) {
                error(messageResult.stderr.ifBlank { "git show failed" })
            }
            val filesResult =
                runRaw(
                    listOf(
                        "diff-tree",
                        "--no-commit-id",
                        "--name-status",
                        "-r",
                        "--diff-merges=first-parent",
                        "--root",
                        "-z",
                        hash,
                    ),
                ).getOrThrow()
            if (!filesResult.isSuccess) {
                error(filesResult.stderr.ifBlank { "git diff-tree failed" })
            }
            GitCommitDetails(
                hash = hash,
                fullMessage = messageResult.stdout.trim(),
                files = parseCommitFiles(filesResult.stdout),
            )
        }

    override suspend fun commitFileDiff(
        hash: String,
        path: String,
    ): Result<String> =
        runRaw(
            listOf(
                "show",
                "--no-color",
                "--no-ext-diff",
                "--no-textconv",
                "--format=",
                "--diff-merges=first-parent",
                hash,
                "--",
                path,
            ),
        ).mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git show failed" })
            result.stdout
        }

    private suspend fun mutate(
        command: String,
        paths: List<String>,
        vararg extraArgs: String,
    ): Result<Unit> {
        if (paths.isEmpty()) return Result.success(Unit)
        val args =
            buildList {
                add(command)
                addAll(extraArgs)
                add("--")
                addAll(paths)
            }
        return run(args).mapCatching { result ->
            if (!result.isSuccess) error(result.stderr.ifBlank { "git $command failed" })
        }
    }

    internal suspend fun runRaw(args: List<String>): Result<ProcessResult> {
        val timeoutMillis = gitTimeout(args)
        return processExecutor
            .executeRaw(
                ProcessConfig(
                    command = gitCommand(args),
                    workingDirectory = repositoryPath,
                    environment = if (args.first() == "status") STATUS_ENVIRONMENT else GIT_ENVIRONMENT,
                    timeoutMillis = timeoutMillis,
                ),
            ).withGitContext(args, timeoutMillis)
    }

    private suspend fun run(vararg args: String) = run(args.asList())

    private suspend fun run(
        args: List<String>,
        environment: Map<String, String> = GIT_ENVIRONMENT,
    ): Result<ProcessResult> {
        val timeoutMillis = gitTimeout(args)
        return processExecutor
            .execute(
                command = gitCommand(args),
                workingDirectory = repositoryPath,
                environment = environment,
                timeoutMillis = timeoutMillis,
            ).withGitContext(args, timeoutMillis)
    }
}

private fun gitCommand(args: List<String>): List<String> {
    val readOnly =
        args.firstOrNull() in
            setOf(
                "status",
                "diff",
                "show",
                "log",
                "rev-parse",
                "show-ref",
                "ls-files",
                "ls-tree",
                "cat-file",
                "blame",
                "diff-tree",
            ) ||
            (args.firstOrNull() == "branch" && args.getOrNull(1)?.startsWith("--format") == true)
    return if (readOnly) listOf("git", "-c", "core.fsmonitor=false") + args else listOf("git") + args
}

private fun gitTimeout(args: List<String>): Long =
    if (args.firstOrNull() in NETWORK_GIT_OPERATIONS) NETWORK_GIT_TIMEOUT_MILLIS else LOCAL_GIT_TIMEOUT_MILLIS

private fun <T> Result<T>.withGitContext(
    args: List<String>,
    timeoutMillis: Long,
): Result<T> {
    val cause = exceptionOrNull() ?: return this
    if (cause is CancellationException) throw cause

    val operation = args.firstOrNull().orEmpty().ifBlank { "command" }
    val message =
        if (cause is TimeoutException) {
            val advice =
                if (operation in NETWORK_GIT_OPERATIONS) {
                    "Check the remote URL, network connection, and credentials."
                } else {
                    "Check that Git is available and the repository is responsive."
                }
            "git $operation timed out after ${timeoutMillis / 1_000} seconds. $advice"
        } else {
            "git $operation could not be executed: ${cause.message ?: cause::class.simpleName}"
        }
    return Result.failure(IOException(message, cause))
}

internal inline fun <T> gitCatching(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        Result.failure(error)
    }

/**
 * Parses NUL-delimited `git diff-tree --name-status -z` output into [GitCommitFile] entries.
 */
internal fun parseCommitFiles(output: String): List<GitCommitFile> {
    val tokens = output.split('\u0000')
    val files = mutableListOf<GitCommitFile>()
    var index = 0
    while (index < tokens.size) {
        val status = tokens[index++].trim()
        if (status.isEmpty()) continue
        val code = status.first()
        when (code) {
            'R', 'C' -> {
                if (index + 1 >= tokens.size) break
                val oldPath = tokens[index++]
                val newPath = tokens[index++]
                val type = if (code == 'R') GitChangeType.RENAMED else GitChangeType.COPIED
                files += GitCommitFile(path = newPath, type = type, originalPath = oldPath)
            }

            else -> {
                if (index >= tokens.size) break
                val path = tokens[index++]
                val type =
                    when (code) {
                        'A' -> GitChangeType.ADDED
                        'M' -> GitChangeType.MODIFIED
                        'D' -> GitChangeType.DELETED
                        'U' -> GitChangeType.CONFLICTED
                        else -> GitChangeType.UNKNOWN
                    }
                files += GitCommitFile(path = path, type = type)
            }
        }
    }
    return files
}
