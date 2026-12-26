package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.ui.MainScreen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RemoteWorkspaceUiTest {
    @Test
    fun compareDownloadAndUploadSavedFile() {
        val config = testConfig()
        val root = createTempDirectory("ssh-ui").toFile().canonicalFile
        try {
            val remote = root.resolve("shop").apply { mkdir() }
            val source = remote.resolve("Shop.kt").apply { writeText("initial") }
            val copies = RemoteCopies(SshTransport(TestHost(config)), root.resolve("cache"))
            var opened: File? = null
            var terminal: SshEndpoint? = null
            runDesktopComposeUiTest(950, 740) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model = remember { RemoteModel(copies, scope, { false }) { dir, _ -> opened = dir } }
                    val state by model.state.collectAsState()
                    JetaProgTheme {
                        RemotePanel(state, model::dispatch, {}, { terminal = it })
                    }
                }

                fun awaitLabel(label: String) {
                    waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
                }
                onNodeWithText("Connect and compare").assertIsNotEnabled()
                onNodeWithContentDescription("SSH host").performTextReplacement("fixture")
                onNodeWithContentDescription("Remote folder").performTextReplacement(remote.path)
                onNodeWithText("Connect and compare").performClick()
                awaitLabel("Download 1 and open")
                onNodeWithText("Shop.kt").assertIsDisplayed()
                onNodeWithText("Download 1 and open").performClick()
                waitUntil(timeoutMillis = 10000) { opened != null }
                val local = checkNotNull(opened).resolve("Shop.kt")
                assertEquals("initial", local.readText())
                local.writeText("edited")
                onNodeWithText("Compare again").performClick()
                awaitLabel("Upload")
                assertEquals("initial", source.readText())
                onNodeWithText("Upload").performClick()
                awaitLabel("Uploaded Shop.kt")
                awaitLabel("Done")
                assertEquals("edited", source.readText())
                onNodeWithText("Open SSH terminal").performClick()
                runOnIdle { assertEquals(SshEndpoint("fixture", remote.path), terminal) }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun reopenFromStatusBarAndFileMenuWithoutConnecting() =
        runDesktopComposeUiTest(1280, 800) {
            val root = createTempDirectory("ssh-window").toFile().canonicalFile
            val previous = System.setProperty("jetaprog.home", root.path)
            val window = ProjectWindows().open.single()
            val visible = mutableStateOf(true)
            try {
                runBlocking {
                    window.initialize()
                    val copies = window.app.remoteCopies
                    val endpoint = SshEndpoint("studio", "/code/shop")
                    val directory = copies.directory(endpoint)
                    val plan = RemotePlan(endpoint, directory, RemoteSnapshot(endpoint.folder), emptyList())
                    copies.download(plan) { false }
                    window.requestOpen(directory.path)
                }
                setContent {
                    if (visible.value) JetaProgTheme { MainScreen(window) }
                }

                fun awaitLabel(label: String) {
                    waitUntil(timeoutMillis = 10000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
                }
                awaitLabel("SSH · Local copy")
                if (window.app.gradleApprovals.requests.value != null) {
                    awaitLabel("Trust")
                    onNodeWithText("Trust").performClick()
                    waitUntil(timeoutMillis = 10000) { window.app.gradleApprovals.requests.value == null }
                }
                window.app.notificationCenter.dismissAll()
                onNodeWithText("SSH · Local copy").performClick()
                awaitLabel("Open SSH terminal")
                onNodeWithText("Close").performClick()
                onNodeWithText("File").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Remote Dashboard…").performSemanticsAction(SemanticsActions.OnClick)
                awaitLabel("Check SSH")
                onNodeWithText("SSH · Not checked").assertIsDisplayed()
                val terminal =
                    window.app.session.value
                        ?.currentTerminal
                onNodeWithText("Environment…").performClick()
                awaitLabel("Host resources")
                onNodeWithText("Forward port").assertIsNotEnabled()
                onNodeWithText("Run over SSH…").performClick()
                awaitLabel("Start build")
                onNodeWithText("Cancel").performClick()
                awaitLabel("Host resources")
                assertEquals(
                    terminal,
                    window.app.session.value
                        ?.currentTerminal,
                )
                onNodeWithText("Dashboard").performClick()
                awaitLabel("Check SSH")
                onNodeWithText("Workspaces…").performClick()
                awaitLabel("Open SSH terminal")
                onNodeWithText("Dashboard").performClick()
                awaitLabel("View agent")
                onNodeWithText("Close").performClick()
                onNodeWithText("File").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Remote Workspaces…").performSemanticsAction(SemanticsActions.OnClick)
                awaitLabel("Open SSH terminal")
                onNodeWithText("Connect and compare").assertIsDisplayed()
                onRoot().saveUiArtifacts("ssh-window")
                onNodeWithText("Run over SSH…").performClick()
                awaitLabel("Start build")
                onNodeWithText("Compare files…").performClick()
                awaitLabel("Open SSH terminal")
                onNodeWithText("Close").performClick()
                onNodeWithText("Run").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Run over SSH…").performSemanticsAction(SemanticsActions.OnClick)
                awaitLabel("Start build")
                onNodeWithText("Cancel").performClick()
                onNodeWithText("View").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Agent").performSemanticsAction(SemanticsActions.OnClick)
                awaitLabel("SSH agent")
                onNodeWithText("SSH agent").performClick()
                awaitLabel("Connect")
                onNodeWithText("Remote ACP executable").assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-chat-window")
                onNodeWithText("Local agent").performClick()
                onNodeWithText("SSH agent").assertIsDisplayed()
                onNodeWithText("SSH · Local copy").performClick()
                awaitLabel("Dashboard")
                onNodeWithText("Dashboard").performClick()
                awaitLabel("View agent")
                onNodeWithText("View agent").performClick()
                awaitLabel("Remote ACP executable")
                onNodeWithText("Connect").assertIsDisplayed()
            } finally {
                runOnIdle { visible.value = false }
                waitForIdle()
                runBlocking { window.app.shutdown() }
                if (previous ==
                    null
                ) {
                    System.clearProperty("jetaprog.home")
                } else {
                    System.setProperty("jetaprog.home", previous)
                }
                root.deleteRecursively()
            }
        }

    @Test
    fun reviewChangesInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 950 else 510, 740) {
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        su.kidoz.jetaprog.app.gallery
                            .RemoteWorkspaceSpecimen()
                    }
                }
                onNodeWithText("Both changed").performScrollTo().assertIsDisplayed()
                onNodeWithText("Upload").performScrollTo().assertIsDisplayed()
                onRoot().saveUiArtifacts("ssh-workspace-$dark")
                onNodeWithText("Close").performClick()
                onNodeWithText("Remote Workspaces").assertIsDisplayed()
            }
        }
    }
}
