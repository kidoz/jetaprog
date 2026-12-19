package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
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
    fun menuShortcutsAreBoundToTheirActionsOnEveryPlatform() {
        val advertised =
            mapOf(
                FileActions.SAVE to KeyboardShortcut(Key.S, ctrl = true),
                FileActions.SAVE_AS to KeyboardShortcut(Key.S, ctrl = true, shift = true),
                FileActions.OPEN_FILE to KeyboardShortcut(Key.O, ctrl = true),
                FileActions.OPEN_PROJECT to KeyboardShortcut(Key.O, ctrl = true, shift = true),
                FileActions.SETTINGS to KeyboardShortcut(Key.Comma, ctrl = true),
                RunActions.RUN to KeyboardShortcut(Key.F10, shift = true),
                RunActions.DEBUG to KeyboardShortcut(Key.F9, shift = true),
                RunActions.STOP to KeyboardShortcut(Key.F2, ctrl = true),
                RunActions.TOGGLE_BREAKPOINT to KeyboardShortcut(Key.F8, ctrl = true),
                ToolWindowActions.TERMINAL to KeyboardShortcut(Key.F12, alt = true),
            )

        keymapsPerPlatform().forEach { (platform, manager, mac) ->
            advertised.forEach { (action, shortcut) ->
                assertEquals(shortcut, DefaultKeymap.shortcutsFor(mac)[action], "$platform: $action")
                assertEquals(shortcut, manager.getShortcut(action), "$platform: $action")
            }
        }
    }

    @Test
    fun toolWindowChordsFollowThePlatform() {
        val stripeKeys =
            mapOf(
                ToolWindowActions.PROJECT to Key.One,
                ToolWindowActions.FIND_IN_FILES to Key.Two,
                ToolWindowActions.DEBUG to Key.Four,
                ToolWindowActions.VCS to Key.Six,
                ToolWindowActions.DATABASE to Key.Seven,
                ToolWindowActions.AGENT to Key.Eight,
            )
        val mac = KeymapManager(mac = true)
        val elsewhere = KeymapManager(mac = false)

        stripeKeys.forEach { (action, key) ->
            // Option+digit types characters on macOS, so the tool windows live on Ctrl/Cmd+digit there.
            assertEquals(KeyboardShortcut(key, ctrl = true), mac.getShortcut(action), "macOS: $action")
            assertEquals(action, mac.findAction(keyDown(key, isCtrlPressed = true)), "macOS Ctrl+$key")
            assertEquals(action, mac.findAction(keyDown(key, isMetaPressed = true)), "macOS Cmd+$key")
            assertNull(mac.findAction(keyDown(key, isAltPressed = true)), "macOS Option+$key must keep typing")

            assertEquals(KeyboardShortcut(key, alt = true), elsewhere.getShortcut(action), "Windows/Linux: $action")
            assertEquals(action, elsewhere.findAction(keyDown(key, isAltPressed = true)), "Alt+$key")
            assertEquals(action, elsewhere.findAction(keyDown(key, isCtrlPressed = true)), "Ctrl+$key")
        }

        assertTrue(DefaultKeymap.alternateShortcutsFor(mac = true).isEmpty(), "macOS has no second chords")
        assertEquals(
            stripeKeys.mapValues { (_, key) -> KeyboardShortcut(key, ctrl = true) },
            DefaultKeymap.alternateShortcutsFor(mac = false),
        )
    }

    @Test
    fun ctrlF12StaysFileStructureWhileTerminalTakesAltF12() {
        keymapsPerPlatform().forEach { (platform, manager, _) ->
            assertEquals(
                NavigationActions.FILE_STRUCTURE,
                manager.findAction(keyDown(Key.F12, isCtrlPressed = true)),
                platform,
            )
            assertEquals(
                NavigationActions.FILE_STRUCTURE,
                manager.findAction(keyDown(Key.F12, isMetaPressed = true)),
                platform,
            )
            assertEquals(
                ToolWindowActions.TERMINAL,
                manager.findAction(keyDown(Key.F12, isAltPressed = true)),
                platform,
            )
        }
    }

    @Test
    fun noTwoActionsShareADefaultChord() {
        listOf(true, false).forEach { mac ->
            val chords = DefaultKeymap.shortcutsFor(mac).values + DefaultKeymap.alternateShortcutsFor(mac).values
            val shared =
                chords
                    .groupingBy { it }
                    .eachCount()
                    .filterValues { it > 1 }
                    .keys

            assertEquals(chords.size, chords.distinct().size, "mac=$mac, chords bound to more than one action: $shared")
        }
    }

    @Test
    fun shortcutTextMatchesTheMenuLabels() {
        keymapsPerPlatform().forEach { (platform, manager, mac) ->
            assertEquals("Ctrl+,", manager.getShortcut(FileActions.SETTINGS)?.toDisplayString(), platform)
            assertEquals("Alt+F12", manager.getShortcut(ToolWindowActions.TERMINAL)?.toDisplayString(), platform)
            assertEquals("Ctrl+S", manager.getShortcut(FileActions.SAVE)?.toDisplayString(), platform)
            assertEquals("Shift+F10", manager.getShortcut(RunActions.RUN)?.toDisplayString(), platform)
            // The View menu prints the tool-window chord in effect: Ctrl/Cmd+digit on macOS.
            assertEquals(
                if (mac) "Ctrl+1" else "Alt+1",
                manager.getShortcut(ToolWindowActions.PROJECT)?.toDisplayString(),
                platform,
            )
        }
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

/** The default keymaps of both platforms, each with its name, so that assertions run on each. */
private fun keymapsPerPlatform(): List<Triple<String, KeymapManager, Boolean>> =
    listOf(
        Triple("macOS", KeymapManager(mac = true), true),
        Triple("Windows/Linux", KeymapManager(mac = false), false),
    )
