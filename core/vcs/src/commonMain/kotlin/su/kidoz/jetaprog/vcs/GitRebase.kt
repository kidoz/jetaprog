package su.kidoz.jetaprog.vcs

/** Supported, non-executable actions for one commit in an interactive rebase. */
public enum class RebaseAction {
    /** Replay the commit. */
    PICK,

    /** Combine changes and messages with the preceding commit. */
    SQUASH,

    /** Combine changes, keeping only the preceding message. */
    FIXUP,

    /** Omit this commit. */
    DROP,
}

/** A single reviewed action, in replay order. */
public data class RebaseStep(
    val commit: GitCommit,
    val action: RebaseAction = RebaseAction.PICK,
)

/** A complete replay plan pinned to both branch tips at preview time. */
public data class RebasePlan(
    val branch: String,
    val head: String,
    val target: GitBranch,
    val steps: List<RebaseStep>,
) {
    /** The first retained commit must start a group. */
    public val valid: Boolean get() = steps.firstOrNull { it.action != RebaseAction.DROP }?.action == RebaseAction.PICK

    internal fun sequence(current: RebasePlan): String {
        check(head == current.head && target == current.target && branch == current.branch) {
            "Branch tips changed. Reopen the rebase plan."
        }
        check(valid) { "Keep at least one commit and pick the first retained commit." }
        val hashes = steps.map { it.commit.hash }
        check(hashes.all { objectId.matches(it) }) { "Invalid commit ID in rebase plan." }
        check(hashes.sorted() == current.steps.map { it.commit.hash }.sorted()) { "The replay list changed." }
        return steps.joinToString("\n", postfix = "\n") { "${it.action.name.lowercase()} ${it.commit.hash}" }
    }
}

private val objectId = Regex("[0-9a-f]{40}([0-9a-f]{24})?")
