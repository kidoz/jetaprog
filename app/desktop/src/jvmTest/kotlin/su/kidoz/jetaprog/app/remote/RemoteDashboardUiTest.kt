package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.gallery.RemoteDashboardSpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RemoteDashboardUiTest {
    @Test
    fun retryAfterFolderReturnsAndOpenWithoutTransfer() {
        val transport = SshTransport(TestHost(testConfig()))
        val root = createTempDirectory("dashboard-ui").toFile().canonicalFile
        try {
            val remote = root.resolve("shop").apply { mkdir() }
            val copies = RemoteCopies(transport, root.resolve("cache"))
            val target = SshEndpoint("fixture", remote.path)
            runBlocking { copies.download(copies.compare(target)) { false } }
            assertTrue(remote.delete())
            var opened: String? = null
            var compare: SshEndpoint? = null
            runDesktopComposeUiTest(950, 740) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model = remember { DashboardModel(copies, scope) { opened = it } }
                    LaunchedEffect(model) { model.load(null) }
                    val state by model.state.collectAsState()
                    JetaProgTheme {
                        val actions = DashboardActions(model::dispatch, {}, { compare = it }) { _, _ -> }
                        RemoteDashboardPanel(state, null, emptyMap(), actions)
                    }
                }

                fun awaitLabel(label: String) {
                    waitUntil(timeoutMillis = 15000) {
                        onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                awaitLabel("Check SSH")
                onNodeWithText("SSH · Not checked").assertIsDisplayed()
                onNodeWithText("Check SSH").performClick()
                awaitLabel("Retry SSH")
                onRoot().saveUiArtifacts("remote-dashboard-failed")
                assertTrue(remote.mkdir())
                remote.resolve("new.txt").writeText("remote only")
                onNodeWithText("Retry SSH").performClick()
                awaitLabel("SSH OK")
                onNodeWithText("Open local copy").performClick()
                waitUntil(timeoutMillis = 5000) { opened != null }
                assertEquals(copies.directory(target).path, opened)
                assertTrue(
                    copies
                        .directory(target)
                        .listFiles()
                        .orEmpty()
                        .isEmpty(),
                )
                onNodeWithText("Compare files").performClick()
                assertEquals(target, compare)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun selectionAndFilteringInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 640) {
                setContent { JetaProgTheme(darkTheme = dark) { RemoteDashboardSpecimen() } }
                onNodeWithText("Stop agent").assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-dashboard-$dark")
                onNodeWithText("lab · /srv/analytics").performClick()
                onNodeWithText("Retry SSH").assertIsDisplayed()
                onNode(hasSetTextAction()).performTextReplacement("not-found")
                onNodeWithText("No matching workspaces").assertIsDisplayed()
                onNode(hasSetTextAction()).performTextReplacement("STUDIO")
                onNodeWithText("Check filtered").assertIsDisplayed()
                onNodeWithText("Stop agent").assertIsDisplayed()
            }
        }
    }

    @Test
    fun liveAgentActionsAndRequestsStayInTheirWorkspace() =
        runDesktopComposeUiTest(950, 740) {
            val item = SavedWorkspace(SshEndpoint("studio", "/code"), "shop", true)
            val state = DashboardState(listOf(item), loading = false)
            val chat = mutableStateOf(RemoteChatState(status = ChatStatus.READY))
            val events = mutableListOf<Pair<SavedWorkspace, ChatIntent>>()
            val actions = DashboardActions({}, {}, {}) { workspace, event -> events.add(workspace to event) }
            setContent {
                JetaProgTheme { RemoteDashboardPanel(state, null, mapOf("shop" to chat.value), actions) }
            }
            onNodeWithText("Disconnect").performClick()
            chat.value = chat.value.copy(status = ChatStatus.OFFLINE, canResume = true)
            onNodeWithText("Resume agent").performClick()
            chat.value =
                chat.value.copy(status = ChatStatus.BUSY, approval = ChatApproval("title", "private input", null))
            onNodeWithText("private input").assertDoesNotExist()
            onNodeWithText("Review request").performClick()
            onNodeWithText("Stop agent").performClick()
            val expected = listOf(ChatIntent.Disconnect, ChatIntent.Resume, ChatIntent.Show(true), ChatIntent.Stop)
            assertEquals(expected.map { item to it }, events)
        }
}
