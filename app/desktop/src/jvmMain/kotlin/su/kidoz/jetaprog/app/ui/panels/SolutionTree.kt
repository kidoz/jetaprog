package su.kidoz.jetaprog.app.ui.panels

import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.PackageReference
import java.io.File

internal enum class SolutionKind {
    FOLDER,
    PROJECT,
    TARGET,
    DEPENDENCIES,
    GROUP,
    REFERENCE,
    PACKAGE,
    ASSEMBLY,
    SOURCE,
    UNAVAILABLE,
}

/** Navigation uses physical paths, while folders and linked file labels use logical paths. */
internal class SolutionNode(
    val kind: SolutionKind,
    val name: String,
    val path: String? = null,
    val detail: String? = null,
    val description: String? = path,
    val children: List<SolutionNode> = emptyList(),
    val target: DotNetTarget? = null,
    val initiallyOpen: Boolean = false,
)

internal data class SolutionRow(
    val id: String,
    val depth: Int,
    val node: SolutionNode,
    val expanded: Boolean,
    val project: String?,
)

internal fun solutionTree(workspace: DotNetWorkspace): List<SolutionNode> {
    val tree = Folders()
    val targets = workspace.targets.groupBy { it.path }
    val paths = workspace.solutionFolders.keys + targets.keys
    for (path in paths) {
        val members = targets[path].orEmpty().distinctBy { it.framework }
        val name = File(path).name
        val node =
            when {
                members.isEmpty() -> {
                    SolutionNode(SolutionKind.UNAVAILABLE, name, path, "Unavailable")
                }

                members.size == 1 -> {
                    members.single().node(true, paths.size == 1 || workspace.startup?.path == path)
                }

                else -> {
                    SolutionNode(
                        SolutionKind.PROJECT,
                        name,
                        path,
                        children = members.map { it.node(false, it == workspace.startup) },
                        initiallyOpen = true,
                    )
                }
            }
        tree.add(workspace.solutionFolders[path].orEmpty(), node)
    }
    return tree.nodes(open = true)
}

private fun DotNetTarget.node(
    project: Boolean,
    open: Boolean,
): SolutionNode {
    val dependencies = dependencies()
    val children =
        buildList {
            if (dependencies.isNotEmpty()) {
                add(
                    SolutionNode(
                        SolutionKind.DEPENDENCIES,
                        "Dependencies",
                        children = dependencies,
                        initiallyOpen = true,
                    ),
                )
            }
            addAll(sourceNodes())
        }
    return SolutionNode(
        kind = if (project) SolutionKind.PROJECT else SolutionKind.TARGET,
        name = if (project) File(path).name else framework ?: "Default target",
        path = path.takeIf { project },
        detail = if (project) framework else language?.let { "C# $it" },
        description =
            listOfNotNull(
                path,
                framework,
                language?.let {
                    "C# $it"
                },
                sdkVersion?.let { "SDK $it" },
            ).joinToString(" · "),
        target = this,
        children = children,
        initiallyOpen = open,
    )
}

private fun DotNetTarget.dependencies(): List<SolutionNode> =
    buildList {
        fun group(
            title: String,
            nodes: List<SolutionNode>,
        ) {
            if (nodes.isEmpty()) return
            val sorted = nodes.distinctBy { it.path ?: it.name }.sortedBy { it.name.lowercase() }
            add(SolutionNode(SolutionKind.GROUP, title, detail = sorted.size.toString(), children = sorted))
        }
        group("Projects", references.map { SolutionNode(SolutionKind.REFERENCE, File(it).name, it) })
        group("NuGet", packages.map { it.node() })
        group("Frameworks", frameworkReferences.map { SolutionNode(SolutionKind.ASSEMBLY, it) })
        group("Assemblies", assemblyReferences.map { SolutionNode(SolutionKind.ASSEMBLY, it) })
    }

private fun PackageReference.node() =
    SolutionNode(
        SolutionKind.PACKAGE,
        id,
        detail = restoredVersion ?: version,
        description =
            listOfNotNull(
                id,
                "Version unavailable".takeIf { version == null && restoredVersion == null },
                version?.let { "Requested $it" },
                restoredVersion?.let { "Last restored $it" },
            ).joinToString(" · "),
    )

private fun DotNetTarget.sourceNodes(): List<SolutionNode> {
    val tree = Folders()
    val parent = File(path).parentFile ?: return emptyList()
    for (source in sources) {
        val file = File(source)
        val local = file.relativeToOrNull(parent)?.invariantSeparatorsPath
        val logical =
            sourceLinks[source]?.replace('\\', '/')
                ?: local?.takeUnless { it.startsWith("../") }
                ?: "Linked files/${file.name}"
        val parts = logical.split('/').filter { it.isNotBlank() && it != "." }
        if (parts.isEmpty()) continue
        tree.add(parts.dropLast(1), SolutionNode(SolutionKind.SOURCE, parts.last(), source))
    }
    return tree.nodes(open = false)
}

private class Folders {
    private val subfolders = sortedMapOf<String, Folders>()
    private val entries = mutableListOf<SolutionNode>()

    fun add(
        segments: List<String>,
        node: SolutionNode,
    ) {
        var folder = this
        // Guard recursive rendering against excessively deep paths supplied by a project.
        for (segment in segments.take(MAX_DEPTH)) {
            folder = folder.subfolders.getOrPut(segment) { Folders() }
        }
        folder.entries.add(node)
    }

    fun nodes(open: Boolean): List<SolutionNode> =
        subfolders.map { (name, folder) ->
            SolutionNode(SolutionKind.FOLDER, name, children = folder.nodes(open), initiallyOpen = open)
        } + entries.sortedBy { it.name.lowercase() }

    private companion object {
        const val MAX_DEPTH = 64
    }
}

/** Filtering includes matching descendants of collapsed nodes without changing the saved expansion. */
internal fun List<SolutionNode>.solutionRows(
    query: String,
    expansion: Map<String, Boolean>,
    collapsed: Boolean,
): List<SolutionRow> {
    val result = mutableListOf<SolutionRow>()
    val filter = query.trim()

    fun visit(
        node: SolutionNode,
        depth: Int,
        parent: String,
        searching: Boolean,
        owner: String?,
    ) {
        val key = node.path ?: node.name
        val id = "$parent/${node.kind}:${key.length}:$key"
        val index = result.size
        val match = searching && (node.name.contains(filter, true) || node.detail.orEmpty().contains(filter, true))
        val expand = expansion[id] ?: (searching || (!collapsed && node.initiallyOpen))
        val showChildren = node.children.isNotEmpty() && expand
        val project = if (node.kind == SolutionKind.PROJECT) node.path else owner
        result.add(SolutionRow(id, depth, node, showChildren, project))
        if (showChildren || searching) {
            for (child in node.children) visit(child, depth + 1, id, searching && !match, project)
        }
        if (searching && !match && result.size == index + 1) {
            result.removeAt(index)
        } else if (!showChildren && result.size > index + 1) {
            result.subList(index + 1, result.size).clear()
        }
    }
    for (root in this) visit(root, 0, "", filter.isNotEmpty(), null)
    return result
}
