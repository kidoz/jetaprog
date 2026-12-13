package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentFullAccessUiTest {
    @Test
    fun enablingFullAccessRequiresConfirmationAndWarningChipDisablesInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                val state =
                    mutableStateOf(
                        AgentUiState(
                            connection = AgentConnection.CONNECTED,
                            taskPanelVisible = true,
                        ),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(960.dp, 720.dp)) {
                            AgentSurfaceContent(state.value, { intents += it }, showRail = true)
                        }
                    }
                }

                onNodeWithContentDescription("Full access").assertIsOff().performClick()
                onNodeWithText("Enable Full access?").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-full-access-confirm-$dark")
                assertTrue(intents.filterIsInstance<AgentIntent.SetFullAccess>().isEmpty())

                onNodeWithText("Cancel").assertIsFocused().performClick()
                assertTrue(intents.filterIsInstance<AgentIntent.SetFullAccess>().isEmpty())

                onNodeWithContentDescription("Full access").performClick()
                onNodeWithText("Enable Full access").performClick()
                assertEquals(
                    listOf(AgentIntent.SetFullAccess(true)),
                    intents.filterIsInstance<AgentIntent.SetFullAccess>(),
                )

                runOnIdle { state.value = state.value.copy(fullAccess = true) }
                onNodeWithContentDescription("Full access").assertIsOn()
                onNodeWithText("Overridden by Full access").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-full-access-active-$dark")
                onNodeWithContentDescription("Disable full access").assertIsDisplayed().performClick()

                assertEquals(
                    listOf(AgentIntent.SetFullAccess(true), AgentIntent.SetFullAccess(false)),
                    intents.filterIsInstance<AgentIntent.SetFullAccess>(),
                )
            }
        }
    }

    @Test
    fun planModeShowsPausedFullAccessState() {
        runComposeUiTest {
            val state =
                AgentUiState(
                    connection = AgentConnection.CONNECTED,
                    fullAccess = true,
                    mode = ModeOption("plan", "Plan"),
                    taskPanelVisible = true,
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(960.dp, 720.dp)) {
                        AgentSurfaceContent(state, {}, showRail = true)
                    }
                }
            }
            onNodeWithText("Paused in Plan mode").assertIsDisplayed()
            onNodeWithText("Full access (Plan)").assertIsDisplayed()
        }
    }
}
