package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.mcp.mcpActions
import su.kidoz.jetaprog.app.mcp.mcpResources
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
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
        val state =
            SettingsState(
                isVisible = true,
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
        onNodeWithText("Inspection + Java").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.RestrictMcp(mcpActions + mcpResources), intent) }
        onNode(isRoot() and hasAnyDescendant(hasText("Inspection + Java"))).saveUiArtifacts("mcp-$theme")
        onNodeWithText("Approve for this project").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.TrustMcp("local", server, true), intent) }
        onNode(isRoot() and hasAnyDescendant(hasText("Add argument"))).saveUiArtifacts("mcp-edit-$theme")
    }
}
