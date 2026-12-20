package su.kidoz.jetaprog.vcs

/** Local version control systems with a working-copy adapter. */
public enum class VcsSystem(
    /** User-facing system name. */
    public val label: String,
    /** Marker used for root discovery without launching tools. */
    public val marker: String,
) {
    /** Git index and branch workflows. */
    GIT("Git", ".git"),

    /** Mercurial named branches, heads and bookmarks. */
    MERCURIAL("Mercurial", ".hg"),
}

/** A revision browser reads working changes and historical diffs without assuming an index. */
public interface VcsReview {
    /** Reads changes relative to the repository root. */
    public suspend fun status(): Result<VcsStatus>

    /** Reads a file diff. Providers without an index accept only unstaged requests. */
    public suspend fun diff(
        path: String,
        staged: Boolean,
    ): Result<String>

    /** Returns changesets in child-before-parent order within the chosen scope. */
    public suspend fun history(
        limit: Int,
        branch: VcsBranch? = null,
        offset: Int = 0,
    ): Result<List<VcsRevision>>

    /** Reads the description and files of a provider revision. */
    public suspend fun commitDetails(hash: String): Result<VcsRevisionDetails>

    /** Compares a file with the revision's first parent. */
    public suspend fun commitFileDiff(
        hash: String,
        path: String,
    ): Result<String>
}

/** The type of history scope supplied by a repository. */
public enum class VcsRefKind {
    /** A local or remote-tracking Git ref. */
    BRANCH,

    /** A Mercurial named branch head. */
    HEAD,

    /** A movable Mercurial bookmark. */
    BOOKMARK,
}
