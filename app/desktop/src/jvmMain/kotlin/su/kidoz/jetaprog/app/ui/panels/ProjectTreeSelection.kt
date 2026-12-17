package su.kidoz.jetaprog.app.ui.panels

/** Paths survive reordering and lazy row disposal. The anchor stays fixed while extending a range. */
internal data class ProjectTreeSelection(
    val paths: Set<String>,
    val anchor: String?,
) {
    constructor(path: String?) : this(setOfNotNull(path), path)

    fun select(
        rows: List<ProjectEntry>,
        target: ProjectEntry,
        toggle: Boolean,
        extend: Boolean,
        filter: String,
    ): ProjectTreeSelection {
        if (extend) {
            val start = rows.indexOfFirst { it.path == anchor }
            if (start >= 0) {
                val end = rows.indexOf(target)
                val range = rows.subList(minOf(start, end), maxOf(start, end) + 1)
                val selected = range.selectablePaths(filter)
                return copy(paths = if (toggle) paths + selected else selected)
            }
        }
        val path = target.path
        if (!toggle) return ProjectTreeSelection(path)
        if (target.depth == 0) return this
        return ProjectTreeSelection(if (path in paths) paths - path else paths + path, path)
    }

    fun retainVisible(rows: List<ProjectEntry>): ProjectTreeSelection {
        val visible = rows.mapTo(mutableSetOf()) { it.path }
        return ProjectTreeSelection(paths.intersect(visible), anchor?.takeIf { it in visible })
    }
}

/** Exclude the root and folders shown only to provide context for a filter match. */
internal fun List<ProjectEntry>.selectablePaths(filter: String): Set<String> =
    buildSet {
        val query = filter.trim()
        for (entry in this@selectablePaths) {
            if (entry.depth > 0 && (query.isEmpty() || entry.file.name.contains(query, ignoreCase = true))) {
                add(entry.path)
            }
        }
    }

/** Rows are in preorder, so a selected folder covers all deeper rows until its next sibling. */
internal fun List<ProjectEntry>.deleteTargets(paths: Set<String>): List<ProjectEntry> =
    buildList {
        var coveredDepth = Int.MAX_VALUE
        for (entry in this@deleteTargets) {
            if (entry.depth > coveredDepth) continue
            coveredDepth = Int.MAX_VALUE
            if (entry.depth > 0 && entry.path in paths) {
                add(entry)
                if (entry.directory) coveredDepth = entry.depth
            }
        }
    }
