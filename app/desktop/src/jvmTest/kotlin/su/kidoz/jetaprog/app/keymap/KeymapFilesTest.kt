package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings
import su.kidoz.jetaprog.settings.model.ShortcutSpec
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeymapFilesTest {
    private val action = NavigationActions.GOTO_FILE
    private val first = KeyboardShortcut(Key.F4)
    private val sequence =
        KeyboardShortcut(Key.K, ctrl = true, alt = true, second = KeyboardShortcut(Key.C, ctrl = true))
    private val keys = listOf(first.toSpec(), sequence.toSpec())
    private val profile = KeymapProfile(KeymapPreset.VS_CODE, mapOf(action to keys))
    private val user = KeymapSettings.DEFAULT.addProfile("Travel", profile)

    @Test
    fun exportAndImportOnlyTheDisplayedLayoutWithAllKeys() =
        withFile { path ->
            val other = user.addProfile("Private", KeymapProfile(KeymapPreset.CLASSIC))
            val current = other.copy(activeProfile = "Travel")
            KeymapFile("Travel", current.snapshot()).write(path)
            val text = Files.readString(path)
            assertFalse(text.contains("Private"))
            assertTrue(text.contains("version"))
            val imported = KeymapFile.read(path)
            assertEquals("Travel", imported.name)
            assertEquals(profile, imported.profile)
            val loaded = KeymapSettings.DEFAULT.addProfile("Imported", imported.profile)
            val manager = KeymapManager(mac = false)
            manager.applyFromSettings(loaded)
            assertEquals(listOf(first, sequence), manager.getShortcuts(action))
            assertEquals(RunActions.DEBUG, manager.findAction(keyDown(Key.F5)))
            assertEquals(loaded, manager.toSettings())
        }

    @Test
    fun selectionRoundTripsOnlyTheDisplayedKeysWithoutAddingBaseDifferencesOrDisplacedDefaults() =
        withFile { path ->
            val continuation = sequence.copy(second = KeyboardShortcut(Key.X))
            val custom = listOf(KeyboardShortcut(Key.F2).toSpec(), continuation.toSpec())
            val source =
                user
                    // Go to File already owns sequence, so the comparison hides this blocked alternative.
                    .withShortcuts(EditorActions.FIND, custom + sequence.toSpec())
                    .unassign(EditorActions.REPLACE)
                    .resolveBindings()
            assertEquals(action, source.owner(sequence))
            val included = listOf(EditorActions.FIND, EditorActions.REPLACE, RunActions.DEBUG, ToolWindowActions.AGENT)
            val file = KeymapFile.fromSelection("Travel", source, included)
            file.write(path, selectionOnly = true)
            val json = KeymapFile.read(path)
            assertEquals("Travel selection", json.name)
            assertEquals(KeymapPreset.VS_CODE, json.profile.base)
            assertEquals(included.toSet(), json.profile.shortcuts.keys)
            assertEquals(custom, json.profile.shortcuts[EditorActions.FIND])
            assertEquals(emptyList(), json.profile.shortcuts[EditorActions.REPLACE])
            assertEquals(listOf(KeyboardShortcut(Key.F5).toSpec()), json.profile.shortcuts[RunActions.DEBUG])

            val xml = path.resolveSibling("selected.xml")
            val warnings = mutableListOf<String>()
            file.write(xml, selectionOnly = true, warn = warnings::add)
            assertTrue(warnings.single().contains("JetaProg-only"))
            val imported = KeymapFile.read(xml) { error(it) }
            assertEquals(KeymapPreset.INTELLIJ, imported.profile.base)
            assertEquals(json.profile.shortcuts - ToolWindowActions.AGENT, imported.profile.shortcuts)
        }

    @Test
    fun selectionRejectsEmptyExportsAndPreservesAnExistingFileIfNoActionsMapToXml() =
        withFile { path ->
            val source = user.resolveBindings()
            assertFailsWith<IllegalArgumentException> { KeymapFile.fromSelection("Work", source, emptyList()) }
            val file = KeymapFile.fromSelection("Work", source, listOf(ToolWindowActions.AGENT))
            val xml = path.resolveSibling("old.xml")
            Files.writeString(xml, "untouched")
            assertFailsWith<IllegalArgumentException> { file.write(xml, replace = true, selectionOnly = true) }
            assertEquals("untouched", Files.readString(xml))
        }

    @Test
    fun allBuiltInBindingsCanBeExportedAsExplicitSelections() =
        withFile { path ->
            val xml = path.resolveSibling("actions.xml")
            for (base in KeymapPreset.entries) {
                val source = KeymapSettings(preset = base).resolveBindings()
                val file = KeymapFile.fromSelection(base.label, source, ACTION_DISPLAY_NAMES.keys.toList())
                file.write(path, replace = true, selectionOnly = true)
                assertEquals(file, KeymapFile.read(path))
                file.write(xml, replace = true, selectionOnly = true)
                val mapped = file.profile.shortcuts.filterKeys { it in ideaActions.values }
                assertEquals(mapped, KeymapFile.read(xml).profile.shortcuts)
            }
        }

    @Test
    fun existingFilesRequireAnExplicitReplacement() =
        withFile { path ->
            Files.writeString(path, "old")
            val file = KeymapFile("Travel", profile)
            assertFailsWith<FileAlreadyExistsException> { file.write(path) }
            assertEquals("old", Files.readString(path))
            file.write(path, replace = true)
            assertEquals(file, KeymapFile.read(path))
        }

    @Test
    fun invalidFilesAndConflictingBindingsAreRejected() =
        withFile { path ->
            val file = KeymapFile("Travel", profile)
            val plainLetter = listOf(KeyboardShortcut(Key.R).toSpec())
            val collision = keys + sequence.copy(second = null).toSpec()
            val invalid =
                listOf(
                    file.copy(version = 99),
                    file.copy(name = "  "),
                    file.copy(profile = profile.copy(shortcuts = mapOf("missing" to keys))),
                    file.copy(profile = profile.copy(shortcuts = mapOf(action to listOf(ShortcutSpec(-1))))),
                    file.copy(profile = profile.copy(shortcuts = mapOf(action to plainLetter))),
                    file.copy(profile = profile.copy(shortcuts = mapOf(action to keys, FileActions.SAVE to keys))),
                    file.copy(profile = profile.copy(shortcuts = mapOf(action to collision))),
                )
            for (document in invalid) {
                Files.writeString(path, Json.encodeToString(document))
                assertFailsWith<IllegalArgumentException> { KeymapFile.read(path) }
            }
            Files.writeString(path, "{")
            assertFailsWith<IllegalArgumentException> { KeymapFile.read(path) }
            Files.write(path, ByteArray(1024 * 1024 + 1))
            assertFailsWith<IllegalArgumentException> { KeymapFile.read(path) }
        }

    @Test
    fun inheritedEditsAndLocalProfilesDoNotMutateTheParent() {
        val projectKey = KeyboardShortcut(Key.F6).toSpec()
        val workspace = KeymapSettings.DEFAULT.withShortcuts(action, listOf(projectKey))
        assertEquals(listOf(projectKey), workspace.resolve(user).snapshot().shortcuts[action])
        assertEquals(profile, workspace.withShortcuts(action, emptyList()).resolve(user).snapshot())
        val clean = workspace.addProfile("Local", KeymapProfile(KeymapPreset.CLASSIC))
        assertTrue(
            clean
                .resolve(user)
                .snapshot()
                .shortcuts
                .isEmpty(),
        )
        assertEquals(profile, user.snapshot())
        val removed = clean.removeProfile("Local")
        assertNull(removed.activeProfile)
        assertEquals("Travel", removed.resolve(user).activeProfile)
        assertEquals(user, user.addProfile(" TRAVEL ", KeymapProfile(KeymapPreset.CLASSIC)))
    }

    private fun withFile(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("keymap-test")
        try {
            block(directory.resolve("layout.json"))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
