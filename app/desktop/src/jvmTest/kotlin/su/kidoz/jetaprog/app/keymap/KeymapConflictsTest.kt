package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeymapConflictsTest {
    @Test
    fun builtInsHaveNoConflictsAndExplicitUnassignmentIsNotAConflict() {
        for (mac in listOf(true, false)) {
            for (preset in KeymapPreset.entries) {
                val bindings = ResolvedKeymap(preset, emptyMap(), mac)
                assertEquals(emptyList(), bindings.bindingConflicts(), "$preset mac=$mac")
            }
        }
        val cleared = KeymapSettings(disabledActions = setOf(EditorActions.FIND)).resolveBindings()
        assertTrue(cleared.keys(EditorActions.FIND).isEmpty())
        assertTrue(cleared.bindingConflicts().isEmpty())
    }

    @Test
    fun losingAnAlternateLeavesTheOtherKeyActiveAndResetClearsTheConflict() {
        val key = KeyboardShortcut(Key.F1)
        val owner = NavigationActions.GOTO_FILE
        val blocked = CommandActions.COMMAND_PALETTE
        val original = KeymapSettings(preset = KeymapPreset.VS_CODE)
        val edited = original.withShortcuts(owner, listOf(key.toSpec()))
        val resolved = edited.resolveBindings()
        assertEquals(listOf(ShortcutConflict(blocked, key, owner, key)), resolved.bindingConflicts())
        assertEquals(owner, resolved.owner(key))
        assertEquals(original.resolveBindings().keys(blocked).take(1), resolved.keys(blocked))
        assertTrue(
            edited
                .withShortcuts(owner, emptyList())
                .resolveBindings()
                .bindingConflicts()
                .isEmpty(),
        )
    }

    @Test
    fun sharedContinuationsOnlyConflictWithTheSingleKey() {
        val prefix = KeyboardShortcut(Key.K, ctrl = true)
        val first = prefix.copy(second = KeyboardShortcut(Key.C))
        val second = prefix.copy(second = KeyboardShortcut(Key.F))
        val user =
            KeymapSettings.DEFAULT
                .withShortcuts(EditorActions.COMMENT, listOf(first.toSpec()))
                .withShortcuts(EditorActions.FIND, listOf(second.toSpec()))
        val conflicts = user.resolveBindings(mac = false).bindingConflicts()
        assertEquals(
            listOf(
                ShortcutConflict(VcsActions.COMMIT, prefix, EditorActions.COMMENT, first),
                ShortcutConflict(VcsActions.COMMIT, prefix, EditorActions.FIND, second),
            ),
            conflicts,
        )
        val moved = user.withShortcuts(VcsActions.COMMIT, listOf(KeyboardShortcut(Key.F4).toSpec()))
        assertTrue(moved.resolveBindings(mac = false).bindingConflicts().isEmpty())
    }

    @Test
    fun inheritedSingleKeyBlocksLocalSequenceWithoutChangingDispatch() {
        val first = KeyboardShortcut(Key.F4)
        val chord = first.copy(second = KeyboardShortcut(Key.X))
        val user = KeymapSettings.DEFAULT.withShortcuts(EditorActions.FIND, listOf(first.toSpec()))
        val workspace = KeymapSettings.DEFAULT.withShortcuts(EditorActions.REPLACE, listOf(chord.toSpec()))
        val bindings = workspace.resolve(user).resolveBindings()
        assertEquals(
            listOf(ShortcutConflict(EditorActions.REPLACE, chord, EditorActions.FIND, first)),
            bindings.bindingConflicts(),
        )
        assertEquals(EditorActions.FIND, bindings.owner(first))
        assertTrue(bindings.keys(EditorActions.REPLACE).isEmpty())
    }
}
