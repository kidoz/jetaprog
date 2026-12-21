package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShortcutSequenceTest {
    private val manager = KeymapManager(mac = false)
    private val sequence = manager.sequence
    private val prefix = KeyboardShortcut(Key.K, ctrl = true)
    private val comment = prefix.copy(second = KeyboardShortcut(Key.C, ctrl = true))
    private val save = prefix.copy(second = KeyboardShortcut(Key.S, ctrl = true))

    private fun preview(
        event: KeyEvent,
        now: Long = 1L,
    ) = sequence.preview(event, manager.bindings.value, now)

    @Test
    fun sharedPrefixDoesNotRunCommitAndEachCompletionResolvesOnlyOnce() {
        manager.setShortcuts(EditorActions.COMMENT, manager.getShortcuts(EditorActions.COMMENT) + comment)
        manager.setShortcut(FileActions.SAVE, save)
        assertNull(manager.getShortcut(VcsActions.COMMIT))
        assertEquals(EditorActions.COMMENT, manager.findAction(keyDown(Key.Slash, true)))
        val first = keyDown(Key.K, true)
        val second = keyDown(Key.C, true)
        assertTrue(preview(first))
        assertTrue(preview(first))
        assertFalse(preview(keyUp(Key.K)))
        assertTrue(preview(keyDown(Key.CtrlLeft, true)))
        assertFalse(preview(second))
        assertEquals(EditorActions.COMMENT, manager.findAction(second))
        assertEquals(EditorActions.COMMENT, manager.findAction(second))
        assertTrue(preview(second))
        assertFalse(preview(keyUp(Key.C)))
        assertEquals(ProjectTreeActions.COPY, manager.findAction(second))
        val shell = IdeActions(manager)
        assertTrue(preview(first))
        preview(keyUp(Key.K))
        val end = keyDown(Key.S, true)
        assertFalse(preview(end))
        assertEquals(FileActions.SAVE, shell.onKeyEvent(end))
        assertTrue(shell.isShortcut(end))
        assertTrue(preview(end))
    }

    @Test
    fun cancelWrongSecondKeyTimeoutAndSettingsChangeLeaveNoPartialBinding() {
        manager.setShortcut(NavigationActions.GOTO_FILE, comment)
        val start = keyDown(Key.K, true)
        for (invalid in listOf(keyDown(Key.Escape), keyDown(Key.S, true))) {
            assertTrue(preview(start))
            preview(keyUp(Key.K))
            assertTrue(preview(invalid))
            assertNull(sequence.pending.value)
            assertFalse(preview(keyDown(Key.C, true)))
        }
        assertTrue(preview(start))
        preview(keyUp(Key.K))
        val ordinary = keyDown(Key.S, true)
        assertFalse(preview(ordinary, 3_000_000_000L))
        assertEquals(FileActions.SAVE, manager.findAction(ordinary))
        assertTrue(preview(start))
        manager.removeCustomShortcut(NavigationActions.GOTO_FILE)
        assertNull(sequence.pending.value)
        assertEquals(VcsActions.COMMIT, manager.findAction(start))
    }

    @Test
    fun conflictsRejectExactAndPrefixCollisionsButAllowDifferentContinuations() {
        val action = NavigationActions.GOTO_CLASS
        assertEquals(mapOf(prefix to VcsActions.COMMIT), manager.bindings.value.conflicts(comment, null))
        manager.setShortcut(action, comment)
        val bindings = manager.bindings.value
        assertEquals(mapOf(comment to action), bindings.conflicts(comment, null))
        assertEquals(mapOf(comment to action), bindings.conflicts(prefix, null))
        assertTrue(bindings.conflicts(prefix, comment).isEmpty())
        assertTrue(bindings.conflicts(save, null).isEmpty())
    }

    @Test
    fun takingAPrefixMovesAllConflictsAndKeepsUnrelatedAlternativesInEachScope() {
        val alternate = KeyboardShortcut(Key.F4)
        val target = NavigationActions.GOTO_FILE
        val custom =
            KeymapSettings.DEFAULT
                .withShortcuts(EditorActions.COMMENT, listOf(comment.toSpec(), alternate.toSpec()))
                .withShortcuts(FileActions.SAVE, listOf(save.toSpec()))
        val named = KeymapSettings.DEFAULT.addProfile("Travel", custom.snapshot())
        for (original in listOf(custom, named)) {
            val bindings = original.resolveBindings(mac = false)
            val conflicts = bindings.conflicts(prefix, null)
            assertEquals(mapOf(comment to EditorActions.COMMENT, save to FileActions.SAVE), conflicts)
            val displaced = bindings.displacedOverrides(conflicts)
            for (local in listOf(original, KeymapSettings.DEFAULT)) {
                val parent = if (local == original) KeymapSettings.DEFAULT else original
                val result = local.withShortcuts(target, listOf(prefix.toSpec()), displaced)
                val effective = result.resolve(parent)
                manager.applyFromSettings(effective)
                assertEquals(target, manager.findAction(keyDown(Key.K, true)))
                assertFalse(manager.bindings.value.isPrefix(prefix))
                assertEquals(listOf(alternate), manager.getShortcuts(EditorActions.COMMENT))
                assertNull(manager.getShortcut(FileActions.SAVE))
                assertEquals(effective, manager.toSettings())
                assertEquals(emptyList(), effective.snapshot().shortcuts[FileActions.SAVE])
                val reset = result.withShortcuts(target, emptyList()).withShortcuts(FileActions.SAVE, emptyList())
                val restored = reset.resolve(parent).resolveBindings(mac = false)
                assertEquals(
                    if (parent == original) listOf(save) else listOf(KeyboardShortcut(Key.S, ctrl = true)),
                    restored.keys(FileActions.SAVE),
                )
            }
            assertEquals(listOf(save.toSpec()), original.snapshot().shortcuts[FileActions.SAVE])
        }
    }

    @Test
    fun stealingOneChordPreservesSiblingsAndDefaultOwnersRecoverOnReset() {
        val target = NavigationActions.GOTO_FILE
        val original = KeymapSettings.DEFAULT
        val defaults = original.resolveBindings(mac = false)
        val displaced = defaults.displacedOverrides(defaults.conflicts(comment, null))
        assertTrue(displaced.isEmpty())
        val edited = original.withShortcuts(target, listOf(comment.toSpec(), save.toSpec()), displaced)
        val bindings = edited.resolveBindings(mac = false)
        assertTrue(bindings.keys(VcsActions.COMMIT).isEmpty())
        assertEquals(
            mapOf(target to listOf(save.toSpec())),
            bindings.displacedOverrides(bindings.conflicts(comment, null)),
        )
        val reset = edited.withShortcuts(target, emptyList())
        assertEquals(VcsActions.COMMIT, reset.resolveBindings(mac = false).owner(prefix))
    }

    @Test
    fun twoStepPrimaryAndMultipleAlternativesRoundTripAcrossPresetsAndScopes() {
        val keys = listOf(comment, KeyboardShortcut(Key.F4), save)
        val action = NavigationActions.GOTO_FILE
        manager.setShortcuts(action, keys)
        assertEquals("Ctrl+K, Ctrl+C", manager.bindings.value.label(action))
        assertEquals("⌃K, ⌃C", comment.toDisplayString(true))
        val user = manager.toSettings()
        val workspace = KeymapSettings(preset = KeymapPreset.VS_CODE)
        manager.applyFromSettings(workspace.resolve(user))
        assertEquals(keys, manager.getShortcuts(action))
        val local = workspace.withShortcuts(action, listOf(KeyboardShortcut(Key.F6).toSpec()))
        manager.applyFromSettings(local.resolve(user))
        assertEquals(listOf(KeyboardShortcut(Key.F6)), manager.getShortcuts(action))
        assertEquals(VcsActions.COMMIT, manager.findAction(keyDown(Key.K, true)))
        manager.applyFromSettings(local.withShortcuts(action, emptyList()).resolve(user))
        assertEquals(keys, manager.getShortcuts(action))
        manager.setShortcut(action, KeyboardShortcut(Key.F2))
        assertTrue(manager.toSettings().additionalShortcuts.isEmpty())
    }

    @Test
    fun doubleShiftAndUnknownContinuationsNeverTurnIntoSingleKeys() {
        val action = NavigationActions.SEARCH_EVERYWHERE
        manager.setShortcuts(action, listOf(doubleShift, comment))
        manager.applyFromSettings(manager.toSettings())
        assertEquals(listOf(doubleShift, comment), manager.getShortcuts(action))
        val invalid = prefix.toSpec().copy(keyCode = Long.MAX_VALUE)
        assertNull(prefix.toSpec().copy(second = invalid).toKeyboardShortcut())
        assertNull(prefix.toSpec().copy(second = comment.toSpec()).toKeyboardShortcut())
    }
}
