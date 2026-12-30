package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Unit tests for resolving a key event to the shell action it triggers
 * ([IdeActions.onKeyEvent]): the File and Run menus and the tool windows, once
 * per press, on both platforms.
 */
class IdeActionsTest {
    @Test
    fun fileMenuChordsTriggerTheirMenuActions() {
        classicResolvers().forEach { (platform, actions) ->
            assertEquals(FileActions.SAVE, actions.tap(Key.S, isCtrlPressed = true), platform)
            assertEquals(FileActions.SAVE, actions.tap(Key.S, isMetaPressed = true), platform)
            assertEquals(
                FileActions.SAVE_AS,
                actions.tap(Key.S, isCtrlPressed = true, isShiftPressed = true),
                platform,
            )
            assertEquals(FileActions.OPEN_FILE, actions.tap(Key.O, isCtrlPressed = true), platform)
            assertEquals(
                FileActions.OPEN_PROJECT,
                actions.tap(Key.O, isCtrlPressed = true, isShiftPressed = true),
                platform,
            )
            assertEquals(
                FileActions.REMOTE_DASHBOARD,
                actions.tap(Key.D, isCtrlPressed = true, isAltPressed = true, isShiftPressed = true),
                platform,
            )
            assertEquals(FileActions.SETTINGS, actions.tap(Key.Comma, isCtrlPressed = true), platform)
            assertEquals(FileActions.SETTINGS, actions.tap(Key.Comma, isMetaPressed = true), platform)
        }
    }

    @Test
    fun runMenuChordsTriggerTheirMenuActions() {
        classicResolvers().forEach { (platform, actions) ->
            assertEquals(RunActions.RUN, actions.tap(Key.F10, isShiftPressed = true), platform)
            assertEquals(
                RunActions.REMOTE,
                actions.tap(Key.F10, isCtrlPressed = true, isAltPressed = true, isShiftPressed = true),
                platform,
            )
            assertEquals(RunActions.DEBUG, actions.tap(Key.F9, isShiftPressed = true), platform)
            assertEquals(RunActions.STOP, actions.tap(Key.F2, isCtrlPressed = true), platform)
            assertEquals(RunActions.STOP, actions.tap(Key.F2, isMetaPressed = true), platform)
        }
    }

    @Test
    fun terminalTakesAltF12OnEveryPlatform() {
        classicResolvers().forEach { (platform, actions) ->
            assertEquals(ToolWindowActions.TERMINAL, actions.tap(Key.F12, isAltPressed = true), platform)
        }
    }

    @Test
    fun agentSessionsCycleWithCtrlTabOnEveryPlatform() {
        classicResolvers().forEach { (platform, actions) ->
            assertEquals(AgentActions.NEXT_SESSION, actions.tap(Key.Tab, isCtrlPressed = true), platform)
            assertEquals(
                AgentActions.PREVIOUS_SESSION,
                actions.tap(Key.Tab, isCtrlPressed = true, isShiftPressed = true),
                platform,
            )
            assertEquals(AgentActions.NEXT_SESSION, actions.tap(Key.Tab, isMetaPressed = true), platform)
            // Tab and Shift+Tab stay with the composer's menu and mode switching.
            assertNull(actions.tap(Key.Tab), platform)
            assertNull(actions.tap(Key.Tab, isShiftPressed = true), platform)
        }
    }

    @Test
    fun nextUnseenAgentSessionTakesCtrlShiftGOnEveryPlatform() {
        classicResolvers().forEach { (platform, actions) ->
            val expected = AgentActions.NEXT_UNSEEN
            assertEquals(expected, actions.tap(Key.G, isCtrlPressed = true, isShiftPressed = true), platform)
            assertEquals(expected, actions.tap(Key.G, isMetaPressed = true, isShiftPressed = true), platform)
            // G stays with typing, on its own and with one modifier.
            assertNull(actions.tap(Key.G), platform)
            assertNull(actions.tap(Key.G, isCtrlPressed = true), platform)
            assertNull(actions.tap(Key.G, isShiftPressed = true), platform)
        }
    }

    @Test
    fun inboxShortcutUsesTheEffectiveKeymapAndLeavesTypingAlone() {
        for (mac in listOf(true, false)) {
            val manager = KeymapManager(mac)
            val actions = IdeActions(manager)

            fun paletteKey() = actions.tap(Key.P, isCtrlPressed = !mac, isMetaPressed = mac, isAltPressed = true)
            assertEquals(AgentActions.PALETTE, paletteKey())
            manager.setShortcut(AgentActions.PALETTE, KeyboardShortcut(Key.F8, alt = true, shift = true))
            assertNull(paletteKey())
            assertEquals(AgentActions.PALETTE, actions.tap(Key.F8, isShiftPressed = true, isAltPressed = true))

            fun inboxKey() = actions.tap(Key.I, isCtrlPressed = !mac, isMetaPressed = mac, isAltPressed = true)
            assertEquals(AgentActions.INBOX, inboxKey())
            assertNull(actions.tap(Key.I))
            manager.setShortcut(AgentActions.INBOX, KeyboardShortcut(Key.F9, alt = true, shift = true))
            assertNull(inboxKey())
            assertEquals(AgentActions.INBOX, actions.tap(Key.F9, isShiftPressed = true, isAltPressed = true))
        }
    }

    @Test
    fun classicToolWindowsTakeAltDigitsAndCtrlDigits() {
        val actions = classicResolvers().last().second

        stripeKeys.forEach { (action, key) ->
            assertEquals(action, actions.tap(key, isAltPressed = true), "Alt+$key")
            assertEquals(action, actions.tap(key, isCtrlPressed = true), "Ctrl+$key")
        }
    }

    @Test
    fun classicMacOSToolWindowsTakeCmdDigitsAndLeaveOptionForTyping() {
        val actions = classicResolvers().first().second

        stripeKeys.forEach { (action, key) ->
            assertNull(actions.tap(key, isAltPressed = true), "Option+$key must keep typing characters")
            assertEquals(action, actions.tap(key, isMetaPressed = true), "Cmd+$key")
        }
    }

    @Test
    fun keyUpAndUnboundChordsTriggerNothing() {
        val actions = IdeActions(KeymapManager(mac = false))

        assertNull(actions.onKeyEvent(keyUp(Key.S, isCtrlPressed = true)))
        assertNull(actions.onKeyEvent(keyDown(Key.S)))
        assertNull(actions.onKeyEvent(keyDown(Key.F10)))
        assertNull(actions.onKeyEvent(keyDown(Key.F10, isShiftPressed = true, isCtrlPressed = true)))
        assertNull(actions.onKeyEvent(keyDown(Key.One)))
        assertNull(actions.onKeyEvent(keyDown(Key.Three, isAltPressed = true)))
        assertEquals(ToolWindowActions.DEBUG, actions.onKeyEvent(keyDown(Key.Five, isAltPressed = true)))
    }

    @Test
    fun chordsOfOtherHandlersAreLeftAlone() {
        val actions = IdeActions(KeymapManager(mac = false))

        // Navigation keeps Ctrl+N, Ctrl+Shift+N, Ctrl+Shift+A and File Structure on Ctrl+F12.
        assertNull(actions.tap(Key.N, isCtrlPressed = true))
        assertNull(actions.tap(Key.N, isCtrlPressed = true, isShiftPressed = true))
        assertNull(actions.tap(Key.A, isCtrlPressed = true, isShiftPressed = true))
        assertNull(actions.tap(Key.F12, isCtrlPressed = true))
        // The editor's own Ctrl+F, Ctrl+R, Ctrl+D and Ctrl+Space are not shell actions either.
        assertNull(actions.tap(Key.F, isCtrlPressed = true))
        assertNull(actions.tap(Key.R, isCtrlPressed = true))
        assertNull(actions.tap(Key.D, isCtrlPressed = true))
        assertNull(actions.tap(Key.Spacebar, isCtrlPressed = true))
    }

    @Test
    fun customShortcutWinsForItsChord() {
        val keymap = KeymapManager(mac = true)
        keymap.setShortcut(ToolWindowActions.AGENT, KeyboardShortcut(Key.Nine, alt = true))

        assertEquals(ToolWindowActions.AGENT, IdeActions(keymap).tap(Key.Nine, isAltPressed = true))
    }

    @Test
    fun everyShellActionHasADefaultChordAndAName() {
        listOf(true, false).forEach { mac ->
            val bound = DefaultKeymap.shortcutsFor(mac).keys + DefaultKeymap.alternateShortcutsFor(mac).keys

            IdeActions.ALL.forEach { action ->
                assertTrue(action in bound, "mac=$mac, unbound: $action")
                assertTrue(ACTION_DISPLAY_NAMES.containsKey(action), "unnamed: $action")
            }
        }
    }

    @Test
    fun aHeldChordActsOncePerPress() {
        val actions = IdeActions(KeymapManager(mac = false))
        val press = keyDown(Key.One, isAltPressed = true)
        val release = keyUp(Key.One, isAltPressed = true)

        assertEquals(ToolWindowActions.PROJECT, actions.onKeyEvent(press))
        // The platform repeats the key-down while the key is held and sends one key-up at the end.
        repeat(3) { assertNull(actions.onKeyEvent(press), "auto-repeat toggled the tool window again") }
        assertTrue(actions.isShortcut(press), "the caller must still consume the repeat")

        assertNull(actions.onKeyEvent(release))
        assertEquals(ToolWindowActions.PROJECT, actions.onKeyEvent(press), "the next press acts again")
    }

    @Test
    fun releasingTheKeyArmsTheChordAgain() {
        val actions = IdeActions(KeymapManager(mac = true))
        val save = keyDown(Key.S, isMetaPressed = true)

        assertEquals(FileActions.SAVE, actions.onKeyEvent(save))
        assertNull(actions.onKeyEvent(keyUp(Key.S, isMetaPressed = true)))
        assertEquals(FileActions.SAVE, actions.onKeyEvent(save))
    }

    @Test
    fun aKeyUpLostToAnotherWindowDoesNotSwallowTheNextPress() {
        val actions = IdeActions(KeymapManager(mac = true))

        assertEquals(FileActions.SAVE, actions.onKeyEvent(keyDown(Key.S, isMetaPressed = true)))
        // The focus left the window while S was held, so its key-up never arrived.
        assertNull(actions.onKeyEvent(keyDown(Key.MetaLeft)))
        assertEquals(FileActions.SAVE, actions.onKeyEvent(keyDown(Key.S, isMetaPressed = true)))
    }

    @Test
    fun pressingAnotherKeyInBetweenStartsANewChord() {
        val actions = IdeActions(KeymapManager(mac = false))

        assertEquals(ToolWindowActions.PROJECT, actions.onKeyEvent(keyDown(Key.One, isAltPressed = true)))
        // Holding One, the user taps another key: what follows is a new chord, not auto-repeat.
        assertNull(actions.onKeyEvent(keyDown(Key.Tab)))
        assertNull(actions.onKeyEvent(keyUp(Key.Tab)))
        assertEquals(ToolWindowActions.PROJECT, actions.onKeyEvent(keyDown(Key.One, isAltPressed = true)))
    }

    @Test
    fun isShortcutCoversShellChordsOnly() {
        val actions = IdeActions(KeymapManager(mac = true))

        assertTrue(actions.isShortcut(keyDown(Key.S, isMetaPressed = true)))
        assertFalse(actions.isShortcut(keyUp(Key.S, isMetaPressed = true)))
        assertFalse(actions.isShortcut(keyDown(Key.S)))
        assertFalse(actions.isShortcut(keyDown(Key.N, isMetaPressed = true)), "navigation is not a shell chord")
    }
}

/** The left tool windows and the digit of their stripe key. */
private val stripeKeys: Map<String, Key> =
    mapOf(
        ToolWindowActions.PROJECT to Key.One,
        ToolWindowActions.FIND_IN_FILES to Key.Two,
        ToolWindowActions.DEBUG to Key.Four,
        ToolWindowActions.VCS to Key.Six,
        ToolWindowActions.DATABASE to Key.Seven,
        ToolWindowActions.AGENT to Key.Eight,
    )

/** Classic retains the earlier menu keys and both primary modifier aliases. */
private fun classicResolvers(): List<Pair<String, IdeActions>> =
    listOf("macOS" to true, "Windows/Linux" to false).map { (platform, mac) ->
        val manager = KeymapManager(mac)
        manager.applyFromSettings(KeymapSettings(preset = KeymapPreset.CLASSIC))
        platform to IdeActions(manager)
    }

/** Presses [key] with the given modifiers, releases it, and returns what the press resolved to. */
private fun IdeActions.tap(
    key: Key,
    isCtrlPressed: Boolean = false,
    isMetaPressed: Boolean = false,
    isAltPressed: Boolean = false,
    isShiftPressed: Boolean = false,
): String? {
    val action = onKeyEvent(keyDown(key, isCtrlPressed, isMetaPressed, isAltPressed, isShiftPressed))
    onKeyEvent(keyUp(key, isCtrlPressed, isMetaPressed, isAltPressed, isShiftPressed))
    return action
}
