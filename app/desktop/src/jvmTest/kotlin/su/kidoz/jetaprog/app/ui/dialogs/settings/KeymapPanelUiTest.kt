package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.KeymapFile
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPanel
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.KeymapPresetControls
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KeymapPanelUiTest {
    @Test
    fun presetAndRebindPreviewInDarkTheme() = checkPanel(dark = true)

    @Test
    fun presetAndRebindPreviewInLightTheme() = checkPanel(dark = false)

    @Test
    fun lookupUsesPhysicalAlternativesAndRestoresTextAfterEscape() =
        runComposeUiTest {
            val findFocus = mutableStateOf(false)
            var pending by mutableStateOf(KeymapSettings(preset = KeymapPreset.VS_CODE))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalPanelFindFocus provides findFocus) {
                        KeymapPanel(
                            settings = pending,
                            modifier =
                                Modifier
                                    .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                    .background(LocalIntelliJColors.current.background),
                            onIntent = { error("Searching must not edit Settings") },
                        )
                    }
                }
            }
            onNode(hasSetTextAction()).performTextReplacement("Go to File")
            onNodeWithText("Find by Shortcut").performClick()
            val capture = onNodeWithText("Press a shortcut", substring = true)
            capture.assertIsFocused()
            runOnIdle { assertEquals(true, findFocus.value) }
            capture.performKeyInput { pressKey(Key.F1) }
            onNodeWithText("Command Palette").assertIsDisplayed()
            onNodeWithText("Go to Declaration").assertDoesNotExist()
            onNodeWithText("Go to File").assertDoesNotExist()
            onRoot().saveUiArtifacts("keymap-lookup-light")
            val again = onNodeWithText("Press another shortcut", substring = true)
            again.performKeyInput {
                withKeyDown(if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft) { pressKey(Key.F) }
            }
            onNodeWithText("Find").assertIsDisplayed()
            again.performKeyInput { pressKey(Key.F5) }
            onNodeWithText("Start debugging").assertIsDisplayed()
            runOnIdle { pending = pending.withShortcuts(RunActions.RUN, listOf(KeyboardShortcut(Key.F5).toSpec())) }
            onNodeWithText("Run").assertIsDisplayed()
            onNodeWithText("Start debugging").assertDoesNotExist()
            again.performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertEquals(false, findFocus.value) }
            onNodeWithText("Find by Shortcut").assertIsDisplayed()
            onNode(hasSetTextAction()).assertTextEquals("Go to File")
            onNodeWithText("Modify").assertIsDisplayed()
            onNodeWithText("Run").assertDoesNotExist()
        }

    @Test
    fun lookupShowsSharedPrefixesAndNarrowsToOneContinuation() =
        runComposeUiTest {
            val prefix = KeyboardShortcut(Key.K, ctrl = true)
            val one = prefix.copy(second = KeyboardShortcut(Key.A))
            val two = prefix.copy(second = KeyboardShortcut(Key.B))
            val parent =
                KeymapSettings.DEFAULT
                    .withShortcuts(RunActions.RUN, listOf(one.toSpec()))
                    .withShortcuts(RunActions.DEBUG, listOf(two.toSpec()))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    KeymapPanel(
                        settings = KeymapSettings.DEFAULT,
                        parent = parent,
                        modifier =
                            Modifier
                                .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        onIntent = { error("Searching must not edit Settings") },
                    )
                }
            }
            onNodeWithText("Find by Shortcut").performClick()
            onNodeWithText("Press a shortcut", substring = true).performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.K) }
            }
            onNodeWithText("Run").assertIsDisplayed()
            onNodeWithText("Start debugging").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-lookup-prefix-dark")
            onNodeWithText("Press the second key", substring = true).performKeyInput { pressKey(Key.B) }
            onNodeWithText("Start debugging").assertIsDisplayed()
            onNodeWithText("Run").assertDoesNotExist()
            val again = onNodeWithText("Press another shortcut", substring = true)
            again.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.K) }
                pressKey(Key.A)
            }
            onNodeWithText("Run").assertIsDisplayed()
            onNodeWithText("Start debugging").assertDoesNotExist()
            again.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.K) }
                pressKey(Key.Z)
            }
            onNodeWithText("No action uses this shortcut").assertIsDisplayed()
            again.performKeyInput {
                pressKey(Key.ShiftLeft)
                pressKey(Key.ShiftLeft)
            }
            onNodeWithText("Search Everywhere").assertIsDisplayed()
            onNodeWithText("Clear").performClick()
            onNodeWithText("Find by Shortcut").assertIsDisplayed()
            onNodeWithText("Undo").assertIsDisplayed()
        }

    @Test
    fun statusFiltersInLightTheme() = checkStatusFilters(dark = false)

    @Test
    fun statusFiltersInDarkTheme() = checkStatusFilters(dark = true)

    private fun checkStatusFilters(dark: Boolean) =
        runComposeUiTest {
            val parent = KeymapSettings(preset = KeymapPreset.VS_CODE, disabledActions = setOf(EditorActions.FIND))
            val shortcut = KeyboardShortcut(Key.F5).toSpec()
            val local = KeymapSettings.DEFAULT.withShortcuts(NavigationActions.GOTO_FILE, listOf(shortcut))
            var pending by mutableStateOf(local)
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    KeymapPanel(
                        settings = pending,
                        parent = parent,
                        modifier =
                            Modifier
                                .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        onIntent = {
                            check(it is SettingsIntent.ResetShortcut)
                            pending = pending.withShortcuts(it.action, emptyList())
                        },
                    )
                }
            }

            fun select(
                from: String,
                to: String,
            ) {
                onNodeWithContentDescription("Filter actions, $from, collapsed").performClick()
                onNodeWithText(to).performClick()
            }

            val theme = if (dark) "dark" else "light"
            select("All actions", "Customized")
            onNodeWithText("Go to File").assertIsDisplayed()
            onNodeWithText("Find").assertIsDisplayed()
            onNodeWithText("inherited").assertIsDisplayed()
            onNodeWithText("Start debugging").assertDoesNotExist()
            onNodeWithText("Reset").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-customized-$theme")
            onNode(hasSetTextAction()).performTextReplacement("Go to")
            onNodeWithText("Find").assertDoesNotExist()
            select("Customized", "Unassigned")
            onNodeWithText("No matching actions in Unassigned").assertIsDisplayed()
            onNode(hasSetTextAction()).performTextReplacement("")
            onNodeWithText("Go to File").assertDoesNotExist()
            onNodeWithText("Start debugging").assertIsDisplayed()
            onNodeWithText("Find").assertIsDisplayed()
            select("Unassigned", "Conflicting")
            onNodeWithText("Find").assertDoesNotExist()
            onNodeWithText("F5 overrides Start debugging").assertIsDisplayed()
            onNodeWithText("F5 is assigned to Go to File").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-conflicting-$theme")
            onNodeWithText("Find by Shortcut").performClick()
            onNodeWithText("Press a shortcut", substring = true).performKeyInput { pressKey(Key.F5) }
            onNodeWithText("Start debugging").assertIsDisplayed()
            onNodeWithText("Go to File").assertIsDisplayed()
            onNodeWithText("Press another shortcut", substring = true).performKeyInput { pressKey(Key.F1) }
            onNodeWithText("No matching actions in Conflicting").assertIsDisplayed()
            onNodeWithText("Clear").performClick()
            runOnIdle { assertEquals(local, pending) }
            onNodeWithText("Reset").performClick()
            onNodeWithText("No shortcut conflicts").assertIsDisplayed()
            select("Conflicting", "All actions")
            onNodeWithText("Undo").assertIsDisplayed()
            runOnIdle { assertEquals(KeymapSettings.DEFAULT, pending) }
        }

    @Test
    fun previewAndConfirmSharedShortcutReset() = checkResetPreview(dark = false, named = false)

    @Test
    fun previewAndConfirmNamedShortcutReset() = checkResetPreview(dark = true, named = true)

    private fun checkResetPreview(
        dark: Boolean,
        named: Boolean,
    ) = runComposeUiTest {
        val action = NavigationActions.GOTO_FILE
        val chord = KeyboardShortcut(Key.F4, second = KeyboardShortcut(Key.X))
        val keys = listOf(KeyboardShortcut(Key.F5).toSpec(), chord.toSpec())
        val base = KeymapSettings(preset = KeymapPreset.VS_CODE)
        val edited = base.withShortcuts(action, keys).unassign(EditorActions.FIND)
        val original = if (named) base.addProfile("Travel", edited.snapshot()) else edited
        var state by mutableStateOf(SettingsState(keymap = original))

        fun pending() = state.effectiveSettings.keymap
        var confirmations = 0
        setContent {
            JetaProgTheme(darkTheme = dark) {
                KeymapPanel(
                    settings = pending(),
                    canUndo = state.keymapHistory.canUndo,
                    canRedo = state.keymapHistory.canRedo,
                    scope = SettingsScope.WORKSPACE,
                    modifier =
                        Modifier
                            .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                            .background(LocalIntelliJColors.current.background),
                    onIntent = {
                        state =
                            when (it) {
                                SettingsIntent.ResetAllShortcuts -> {
                                    confirmations++
                                    state.editKeymap(pending().resetAllShortcuts())
                                }

                                SettingsIntent.UndoKeymap -> {
                                    state.undoKeymap()
                                }

                                SettingsIntent.RedoKeymap -> {
                                    state.redoKeymap()
                                }

                                else -> {
                                    error("Unexpected keymap edit $it")
                                }
                            }
                    },
                )
            }
        }
        onNode(hasSetTextAction()).performTextReplacement("Go to File")
        val undo = onNodeWithContentDescription("Undo keymap change")
        val redo = onNodeWithContentDescription("Redo keymap change")
        undo.assertIsNotEnabled()
        redo.assertIsNotEnabled()
        val reset = onNodeWithText("Reset All Shortcuts…")
        reset.performClick()
        val message = if (named) "Only the “Travel” preset" else "Remove overrides shared"
        onNodeWithText("Workspace · $message", substring = true).assertIsDisplayed()
        onNodeWithText("3 affected actions", substring = true).assertIsDisplayed()
        onNodeWithText("Go to File").assertIsDisplayed()
        onNodeWithText("Start debugging").assertIsDisplayed()
        onNodeWithText("Find").assertIsDisplayed()
        onNodeWithText("F5 / F4, X").assertIsDisplayed()
        onNodeWithText(base.resolveBindings().shortcutList(action)).assertIsDisplayed()
        onNodeWithText("F5").assertIsDisplayed()
        val theme = if (dark) "dark" else "light"
        onRoot().saveUiArtifacts("keymap-reset-$theme")
        onNodeWithText("Cancel").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        onNode(hasSetTextAction()).assertTextEquals("Go to File")
        reset.performClick()
        onNodeWithText("Cancel").performClick()
        runOnIdle {
            assertEquals(0, confirmations)
            assertEquals(original, pending())
        }
        reset.performClick()
        onNodeWithText("Reset All").performClick()
        runOnIdle {
            assertEquals(1, confirmations)
            assertEquals(original.activeProfile, pending().activeProfile)
            assertEquals(base.snapshot(), pending().snapshot())
        }
        reset.assertIsNotEnabled()
        onNode(hasSetTextAction()).assertTextEquals("Go to File")
        undo.assertIsEnabled()
        redo.assertIsNotEnabled()
        val primary = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
        onRoot().performKeyInput { withKeyDown(primary) { pressKey(Key.Z) } }
        runOnIdle { assertEquals(original, pending()) }
        undo.assertIsNotEnabled()
        redo.assertIsEnabled()
        onRoot().saveUiArtifacts("keymap-history-$theme")
        onRoot().performKeyInput { withKeyDown(primary) { withKeyDown(Key.ShiftLeft) { pressKey(Key.Z) } } }
        reset.assertIsNotEnabled()
        undo.performClick()
        runOnIdle { assertEquals(original, pending()) }
        redo.performClick()
        reset.assertIsNotEnabled()

        onNodeWithText("Duplicate").performClick()
        undo.assertIsNotEnabled()
        onRoot().performKeyInput { withKeyDown(primary) { pressKey(Key.Z) } }
        onNodeWithText("Cancel").performClick()
        undo.assertIsEnabled()
        val filter = onNode(hasSetTextAction())
        filter.performClick().performKeyInput { withKeyDown(primary) { pressKey(Key.Z) } }
        reset.assertIsNotEnabled()
        filter.performTextReplacement("Go to File")
        onNodeWithText("Modify").performClick()
        onNodeWithText("Press keys", substring = true).performKeyInput { withKeyDown(primary) { pressKey(Key.Z) } }
        onNodeWithText("Already used by Undo", substring = true).assertIsDisplayed()
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Find by Shortcut").performClick()
        onNodeWithText(
            "Press a shortcut",
            substring = true,
        ).performKeyInput { withKeyDown(primary) { pressKey(Key.Z) } }
        onNodeWithText("Undo").assertIsDisplayed()
        reset.assertIsNotEnabled()
    }

    @Test
    fun switchingProfileBasePreviewsBindingsAndOffersConflictReview() =
        runComposeUiTest {
            val action = NavigationActions.GOTO_FILE
            val key = KeyboardShortcut(Key.F5).toSpec()
            val profile = KeymapProfile(KeymapPreset.INTELLIJ, mapOf(action to listOf(key)))
            var pending by mutableStateOf(KeymapSettings.DEFAULT.addProfile("Work", profile))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    KeymapPanel(
                        settings = pending,
                        modifier =
                            Modifier
                                .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        onIntent = {
                            check(it is SettingsIntent.SetKeymapProfileBase)
                            pending = pending.changeProfileBase(it.name, it.base)
                        },
                    )
                }
            }

            val query = onNode(hasSetTextAction())
            query.performTextReplacement("Go to Declaration")
            onNodeWithText("1 override").assertIsDisplayed()
            onNodeWithContentDescription("Base layout, IntelliJ IDEA, collapsed").performClick()
            onNodeWithText("VS Code").performClick()
            onNodeWithContentDescription("Keymap preset, Work, collapsed").assertIsDisplayed()
            query.assertTextEquals("Go to Declaration")
            onNodeWithText("F12").assertIsDisplayed()
            onNodeWithText("Review 1 conflict").performClick()
            assertEquals("", query.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            onNodeWithText("Conflicting").assertIsDisplayed()
            onNodeWithText("F5 overrides Start debugging").assertIsDisplayed()
            onNodeWithText("F5 is assigned to Go to File").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-base-conflicts")

            onNodeWithContentDescription("Base layout, VS Code, collapsed").performClick()
            onNodeWithText("JetaProg Classic").performClick()
            onNodeWithText("No shortcut conflicts").assertIsDisplayed()
            onNodeWithText("Review 1 conflict").assertDoesNotExist()
            runOnIdle { assertEquals(profile.copy(base = KeymapPreset.CLASSIC), pending.selectedProfile) }
        }

    @Test
    fun renamePresetInDarkTheme() = checkRename(dark = true)

    @Test
    fun renamePresetInLightTheme() = checkRename(dark = false)

    private fun checkRename(dark: Boolean) =
        runComposeUiTest {
            val profile = KeymapProfile(KeymapPreset.CLASSIC, mapOf(EditorActions.FIND to emptyList()))
            val parent = KeymapSettings.DEFAULT.addProfile("Home", profile)
            val original = KeymapSettings.DEFAULT.addProfile("Travel", profile).addProfile("Work", profile)
            var pending by mutableStateOf(KeymapSettings.DEFAULT)
            val theme = if (dark) "dark" else "light"
            val width = if (dark) Dimensions.settingsTreeBreakpoint else Dimensions.dialogSettingsWidth
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Column(
                        Modifier
                            .width((width - Dimensions.dialogSettingsNavWidth).dp)
                            .background(LocalIntelliJColors.current.background),
                    ) {
                        KeymapPresetControls(
                            settings = pending,
                            parent = parent,
                            resolved = pending.resolve(parent),
                            onIntent = {
                                check(it is SettingsIntent.RenameKeymapProfile)
                                pending = pending.renameProfile(it.name, it.newName)
                            },
                            onPreviewReset = { error("Unexpected reset") },
                            onCompare = { error("Unexpected comparison") },
                        )
                    }
                }
            }
            val open = onNodeWithText("Rename…")
            onNodeWithText("Home").assertIsDisplayed()
            open.assertDoesNotExist()
            onNodeWithText("Base layout").assertDoesNotExist()
            runOnIdle { pending = KeymapSettings(preset = KeymapPreset.INTELLIJ) }
            open.assertDoesNotExist()
            onNodeWithText("Base layout").assertDoesNotExist()
            runOnIdle { pending = original }
            onNodeWithText("Work").assertIsDisplayed()
            val base = onNodeWithContentDescription("Base layout, JetaProg Classic, collapsed")
            base.assertIsDisplayed().assertIsEnabled()
            onNodeWithText("Reset All Shortcuts…").assertIsDisplayed()
            open.assertIsDisplayed().performClick()
            base.assertIsNotEnabled()
            val field = onNode(hasSetTextAction())
            val save = onNodeWithText("Rename")
            field.assertIsFocused().assertTextEquals("Work")
            save.assertIsNotEnabled()
            field.performTextReplacement("    ")
            save.assertIsNotEnabled()
            for (taken in listOf("travel", " HOME ", "VS Code")) {
                field.performTextReplacement(taken)
                onNodeWithText("This preset name is already in use.").assertIsDisplayed()
                save.assertIsNotEnabled()
                field.performKeyInput { pressKey(Key.Enter) }
            }
            field.performTextReplacement("Office")
            field.performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertEquals(original, pending) }
            open.performClick()
            field.assertTextEquals("Work").performTextReplacement("WORK")
            save.assertIsEnabled().performClick()
            onNodeWithText("WORK").assertIsDisplayed()
            open.performClick()
            field.performTextReplacement("  Office  ")
            onRoot().saveUiArtifacts("keymap-rename-$theme")
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Office").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-renamed-$theme")
            runOnIdle {
                assertEquals(listOf("Travel", "Office"), pending.profiles.keys.toList())
                assertEquals(profile, pending.selectedProfile)
            }
        }

    @Test
    fun createDuplicateExportImportAndConfirmRemoval() =
        runComposeUiTest {
            val root = Files.createTempDirectory("keymap-controls")
            val path = root.resolve("layout.json")
            val xml = root.resolve("layout.xml")
            var selection = path
            val key = KeyboardShortcut(Key.F4).toSpec()
            var pending by mutableStateOf(KeymapSettings.DEFAULT.withShortcuts("editor.find", listOf(key)))
            try {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        Column(
                            Modifier
                                .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        ) {
                            KeymapPresetControls(
                                settings = pending,
                                parent = KeymapSettings.DEFAULT,
                                resolved = pending.resolve(KeymapSettings.DEFAULT),
                                onIntent = {
                                    pending =
                                        when (it) {
                                            is SettingsIntent.AddKeymapProfile -> {
                                                pending.addProfile(it.name, it.profile)
                                            }

                                            is SettingsIntent.RemoveKeymapProfile -> {
                                                pending.removeProfile(it.name)
                                            }

                                            else -> {
                                                error("Unexpected keymap intent")
                                            }
                                        }
                                },
                                onPreviewReset = { error("Unexpected reset") },
                                onCompare = { error("Unexpected comparison") },
                                chooseFile = { if (it?.endsWith(".xml") == true) xml else selection },
                            )
                        }
                    }
                }
                onNodeWithText("Duplicate").performClick()
                onNode(hasSetTextAction()).assertIsFocused().performTextReplacement("Laptop")
                onNodeWithText("Create").performClick()
                runOnIdle { assertEquals(listOf(key), pending.snapshot().shortcuts["editor.find"]) }
                onNodeWithText("Export JSON…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Exported layout.json").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals("Laptop", KeymapFile.read(path).name)
                onNodeWithText("Export XML…").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("Exported layout.xml").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals("Laptop", KeymapFile.read(xml).name)
                onNodeWithText("New").performClick()
                onNode(hasSetTextAction()).performTextReplacement("laptop")
                onNodeWithText("Create").assertIsNotEnabled()
                onNode(hasSetTextAction()).performTextReplacement("Clean")
                onNodeWithText("Create").performClick()
                runOnIdle { assertEquals(emptyMap(), pending.snapshot().shortcuts) }
                onNodeWithText("Import…").performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Import").fetchSemanticsNodes().isNotEmpty() }
                onRoot().saveUiArtifacts("keymap-import")
                runOnIdle { assertEquals("Clean", pending.activeProfile) }
                onNodeWithText("Import").performClick()
                runOnIdle {
                    assertEquals("Laptop 2", pending.activeProfile)
                    assertEquals(pending.profiles["Laptop"], pending.snapshot())
                }
                onNodeWithText("Delete…").performClick()
                onNodeWithText("Cancel").performClick()
                onNodeWithText("Laptop 2").assertIsDisplayed()
                onNodeWithText("Delete…").performClick()
                onNodeWithText("Delete").performClick()
                runOnIdle { assertEquals(setOf("Laptop", "Clean"), pending.profiles.keys) }
                selection = xml
                val plugin = """<action id="MissingPlugin"/>"""
                Files.writeString(xml, Files.readString(xml).replace("</keymap>", "$plugin</keymap>"))
                onNodeWithText("Import…").performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Import").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Skipped unsupported actions (1).").assertIsDisplayed()
                onRoot().saveUiArtifacts("keymap-import-xml")
                onNodeWithText("Import").performClick()
                runOnIdle {
                    assertEquals("Laptop 2", pending.activeProfile)
                    assertEquals(listOf(key), pending.snapshot().shortcuts["editor.find"])
                }
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    @Test
    fun confirmPrefixConflictMovesAllAffectedCustomKeysTogether() =
        runComposeUiTest {
            val prefix = KeyboardShortcut(Key.F4)
            val one = prefix.copy(second = KeyboardShortcut(Key.A))
            val two = prefix.copy(second = KeyboardShortcut(Key.B))
            val alternative = KeyboardShortcut(Key.F6)
            val original =
                KeymapSettings.DEFAULT
                    .withShortcuts(RunActions.RUN, listOf(one.toSpec(), alternative.toSpec()))
                    .withShortcuts(RunActions.DEBUG, listOf(two.toSpec()))
            var pending by mutableStateOf(original)
            var edits = 0
            setContent {
                JetaProgTheme(darkTheme = true) {
                    KeymapPanel(
                        settings = pending,
                        onIntent = {
                            check(it is SettingsIntent.SetShortcut)
                            edits++
                            pending = pending.withShortcuts(it.action, listOf(it.spec) + it.additional, it.displaced)
                        },
                    )
                }
            }
            onNode(hasSetTextAction()).performTextReplacement("Go to File")
            onNodeWithText("Add").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.F4) }
            onNodeWithText("Run (F4, A)", substring = true).assertIsDisplayed()
            onNodeWithText("Start debugging (F4, B)", substring = true).assertIsDisplayed()
            runOnIdle { assertEquals(original, pending) }
            onNodeWithText("Reassign").performClick()
            runOnIdle {
                assertEquals(1, edits)
                val bindings = pending.resolveBindings()
                assertEquals(listOf(alternative), bindings.keys(RunActions.RUN))
                assertEquals(emptyList(), bindings.keys(RunActions.DEBUG))
                val target = NavigationActions.GOTO_FILE
                assertEquals(original.resolveBindings().keys(target) + prefix, bindings.keys(target))
            }
            onNode(hasSetTextAction()).performTextReplacement("Start debugging")
            onNodeWithText("Unassigned").assertIsDisplayed()
            onNodeWithText("Reset").assertIsDisplayed()
        }

    private fun checkPanel(dark: Boolean) =
        runComposeUiTest {
            var pending by mutableStateOf(KeymapSettings.DEFAULT)
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    KeymapPanel(
                        settings = pending,
                        modifier =
                            Modifier
                                .width((Dimensions.dialogSettingsWidth - Dimensions.dialogSettingsNavWidth).dp)
                                .background(LocalIntelliJColors.current.background),
                        onIntent = {
                            pending =
                                when (it) {
                                    is SettingsIntent.SetKeymapPreset -> {
                                        pending.copy(preset = it.preset, activeProfile = null)
                                    }

                                    is SettingsIntent.AddKeymapProfile -> {
                                        pending.addProfile(it.name, it.profile)
                                    }

                                    is SettingsIntent.SelectKeymapProfile -> {
                                        pending.copy(activeProfile = it.name)
                                    }

                                    is SettingsIntent.SetShortcut -> {
                                        pending.withShortcuts(it.action, listOf(it.spec) + it.additional, it.displaced)
                                    }

                                    is SettingsIntent.UnassignShortcut -> {
                                        pending.unassign(it.action)
                                    }

                                    is SettingsIntent.ResetShortcut -> {
                                        pending.withShortcuts(it.action, emptyList())
                                    }

                                    else -> {
                                        error("Unexpected keymap intent")
                                    }
                                }
                        },
                    )
                }
            }
            val theme = if (dark) "dark" else "light"
            onRoot().saveUiArtifacts("keymap-$theme")
            onNode(hasSetTextAction()).performTextReplacement("Go to File")
            onNodeWithText("IntelliJ IDEA").performClick()
            onNodeWithText("VS Code").performClick()
            runOnIdle { assertEquals(KeymapPreset.VS_CODE, pending.preset) }
            val presetKey = if (DefaultKeymap.isMac) "⌘P" else "Ctrl+P"
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText("Remove").performClick()
            onNodeWithText("Unassigned").assertIsDisplayed()
            onNodeWithText("Remove").assertDoesNotExist()
            onNodeWithText("Add").assertDoesNotExist()
            onNodeWithText("Modify").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-$theme-unassigned")
            onNodeWithText("Reset").performClick()
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).assertIsFocused().performKeyInput {
                pressKey(Key.F5)
            }
            val conflict = onNodeWithText("Already used by Start debugging", substring = true)
            conflict.assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-$theme-conflict")
            runOnIdle { assertEquals(emptyMap(), pending.customShortcuts) }
            conflict.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Reassign").assertDoesNotExist()
            runOnIdle { assertEquals(emptyMap(), pending.customShortcuts) }
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.F5) }
            onNodeWithText("Reassign").performClick()
            runOnIdle {
                val bindings = pending.resolveBindings()
                assertEquals(NavigationActions.GOTO_FILE, bindings.owner(KeyboardShortcut(Key.F5)))
                assertEquals(emptyList(), bindings.keys(RunActions.DEBUG))
            }
            onNodeWithText("Add").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.F5) }
            onNodeWithText("This action already uses", substring = true).assertIsDisplayed()
            onNodeWithText("Reassign").assertDoesNotExist()
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Reset").performClick()
            runOnIdle { assertEquals(RunActions.DEBUG, pending.resolveBindings().owner(KeyboardShortcut(Key.F5))) }
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.F5) }
            onNodeWithText("Already used by", substring = true).performKeyInput {
                withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.F4) } }
            }
            val custom = KeyboardShortcut(Key.F4, ctrl = true, shift = true)
            runOnIdle { assertEquals(custom.toSpec(), pending.customShortcuts[NavigationActions.GOTO_FILE]) }
            onNodeWithText(custom.toDisplayString(DefaultKeymap.isMac)).assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-$theme-custom")
            onNodeWithText("Reset").performClick()
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Modify").assertIsDisplayed()
            onNodeWithText("Add").performClick()
            onNodeWithText("Two steps").performClick()
            val recorder = onNodeWithText("Press the first", substring = true)
            recorder.assertIsFocused().performKeyInput {
                withKeyDown(Key.CtrlLeft) { withKeyDown(Key.AltLeft) { pressKey(Key.F4) } }
            }
            onRoot().saveUiArtifacts("keymap-$theme-recording")
            onNodeWithText("Press the second", substring = true).assertIsFocused().performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.C) }
            }
            val sequence =
                KeyboardShortcut(Key.F4, ctrl = true, alt = true, second = KeyboardShortcut(Key.C, ctrl = true))
            val action = NavigationActions.GOTO_FILE
            runOnIdle { assertEquals(listOf(sequence.toSpec()), pending.additionalShortcuts[action]) }
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText(sequence.toDisplayString(DefaultKeymap.isMac)).assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-$theme-sequence")
            onAllNodesWithText("Remove")[0].performClick()
            runOnIdle {
                assertEquals(sequence.toSpec(), pending.customShortcuts[action])
                assertEquals(emptyMap(), pending.additionalShortcuts)
            }
            onNodeWithText("Remove").performClick()
            onNodeWithText("Unassigned").assertIsDisplayed()
            runOnIdle {
                assertEquals(setOf(action), pending.disabledActions)
                assertEquals(emptyMap(), pending.customShortcuts)
                assertEquals(emptyMap(), pending.additionalShortcuts)
            }
            onNodeWithText("Reset").performClick()
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText("Inherit").performClick()
            runOnIdle { assertEquals(KeymapSettings.DEFAULT, pending) }

            onNodeWithText("Duplicate").performClick()
            onNodeWithText("Create").performClick()
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.F4) }
            onNodeWithText("IntelliJ IDEA copy").performClick()
            onNodeWithText("VS Code").performClick()
            onNodeWithText(presetKey).assertIsDisplayed()
            onNodeWithText("VS Code").performClick()
            onNodeWithText("IntelliJ IDEA copy").performClick()
            onNodeWithText("F4").assertIsDisplayed()
            onRoot().saveUiArtifacts("keymap-$theme-named")
            onNodeWithText("Remove").performClick()
            onNodeWithText("Unassigned").assertIsDisplayed()
            runOnIdle {
                assertEquals(emptyList(), pending.selectedProfile?.shortcuts?.get(action))
                assertEquals(emptySet(), pending.disabledActions)
            }
            onNodeWithText("Modify").performClick()
            onNodeWithText("Press keys", substring = true).performKeyInput { pressKey(Key.F6) }
            onNodeWithText("F6").assertIsDisplayed()
            onNodeWithText("Reset").performClick()
            runOnIdle { assertEquals(emptyMap(), pending.selectedProfile?.shortcuts) }
        }
}
