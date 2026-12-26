package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import su.kidoz.jetaprog.settings.model.ShortcutSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Unit tests for the observable [KeymapManager] and the
 * [KeyboardShortcut]/[ShortcutSpec] persistence round-trip.
 */
class KeymapManagerTest {
    @Test
    fun usageDashboardCanBeReboundAndUnassigned() {
        val manager = KeymapManager(mac = false)
        val action = AgentActions.USAGE
        val initial = checkNotNull(manager.getShortcut(action))
        assertEquals(action, manager.bindings.value.owner(initial))
        val replacement = KeyboardShortcut(Key.F6, ctrl = true, alt = true)
        manager.setShortcut(action, replacement)
        assertNull(manager.bindings.value.owner(initial))
        assertEquals(action, manager.bindings.value.owner(replacement))
        manager.applyFromSettings(manager.toSettings().unassign(action))
        assertNull(manager.getShortcut(action))
    }

    @Test
    fun workspaceJumpHasARebindableShortcutIndependentOfSearchEverywhere() {
        val manager = KeymapManager(mac = false)
        val search = manager.getShortcut(NavigationActions.SEARCH_EVERYWHERE)
        val action = NavigationActions.WORKSPACE
        val initial = checkNotNull(manager.getShortcut(action))
        assertEquals(action, manager.bindings.value.owner(initial))
        val replacement = KeyboardShortcut(Key.F6, ctrl = true, alt = true)
        manager.setShortcut(action, replacement)
        assertNull(manager.bindings.value.owner(initial))
        assertEquals(action, manager.bindings.value.owner(replacement))
        manager.applyFromSettings(manager.toSettings().unassign(action))
        assertNull(manager.getShortcut(action))
        assertEquals(search, manager.getShortcut(NavigationActions.SEARCH_EVERYWHERE))
    }

    @Test
    fun sqlExecutionFollowsRebindingAndUnassignment() {
        val manager = KeymapManager(mac = false)
        val action = EditorActions.RUN_SQL
        val old = KeyboardShortcut(Key.Enter, ctrl = true)
        val replacement = KeyboardShortcut(Key.F6, ctrl = true, alt = true)
        assertEquals(old, manager.getShortcut(action))
        manager.setShortcut(action, replacement)
        assertEquals(listOf(replacement), manager.getShortcuts(action))
        assertNull(manager.bindings.value.owner(old))
        manager.applyFromSettings(manager.toSettings().unassign(action))
        assertNull(manager.bindings.value.label(action))
        assertNull(manager.bindings.value.owner(replacement))
    }

    @Test
    fun shortcutSpecRoundTriipsThroughSettings() {
        val shortcut = KeyboardShortcut(Key.N, ctrl = true, shift = true)

        assertEquals(shortcut, shortcut.toSpec().toKeyboardShortcut())
    }

    @Test
    fun unknownKeyCodeYieldsNullShortcut() {
        val spec = ShortcutSpec(keyCode = Long.MAX_VALUE, ctrl = true)

        assertNull(spec.toKeyboardShortcut())
    }

    @Test
    fun customShortcutsOverrideDefaultsAndRevertOnReset() {
        val manager = KeymapManager()
        assertEquals(
            DefaultKeymap.getShortcut(NavigationActions.GOTO_FILE),
            manager.getShortcut(NavigationActions.GOTO_FILE),
        )

        val custom = KeyboardShortcut(Key.P, ctrl = true)
        manager.setShortcut(NavigationActions.GOTO_FILE, custom)
        assertEquals(custom, manager.getShortcut(NavigationActions.GOTO_FILE))
        assertTrue(manager.isCustomized(NavigationActions.GOTO_FILE))

        manager.removeCustomShortcut(NavigationActions.GOTO_FILE)
        assertEquals(
            DefaultKeymap.getShortcut(NavigationActions.GOTO_FILE),
            manager.getShortcut(NavigationActions.GOTO_FILE),
        )
        assertFalse(manager.isCustomized(NavigationActions.GOTO_FILE))
    }

    @Test
    fun applyFromSettingsReplacesAllOverrides() {
        val manager = KeymapManager()
        val override =
            KeymapSettings(
                customShortcuts =
                    mapOf(
                        NavigationActions.RENAME to KeyboardShortcut(Key.R, alt = true).toSpec(),
                        NavigationActions.BACK to ShortcutSpec(keyCode = Long.MAX_VALUE),
                    ),
            )

        manager.applyFromSettings(override)

        assertEquals(
            KeyboardShortcut(Key.R, alt = true),
            manager.getShortcut(NavigationActions.RENAME),
            "valid persisted overrides must be applied",
        )
        assertNull(manager.customShortcuts.value[NavigationActions.BACK], "unknown key codes must be dropped")
        assertEquals(
            DefaultKeymap.getShortcut(NavigationActions.GOTO_FILE),
            manager.getShortcut(NavigationActions.GOTO_FILE),
        )

        manager.applyFromSettings(KeymapSettings.DEFAULT)
        assertTrue(manager.customShortcuts.value.isEmpty())
        assertEquals(
            DefaultKeymap.getShortcut(NavigationActions.RENAME),
            manager.getShortcut(NavigationActions.RENAME),
        )
    }

    @Test
    fun toSettingsSerializesCurrentOverrides() {
        val manager = KeymapManager()
        manager.setShortcut(CommandActions.COMMAND_PALETTE, KeyboardShortcut(Key.K, ctrl = true, shift = true))

        val persisted = manager.toSettings()

        assertEquals(
            KeyboardShortcut(Key.K, ctrl = true, shift = true),
            persisted.customShortcuts[CommandActions.COMMAND_PALETTE]?.toKeyboardShortcut(),
        )
    }

    @Test
    fun ideaBindingsMatchTheReferenceCards() {
        val mac = KeymapManager(mac = true)
        val pc = KeymapManager(mac = false)
        assertEquals("⌘O", mac.getShortcut(NavigationActions.GOTO_CLASS)?.toDisplayString(true))
        assertEquals("⇧⌘O", mac.getShortcut(NavigationActions.GOTO_FILE)?.toDisplayString(true))
        assertEquals("⌥⌘O", mac.getShortcut(NavigationActions.GOTO_SYMBOL)?.toDisplayString(true))
        assertEquals("⌘,", mac.getShortcut(FileActions.SETTINGS)?.toDisplayString(true))
        assertEquals("⌃R", mac.getShortcut(RunActions.RUN)?.toDisplayString(true))
        assertEquals("⌃D", mac.getShortcut(RunActions.DEBUG)?.toDisplayString(true))
        assertEquals("Ctrl+N", pc.getShortcut(NavigationActions.GOTO_CLASS)?.toDisplayString())
        assertEquals("Ctrl+Shift+N", pc.getShortcut(NavigationActions.GOTO_FILE)?.toDisplayString())
        assertEquals("Ctrl+Alt+S", pc.getShortcut(FileActions.SETTINGS)?.toDisplayString())
        assertEquals("Shift+F10", pc.getShortcut(RunActions.RUN)?.toDisplayString())
        assertEquals("Shift+F9", pc.getShortcut(RunActions.DEBUG)?.toDisplayString())
        assertEquals("Double Shift", pc.getShortcut(NavigationActions.SEARCH_EVERYWHERE)?.toDisplayString())
        assertNull(pc.findAction(keyDown(Key.ShiftLeft)))
        assertEquals(EditorActions.REPLACE, mac.findAction(keyDown(Key.R, isMetaPressed = true)))
        assertEquals(RunActions.RUN, mac.findAction(keyDown(Key.R, isCtrlPressed = true)))
        assertEquals(EditorActions.DUPLICATE, mac.findAction(keyDown(Key.D, isMetaPressed = true)))
        assertEquals(RunActions.DEBUG, mac.findAction(keyDown(Key.D, isCtrlPressed = true)))
        assertNull(mac.findAction(keyDown(Key.One, isAltPressed = true)))
    }

    @Test
    fun everyPresetHasUniqueReachableBindingsOnBothPlatforms() {
        for (mac in listOf(true, false)) {
            for (preset in KeymapPreset.entries) {
                val manager = KeymapManager(mac)
                manager.applyFromSettings(KeymapSettings(preset = preset))
                val primary = preset.bindings(mac)
                assertEquals(ACTION_DISPLAY_NAMES.keys, primary.keys)
                assertEquals(primary, manager.getAllShortcuts(), "$preset mac=$mac")
                val chords = primary.entries.toList() + preset.alternates(mac).entries
                assertEquals(chords.size, chords.map { it.value }.distinct().size, "$preset mac=$mac")
                for ((action, chord) in chords) {
                    if (chord == doubleShift) continue
                    assertEquals(chord, chord.toSpec().toKeyboardShortcut())
                    val event = keyDown(chord.key, chord.ctrl, chord.meta, chord.alt, chord.shift)
                    assertEquals(action, manager.findAction(event), "$preset mac=$mac $chord")
                }
            }
        }
    }

    @Test
    fun rebindingRetiresBothDefaultChordsAndResetRestoresThem() {
        val manager = KeymapManager(mac = true)
        val action = NavigationActions.QUICK_DEFINITION
        val primary = keyDown(Key.Y, isMetaPressed = true)
        val alternate = keyDown(Key.Spacebar, isAltPressed = true)
        manager.setShortcut(action, KeyboardShortcut(Key.F4))
        assertNull(manager.findAction(primary))
        assertNull(manager.findAction(alternate))
        assertEquals(action, manager.findAction(keyDown(Key.F4)))
        manager.removeCustomShortcut(action)
        assertEquals(action, manager.findAction(primary))
        assertEquals(action, manager.findAction(alternate))
        assertNull(manager.findAction(keyDown(Key.F4)))
    }

    @Test
    fun switchPresetsWithoutLosingOverridesOrAdvertisingShadowedKeys() {
        val manager = KeymapManager(mac = false)
        manager.setShortcut(FileActions.SAVE, KeyboardShortcut(Key.P, ctrl = true))
        manager.applyFromSettings(manager.toSettings().copy(preset = KeymapPreset.VS_CODE))
        assertEquals(KeymapPreset.VS_CODE, manager.toSettings().preset)
        assertEquals(RunActions.DEBUG, manager.findAction(keyDown(Key.F5)))
        assertEquals(FileActions.SAVE, manager.findAction(keyDown(Key.P, isCtrlPressed = true)))
        assertNull(manager.getShortcut(NavigationActions.GOTO_FILE))
        assertNull(manager.findAction(keyDown(Key.S, isCtrlPressed = true)))
        manager.removeCustomShortcut(FileActions.SAVE)
        assertEquals(NavigationActions.GOTO_FILE, manager.findAction(keyDown(Key.P, isCtrlPressed = true)))
        manager.applyFromSettings(KeymapSettings(preset = KeymapPreset.CLASSIC))
        assertEquals(FileActions.SETTINGS, manager.findAction(keyDown(Key.Comma, isCtrlPressed = true)))
        assertNull(manager.findAction(keyDown(Key.F5)))
    }

    @Test
    fun unknownActionCannotTakeOverAnActiveShortcut() {
        val manager = KeymapManager(mac = false)
        val spec = KeyboardShortcut(Key.S, ctrl = true).toSpec()
        manager.applyFromSettings(KeymapSettings(mapOf("retired.action" to spec)))
        assertEquals(FileActions.SAVE, manager.findAction(keyDown(Key.S, isCtrlPressed = true)))
        assertEquals(spec, manager.toSettings().customShortcuts["retired.action"])
    }

    @Test
    fun doubleShiftRequiresTwoPlainTapsAndRespectsRebinding() {
        val manager = KeymapManager()
        val gesture = DoubleShiftGesture(manager)

        fun tap(now: Long): Boolean {
            assertFalse(gesture.onKeyEvent(keyDown(Key.ShiftLeft), now))
            return gesture.onKeyEvent(keyUp(Key.ShiftLeft), now)
        }

        assertFalse(tap(0))
        assertFalse(tap(500_000_000))
        assertTrue(tap(600_000_000))
        gesture.onKeyEvent(keyDown(Key.ShiftLeft))
        gesture.onKeyEvent(keyDown(Key.A, isShiftPressed = true))
        gesture.onKeyEvent(keyUp(Key.ShiftLeft))
        assertFalse(tap(700_000_000))
        manager.setShortcut(NavigationActions.SEARCH_EVERYWHERE, KeyboardShortcut(Key.F4))
        assertFalse(tap(800_000_000))
        assertFalse(tap(900_000_000))
        assertEquals(NavigationActions.SEARCH_EVERYWHERE, manager.findAction(keyDown(Key.F4)))
        manager.removeCustomShortcut(NavigationActions.SEARCH_EVERYWHERE)
        assertFalse(tap(1_000_000_000))
        assertTrue(tap(1_100_000_000))
    }

    @Test
    fun runningPlatformKeymapMatchesTheOs() {
        val mac = "Mac" in System.getProperty("os.name", "")

        assertEquals(mac, DefaultKeymap.isMac)
        assertEquals(DefaultKeymap.shortcutsFor(mac), DefaultKeymap.shortcuts)
        assertEquals(DefaultKeymap.alternateShortcutsFor(mac), DefaultKeymap.alternateShortcuts)
        assertEquals(DefaultKeymap.shortcuts, KeymapManager().getAllShortcuts())
    }

    @Test
    fun settingsShortcutCanBeReboundByTheKeymapPanel() {
        val default = requireNotNull(DefaultKeymap.getShortcut(FileActions.SETTINGS))

        assertEquals(default, default.toSpec().toKeyboardShortcut())
    }
}
