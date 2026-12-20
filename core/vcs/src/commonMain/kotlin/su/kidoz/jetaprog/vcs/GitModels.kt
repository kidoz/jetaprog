package su.kidoz.jetaprog.vcs

/** The kind of change to a file in the working tree or index. */
public enum class VcsChangeType {
    ADDED,
    MODIFIED,
    DELETED,
    RENAMED,
    COPIED,
    UNTRACKED,
    CONFLICTED,
    UNKNOWN,
}

/**
 * A single changed file, either staged (in the index) or unstaged (in the
 * working tree). A file modified in both appears as two changes.
 */
public data class VcsChange(
    /** Repository-relative file path. */
    val path: String,
    /** The kind of change. */
    val type: VcsChangeType,
    /** Whether this change is staged (in the index). */
    val staged: Boolean,
    /** Original repository-relative path for a rename or copy, when reported by Git. */
    val originalPath: String? = null,
)

/**
 * A snapshot of repository status.
 */
public data class VcsStatus(
    /** The current branch name, or null when detached/unknown. */
    val branch: String?,
    /** Commits ahead of the upstream, if known. */
    val ahead: Int = 0,
    /** Commits behind the upstream, if known. */
    val behind: Int = 0,
    /** All staged and unstaged changes. */
    val changes: List<VcsChange> = emptyList(),
) {
    /** Staged changes (in the index). */
    public val staged: List<VcsChange> get() = changes.filter { it.staged }

    /** Unstaged changes (working tree, including untracked). */
    public val unstaged: List<VcsChange> get() = changes.filterNot { it.staged }

    /** Whether the working tree is clean. */
    public val isClean: Boolean get() = changes.isEmpty()
}

/**
 * A local or remote-tracking branch in the repository.
 */
public data class VcsBranch(
    /** Branch name (short ref, e.g. "main"). */
    val name: String,
    /** Whether this branch is currently checked out. */
    val isCurrent: Boolean,
    /** Commit sha the ref points at, when known (null for CLI-derived lists). */
    val sha: String? = null,
    /** Whether the ref belongs to refs/remotes. */
    val isRemote: Boolean = false,
    /** Provider-specific meaning of this scope. */
    val kind: VcsRefKind = VcsRefKind.BRANCH,
) {
    /** Unambiguous ref, even when a local branch and remote share a name. */
    public val fullRef: String get() =
        when (kind) {
            VcsRefKind.BRANCH -> if (isRemote) "refs/remotes/$name" else "refs/heads/$name"
            VcsRefKind.HEAD -> "head/$sha"
            VcsRefKind.BOOKMARK -> "bookmark/$name"
        }
}

/** A branch integration that Git can pause for conflict resolution. */
public enum class GitIntegration {
    /** Incorporate another tip into the current branch. */
    MERGE,

    /** Replay the current branch onto another tip. */
    REBASE,
}

/** The kind of change to a single line relative to HEAD. */
public enum class GitLineChangeType {
    ADDED,
    MODIFIED,
    DELETED,
}

/**
 * A per-line change in a file's working tree relative to HEAD.
 *
 * For [GitLineChangeType.DELETED] the [line] is the line in the current file
 * next to which content was removed.
 */
public data class GitLineChange(
    /** Line index in the current file contents (0-based). */
    val line: Int,
    /** The kind of change. */
    val type: GitLineChangeType,
)

/**
 * A single entry in the commit history.
 */
public data class VcsRevision(
    /** Full commit hash. */
    val hash: String,
    /** Abbreviated commit hash. */
    val shortHash: String,
    /** Commit subject line. */
    val message: String,
    /** Author display name. */
    val author: String,
    /** Author email address. */
    val authorEmail: String,
    /** Human-readable relative date (e.g. "2 hours ago"). */
    val relativeDate: String,
    /** Branch and tag names pointing at this commit. */
    val refs: List<String> = emptyList(),
    /** Ordered parent hashes, first parent first. Empty at a root. */
    val parents: List<String> = emptyList(),
)

/**
 * A file modified, added, deleted, or renamed within a historical commit.
 */
public data class VcsRevisionFile(
    /** Repository-relative path of the file in the commit. */
    val path: String,
    /** The kind of change introduced by the commit. */
    val type: VcsChangeType,
    /** Original repository-relative path for a rename or copy, when reported by Git. */
    val originalPath: String? = null,
)

/**
 * Detailed metadata and changed files for a single commit.
 */
public data class VcsRevisionDetails(
    /** Full commit hash. */
    val hash: String,
    /** Full commit message (subject and optional body). */
    val fullMessage: String,
    /** Files touched by this commit. */
    val files: List<VcsRevisionFile>,
)

/** Git source compatibility for [VcsChangeType]. */
public typealias GitChangeType = VcsChangeType

/** Git source compatibility for [VcsChange]. */
public typealias GitChange = VcsChange

/** Git source compatibility for [VcsStatus]. */
public typealias GitRepositoryStatus = VcsStatus

/** Git source compatibility for [VcsBranch]. */
public typealias GitBranch = VcsBranch

/** Git source compatibility for [VcsRevisionFile]. */
public typealias GitCommitFile = VcsRevisionFile

/** Git source compatibility for [VcsRevisionDetails]. */
public typealias GitCommitDetails = VcsRevisionDetails

/** Git source compatibility for [VcsRevision]. */
public typealias GitCommit = VcsRevision
