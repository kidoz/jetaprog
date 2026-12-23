package su.kidoz.jetaprog.platform.filesystem

/**
 * Directories inside a project that hold no source, so the workspace scans skip them.
 *
 * Build output and dependency caches often hold many times more files than the sources
 * themselves, and tool-state directories are rewritten constantly by Git and the build
 * tools. One list serves the file watcher, the plugin activation checks at project open
 * and the symbol index, so they stay in agreement. A project root itself is never
 * checked against it.
 */
public object ScanExclusions {
    /** Build output and dependency caches. */
    public val OUTPUT_DIRECTORY_NAMES: Set<String> =
        setOf("build", "out", "dist", "node_modules", "target", "bin", "obj")

    /** Tool state kept inside the project. */
    public val TOOL_STATE_DIRECTORY_NAMES: Set<String> = setOf(".git", ".gradle", ".kotlin", ".idea", ".jetaprog")

    /** Every directory name the scans skip: [OUTPUT_DIRECTORY_NAMES] and [TOOL_STATE_DIRECTORY_NAMES]. */
    public val EXCLUDED_DIRECTORY_NAMES: Set<String> = OUTPUT_DIRECTORY_NAMES + TOOL_STATE_DIRECTORY_NAMES

    /** Whether a project directory with this [name] is skipped by the scans. */
    public fun isExcludedDirectoryName(name: String): Boolean = name in EXCLUDED_DIRECTORY_NAMES

    /**
     * Whether a path lies in a skipped directory. [relativePath] is the path below the
     * scanned root, so a project that is itself kept in a hidden directory is unaffected.
     */
    public fun isExcludedRelativePath(
        relativePath: String,
        excluded: Set<String> = EXCLUDED_DIRECTORY_NAMES,
    ): Boolean {
        val parts = relativePath.split('/', '\\').filter(String::isNotEmpty)
        var source = false
        for ((index, name) in parts.withIndex()) {
            if (name in excluded && !(source && name == "build")) return true
            if (index >= 2 && parts[index - 2] == "src" && (name == "kotlin" || name == "java")) source = true
        }
        return false
    }

    /** A package named build below a Gradle or Maven source root is not the module output directory. */
    public fun skipDirectory(
        root: String,
        entry: FileEntry,
        excluded: Set<String> = EXCLUDED_DIRECTORY_NAMES,
    ): Boolean = entry.name in excluded && isExcludedRelativePath(entry.path.removePrefix(root), excluded)
}
