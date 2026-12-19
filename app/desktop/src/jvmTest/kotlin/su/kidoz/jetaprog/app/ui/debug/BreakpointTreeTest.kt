package su.kidoz.jetaprog.app.ui.debug

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BreakpointTreeTest {
    private val root = BreakpointView("/src/Root.kt", 8, true, true, null, triggerKey = "a")
    private val branch = root.copy(file = "/api/Step.kt", triggerKey = "b", dependsOn = "a")
    private val child = branch.copy(file = "/ui/Step.kt", triggerKey = null, dependsOn = "b")
    private val sibling = branch.copy(file = "/src/Sibling.kt", triggerKey = null, enabled = false)

    @Test
    fun projectOrderIsPreservedAmongSiblingsAndMatchingNamesAreDistinct() {
        val log = root.copy(line = 12, triggerKey = null, logMessage = "Done")
        val markers = listOf(child, sibling, branch, root, log)
        val rows = breakpointTree(markers, emptySet()).filterIsInstance<DependencyRow.Node>()
        assertEquals(listOf(root, sibling, branch, child, log), rows.map { it.bp })
        assertEquals(listOf(0, 1, 1, 2, 0), rows.map { it.depth })
        assertEquals(listOf(true, null, true, null, null), rows.map { it.expanded })
        assertEquals(
            listOf("Root.kt:8", "Sibling.kt:8", "api/Step.kt:8", "ui/Step.kt:8", "Root.kt:12"),
            rows.map { it.label },
        )
    }

    @Test
    fun collapsedKeysFollowMovedLinesAndMissingTriggersKeepTheirSubtrees() {
        val moved = branch.copy(line = 23)
        val markers = listOf(root, moved, child, sibling)
        val collapsed = breakpointTree(markers, setOf("b"))
        assertEquals(listOf(root.id, moved.id, sibling.id), collapsed.map { it.key })
        assertEquals(false, (collapsed[1] as DependencyRow.Node).expanded)
        val missing = breakpointTree(listOf(child, moved), emptySet())
        assertEquals(listOf("Missing triggers", moved.id, child.id), missing.map { it.key })
        assertEquals(1, (missing.last() as DependencyRow.Node).depth)
    }

    @Test
    fun malformedPreferencesCannotHideMarkersOrCreateAnInfiniteTraversal() {
        val cycle = root.copy(dependsOn = "b")
        val rows = breakpointTree(listOf(cycle, branch, child), emptySet())
        assertEquals(listOf("Invalid dependencies", root.id, branch.id, child.id), rows.map { it.key })
        val ambiguous = breakpointTree(listOf(root, root.copy(line = 2), branch, child), emptySet())
        assertEquals(5, ambiguous.size)
        assertTrue(DependencyRow.Heading("Missing triggers") in ambiguous)
    }
}
