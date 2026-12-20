package su.kidoz.jetaprog.vcs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryIteratorException

/**
 * The locally readable state of a Git repository, parsed straight from the
 * `.git` directory without invoking the `git` CLI.
 *
 * Mirrors IntelliJ's `GitRepoInfo`/`GitRepositoryReader` split: reading these
 * files is cheap enough to do on every repository refresh, while `git status`
 * remains the only source for working-copy changes and ahead/behind counts.
 *
 * @property currentBranch Short name of the checked-out branch, or null when
 *   detached / unknown.
 * @property isDetached Whether HEAD points at a commit instead of a branch.
 * @property headSha Commit sha HEAD resolves to, when readable.
 * @property branches All local branches with the checked-out one flagged.
 */
public data class GitLocalInfo(
    val currentBranch: String?,
    val isDetached: Boolean,
    val headSha: String?,
    val branches: List<GitBranch>,
    /** Remote-tracking refs, excluding symbolic aliases. */
    val remoteBranches: List<GitBranch> = emptyList(),
    /** Merge or rebase paused in this worktree. */
    val integration: GitIntegration? = null,
)

/**
 * Reads repository state by parsing the `.git` directory: `HEAD` for the
 * checked-out ref (or detached sha), loose refs under `refs/heads` plus
 * `packed-refs` (loose entries win) for the branch list. Linked worktrees
 * resolve those refs through their `commondir` file.
 *
 * Falls back to `git` CLI behaviour is intentionally left to callers; when
 * [read] returns null (no repository or unreadable layout) callers should use
 * their command-based path.
 */
public class GitRepoInfoReader(
    private val repositoryPath: String,
) {
    /**
     * Reads the current repository info, or null when the path is not a
     * recognizable Git repository.
     */
    public fun read(): GitLocalInfo? {
        val gitDir = resolveGitDir() ?: return null
        val head = gitDir.resolve("HEAD")
        if (!head.isFile) return null
        val headLine = head.readText().trim()
        if (headLine.isEmpty()) return null
        val commonGitDir = resolveCommonGitDir(gitDir)

        val refs = readBranchShas(commonGitDir)
        val refName = headLine.takeIf { it.startsWith("ref: ") }?.removePrefix("ref: ")?.trim()
        val branchName = refName?.removePrefix("refs/heads/")
        val integration =
            when {
                gitDir.resolve("rebase-merge").isDirectory || gitDir.resolve("rebase-apply/rebasing").exists() -> {
                    GitIntegration.REBASE
                }

                gitDir.resolve("MERGE_HEAD").isFile -> {
                    GitIntegration.MERGE
                }

                else -> {
                    null
                }
            }
        val (remote, local) =
            refs
                .map { (ref, sha) ->
                    val isRemote = ref.startsWith("refs/remotes/")
                    GitBranch(
                        name = ref.substringAfter("refs/").substringAfter('/'),
                        isCurrent = ref == refName,
                        sha = sha,
                        isRemote = isRemote,
                    )
                }.partition { it.isRemote }
        return GitLocalInfo(
            currentBranch = branchName,
            isDetached = refName == null,
            headSha = if (refName == null) headLine else refs[refName] ?: refSha(commonGitDir, refName),
            branches = local,
            remoteBranches = remote,
            integration = integration,
        )
    }

    /**
     * Emits once on startup, then whenever worktree metadata or shared refs change.
     * Collecting owns the watch service. An unavailable watcher still allows the initial refresh.
     */
    public fun metadataChanges(): Flow<Unit> =
        flow {
            val gitDir = resolveGitDir()
            if (gitDir == null) {
                emit(Unit)
            } else {
                val commonDir = resolveCommonGitDir(gitDir)
                emitAll(watchGitMetadata(gitDir.toPath().normalize(), commonDir.toPath().normalize()))
            }
        }.catch { error ->
            if (error !is IOException && error !is DirectoryIteratorException &&
                error !is UnsupportedOperationException
            ) {
                throw error
            }
            emit(Unit)
        }

    /** Resolves the `.git` directory, following the `gitdir:` file form. */
    private fun resolveGitDir(): File? {
        val dotGit =
            generateSequence(File(repositoryPath).absoluteFile) { it.parentFile }
                .map { it.resolve(".git") }
                .firstOrNull { it.exists() } ?: return null
        if (dotGit.isDirectory) return dotGit
        if (!dotGit.isFile) return null
        val content = dotGit.readText().trim()
        if (!content.startsWith("gitdir:")) return null
        val configured = File(content.removePrefix("gitdir:").trim())
        val gitDir = if (configured.isAbsolute) configured else File(dotGit.parentFile, configured.path)
        return gitDir.takeIf { it.isDirectory }
    }

    /** Resolves the shared ref directory used by linked worktrees. */
    private fun resolveCommonGitDir(gitDir: File): File {
        val commonDirFile = gitDir.resolve("commondir")
        if (!commonDirFile.isFile) return gitDir
        val configured = File(commonDirFile.readText().trim())
        val commonGitDir = if (configured.isAbsolute) configured else File(gitDir, configured.path)
        return commonGitDir.takeIf { it.isDirectory } ?: gitDir
    }

    /**
     * Full local or remote branch ref → sha. Loose refs under `refs/heads` take precedence
     * over `packed-refs` entries, matching git's own resolution order.
     */
    private fun readBranchShas(gitDir: File): Map<String, String> {
        val shas = LinkedHashMap<String, String>()
        gitDir.resolve("packed-refs").takeIf { it.isFile }?.readLines()?.forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("^")) return@forEach
            val sha = trimmed.substringBefore(' ')
            val ref = trimmed.substringAfter(' ', missingDelimiterValue = "")
            if (sha.isNotEmpty() && (ref.startsWith("refs/heads/") || ref.startsWith("refs/remotes/"))) {
                shas[ref] = sha
            }
        }
        for (prefix in listOf("refs/heads", "refs/remotes")) {
            val looseRefs = gitDir.resolve(prefix)
            if (!looseRefs.isDirectory) continue
            looseRefs.walkTopDown().filter { it.isFile && !it.name.endsWith(".lock") }.forEach { file ->
                val ref = file.relativeTo(gitDir).invariantSeparatorsPath
                val sha = file.readText().trim()
                if (sha.startsWith("ref: ")) {
                    shas.remove(ref)
                } else if (sha.isNotEmpty()) {
                    shas[ref] = sha
                }
            }
        }
        return shas
    }

    /** Reads a loose ref directly (e.g. the checked-out branch's sha). */
    private fun refSha(
        gitDir: File,
        refName: String,
    ): String? =
        gitDir
            .resolve(refName)
            .takeIf { it.isFile }
            ?.readText()
            ?.trim()
            ?.ifEmpty { null }
}
