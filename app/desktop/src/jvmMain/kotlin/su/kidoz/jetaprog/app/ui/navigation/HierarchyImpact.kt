package su.kidoz.jetaprog.app.ui.navigation

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.navigation.ModuleNavigation
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.NavigationTarget

/** Each row keeps the source of the edge so outgoing call sites open in the caller. */
public data class HierarchyEdge(
    val parent: NavigationTarget,
    val node: HierarchyNode,
    val depth: Int,
    val approximate: Boolean,
)

internal fun HierarchyNode.edges(depth: Int = 1): List<HierarchyEdge> =
    children.map { HierarchyEdge(target, it, depth, approximate || it.approximate) }

internal suspend fun NavigationService.expandHierarchy(
    target: NavigationTarget,
    mode: HierarchyMode,
    selected: HierarchyNode? = null,
): HierarchyNode? =
    selected?.expand?.invoke(mode == HierarchyMode.CALLERS) ?: when (mode) {
        HierarchyMode.TYPES -> {
            getTypeHierarchy(target.filePath, target.position)
        }

        HierarchyMode.IMPORTS, HierarchyMode.DEPENDENTS -> {
            (this as? ModuleNavigation)?.modules(target.filePath, mode == HierarchyMode.DEPENDENTS)
        }

        else -> {
            getCallHierarchy(target.filePath, target.position, mode == HierarchyMode.CALLERS)
        }
    }

/** Breadth first, retaining both paths through a diamond. Never query a symbol twice in one direction. */
internal suspend fun NavigationService.impact(
    page: HierarchyPage,
    maxDepth: Int = 6,
    allowed: (NavigationTarget) -> Boolean = { true },
    current: () -> Boolean,
): HierarchyPage {
    val root = requireNotNull(page.root)
    val queue = ArrayDeque<HierarchyEdge>()
    val rows = mutableListOf<HierarchyEdge>()
    val visited = mutableSetOf<Triple<String, su.kidoz.jetaprog.common.text.TextPosition, Boolean>>()
    var partial = false
    var requests = 0

    fun enqueue(
        parent: HierarchyNode,
        depth: Int,
        ascending: Boolean?,
        approximate: Boolean = false,
    ) {
        if (!allowed(parent.target)) {
            partial = true
            return
        }
        for (child in parent.children) {
            if (ascending != null && page.mode == HierarchyMode.TYPES && child.isSupertype != ascending) continue
            if (rows.size >= 200) {
                partial = true
                return
            }
            if (!allowed(child.target)) {
                partial = true
                continue
            }
            val inferred =
                approximate || parent.approximate || parent.target.approximate ||
                    child.approximate || child.target.approximate
            val edge = HierarchyEdge(parent.target, child, depth, inferred)
            rows.add(edge)
            val target = child.target
            if (target.filePath == root.target.filePath && target.position == root.target.position) continue
            if (!visited.add(Triple(target.filePath, target.position, child.isSupertype))) continue
            if (target.library != null || target.filePath.isBlank()) continue
            if (depth < maxDepth) {
                queue.add(edge)
            } else if (child.canExpand) {
                partial = true
            }
        }
    }

    enqueue(root, 1, null)
    val finished =
        withTimeoutOrNull(4000) {
            while (queue.isNotEmpty() && requests < 32 && rows.size < 200 && current()) {
                currentCoroutineContext().ensureActive()
                val edge = queue.removeFirst()
                requests++
                val related = expandHierarchy(edge.node.target, page.mode, edge.node)
                if (related == null || related.chooseRoot) {
                    partial = true
                    continue
                }
                enqueue(related, edge.depth + 1, edge.node.isSupertype, edge.approximate)
            }
            true
        }
    return page.copy(
        previous = page,
        impact = rows,
        message = if (partial || queue.isNotEmpty() || finished == null) "Partial graph" else null,
    )
}
