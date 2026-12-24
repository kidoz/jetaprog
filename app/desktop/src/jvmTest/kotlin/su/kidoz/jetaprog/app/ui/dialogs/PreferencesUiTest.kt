package su.kidoz.jetaprog.app.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.dialogs.configuration.RunConfigurationDialog
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsDialog
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.SettingField
import su.kidoz.jetaprog.settings.model.Theme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PreferencesUiTest {
    @Test
    fun searchStartsFocusedAndEscapeClearsTheQueryBeforeClosing() =
        runComposeUiTest {
            val state = mutableStateOf(SettingsState(isVisible = true))
            val actions = mutableListOf<SettingsIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    SettingsDialog(state.value, { action ->
                        actions += action
                        when (action) {
                            is SettingsIntent.Search -> state.value = state.value.copy(searchQuery = action.query)
                            SettingsIntent.ClearSearch -> state.value = state.value.copy(searchQuery = "")
                            else -> Unit
                        }
                    })
                }
            }
            val search = onNodeWithContentDescription("Search settings")
            search.assertIsFocused().performTextInput("trailing whitespace")
            search.performKeyInput { pressKey(Key.Enter) }
            runOnIdle {
                assertEquals(
                    SettingsIntent.SelectSubItem("Trim Trailing Whitespace", SettingsCategory.EDITOR),
                    actions.last(),
                )
            }
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("Clear search").assertDoesNotExist()
            runOnIdle { assertEquals(SettingsIntent.ClearSearch, actions.last()) }
            search.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertEquals(SettingsIntent.Cancel, actions.last()) }
        }

    @Test
    fun workspaceShowsTheInheritedSizeAndClearsTheFocusedDraftWhenInheriting() =
        runComposeUiTest {
            val user = AllSettings.DEFAULT.copy(appearance = AppearanceSettings(fontSize = 18))
            val state =
                mutableStateOf(
                    SettingsState(
                        isVisible = true,
                        activeScope = SettingsScope.WORKSPACE,
                        otherLayers = mapOf(SettingsScope.USER to user),
                    ),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    SettingsDialog(state.value, { action ->
                        val raw = state.value.effectiveSettings
                        if (action is SettingsIntent.SetFontSize) {
                            val updated = raw.copy(appearance = raw.appearance.copy(fontSize = action.size))
                            state.value = state.value.copy(pendingChanges = SettingField.FONT_SIZE.pin(updated))
                        } else if (action is SettingsIntent.Inherit) {
                            state.value = state.value.copy(pendingChanges = action.field.inherit(raw))
                        }
                    })
                }
            }
            val field = onNodeWithContentDescription("Font Size")
            field.assertTextEquals("18").performTextReplacement("14")
            field.assertTextEquals("14")
            onNodeWithContentDescription("Inherit Font Size").performClick()
            field.assertTextEquals("18")
            onNodeWithText("Using 18 from User").assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasText("Using 18 from User"))).saveUiArtifacts("settings-inherited")
        }

    @Test
    fun selectingBundledFontsUpdatesThePreviewBeforeApplying() =
        runComposeUiTest {
            val state =
                mutableStateOf(SettingsState(isVisible = true, appearance = AppearanceSettings(theme = Theme.LIGHT)))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    SettingsDialog(state.value, { action ->
                        val current = state.value.appearance
                        if (action is SettingsIntent.SetFontFamily) {
                            state.value =
                                state.value.copy(
                                    appearance = current.copy(fontFamily = action.fontFamily),
                                    hasUnsavedChanges = true,
                                )
                        } else if (action is SettingsIntent.SetFontLigatures) {
                            state.value =
                                state.value.copy(
                                    appearance = current.copy(fontLigatures = action.enabled),
                                    hasUnsavedChanges = true,
                                )
                        }
                    })
                }
            }
            for (name in listOf("Iosevka", "Fira Code")) {
                onNodeWithContentDescription("Font Family,", substring = true).performClick()
                onNodeWithText(name).performClick()
                onNodeWithText(name).assertIsDisplayed()
                assertEquals(name, state.value.appearance.fontFamily)
            }
            onNodeWithContentDescription("Font Ligatures").performClick()
            runOnIdle { assertTrue(state.value.appearance.fontLigatures) }
            onNode(isRoot() and hasAnyDescendant(hasText("Fira Code"))).saveUiArtifacts("font-preview-light")
        }

    @Test
    fun switchingScopesAndResettingRequireAnExplicitChoice() =
        runComposeUiTest {
            val actions = mutableListOf<SettingsIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    SettingsDialog(SettingsState(isVisible = true, hasUnsavedChanges = true), actions::add)
                }
            }
            onNodeWithText("User").assertIsSelected().performClick()
            onNodeWithText("Workspace").performClick()
            onNode(hasText("Cancel") and isFocused()).performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Discard").assertDoesNotExist()
            runOnIdle { assertTrue(actions.isEmpty()) }
            onNodeWithText("Workspace").performClick()
            onNodeWithText("Discard").performClick()
            runOnIdle {
                assertEquals(
                    listOf<SettingsIntent>(SettingsIntent.SetScope(SettingsScope.WORKSPACE)),
                    actions,
                )
            }
            onNodeWithText("Reset to Defaults").performClick()
            onNodeWithText("Reset User settings?").assertIsDisplayed()
            runOnIdle { assertEquals(1, actions.size) }
            onNodeWithText("Reset").performClick()
            runOnIdle { assertEquals(SettingsIntent.ResetToDefaults, actions.last()) }
        }

    @Test
    fun closingDirtySettingsOffersSave() =
        runComposeUiTest {
            val actions = mutableListOf<SettingsIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    SettingsDialog(SettingsState(isVisible = true, hasUnsavedChanges = true), actions::add)
                }
            }
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Save").performClick()
            runOnIdle { assertEquals(listOf<SettingsIntent>(SettingsIntent.ApplyAndClose), actions) }
        }

    private val sample =
        RunConfiguration(
            id = ConfigurationId("atlas"),
            name = "Atlas",
            type = ConfigurationType.APPLICATION,
            settings = ConfigurationSettings.Application("/bin/atlas"),
        )

    @Test
    fun typeSearchSupportsNoResultsEscapeAndKeyboardSelection() =
        runComposeUiTest {
            val created = mutableListOf<ConfigurationType>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    configuration(null, onCreate = created::add)
                }
            }
            val search = onNodeWithContentDescription("Choose a configuration type")
            search.assertIsFocused().performTextInput("missing")
            onNodeWithText("No matching types").assertIsDisplayed()
            search.performKeyInput {
                pressKey(Key.Enter)
                pressKey(Key.Escape)
            }
            runOnIdle { assertTrue(created.isEmpty()) }
            search.performTextInput("cargo")
            search.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Cargo Build").assertIsSelected()
            onNode(isRoot() and hasAnyDescendant(hasText("Run/Debug Configurations")), useUnmergedTree = true)
                .saveUiArtifacts("configuration-filter")
            search.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(listOf(ConfigurationType.CARGO_BUILD), created) }
        }

    @Test
    fun addMenuFiltersTypesAndSavesFromTheKeyboard() =
        runComposeUiTest {
            val created = mutableListOf<ConfigurationType>()
            val requests = mutableListOf<Pair<String, Boolean>>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    configuration(
                        current = sample,
                        onCreate = created::add,
                        onSave = { draft, close -> requests += draft.name to close },
                    )
                }
            }
            onNodeWithContentDescription("Add configuration").performClick()
            val search = onNodeWithContentDescription("Choose a configuration type")
            search.assertIsFocused().performTextInput("Python")
            search.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(listOf(ConfigurationType.PYTHON), created) }
            val name = onNodeWithContentDescription("Name:")
            name.performTextReplacement("New name")
            name.performKeyInput {
                keyDown(Key.CtrlLeft)
                pressKey(Key.S)
                keyUp(Key.CtrlLeft)
            }
            runOnIdle { assertEquals(listOf("New name" to false), requests) }
        }

    @Test
    fun configurationValidatesNamesAndSeparatesApplyFromOk() =
        runComposeUiTest {
            val requests = mutableListOf<Pair<String, Boolean>>()
            val active = mutableStateOf(sample)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    configuration(active.value, onSave = { draft, close ->
                        requests += draft.name to close
                        active.value = draft
                    })
                }
            }
            onNodeWithText("Apply").assertIsNotEnabled()
            val field = onNodeWithContentDescription("Name:")
            field.assertIsFocused().performTextReplacement("   ")
            onNodeWithText("Enter a configuration name.").assertIsDisplayed()
            onNodeWithText("OK").assertIsNotEnabled()
            field.performTextReplacement("Server")
            onNodeWithText("This name is already in use. Choose another name.").assertIsDisplayed()
            onNodeWithText("Apply").assertIsNotEnabled()
            onNode(isRoot() and hasAnyDescendant(hasText("Run/Debug Configurations")), useUnmergedTree = true)
                .saveUiArtifacts("configuration-duplicate")
            field.performTextReplacement("Atlas development")
            onNodeWithText("Apply").performClick()
            onNodeWithText("Apply").assertIsNotEnabled()
            field.performTextReplacement("Atlas local")
            onNodeWithText("OK").performClick()
            runOnIdle { assertEquals(listOf("Atlas development" to false, "Atlas local" to true), requests) }
        }

    @Test
    fun cargoRunEditsPackagesAndQuotedArgumentsInBothThemes() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val current =
                sample.copy(
                    type = ConfigurationType.CARGO_RUN,
                    settings = ConfigurationSettings.CargoRun(bin = "tool"),
                )
            val saved = mutableListOf<ConfigurationSettings>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    configuration(current, onSave = { draft, _ -> saved.add(draft.settings) })
                }
            }
            onNodeWithContentDescription("Package:").performTextReplacement("tools")
            val example = onNodeWithContentDescription("Example:")
            example.performTextReplacement("demo")
            onNodeWithText("Apply").assertIsNotEnabled()
            example.performTextReplacement("")
            onNodeWithContentDescription("Program arguments:").performTextReplacement("--name \"two words\"")
            onNodeWithContentDescription("Features:").performTextReplacement("fast trace")
            val dialog =
                onNode(isRoot() and hasAnyDescendant(hasText("Run/Debug Configurations")), useUnmergedTree = true)
            dialog.saveUiArtifacts("cargo-dark")
            runOnIdle { dark.value = false }
            dialog.saveUiArtifacts("cargo-light")
            onNodeWithText("Apply").performClick()
            runOnIdle {
                assertEquals(
                    ConfigurationSettings.CargoRun(
                        bin = "tool",
                        packageName = "tools",
                        programArguments = listOf("--name", "two words"),
                        features = listOf("fast", "trace"),
                    ),
                    saved.single(),
                )
            }
        }

    @Test
    fun cancellationPreservesEditsAndDeletionNeedsConfirmation() =
        runComposeUiTest {
            val deletes = mutableListOf<ConfigurationId>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    configuration(sample, onDelete = deletes::add)
                }
            }
            val field = onNodeWithContentDescription("Name:")
            field.performTextReplacement("Edited")
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Discard configuration changes?").assertIsDisplayed()
            onNode(hasText("Cancel") and hasAnySibling(hasText("Discard"))).assertIsFocused().performClick()
            field.assertTextEquals("Edited")
            onNodeWithContentDescription("Delete configuration").performClick()
            onNodeWithText("Delete configuration?").assertIsDisplayed()
            runOnIdle { assertTrue(deletes.isEmpty()) }
            onNodeWithText("Delete").performClick()
            runOnIdle { assertEquals(listOf(sample.id), deletes) }
        }

    @Composable
    private fun configuration(
        current: RunConfiguration?,
        onCreate: (ConfigurationType) -> Unit = {},
        onSave: (RunConfiguration, Boolean) -> Unit = { _, _ -> error("Unexpected save") },
        onDelete: (ConfigurationId) -> Unit = { error("Unexpected delete") },
    ) {
        RunConfigurationDialog(
            state =
                ConfigurationState(
                    configurations =
                        listOfNotNull(
                            current,
                            sample.copy(id = ConfigurationId("server"), name = "Server"),
                        ),
                    editingConfiguration = current,
                    isDialogOpen = true,
                ),
            onSave = onSave,
            onDelete = onDelete,
            onDuplicate = {},
            onCreateNew = onCreate,
            onCreateRecommended = {},
            onSelect = {},
            onClose = { error("Unexpected close") },
        )
    }
}
