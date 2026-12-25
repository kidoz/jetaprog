package su.kidoz.jetaprog.app.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.McpProjectChange
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.projectMcpSuggestion
import su.kidoz.jetaprog.app.ui.components.NotificationOverlay
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ProjectMcpSuggestionUiTest {
    @Test
    fun canDismissOrAcceptTheBridge() {
        val root = Files.createTempDirectory("mcp-toast").toFile()
        try {
            for (dark in listOf(true, false)) {
                val center = NotificationCenter()
                var change: McpProjectChange? = null
                val suggestion =
                    runBlocking {
                        projectMcpSuggestion(root.path, "http://127.0.0.1:3000/mcp", "/opt/JetaProg") { change = it }
                    }
                center.push(assertNotNull(suggestion))
                runComposeUiTest {
                    setContent { JetaProgTheme(darkTheme = dark) { NotificationOverlay(center) } }
                    onNodeWithText("Create stdio").assertIsDisplayed()
                    onNodeWithText("Use HTTP").assertIsDisplayed()
                    onRoot().saveUiArtifacts("mcp-project-$dark")
                    onNodeWithText("Not now").performClick()
                    onNodeWithText("Create stdio").assertDoesNotExist()
                    assertNull(change)
                    center.push(suggestion)
                    onNodeWithText("Create stdio").performClick()
                    assertTrue(assertNotNull(change).stdio)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
