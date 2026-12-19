package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.mcp.McpEdit
import su.kidoz.jetaprog.app.mcp.McpEditPart
import su.kidoz.jetaprog.app.mcp.McpEditRange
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
        val edit =
            McpEdit(
                "edit_files",
                listOf("src/Main.kt", "src/Config.kt"),
                "--- src/Main.kt\n@@ line 1 @@\n- val port = 9000\n+ val port = 9100\n" +
                    "@@ line 5 @@\n- start()\n+ run()\n--- src/Config.kt\n- debug = true\n+ debug = false",
                parts =
                    listOf(
                        McpEditPart(0, McpEditRange(0, 1, 0, 1, "Line 1")),
                        McpEditPart(0, McpEditRange(3, 4, 3, 4, "Line 5")),
                        McpEditPart(1, McpEditRange(0, 1, 0, 1, "Line 1")),
                    ),
            )
        val edits = MutableStateFlow(listOf(edit))
        val state =
            SettingsState(
                isVisible = true,
                mcpHistory = history,
                mcpEdits = edits,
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
        onNodeWithText("Edit history").performScrollTo().performClick()
        onNodeWithText("Review").performScrollTo().performClick()
        onNodeWithText("Deselect all").performScrollTo().performClick()
        onNodeWithText("Undo…").performScrollTo().assertIsNotEnabled()
        onNodeWithText("Line 5").performScrollTo().performClick()
        onNodeWithText("src/Config.kt").performScrollTo().performClick()
        onNode(isRoot() and hasAnyDescendant(hasText("Line 5"))).saveUiArtifacts("mcp-selection-$theme")
        onNodeWithText("Selected for undo · 2 of 3").assertExists()
        onNodeWithText("Undo…").performScrollTo().performClick()
        onNodeWithText("Confirm undo").performScrollTo()
        onNodeWithText("Undo 2 selected changes in 2 files now?").assertExists()
        onNode(isRoot() and hasAnyDescendant(hasText("Confirm undo"))).saveUiArtifacts("mcp-edits-$theme")
        onNodeWithText("Keep changes").performClick()
        onNodeWithText("Confirm undo").assertDoesNotExist()
        onNodeWithText("Undo…").performScrollTo().performClick()
        onNodeWithText("Confirm undo").performScrollTo().performClick()
        runOnIdle {
            assertEquals(SettingsIntent.UndoMcpEdit(edit.id, setOf(1, 2)), intent)
            edits.value =
                listOf(
                    McpEdit(edit.tool, edit.paths, edit.diff, id = edit.id, parts = edit.parts, restored = setOf(1, 2)),
                )
        }
        onNodeWithText("Undo…").performScrollTo().assertIsNotEnabled()
        onNodeWithText("Line 5 · Undone").assertIsNotEnabled()
        onNodeWithText("src/Config.kt · Undone").assertIsNotEnabled()
        onNodeWithText("Select all").performScrollTo().performClick()
        onNodeWithText("Selected for undo · 1 of 1").assertExists()
        onNodeWithText("Clear edit history…").performScrollTo().performClick()
        onNodeWithText("Confirm clear").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.ClearMcpEdits, intent) }
        onNodeWithText("Hide edit history").performScrollTo().performClick()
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
