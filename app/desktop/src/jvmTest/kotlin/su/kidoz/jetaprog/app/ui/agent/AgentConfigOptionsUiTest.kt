package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentConfigOptionsUiTest {
    @Test
    fun booleanCheckboxUsesConfirmedStateAndSupportsKeyboardChangesInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                val option =
                    AgentConfigOption(
                        "compact",
                        "Auto compact",
                        "",
                        emptyList(),
                        description = "Compact the conversation automatically",
                        booleanValue = false,
                    )
                val state =
                    mutableStateOf(
                        AgentUiState(
                            connection = AgentConnection.CONNECTED,
                            configOptions = listOf(option),
                        ),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(264.dp, 650.dp)) {
                            AgentSurfaceContent(state.value, { intents += it }, showRail = false)
                        }
                    }
                }
                onNodeWithContentDescription("Session settings").performClick()
                onNodeWithContentDescription("Auto compact: Off").performClick()
                onNodeWithText("Compact the conversation automatically").assertIsDisplayed()
                val checkbox = onNodeWithContentDescription("Auto compact")
                checkbox.assertIsOff()
                checkbox.performSemanticsAction(SemanticsActions.RequestFocus)
                checkbox.performKeyInput { pressKey(Key.Enter) }
                assertEquals(
                    listOf(AgentIntent.SetBooleanConfigOption("compact", true)),
                    intents.filterIsInstance<AgentIntent.SetBooleanConfigOption>(),
                )
                onNodeWithContentDescription("Session settings").performClick()
                onNodeWithContentDescription("Auto compact: Off").assertIsDisplayed()
                runOnIdle { state.value = state.value.copy(changingConfigId = "compact") }
                onNodeWithContentDescription("Session settings").assertIsNotEnabled()
                runOnIdle {
                    state.value =
                        state.value.copy(
                            changingConfigId = null,
                            configOptions = listOf(option.copy(booleanValue = true)),
                        )
                }
                onNodeWithContentDescription("Session settings").performClick()
                onNodeWithContentDescription("Auto compact: On").performClick()
                onNodeWithContentDescription("Auto compact").assertIsOn()
                onAllNodes(isRoot())[1].saveUiArtifacts("agent-config-boolean-$dark")
                onNodeWithContentDescription("Auto compact").performClick()
                assertEquals(
                    AgentIntent.SetBooleanConfigOption("compact", false),
                    intents.filterIsInstance<AgentIntent.SetBooleanConfigOption>().last(),
                )
            }
        }
    }

    @Test
    fun headerFiltersLargeCatalogByNameGroupAndIdWithoutChangingTheDraft() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val choices =
                    List(60) { index ->
                        val name = if (index in 10..11) "Shared" else "Model $index"
                        AgentConfigValue("team/$index", name, group = if (index < 12) "Local" else "Cloud")
                    }
                val model = AgentConfigOption("engine", "Model", "team/58", choices, category = "model")
                val effort =
                    AgentConfigOption(
                        "thinking",
                        "Reasoning",
                        "low",
                        listOf(AgentConfigValue("low", "Low"), AgentConfigValue("high", "High")),
                        category = "thought_level",
                    )
                val state =
                    mutableStateOf(
                        AgentUiState(
                            connection = AgentConnection.CONNECTED,
                            sessionReady = true,
                            configOptions = listOf(model, effort),
                            composerInput = "Keep this draft",
                        ),
                    )
                val intents = mutableListOf<AgentIntent>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(264.dp, 650.dp)) {
                            AgentSurfaceContent(state.value, { intents += it }, showRail = false)
                        }
                    }
                }
                val header = onNodeWithContentDescription("Choose model: Model 58")
                header.performClick()
                val search = onNodeWithContentDescription("Search models")
                search.assertIsDisplayed()
                onNodeWithContentDescription("Current model").assertIsDisplayed()
                onAllNodes(isRoot())[1].saveUiArtifacts("agent-model-search-$dark")
                search.performTextReplacement("missing")
                onNodeWithText("No matching models").assertIsDisplayed()
                search.performKeyInput { pressKey(Key.Enter) }
                search.performTextReplacement("LOCAL")
                onNodeWithText("Model 0").assertIsDisplayed()
                search.performTextReplacement("TEAM/11")
                onNodeWithText("team/11").assertIsDisplayed()
                onNodeWithText("team/10").assertDoesNotExist()
                search.performTextReplacement("shared")
                onNodeWithText("team/10").assertIsDisplayed()
                onAllNodes(isRoot())[1].saveUiArtifacts("agent-model-filter-$dark")
                search.performKeyInput {
                    pressKey(Key.DirectionDown)
                    pressKey(Key.Enter)
                }
                assertEquals(
                    listOf(AgentIntent.SetConfigOption("engine", "team/11")),
                    intents.filterIsInstance<AgentIntent.SetConfigOption>(),
                )
                header.performClick()
                onNodeWithText("Reasoning: Low").performClick()
                onNodeWithText("High").performClick()
                assertEquals(AgentIntent.SetConfigOption("thinking", "high"), intents.last())
                runOnIdle { state.value = state.value.copy(configOptions = listOf(model)) }
                header.performClick()
                onNodeWithText("Reasoning: Low").assertDoesNotExist()
                search.performKeyInput { pressKey(Key.Escape) }
                search.assertDoesNotExist()
                onNodeWithText("Keep this draft").assertIsDisplayed()
                assertTrue(intents.none { it is AgentIntent.Send })
                runOnIdle { state.value = state.value.copy(isStreaming = true) }
                header.assertIsNotEnabled()
            }
        }
    }

    @Test
    fun emptyZCodeSessionExplainsSetupAndNewChatOffersConnection() {
        runComposeUiTest {
            val state =
                mutableStateOf(
                    AgentUiState(connection = AgentConnection.CONNECTED, agent = AgentOption("zcode", "ZCode")),
                )
            setContent { JetaProgTheme { AgentSurfaceContent(state.value, {}, showRail = false) } }
            onNodeWithText("Connect").assertIsDisplayed()
            runOnIdle { state.value = state.value.copy(sessionReady = true) }
            onNodeWithText("Connect").assertDoesNotExist()
            onNodeWithText("In ZCode", substring = true).assertIsDisplayed()
            runOnIdle {
                val choices = listOf(AgentConfigValue("team/text", "Text"))
                val option = AgentConfigOption("model", "Model", "", choices, category = "model")
                state.value = state.value.copy(configOptions = listOf(option))
            }
            onNodeWithText("In ZCode", substring = true).assertDoesNotExist()
            onNodeWithContentDescription("Choose model: No model selected").assertIsDisplayed()
        }
    }

    @Test
    fun modelWithoutASelectionRemainsSelectableInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                val choices = listOf(AgentConfigValue("team/text", "Text"))
                val option = AgentConfigOption("model", "Model", "", choices, category = "model")
                val state = AgentUiState(connection = AgentConnection.CONNECTED, configOptions = listOf(option))
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        AgentSurfaceContent(state, { intents += it }, showRail = false)
                    }
                }
                onNodeWithText("No model selected").assertIsDisplayed()
                onNodeWithContentDescription("Session settings").performClick()
                onAllNodes(isRoot())[1].saveUiArtifacts("agent-model-unselected-$dark")
                onNodeWithContentDescription("Model: No model selected").performClick()
                onNodeWithText("Text").performClick()
                assertEquals(
                    listOf(AgentIntent.SetConfigOption("model", "team/text")),
                    intents.filterIsInstance<AgentIntent.SetConfigOption>(),
                )
            }
        }
    }

    @Test
    fun agentConfigurationReplacesLegacyControlsAndExposesGroupedKeyboardChoices() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                val state =
                    mutableStateOf(
                        AgentUiState(
                            connection = AgentConnection.CONNECTED,
                            agent = AgentOption("claude", "Claude"),
                            composerInput = "Keep this draft",
                            configOptions =
                                listOf(
                                    AgentConfigOption(
                                        "engine",
                                        "Model",
                                        "fast",
                                        listOf(
                                            AgentConfigValue(
                                                "fast",
                                                "A very long model name with extended context",
                                                group = "Available models",
                                            ),
                                            AgentConfigValue(
                                                "deep",
                                                "Deep",
                                                "More detailed analysis",
                                                "Available models",
                                            ),
                                        ),
                                        "Choose the session model",
                                        "model",
                                    ),
                                    AgentConfigOption(
                                        "effort",
                                        "Effort",
                                        "medium",
                                        listOf(AgentConfigValue("medium", "Medium")),
                                    ),
                                    AgentConfigOption("extra", "Extra", "off", listOf(AgentConfigValue("off", "Off"))),
                                ),
                            mode = ModeOption("legacy", "Legacy"),
                            availableModels = listOf(ModelOption("old", "Old model", "Old model")),
                            model = ModelOption("old", "Old model", "Old model"),
                        ),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(264.dp, 650.dp)) {
                            AgentSurfaceContent(state.value, { intents += it }, showRail = false)
                        }
                    }
                }
                onNodeWithContentDescription("Session mode: Legacy").assertDoesNotExist()
                onNodeWithContentDescription("Model: Old model").assertDoesNotExist()
                val settings = onNodeWithContentDescription("Session settings")
                settings.assertIsDisplayed()
                val bounds = settings.fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.left >= 0 && bounds.right <= 264, "Settings must fit entirely inside the dock")
                settings.performSemanticsAction(SemanticsActions.RequestFocus)
                settings.performKeyInput { pressKey(Key.Enter) }
                onNodeWithContentDescription("Effort: Medium").assertIsDisplayed()
                onNodeWithContentDescription("Extra: Off").assertIsDisplayed()
                onAllNodes(isRoot())[1].saveUiArtifacts("agent-config-overview-$dark")
                val model = onNodeWithContentDescription("Model: A very long model name with extended context")
                model.performSemanticsAction(SemanticsActions.RequestFocus)
                model.performKeyInput { pressKey(Key.Enter) }
                onNodeWithText("Available models").assertIsDisplayed()
                onNodeWithText("Choose the session model").assertIsDisplayed()
                onNodeWithText("More detailed analysis").assertIsDisplayed()
                onAllNodes(isRoot())[1].saveUiArtifacts("agent-config-options-$dark")
                onNodeWithText("Deep").performSemanticsAction(SemanticsActions.RequestFocus)
                onNodeWithText("Deep").performKeyInput { pressKey(Key.Enter) }
                assertEquals(
                    listOf(AgentIntent.SetConfigOption("engine", "deep")),
                    intents.filterIsInstance<AgentIntent.SetConfigOption>(),
                )
                runOnIdle { state.value = state.value.copy(changingConfigId = "engine") }
                onNodeWithContentDescription("Session settings").assertIsNotEnabled()
                runOnIdle { state.value = state.value.copy(changingConfigId = null, configOptions = emptyList()) }
                onNodeWithContentDescription("Session settings").assertDoesNotExist()
            }
        }
    }
}
