package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.MergeChoices
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.MergeDecision
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.MergePreference
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.autoResolve
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.planShortcutCopy
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeymapAutoResolveTest {
    private val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
    private val find = EditorActions.FIND
    private val file = NavigationActions.GOTO_FILE
    private val replace = EditorActions.REPLACE
    private val prefix = KeyboardShortcut(Key.F4)
    private val chord = prefix.copy(second = KeyboardShortcut(Key.X))
    private val sibling = prefix.copy(second = KeyboardShortcut(Key.Y))
    private val other = KeyboardShortcut(Key.F6)
    private val free = KeyboardShortcut(Key.F7)

    @Test
    fun existingProtectsPrimaryAndOutsideOwnersWhileAcceptingSafeAlternatives() {
        val target = base.withShortcuts(file, listOf(prefix.toSpec()))
        val before = target.resolveBindings()
        val incoming = mapOf(find to listOf(chord, free), replace to emptyList(), RunActions.RUN to listOf(other))
        val choices = MergeChoices().autoResolve(before, incoming, MergePreference.EXISTING)
        assertEquals(setOf(chord), choices.omitted)
        assertEquals(MergeDecision.SKIP, choices.decisions[replace])
        val plan = target.planShortcutCopy(before, choices.included(incoming), false, choices.decisions)
        assertTrue(plan.compatible)
        assertFalse(plan.reassigning)
        assertEquals(before.keys(find) + free, plan.after.keys(find))
        assertEquals(before.keys(replace), plan.after.keys(replace))
        assertEquals(before.keys(RunActions.RUN) + other, plan.after.keys(RunActions.RUN))
        assertEquals(file, plan.after.owner(prefix))
    }

    @Test
    fun importedReordersDuplicatesDisplacesPrefixesAndPreservesCompatibleAlternatives() {
        val target =
            base
                .withShortcuts(find, listOf(chord.toSpec(), other.toSpec()))
                .withShortcuts(file, listOf(sibling.toSpec(), free.toSpec()))
        val before = target.resolveBindings()
        val incoming = mapOf(find to listOf(prefix, other), replace to emptyList())
        val choices = MergeChoices().autoResolve(before, incoming, MergePreference.IMPORTED)
        val plan = target.planShortcutCopy(before, choices.included(incoming), false, choices.decisions)
        assertTrue(plan.compatible)
        assertTrue(plan.reassigning)
        assertEquals(listOf(prefix, other), plan.after.keys(find))
        assertEquals(listOf(free), plan.after.keys(file))
        assertTrue(plan.after.keys(replace).isEmpty())
        assertEquals(1, plan.clearing)
    }

    @Test
    fun eitherPreferenceHandlesSwapsAndCompatibleContinuationsInAnyOrder() {
        val target =
            base
                .withShortcuts(find, listOf(chord.toSpec(), free.toSpec()))
                .withShortcuts(file, listOf(other.toSpec()))
        val before = target.resolveBindings()
        val source = mapOf(find to listOf(other), file to listOf(chord, sibling))
        for (incoming in listOf(source, source.entries.reversed().associate { it.toPair() })) {
            val existing = MergeChoices().autoResolve(before, incoming, MergePreference.EXISTING)
            val first = target.planShortcutCopy(before, existing.included(incoming), false, existing.decisions)
            assertTrue(first.compatible)
            assertEquals(before.keys(find), first.after.keys(find))
            assertEquals(listOf(other, sibling), first.after.keys(file))
            val imported = MergeChoices().autoResolve(before, incoming, MergePreference.IMPORTED)
            val second = target.planShortcutCopy(before, imported.included(incoming), false, imported.decisions)
            assertTrue(second.compatible)
            assertEquals(listOf(other, free), second.after.keys(find))
            assertEquals(listOf(chord, sibling), second.after.keys(file))
        }
    }

    @Test
    fun protectedOwnersPropagateAndManualOmissionsAreNeverReintroduced() {
        val target =
            base
                .withShortcuts(find, listOf(prefix.toSpec()))
                .withShortcuts(file, listOf(other.toSpec()))
        val before = target.resolveBindings()
        val source = mapOf(replace to listOf(other), file to listOf(chord, free), find to emptyList())
        val manual = MergeChoices(mapOf(find to MergeDecision.SKIP), setOf(free))
        assertEquals(manual, manual.autoResolve(before, source, MergePreference.MANUAL))
        for (preference in listOf(MergePreference.EXISTING, MergePreference.IMPORTED)) {
            val choices = manual.autoResolve(before, source, preference)
            assertEquals(setOf(free), choices.omitted)
            assertEquals(source.mapValues { MergeDecision.SKIP }, choices.decisions)
            val plan = target.planShortcutCopy(before, choices.included(source), false, choices.decisions)
            assertTrue(plan.compatible)
            assertFalse(plan.changed)
            assertEquals(target.snapshot(), plan.updated)
        }
    }

    @Test
    fun builtInLayoutsResolveWithoutLosingPreferredBindingsOnEitherPlatform() {
        for (mac in listOf(false, true)) {
            for (from in KeymapPreset.entries) {
                val source = KeymapSettings(preset = from).resolveBindings(mac)
                for (to in KeymapPreset.entries - from) {
                    val target = KeymapSettings(preset = to)
                    val before = target.resolveBindings(mac)
                    val actions = ACTION_DISPLAY_NAMES.keys.filter { source.keys(it) != before.keys(it) }
                    val incoming = actions.associateWith(source::keys)
                    val existing = MergeChoices().autoResolve(before, incoming, MergePreference.EXISTING)
                    val imported = MergeChoices().autoResolve(before, incoming, MergePreference.IMPORTED)
                    val safe = target.planShortcutCopy(before, existing.included(incoming), false, existing.decisions)
                    val moved = target.planShortcutCopy(before, imported.included(incoming), false, imported.decisions)
                    val context = "$from to $to (mac=$mac)"
                    assertTrue(safe.compatible, "$context ${safe.unresolved}")
                    assertTrue(moved.compatible, "$context ${moved.unresolved}")
                    for (action in actions) {
                        val current = before.keys(action)
                        val expected = source.keys(action)
                        assertEquals(current, safe.after.keys(action).take(current.size), "$context $action")
                        assertEquals(expected, moved.after.keys(action).take(expected.size), "$context $action")
                        if (expected.isEmpty()) assertTrue(moved.after.keys(action).isEmpty(), "$context $action")
                    }
                }
            }
        }
    }
}
