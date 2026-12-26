package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.gallery.RemoteEnvironmentSpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RemoteEnvironmentUiTest {
    @Test
    fun resourcesForwardsAndServicesInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 490, if (dark) 720 else 540) {
                setContent { JetaProgTheme(darkTheme = dark) { RemoteEnvironmentSpecimen() } }
                onNodeWithText("Stop monitoring").assertIsDisplayed()
                onNodeWithText("Listening · 2 active").assertIsDisplayed()
                onNodeWithText("Stop and close").performScrollTo().assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-environment-$dark")
            }
        }
    }

    @Test
    fun controlsValidatePortsAndTargetTheRightService() =
        runDesktopComposeUiTest(950, 720) {
            val target = SshEndpoint("studio", "/code")
            val local = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val service = RemoteService(4, "test-4", "API", true, null)
            val viewed = mutableListOf<RemoteService>()
            val closed = mutableListOf<RemoteService>()
            var samples = 0
            setContent {
                val scope = rememberCoroutineScope()
                val ports = remember { PortForwards(scope) { true } }
                val model =
                    remember {
                        EnvironmentModel(target, scope, ports) {
                            samples++
                            HostResources(4, 0.4, 10000000000, 8000000000, null, null, false)
                        }
                    }
                val state by model.state.collectAsState()
                val forwards by ports.state.collectAsState()
                val actions = EnvironmentActions(model::dispatch, {}, {}, {}, { viewed += it }, { closed += it })
                JetaProgTheme { EnvironmentPanel(target, state, forwards.values.toList(), listOf(service), actions) }
            }
            onNodeWithText("Refresh").assertIsDisplayed()
            assertEquals(0, samples)
            onNodeWithText("Refresh").performClick()
            onNodeWithText("RAM  Unavailable").assertIsDisplayed()
            assertEquals(1, samples)
            onNodeWithText("Monitor every 15 s").performClick()
            onNodeWithText("Refresh").assertIsNotEnabled()
            onNodeWithText("Stop monitoring").performClick()
            onNodeWithContentDescription("Local port").performTextReplacement(local.toString())
            onNodeWithContentDescription("Remote port").performTextReplacement("65536")
            onNodeWithText("Forward port").assertIsNotEnabled()
            onNodeWithContentDescription("Remote port").performTextReplacement("3000")
            onNodeWithText("Forward port").performClick()
            waitUntil(timeoutMillis = 5000) {
                onAllNodesWithText("Listening · 0 active").fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("Forward port").assertIsNotEnabled()
            onNodeWithText("Stop forwarding").performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Stop forwarding").fetchSemanticsNodes().isEmpty() }
            onNodeWithText("View output").performClick()
            onNodeWithText("Stop and close").performClick()
            assertEquals(listOf(service), viewed)
            assertEquals(viewed, closed)
        }
}
