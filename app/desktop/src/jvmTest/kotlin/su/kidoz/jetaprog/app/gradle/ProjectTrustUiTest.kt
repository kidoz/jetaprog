package su.kidoz.jetaprog.app.gradle

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.mockk.coVerify
import io.mockk.mockk
import su.kidoz.jetaprog.app.mcp.McpApprovalRequests
import su.kidoz.jetaprog.app.ui.mcp.McpApprovalHost
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionService
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ProjectTrustUiTest {
    @Test
    fun denyKeepsGradleInactiveAndDismissesTheDialog() =
        runComposeUiTest {
            val requests = McpApprovalRequests()
            val backend = mockk<GradleExecutionService>()
            val service =
                TrustedGradleExecutionService(backend, "/project") {
                    requests.confirm("Allow Gradle for this project?", "/project")
                }
            var denied = false
            setContent {
                JetaProgTheme(darkTheme = true) {
                    McpApprovalHost(requests)
                    LaunchedEffect(service) { denied = service.importModel("/project").isFailure }
                }
            }

            onNodeWithText("Allow Gradle for this project?", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Deny").performClick()
            onNodeWithText("Deny").assertDoesNotExist()
            runOnIdle { assertEquals(true, denied) }
            coVerify(exactly = 0) { backend.importModel(any()) }
        }
}
