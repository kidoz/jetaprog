package su.kidoz.jetaprog.app.ui.dialogs.configuration

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.DeploymentSource
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.tomcatDeployments
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TomcatEditorUiTest {
    @Test
    fun deploymentAndTaskPagesPreserveTheDraft() =
        runComposeUiTest {
            val draft =
                mutableStateOf(
                    RunConfiguration(
                        ConfigurationId("tomcat"),
                        "Local",
                        ConfigurationType.TOMCAT_LOCAL,
                        settings = TomcatLocalSettings("home", DeploymentSource.WarFile("sample.war")),
                    ),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column { TomcatEditor(draft.value, emptyList()) { draft.value = it } }
                }
            }
            onNodeWithText("Tomcat home").assertExists()
            onNodeWithText("Deployment").performClick()
            onNodeWithText("Add deployment").performClick()
            waitForIdle()
            assertEquals(2, draft.value.settings.tomcatDeployments.size)
            onNodeWithText("Before launch").performClick()
            onNodeWithText("Add task").assertExists()
            onNodeWithText("Server").performClick()
            onNodeWithText("Tomcat home").assertExists()
            assertEquals(2, draft.value.settings.tomcatDeployments.size)
        }
}
