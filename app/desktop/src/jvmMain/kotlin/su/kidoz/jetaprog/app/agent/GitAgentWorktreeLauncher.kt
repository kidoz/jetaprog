package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * Creates a linked worktree with `git worktree add` beside the repository, and looks after
 * it once its session ends.
 *
 * The directory is a sibling of the repository (`<name>.worktrees/<id>`), so the main checkout
 * is not modified. A new checkout also receives the ignored files that [WORKTREE_INCLUDE_FILE]
 * names, since a fresh checkout lacks files such as `.env`.
 * [newId] is injectable so tests can pin the path.
 *
 * @param processExecutor Runs Git.
 * @param fileSystem Creates directories and copies files.
 * @param newId Supplies the short id used in the branch and directory name.
 */
public class GitAgentWorktreeLauncher(
    private val processExecutor: ProcessExecutor,
    private val fileSystem: FileSystem,
    private val newId: () -> String = {
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .take(ID_LENGTH)
    },
) : AgentWorktreeLauncher,
    AgentWorktreeCleaner {
    override suspend fun create(projectPath: String): Result<AgentWorktree> {
        val root =
            repositoryRoot(projectPath).getOrElse { error ->
                return Result.failure(error)
            }
        return createAt(projectPath, root, "HEAD", null, null)
    }

    /** Snapshot only local refs and the exact ignored-file list before asking for a name. */
    internal suspend fun prepare(projectPath: String): Result<WorktreePlan> =
        repositoryRoot(projectPath).mapCatching { root ->
            val tree = destination(root).getOrThrow()
            val heads = git(root, "for-each-ref", "--format=%(refname) %(objectname)", "refs/heads/").getOrThrow()
            if (!heads.isSuccess) throw gitFailure(heads, "Could not read local branches.")
            val head = git(root, "rev-parse", "--verify", "HEAD").getOrThrow()
            check(head.isSuccess) { "Commit the first revision before creating a worktree." }
            val bases =
                buildMap {
                    put("HEAD", head.stdout.trim())
                    heads.stdout.lineSequence().filter { it.startsWith("refs/heads/") }.forEach {
                        put(it.substringBefore(' '), it.substringAfter(' '))
                    }
                }
            WorktreePlan(root, tree, bases, includedFiles(root).getOrThrow())
        }

    /** Allocate distinct destinations from one preview. createNamed revalidates the ref before each add. */
    internal suspend fun prepareAlternatives(projectPath: String): Result<List<WorktreePlan>> =
        prepare(projectPath).mapCatching { first ->
            val plans = listOf(first) + List(2) { first.copy(tree = destination(first.root).getOrThrow()) }
            check(plans.distinctBy { it.tree.path }.size == plans.size) { "Duplicate worktree destination. Refresh." }
            plans
        }

    /** Compare Main against the exact run base. Missing paths are distinct from empty files. */
    internal suspend fun mainConflict(
        projectPath: String,
        commit: String,
        relative: String,
        current: String?,
    ): String? {
        val unknown = "Starting text unavailable. Choose a version."
        if (!Regex("[0-9a-f]{40}|[0-9a-f]{64}").matches(commit)) return unknown

        suspend fun raw(vararg args: String): String? {
            val command = listOf("git", "--literal-pathspecs") + args
            val config = ProcessConfig(command, workingDirectory = projectPath, timeoutMillis = 10_000)
            val result = processExecutor.executeRaw(config).getOrNull()
            return result?.takeIf { it.isSuccess }?.stdout
        }
        val listing = raw("ls-tree", "-lz", commit, "--", relative) ?: return unknown
        if (listing.isEmpty()) return if (current == null) null else "Main independently added this file."
        val fields = listing.substringBefore('\t').trim().split(Regex("\\s+"))
        if (fields.size != 4 || fields[1] != "blob") return unknown
        if (current == null) return "Main removed this file."
        if (fields[3].toLongOrNull() != current.toByteArray().size.toLong()) return "Main changed since the run began."
        val original = raw("cat-file", "blob", fields[2]) ?: return unknown
        return if (original == current) null else "Main changed since the run began."
    }

    internal suspend fun lookupIssue(
        plan: WorktreePlan,
        input: String,
    ): Result<GitHubIssue> = processExecutor.lookupIssue(plan.root, input)

    internal suspend fun createNamed(
        projectPath: String,
        plan: WorktreePlan,
        ref: String,
        name: String,
    ): Result<AgentWorktree> {
        val commit = plan.bases[ref] ?: return Result.failure(IllegalArgumentException("Select a local branch."))
        val root = repositoryRoot(projectPath).getOrElse { return Result.failure(it) }
        val current = git(root, "rev-parse", "--verify", ref).getOrElse { return Result.failure(it) }
        plan.issue?.let { issue ->
            val repo = runCatching { processExecutor.originRepository(root) }.getOrElse { return Result.failure(it) }
            if (issueNumber(repo, issue.url) != issue.number) {
                return Result.failure(IllegalStateException("Origin changed. Reload the issue."))
            }
        }
        val files = includedFiles(root).getOrElse { return Result.failure(it) }
        if (root != plan.root || !current.isSuccess || current.stdout.trim() != commit || files != plan.included) {
            return Result.failure(IllegalStateException("Base or included files changed. Refresh the preview."))
        }
        val tree = plan.tree.copy(taskName = name.trim().ifBlank { null })
        return createAt(projectPath, root, commit, tree, files)
    }

    private fun destination(root: String): Result<AgentWorktree> {
        val name = root.substringAfterLast('/')
        if (name.isBlank()) return Result.failure(IllegalStateException(WORKTREE_NOT_GIT_NOTICE))
        val parent = root.substringBeforeLast('/')
        val directory = if (parent.isEmpty()) "/$name.worktrees" else "$parent/$name.worktrees"
        val id = newId().filter { it.isLetterOrDigit() }.take(ID_LENGTH).ifBlank { "session" }
        val path = "$directory/$id"
        if (path.startsWith("$root/")) {
            return Result.failure(IllegalStateException("The worktree must stay outside the main checkout."))
        }
        val branch = CREATED_WORKTREE_BRANCH_PREFIX + id
        return Result.success(AgentWorktree(path, branch))
    }

    private suspend fun createAt(
        projectPath: String,
        root: String,
        base: String,
        preview: AgentWorktree?,
        included: List<String>?,
    ): Result<AgentWorktree> {
        val tree = preview ?: destination(root).getOrElse { return Result.failure(it) }
        val directory = tree.path.substringBeforeLast('/')
        fileSystem.createDirectory(directory).getOrElse { error -> return Result.failure(error) }
        val added =
            git(root, "worktree", "add", "-b", tree.branch, tree.path, base).getOrElse { error ->
                return Result.failure(error)
            }
        if (!added.isSuccess) {
            val message = added.stderr.lineSequence().firstOrNull { it.isNotBlank() } ?: "Could not create a worktree."
            return Result.failure(IllegalStateException(message))
        }
        copyIncludedFiles(root, tree.path, included).getOrElse { error ->
            // Nothing half-made stays behind.
            remove(projectPath, tree)
            return Result.failure(error)
        }
        return Result.success(tree)
    }

    override suspend fun leftovers(
        projectPath: String,
        tree: AgentWorktree,
    ): Result<WorktreeLeftovers> {
        val root =
            repositoryRoot(projectPath).getOrElse { error ->
                return Result.failure(error)
            }
        val status =
            git(tree.path, "status", "--porcelain", "-z", "--untracked-files=all").getOrElse { error ->
                return Result.failure(error)
            }
        if (!status.isSuccess) {
            return Result.failure(gitFailure(status, "Could not read the worktree."))
        }
        val changed =
            runCatching { parseWorkspaceStatus(status.stdout) }.getOrElse { error ->
                return Result.failure(error)
            }
        var files = 0
        for (change in changed) {
            // A directory is a submodule, whose content Git keeps elsewhere.
            val same = sameFile("$root/${change.path}", "${tree.path}/${change.path}")
            if (!change.path.endsWith("/") && !same) files++
        }
        val commits =
            git(root, "rev-list", "--count", "HEAD..${tree.branch}")
                .getOrNull()
                ?.takeIf { it.isSuccess }
                ?.stdout
                ?.trim()
                ?.toIntOrNull()
                ?: 0
        return Result.success(WorktreeLeftovers(files = files, commits = commits))
    }

    override suspend fun list(projectPath: String): Result<List<AgentWorktree>> {
        // Git resolves the containing repository itself, including from a nested project.
        val listing =
            git(projectPath, "worktree", "list", "--porcelain", "-z").getOrElse { error ->
                return Result.failure(error)
            }
        if (!listing.isSuccess) return Result.failure(gitFailure(listing, "Could not list the worktrees."))
        return Result.success(linkedWorktrees(listing.stdout))
    }

    /** Remove only a clean linked checkout after its PR has merged. Both branches stay available. */
    internal suspend fun removeMerged(
        projectPath: String,
        tree: AgentWorktree,
    ) {
        val result = git(projectPath, "worktree", "remove", "--", tree.path).getOrThrow()
        check(result.isSuccess) { "Git kept this worktree. Check its files and lock status." }
    }

    override suspend fun remove(
        projectPath: String,
        tree: AgentWorktree,
    ): Result<Boolean> {
        val root =
            repositoryRoot(projectPath).getOrElse { error ->
                return Result.failure(error)
            }
        // Forced, because files the worktree changed may already sit in the main checkout.
        val removed =
            git(root, "worktree", "remove", "--force", tree.path).getOrElse { error ->
                return Result.failure(error)
            }
        if (!removed.isSuccess) return Result.failure(gitFailure(removed, "Could not remove the worktree."))
        // Git refuses a branch that holds commits nowhere else, which keeps that branch.
        val branch = git(root, "branch", "-d", tree.branch).getOrNull()
        return Result.success(branch?.isSuccess == true)
    }

    /** The absolute, `/`-separated root of the repository that holds [projectPath]. */
    private suspend fun repositoryRoot(projectPath: String): Result<String> {
        val topLevel =
            git(projectPath, "rev-parse", "--show-toplevel").getOrElse { error ->
                return Result.failure(error)
            }
        if (!topLevel.isSuccess || topLevel.stdout.isBlank()) {
            return Result.failure(IllegalStateException(WORKTREE_NOT_GIT_NOTICE))
        }
        return Result.success(topLevel.stdout.trim().replace('\\', '/'))
    }

    private suspend fun includedFiles(root: String): Result<List<String>> {
        val listing = "$root/$WORKTREE_INCLUDE_FILE"
        if (!fileSystem.exists(listing)) return Result.success(emptyList())
        val text =
            fileSystem.readText(listing).getOrElse { error ->
                return Result.failure(IllegalStateException("Could not read $WORKTREE_INCLUDE_FILE.", error))
            }
        val paths =
            text
                .lines()
                .map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("#") }
        if (paths.isEmpty()) return Result.success(emptyList())
        val listed =
            processExecutor
                .execute(
                    command = LIST_IGNORED + paths,
                    workingDirectory = root,
                ).getOrElse { error ->
                    return Result.failure(error)
                }
        if (!listed.isSuccess) return Result.failure(gitFailure(listed, "Could not read $WORKTREE_INCLUDE_FILE."))
        return Result.success(listed.stdout.split('\u0000').filter { it.isNotBlank() })
    }

    private suspend fun copyIncludedFiles(
        root: String,
        worktree: String,
        included: List<String>?,
    ): Result<Unit> {
        val files = included ?: includedFiles(root).getOrElse { return Result.failure(it) }
        val made = mutableSetOf<String>()
        for (relative in files) {
            val target = "$worktree/$relative"
            if (included != null && (fileSystem.exists(target) || !safeDestination(worktree, relative))) {
                return Result.failure(IllegalStateException("Cannot overwrite $relative in the selected base."))
            }
            val parent =
                fileSystem.parent(target) ?: return Result.failure(IllegalStateException("$relative is not a file."))
            if (made.add(parent)) fileSystem.createDirectory(parent).getOrElse { error -> return Result.failure(error) }
            fileSystem.copy("$root/$relative", target).getOrElse { error ->
                return Result.failure(IllegalStateException("Could not copy $relative into the worktree.", error))
            }
        }
        return Result.success(Unit)
    }

    private suspend fun safeDestination(
        worktree: String,
        relative: String,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val root = Path.of(worktree)
            val target = root.resolve(relative).normalize()
            target.startsWith(root) &&
                generateSequence(target) { it.parent }
                    .takeWhile { it != root }
                    .none { Files.isSymbolicLink(it) }
        }

    /** Whether the files at [first] and [second] have the same bytes, or are both missing. */
    private suspend fun sameFile(
        first: String,
        second: String,
    ): Boolean {
        val left = fileSystem.readBytes(first).getOrNull()
        val right = fileSystem.readBytes(second).getOrNull()
        return when {
            left == null -> right == null
            right == null -> false
            else -> left.contentEquals(right)
        }
    }

    private suspend fun git(
        directory: String,
        vararg args: String,
    ) = processExecutor.execute(command = listOf("git") + args, workingDirectory = directory)

    /** The first line of Git's complaint, or [fallback] when it said nothing. */
    private fun gitFailure(
        result: ProcessResult,
        fallback: String,
    ): IllegalStateException {
        val complaint = result.stderr.lineSequence().firstOrNull { it.isNotBlank() }
        return IllegalStateException(complaint ?: fallback)
    }

    private companion object {
        const val ID_LENGTH: Int = 8

        /** Git's listing of the ignored files, ending where the paths to copy are appended. */
        val LIST_IGNORED: List<String> =
            listOf("git", "ls-files", "--others", "--ignored", "--exclude-standard", "-z", "--")
    }
}

private const val RECORD_SEPARATOR: String = "\u0000\u0000"
private const val FIELD_SEPARATOR: Char = '\u0000'
private const val WORKTREE_FIELD: String = "worktree "
private const val BRANCH_FIELD: String = "branch "
private const val BRANCH_PREFIX: String = "refs/heads/"

/**
 * The worktrees JetaProg created, from `git worktree list --porcelain -z`: records are
 * separated by two NULs and their `key value` fields by one. The main checkout, bare and
 * prunable worktrees, and those on a branch of another kind stay out.
 */
internal fun linkedWorktrees(listing: String): List<AgentWorktree> =
    listing
        .split(RECORD_SEPARATOR)
        .asSequence()
        .map { record -> record.split(FIELD_SEPARATOR).filter { field -> field.isNotEmpty() } }
        .filter { fields -> fields.isNotEmpty() }
        .mapNotNull { fields ->
            val path = fields.firstOrNull { it.startsWith(WORKTREE_FIELD) }?.removePrefix(WORKTREE_FIELD)
            val ref = fields.firstOrNull { it.startsWith(BRANCH_FIELD) }?.removePrefix(BRANCH_FIELD)
            val usable = fields.none { it == "bare" || it.startsWith("prunable") }
            val created = ref?.startsWith(BRANCH_PREFIX + CREATED_WORKTREE_BRANCH_PREFIX) == true
            if (path != null && ref != null && usable && created) {
                AgentWorktree(path = path, branch = ref.removePrefix(BRANCH_PREFIX))
            } else {
                null
            }
        }.toList()

internal data class WorktreePlan(
    val root: String,
    val tree: AgentWorktree,
    val bases: Map<String, String>,
    val included: List<String>,
    val issue: GitHubIssue? = null,
    val template: su.kidoz.jetaprog.app.WorkflowTemplate? = null,
)
