package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.mcp.mcpActions
import su.kidoz.jetaprog.app.mcp.mcpResources
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.mcp.server.McpRequest
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.model.McpServerConfig
import su.kidoz.jetaprog.settings.model.ToolsSettings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class McpSettingsUiTest {
    @Test
    fun darkServerPanel() = checkPanel(true, "dark")

    @Test
    fun lightServerPanel() = checkPanel(false, "light")

    private fun checkPanel(
        dark: Boolean,
        theme: String,
    ) = runComposeUiTest {
        val server = McpServerConfig(name = "Local docs", command = "helper", args = listOf("two words"))
        val history = MutableStateFlow(listOf(McpRequest(12345, "tools/list", 8, 12340, 200)))
        val state =
            SettingsState(
                isVisible = true,
                mcpHistory = history,
                selectedCategory = SettingsCategory.TOOLS,
                mcpEndpoint = "Listening at http://127.0.0.1:3000/mcp",
                tools = ToolsSettings(mcpServers = mapOf("local" to server)),
                mcpStatus = mapOf("local" to "Needs approval"),
                editingMcpServer = EditingMcpServer("local", false, server),
            )
        var intent: SettingsIntent? = null
        setContent {
            JetaProgTheme(darkTheme = dark) {
                SettingsDialog(state, { intent = it })
            }
        }
        onNodeWithText("Compact MCP catalog and results").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.CompactMcp(true), intent) }
        onNodeWithText("Inspection + Java").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.RestrictMcp(mcpActions + mcpResources), intent) }
        onNode(isRoot() and hasAnyDescendant(hasText("Inspection + Java"))).saveUiArtifacts("mcp-$theme")
        onNodeWithText("Test connection").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.TestMcp, intent) }
        onNodeWithText("Request history").performScrollTo().performClick()
        onNodeWithText("tools/list").assertExists()
        runOnIdle {
            history.value = listOf(
                McpRequest(17345, "read_file", 2, 203, 200, toolError = true),
                McpRequest(14345, "POST", 0, 0, 401),
            ) + history.value
        }
        onNodeWithText("3 requests · 2 failed").assertExists()
        onNodeWithText("12340 B").performScrollTo()
        onNode(isRoot() and hasAnyDescendant(hasText("Failures only"))).saveUiArtifacts("mcp-diagnostics-$theme")
        onNodeWithText("Failures only").performScrollTo().performClick()
        onNodeWithText("tools/list").assertDoesNotExist()
        onNodeWithText("read_file").assertExists()
        onNodeWithText("Clear history").performClick()
        runOnIdle { assertEquals(SettingsIntent.ClearMcpHistory, intent) }
        onNodeWithText("Hide request history").performScrollTo().performClick()
        onNodeWithText("Restart server…").performScrollTo().performClick()
        onNodeWithText("Restart server").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.RestartMcp, intent) }
        onNodeWithText("Show individual tools and resources").performScrollTo().performClick()
        onNodeWithText("Ask for write_file").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.ReviewMcp(setOf("write_file")), intent) }
        onNodeWithText("Show individual tools and resources").performScrollTo().performClick()
        onNodeWithText("Approve for this project").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.TrustMcp("local", server, true), intent) }
        onNode(isRoot() and hasAnyDescendant(hasText("Add argument"))).saveUiArtifacts("mcp-edit-$theme")
    }
}
