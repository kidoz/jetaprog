package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.KeyStroke
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdeaKeymapXmlTest {
    @Test
    fun overridesRoundTripWithAlternativesChordsAndDoubleShift() =
        withXml { path ->
            Files.writeString(
                path,
                """
                <keymap version="1" name="Édition &amp; &quot;Tools&quot;" parent="Mac OS X 10.5+">
                  <action id="GotoFile">
                    <keyboard-shortcut first-keystroke="control alt K" second-keystroke="shift SLASH"/>
                    <keyboard-shortcut first-keystroke="meta shift F12"/>
                  </action>
                  <action id="SearchEverywhere">
                    <keyboard-gesture-shortcut keystroke="shift SHIFT" modifier="dblClick"/>
                  </action>
                  <action id="${'$'}Undo"><keyboard-shortcut first-keystroke="ctrl alt Z"/></action>
                  <action id="Find"><keyboard-shortcut first-keystroke="control F"/></action>
                  <action id="Find"/>
                </keymap>
                """.trimIndent(),
            )
            val file = KeymapFile.read(path) { error(it) }
            assertEquals("Édition & \"Tools\"", file.name)
            val manager = KeymapManager()
            val settings = KeymapSettings.DEFAULT.addProfile(file.name, file.profile)
            manager.applyFromSettings(settings)
            assertNull(manager.getShortcut(EditorActions.FIND))
            assertTrue(manager.isCustomized(EditorActions.FIND))
            assertEquals(settings, manager.toSettings())
            assertEquals(doubleShift, manager.getShortcut(NavigationActions.SEARCH_EVERYWHERE))
            assertEquals(KeyboardShortcut(Key.Z, ctrl = true, alt = true), manager.getShortcut(EditorActions.UNDO))
            val chord =
                KeyboardShortcut(Key.K, ctrl = true, alt = true, second = KeyboardShortcut(Key.Slash, shift = true))
            assertEquals(
                listOf(chord, KeyboardShortcut(Key.F12, shift = true, meta = true)),
                manager.getShortcuts(NavigationActions.GOTO_FILE),
            )
            file.write(path, replace = true) { error(it) }
            val xml = Files.readString(path)
            assertTrue(xml.contains("id=\"GotoFile\""))
            assertTrue(xml.contains("second-keystroke=\"shift SLASH\""))
            assertTrue(xml.contains("modifier=\"dblClick\""))
            assertFalse(xml.contains("GotoClass"))
            assertEquals(file, KeymapFile.read(path))
            val json = path.resolveSibling("layout.json")
            file.write(json)
            assertEquals(file, KeymapFile.read(json))
            manager.removeCustomShortcut(EditorActions.FIND)
            assertNotNull(manager.getShortcut(EditorActions.FIND))
        }

    @Test
    fun skippedBindingsNeverEraseDefaultsOrBecomeSingleKeys() =
        withXml { path ->
            Files.writeString(
                path,
                """
                <keymap name="Portable" parent="Other">
                  <action id="Plugin.Action"/>
                  <action id="GotoFile"><mouse-shortcut keystroke="button4"/></action>
                  <action id="Find"><keyboard-shortcut first-keystroke="F3"/></action>
                  <action id="Find">
                    <keyboard-shortcut first-keystroke="ctrl L" second-keystroke="NUMPAD9"/>
                    <keyboard-shortcut first-keystroke="L"/>
                    <keyboard-shortcut first-keystroke="F4"/>
                  </action>
                </keymap>
                """.trimIndent(),
            )
            val warnings = mutableListOf<String>()
            val file = KeymapFile.read(path, warnings::add)
            assertEquals(KeymapPreset.INTELLIJ, file.profile.base)
            assertEquals(mapOf(EditorActions.FIND to listOf(KeyboardShortcut(Key.F4).toSpec())), file.profile.shortcuts)
            assertTrue(warnings.any { it.contains("parent") })
            assertTrue(warnings.any { it.contains("actions (1)") })
            assertTrue(warnings.any { it.contains("shortcuts (3)") })
        }

    @Test
    fun otherLayoutsPreserveEffectiveMappedKeysAndReportLocalActions() =
        withXml { path ->
            for (base in KeymapPreset.entries) {
                val local = mapOf(ToolWindowActions.AGENT to listOf(KeyboardShortcut(Key.F4).toSpec()))
                val warnings = mutableListOf<String>()
                KeymapFile("Test", KeymapProfile(base, local)).write(path, replace = true, warn = warnings::add)
                assertTrue(warnings.single().contains("JetaProg-only"))
                val profile = KeymapFile.read(path) { error(it) }.profile
                val imported = KeymapSettings.DEFAULT.addProfile("Copy", profile).resolveBindings()
                val original = KeymapSettings(preset = base).resolveBindings()
                for (action in ideaActions.values) {
                    assertEquals(original.keys(action), imported.keys(action), "$base $action")
                }
            }
        }

    @Test
    fun allKeysHaveDistinctSwingNames() {
        for (key in ASSIGNABLE_KEYS) {
            val stroke = KeyboardShortcut(key, ctrl = true, shift = true, alt = true, meta = true)
            assertNotNull(KeyStroke.getKeyStroke(stroke.ideaStroke()), stroke.ideaStroke())
            assertEquals(stroke, parseIdeaStroke(stroke.ideaStroke()))
        }
        assertEquals(ideaActions.size, ideaActions.values.distinct().size)
        assertTrue(ideaActions.values.all { it in ACTION_DISPLAY_NAMES })
    }

    @Test
    fun malformedUnsafeAndConflictingKeymapsAreRejected() =
        withXml { path ->
            val same = """<keyboard-shortcut first-keystroke="F4"/>"""
            val invalid =
                listOf(
                    "<keymap>",
                    """<keymap name="Test" version="9"/>""",
                    """<application name="Test"/>""",
                    """<!DOCTYPE keymap [<!ENTITY x "test">]><keymap name="&x;"/>""",
                    """<keymap name="Test"><action id="Unsupported"/></keymap>""",
                    """<keymap name="Test"><action/></keymap>""",
                    """<keymap name="Test"><action id="Find">$same</action><action id="Replace">$same</action></keymap>""",
                )
            for (xml in invalid) {
                Files.writeString(path, xml)
                assertFailsWith<IllegalArgumentException>(xml) { KeymapFile.read(path) }
            }
        }

    private fun withXml(block: (Path) -> Unit) {
        val root = Files.createTempDirectory("idea-keymap")
        try {
            block(root.resolve("layout.XML"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
