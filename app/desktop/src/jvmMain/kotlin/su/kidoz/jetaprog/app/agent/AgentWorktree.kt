package su.kidoz.jetaprog.app.agent

import kotlinx.serialization.Serializable

/**
 * A linked Git checkout that keeps a second agent session off the main working tree.
 *
 * @property path Absolute path of the linked checkout.
 * @property branch Branch created for that checkout.
 */
@Serializable
public data class AgentWorktree(
    val path: String,
    val branch: String,
    /** Local label independent of the Git branch. */
    val taskName: String? = null,
)

/** Which checkout an agent session is editing. */
public enum class AgentCheckout {
    /** The project the user opened. */
    MAIN,

    /** A linked Git worktree. Edits stay out of [MAIN]. */
    WORKTREE,
}

/** Shown when the project is not a Git working tree. */
internal const val WORKTREE_NOT_GIT_NOTICE: String = "Open a Git repository before starting a worktree session."

/**
 * One file the worktree session is handing to the main checkout.
 *
 * @property relativePath Path under both checkouts, with `/` separators and no `..`.
 * @property exists Whether the file is present in the worktree.
 * @property content The worktree text, or null when [exists] is false.
 */
public data class AgentBroughtChange(
    val relativePath: String,
    val exists: Boolean,
    val content: String?,
)

/**
 * How a copy from the worktree into the main checkout finished.
 *
 * [refusal] is set when the main checkout could not take the files. The skip counts
 * are files left in place while any others were copied.
 *
 * @property imported Files written into the main checkout and opened for review.
 * @property skippedDirty Files left in place because an editor still has unsaved text.
 * @property skippedPending Files left in place because the main checkout is already reviewing them.
 * @property refusal Why the copy did not run, if the main checkout refused it.
 */
public data class AgentBringOutcome(
    val imported: Int = 0,
    val skippedDirty: Int = 0,
    val skippedPending: Int = 0,
    val refusal: String? = null,
)

/** Prefix of the branch JetaProg gives a worktree it creates. */
public const val CREATED_WORKTREE_BRANCH_PREFIX: String = "jetaprog/"

/** File at the root of a repository that names the ignored files a new worktree receives, one path per line. */
public const val WORKTREE_INCLUDE_FILE: String = ".worktreeinclude"

/**
 * Creates the checkout for a second, concurrent agent session.
 */
public fun interface AgentWorktreeLauncher {
    /**
     * Creates one linked worktree for [projectPath].
     *
     * The checkout is outside the main working tree. A second call is the session's choice;
     * this function itself always creates.
     */
    public suspend fun create(projectPath: String): Result<AgentWorktree>
}

/**
 * What a linked worktree still holds that the main checkout does not.
 *
 * @property files Changed or new files whose content the main checkout lacks.
 * @property commits Commits on the worktree's branch that the main checkout's HEAD lacks.
 */
public data class WorktreeLeftovers(
    val files: Int,
    val commits: Int,
)

/**
 * Looks after a linked worktree once its session ends.
 */
public interface AgentWorktreeCleaner {
    /**
     * Lists the linked worktrees of the repository of [projectPath] that JetaProg created and
     * Git can still use.
     */
    public suspend fun list(projectPath: String): Result<List<AgentWorktree>>

    /**
     * Counts what the worktree [tree] holds that the main checkout of [projectPath] does not.
     */
    public suspend fun leftovers(
        projectPath: String,
        tree: AgentWorktree,
    ): Result<WorktreeLeftovers>

    /**
     * Removes the folder of the worktree [tree], and its branch when Git finds that merged.
     *
     * @return Whether the branch left with the folder.
     */
    public suspend fun remove(
        projectPath: String,
        tree: AgentWorktree,
    ): Result<Boolean>
}
