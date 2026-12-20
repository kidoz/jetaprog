package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.settings.model.KeymapPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BreakpointSearchTest {
    private val first = BreakpointView("/api/Order.kt", 2, true, true, null, group = "Checkout", triggerKey = "a")
    private val middle = BreakpointView("/ui/Order.kt", 5, true, false, null, triggerKey = "b", dependsOn = "a")
    private val last = first.copy(file = "/db/Pay.kt", triggerKey = null, dependsOn = "b", enabled = false)
    private val markers = listOf(first, middle, last)

    @Test
    fun numberedPresetsRespectKeymapCommandsAndChordPrefixesOnBothPlatforms() {
        val state =
            DebugUiState(
                breakpointFilters = (1..10).associate { "Filter $it" to BreakpointFilter("$it") },
                favoriteBreakpointFilters = listOf("Filter 9", "Filter 8"),
            )
        for (mac in listOf(false, true)) {
            val one = KeyboardShortcut(Key.One, ctrl = !mac, shift = !mac, meta = mac, alt = mac)
            val prefix = one.copy(key = Key.Two, second = KeyboardShortcut(Key.X))
            val overrides = mapOf(EditorActions.FIND to listOf(one, prefix))
            val bindings = ResolvedKeymap(KeymapPreset.CLASSIC, overrides, mac)
            val items = state.presetItems(bindings)
            assertEquals(listOf("Filter 9", "Filter 8", "Filter 1"), items.take(3).map { it.name })
            assertEquals(null, items[0].shortcut)
            assertEquals(null, items[1].shortcut)
            assertEquals(one.copy(key = Key.Three), items[2].shortcut)
            assertEquals(one.copy(key = Key.Nine), items[8].shortcut)
            assertEquals(null, items[9].shortcut)
        }
    }

    @Test
    fun combinesExactFiltersWithCaseInsensitiveLocationOrGroupSearch() {
        val filter = BreakpointFilter("  ORDER.kt:2 ", first.file, "Checkout", BreakpointStatusFilter.VERIFIED)
        assertEquals(listOf(first), filter.matches(markers, true, false))
        assertTrue(filter.copy(file = middle.file).matches(markers, true, false).isEmpty())
        assertEquals(listOf(middle), BreakpointFilter(group = "").matches(markers, true, false))
        assertEquals(listOf(first, last), BreakpointFilter("checkOUT").matches(markers, true, false))
        assertEquals(listOf(middle), BreakpointFilter("/UI/").matches(markers, true, false))
        assertEquals(markers, BreakpointFilter("  ").matches(markers, true, false))
    }

    @Test
    fun statusesTrackMuteActivationAndSessionChanges() {
        val activated = middle.copy(activated = true, verified = true)
        val waiting = BreakpointFilter(status = BreakpointStatusFilter.WAITING)
        assertEquals(listOf(middle), waiting.matches(markers, true, false))
        assertEquals(listOf(activated), waiting.matches(listOf(activated), false, false))
        assertTrue(waiting.matches(listOf(activated), true, false).isEmpty())
        val active = BreakpointFilter(status = BreakpointStatusFilter.ACTIVE)
        assertEquals(listOf(activated), active.matches(markers + activated, true, false))
        assertEquals(listOf(first, middle), BreakpointFilter("Muted").matches(markers, true, true))
        assertEquals(listOf(last), BreakpointFilter("Disabled").matches(markers, true, true))
        assertEquals(
            listOf(first, middle),
            BreakpointFilter(status = BreakpointStatusFilter.ENABLED).matches(markers, true, true),
        )
        val unverified = first.copy(verified = false)
        assertEquals(listOf(unverified), BreakpointFilter("Unverified").matches(listOf(unverified), true, false))
    }

    @Test
    fun filteredTreeKeepsAncestorsAndOmitsUnrelatedSiblings() {
        val sibling = last.copy(line = 15)
        val rows = breakpointTree(markers + sibling, emptySet(), listOf(last)).filterIsInstance<DependencyRow.Node>()
        assertEquals(markers, rows.map { it.bp })
        assertEquals(listOf(true, true, false), rows.map { it.contextOnly })
        assertEquals(listOf(0, 1, 2), rows.map { it.depth })
        assertEquals(1, breakpointTree(markers, setOf("a"), listOf(last)).size)
        assertTrue(breakpointTree(markers, emptySet(), emptyList()).isEmpty())
    }

    @Test
    fun ambiguousParentsAreNotPromotedToUniqueTriggers() {
        val duplicate = first.copy(line = 12)
        val rows = breakpointTree(markers + duplicate, emptySet(), listOf(middle))
        assertEquals(DependencyRow.Heading("Missing triggers"), rows.first())
        assertEquals(listOf(middle), rows.filterIsInstance<DependencyRow.Node>().map { it.bp })
    }

    @Test
    fun filteringRetainsMissingTriggerAndCycleHeadings() {
        val orphan = breakpointTree(listOf(middle, last), emptySet(), listOf(last))
        assertEquals(DependencyRow.Heading("Missing triggers"), orphan.first())
        val cycle = breakpointTree(listOf(first.copy(dependsOn = "b"), middle, last), emptySet(), listOf(last))
        assertEquals(DependencyRow.Heading("Invalid dependencies"), cycle.first())
        assertEquals(4, cycle.size)
    }
}
