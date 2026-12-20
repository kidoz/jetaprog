package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.MergeDecision
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.planShortcutCopy
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeymapCopyPlanTest {
    private val find = EditorActions.FIND
    private val replace = EditorActions.REPLACE
    private val file = NavigationActions.GOTO_FILE
    private val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
    private val first = KeyboardShortcut(Key.F4)
    private val second = KeyboardShortcut(Key.F6)

    @Test
    fun copyingAllDifferencesReproducesEveryBuiltInLayoutOnBothPlatforms() {
        for (mac in listOf(false, true)) {
            for (from in KeymapPreset.entries) {
                val source = KeymapSettings(preset = from).resolveBindings(mac)
                for (to in KeymapPreset.entries - from) {
                    val destination = KeymapSettings(preset = to)
                    val before = destination.resolveBindings(mac)
                    val differences = ACTION_DISPLAY_NAMES.keys.filter { source.keys(it) != before.keys(it) }
                    val incoming = differences.associateWith(source::keys)
                    val plan = destination.planShortcutCopy(before, incoming, keep = false)
                    val context = "$from to $to (mac=$mac)"
                    assertTrue(plan.compatible, context)
                    assertEquals(differences.toSet(), plan.updated.shortcuts.keys, context)
                    val actions = ACTION_DISPLAY_NAMES.keys
                    assertEquals(actions.associateWith(source::keys), actions.associateWith(plan.after::keys), context)
                }
            }
        }
    }

    @Test
    fun swapsAreAppliedTogetherAndCannotKeepBothOwners() {
        val target = base.withShortcuts(find, listOf(first.toSpec())).withShortcuts(replace, listOf(second.toSpec()))
        val before = target.resolveBindings()
        val incoming = mapOf(find to listOf(second), replace to listOf(first))
        val plan = target.planShortcutCopy(before, incoming, keep = false)
        val reversed =
            target.planShortcutCopy(
                before,
                incoming.entries.reversed().associate { it.toPair() },
                keep = false,
            )
        assertTrue(plan.compatible)
        assertTrue(plan.reassigning)
        assertEquals(plan.updated, reversed.updated)
        assertEquals(find, plan.after.owner(second))
        assertEquals(replace, plan.after.owner(first))
        assertFalse(target.planShortcutCopy(before, incoming, keep = true).compatible)
    }

    @Test
    fun mixingDecisionsIgnoresSkippedIncomingKeysAndPreservesExistingAlternatives() {
        val target = base.withShortcuts(file, listOf(first.toSpec()))
        val before = target.resolveBindings()
        val incoming = mapOf(find to listOf(second), replace to emptyList(), RunActions.RUN to listOf(first))
        val choices =
            mapOf(
                find to MergeDecision.KEEP,
                replace to MergeDecision.REPLACE,
                RunActions.RUN to MergeDecision.SKIP,
            )
        val plan = target.planShortcutCopy(before, incoming, keep = true, decisions = choices)
        assertTrue(plan.compatible)
        assertFalse(plan.reassigning)
        assertEquals(2, plan.changeCount)
        assertEquals(1, plan.clearing)
        assertEquals(before.keys(find) + second, plan.after.keys(find))
        assertEquals(emptyList(), plan.after.keys(replace))
        assertEquals(before.keys(RunActions.RUN), plan.after.keys(RunActions.RUN))
        assertEquals(file, plan.after.owner(first))
        assertFalse(RunActions.RUN in plan.updated.shortcuts)
    }

    @Test
    fun skippedActionsCannotLoseKeysToAnotherRowOrProduceAnEditOnTheirOwn() {
        val target = base.withShortcuts(file, listOf(first.toSpec()))
        val before = target.resolveBindings()
        val chord = first.copy(second = KeyboardShortcut(Key.X))
        val incoming = mapOf(file to listOf(second), find to listOf(chord))
        val choices = mapOf(file to MergeDecision.SKIP)
        val conflict = target.planShortcutCopy(before, incoming, keep = false, decisions = choices)
        assertEquals(setOf(file, find), conflict.unresolved)
        assertFalse(conflict.compatible)
        val skipAll = incoming.mapValues { MergeDecision.SKIP }
        val skipped = target.planShortcutCopy(before, incoming, keep = false, decisions = skipAll)
        assertEquals(target.snapshot(), skipped.updated)
        assertFalse(skipped.changed)
        assertFalse(skipped.reassigning)
        assertEquals(0, skipped.clearing)
    }

    @Test
    fun copyingTwoContinuationsTrimsOnlyConflictingKeysFromOtherOwners() {
        val one = first.copy(second = KeyboardShortcut(Key.X))
        val two = first.copy(second = KeyboardShortcut(Key.Y))
        val target = base.withShortcuts(file, listOf(first.toSpec(), second.toSpec()))
        val incoming = mapOf(find to listOf(one), replace to listOf(two), RunActions.DEBUG to emptyList())
        val plan = target.planShortcutCopy(target.resolveBindings(), incoming, keep = false)
        assertTrue(plan.compatible)
        assertTrue(plan.reassigning)
        assertEquals(1, plan.clearing)
        assertEquals(find, plan.after.owner(one))
        assertEquals(replace, plan.after.owner(two))
        assertEquals(listOf(second), plan.after.keys(file))
        assertTrue(plan.after.keys(RunActions.DEBUG).isEmpty())
        assertEquals(listOf(find, replace, RunActions.DEBUG, file), plan.actions)
    }

    @Test
    fun keepingExistingKeysSkipsUnassignmentsAndDoesNotPinUnchangedDefaults() {
        val before = base.resolveBindings()
        val incoming = mapOf(find to emptyList(), replace to before.keys(replace))
        val unchanged = base.planShortcutCopy(before, incoming, keep = true)
        assertFalse(unchanged.changed)
        assertEquals(base.snapshot(), unchanged.updated)
        val plan = base.planShortcutCopy(before, incoming + (file to listOf(first)), keep = true)
        assertTrue(plan.compatible)
        assertEquals(0, plan.clearing)
        assertEquals(setOf(file), plan.updated.shortcuts.keys)
        assertEquals(before.keys(file) + first, plan.after.keys(file))
    }
}
