package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentUsageUiTest {
    private val now = 1780000000000L
    private val main =
        UsageRow(
            "/shop",
            "a",
            "Validate shipping addresses",
            "Claude",
            AgentUsageReport(now, "Claude", "Sonnet", 164000, 200000, 1.48, "USD"),
            "main",
            true,
            true,
        )
    private val peer =
        UsageRow(
            "/tax",
            "b",
            "Check tax rounding",
            "Codex",
            AgentUsageReport(now, "Codex", "Default", 56000, 256000),
            "fix/rounding",
            true,
        )
    private val archived =
        UsageRow(
            "/shop",
            "c",
            "Restore saved carts",
            "Claude",
            AgentUsageReport(now, "Claude", "Sonnet", 40000, 200000, 0.32, "USD"),
            "/shop",
            false,
        )

    @Test
    fun liveCostsFiltersHistoryAndSessionNavigation() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(900, 750) {
                val include = mutableStateOf(false)
                val first = mutableStateOf(main)
                var opened: UsageRow? = null
                var closed = false
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        val width = if (dark) Dimensions.popupUsagesWidth else Dimensions.popupCompletionWidth
                        Box(Modifier.width(width.dp)) {
                            val saved = if (include.value) listOf(archived, main.copy(open = false)) else emptyList()
                            UsagePanel(
                                usageRows(listOf(first.value, peer), saved),
                                include.value,
                                false,
                                { include.value = it },
                                { closed = true },
                            ) { opened = it }
                        }
                    }
                }
                onNodeWithText("82%").assertIsDisplayed()
                onNodeWithText("Cost not reported").assertIsDisplayed()
                onNodeWithText("Include saved chats").performClick()
                onNodeWithText("1.800 USD").assertIsDisplayed()
                onNodeWithText("Cost by agent").performClick()
                assertEquals(2, onAllNodesWithText("1.800 USD").fetchSemanticsNodes().size)
                onRoot().saveUiArtifacts("agent-usage-$dark")
                onNodeWithText("Cost by agent").performClick()
                onNodeWithText("Cost reported (2)").performClick()
                onNodeWithText(peer.title).assertDoesNotExist()
                onNodeWithText(archived.title).performScrollTo().assertIsDisplayed()
                onNodeWithText("Context ≥ 80% (1)").performClick()
                onNodeWithText(archived.title).assertDoesNotExist()
                runOnIdle { first.value = main.copy(report = main.report?.copy(used = 20000, amount = 2.0)) }
                onNodeWithText("No matching sessions").assertIsDisplayed()
                onNodeWithText("All (3)").performClick()
                onNodeWithText("2.320 USD").assertIsDisplayed()
                onNode(hasSetTextAction()).performTextReplacement("rounding")
                onNodeWithText("No cost data reported").assertIsDisplayed()
                onNodeWithText("Open").performClick()
                assertEquals(peer, opened)
                onNodeWithContentDescription("Close usage dashboard").performClick()
                assertTrue(closed)
            }
        }
    }
}
