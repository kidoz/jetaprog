package su.kidoz.jetaprog.app.remote

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RemoteRunUiTest {
    private val host = SshEndpoint("dev@studio", "/srv/shop")
    private val config =
        RunConfiguration(
            ConfigurationId.generate(),
            "Check inventory",
            ConfigurationType.PYTHON,
            settings = ConfigurationSettings.Python("inventory.py"),
        )

    @Test
    fun previewsBeforeLaunchingInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 920 else 490, if (dark) 720 else 520) {
                val launched = mutableListOf<String>()
                val job = RemoteCommand(config.name, host.folder, listOf("python3", "inventory.py"))
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        RemoteRunDialog(
                            host,
                            ConfigurationState(listOf(config), config.id),
                            { job },
                            { launched += it.preview },
                            {},
                            {},
                        )
                    }
                }
                onNodeWithText(job.preview).assertIsDisplayed()
                onNodeWithText("Run configuration on host").performClick()
                onNodeWithText("Build").performClick()
                onNodeWithText("Start build").performClick()
                onNodeWithText("AI agent").performClick()
                onNodeWithContentDescription("Remote executable").performTextReplacement("bad command")
                onNodeWithText("Start agent").performScrollTo().assertIsNotEnabled()
                onNodeWithContentDescription("Remote executable").performTextReplacement("/opt/bin/codex")
                onNodeWithText("Start agent").performScrollTo().assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-agent-$dark")
                onNodeWithText("Start agent").performClick()
                runOnIdle {
                    assertEquals(
                        listOf(
                            job.preview,
                            "cd '/srv/shop' && exec './gradlew' 'build'",
                            "cd '/srv/shop' && exec '/opt/bin/codex'",
                        ),
                        launched,
                    )
                }
            }
        }
    }

    @Test
    fun unsupportedConfigurationShowsReasonAndDisablesLaunch() =
        runDesktopComposeUiTest(890, 650) {
            setContent {
                JetaProgTheme {
                    RemoteRunDialog(
                        host,
                        ConfigurationState(listOf(config), config.id),
                        { throw IllegalArgumentException("Before-launch tasks require a local run.") },
                        { error("Unexpected launch") },
                        {},
                        {},
                    )
                }
            }
            onNodeWithText("Before-launch tasks require a local run.").assertIsDisplayed()
            onNodeWithText("Run configuration on host").assertIsNotEnabled()
        }
}
