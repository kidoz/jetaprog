package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PendingSyncUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.open(
        copies: RemoteCopies,
        target: SshEndpoint,
        dark: Boolean,
        pending: Boolean,
    ) {
        setContent {
            val scope = rememberCoroutineScope()
            val model =
                remember {
                    RemoteModel(copies, scope, { false }) { _, _ -> error("Unexpected open") }.also {
                        it.dispatch(RemoteIntent.Edit(target))
                        if (pending) it.dispatch(RemoteIntent.Pending)
                    }
                }
            val state by model.state.collectAsState()
            JetaProgTheme(darkTheme = dark) { RemotePanel(state, model::dispatch, {}) }
        }
    }

    private fun fixture(block: (File, TestHost) -> Unit) {
        val host = TestHost(testConfig())
        val root = createTempDirectory("sync-ui").toFile().canonicalFile
        try {
            block(root, host)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun autosaveRestartResumeAndComplete() =
        fixture { root, host ->
            val remote = root.resolve("shop").apply { mkdir() }
            val target = SshEndpoint("fixture", remote.path)
            val cache = root.resolve("cache")
            val copies = RemoteCopies(SshTransport(host), cache)
            val source = remote.resolve("Cart.kt").apply { writeText("base") }
            val local = runBlocking { copies.download(copies.compare(target)) { false }.single() }
            local.writeText("local")
            source.writeText("remote")
            val edited = "val tax = 7\nval total = 27"
            runDesktopComposeUiTest(950, 740) {
                open(copies, target, true, false)
                onNodeWithText("Connect and compare").performClick()
                awaitLabel("Resolve…")
                onNodeWithText("Resolve…").performScrollTo().performClick()
                awaitLabel("Merge…")
                onNodeWithText("Merge…").performClick()
                awaitLabel("1 unresolved")
                onNodeWithText("Local").performClick()
                onNodeWithText("Edit result").performClick()
                onNode(hasSetTextAction()).performTextReplacement("first")
                onNode(hasSetTextAction()).performTextReplacement(edited)
                awaitLabel("Draft saved locally")
                onNodeWithText("Keep draft and close").performClick()
                onNodeWithText("Compare again").assertIsDisplayed()
            }
            val reopened = RemoteCopies(SshTransport(host), cache)
            val saved = runBlocking { reopened.pending(target).single() }
            assertEquals(edited, saved.draft?.result)
            assertEquals(listOf(MergeSide.LOCAL), saved.draft?.choices)
            assertEquals("local", local.readText())
            assertEquals("remote", source.readText())
            runDesktopComposeUiTest(510, 600) {
                open(reopened, target, false, true)
                awaitLabel("Preview…")
                onNodeWithText("Preview…").performClick()
                onNodeWithText(edited).assertIsDisplayed()
                onNodeWithText("Resume draft").performClick()
                awaitLabel("Save and upload…")
                assertEquals(
                    edited,
                    onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
                )
                onRoot().saveUiArtifacts("pending-restored")
                onNodeWithText("Save and upload…").performClick()
                onNodeWithText("Save and upload").performClick()
                awaitLabel("Merged Cart.kt")
                awaitLabel("Open local copy")
            }
            assertEquals(edited, local.readText())
            assertEquals(edited, source.readText())
            assertTrue(runBlocking { reopened.pending(target).isEmpty() })
        }

    @Test
    fun interruptedMergeReturnsToPendingSyncWithBackups() =
        fixture { root, host ->
            val remote = root.resolve("shop").apply { mkdir() }
            val target = SshEndpoint("fixture", remote.path)
            val cache = root.resolve("cache")
            val copies = RemoteCopies(SshTransport(InterruptedHost(host)), cache)
            val source = remote.resolve("Cart.kt").apply { writeText("base") }
            val local = runBlocking { copies.download(copies.compare(target)) { false }.single() }
            local.writeText("local")
            source.writeText("remote")
            runDesktopComposeUiTest(950, 740) {
                open(copies, target, true, false)
                onNodeWithText("Connect and compare").performClick()
                awaitLabel("Resolve…")
                onNodeWithText("Resolve…").performScrollTo().performClick()
                awaitLabel("Merge…")
                onNodeWithText("Merge…").performClick()
                awaitLabel("1 unresolved")
                onNodeWithText("Local").performClick()
                onNodeWithText("Edit result").performClick()
                onNode(hasSetTextAction()).performTextReplacement("result")
                onNodeWithText("Save and upload…").performClick()
                onNodeWithText("Save and upload").performClick()
                awaitLabel("Local merge saved. Verify the upload before continuing.")
                onNodeWithText("Retry…").assertIsDisplayed()
                onNodeWithText("Backups…").performClick()
                awaitLabel("Remote version…")
            }
            assertEquals("result", local.readText())
            assertEquals("remote", source.readText())
            assertEquals(1, runBlocking { copies.pending(target).size })
        }

    @Test
    fun retryDownloadShowsTheSelectedPathsBeforeWriting() =
        fixture { root, host ->
            val remote = root.resolve("shop").apply { mkdir() }
            val target = SshEndpoint("fixture", remote.path)
            val cache = root.resolve("cache")
            val interrupted = InterruptedHost(host).apply { blockVerify = true }
            val copies = RemoteCopies(SshTransport(interrupted), cache)
            remote.resolve("Cart.kt").writeText("cart")
            remote.resolve("Tax.kt").writeText("tax")
            runBlocking {
                val plan = copies.compare(target)
                assertFailsWith<IllegalStateException> { copies.download(plan) { false } }
            }
            runDesktopComposeUiTest(500, 600) {
                open(RemoteCopies(SshTransport(host), cache), target, true, true)
                awaitLabel("Download interrupted")
                onNodeWithText("Retry…").performClick()
                onNodeWithText("Cart.kt").assertIsDisplayed()
                onNodeWithText("Tax.kt").assertIsDisplayed()
                onRoot().saveUiArtifacts("pending-download")
                onNodeWithText("Verify and retry").performClick()
                awaitLabel("No pending items.")
            }
            assertEquals("cart", copies.directory(target).resolve("Cart.kt").readText())
            assertEquals("tax", copies.directory(target).resolve("Tax.kt").readText())
        }

    @Test
    fun dashboardRetryAndConfirmedDiscardInBothThemes() =
        fixture { root, host ->
            for (dark in listOf(true, false)) {
                val remote = root.resolve("shop-$dark").apply { mkdir() }
                val target = SshEndpoint("fixture", remote.path)
                val cache = root.resolve("cache-$dark")
                val copies = RemoteCopies(SshTransport(InterruptedHost(host)), cache)
                val source = remote.resolve("Cart.kt").apply { writeText("base") }
                val local = runBlocking { copies.download(copies.compare(target)) { false }.single() }
                local.writeText("local")
                runBlocking {
                    val plan = copies.compare(target)
                    assertFailsWith<IllegalStateException> { copies.upload(plan, plan.changes.single()) { false } }
                    remote.resolve("Tax.kt").writeText("rate")
                    copies.download(copies.compare(target)) { false }
                    copies.directory(target).resolve("Tax.kt").writeText("here")
                    remote.resolve("Tax.kt").writeText("there")
                    val fresh = copies.compare(target)
                    val review = copies.review(fresh, fresh.changes.single { it.path == "Tax.kt" })
                    copies.saveDraft(fresh, review, MergeDraft(listOf(null), 0, null, true), null)
                }
                val reopened = RemoteCopies(SshTransport(host), cache)
                val workspaces = runBlocking { reopened.overview() }
                var selected: SshEndpoint? = null
                runDesktopComposeUiTest(950, 740) {
                    val actions = DashboardActions({}, {}, {}, pending = { selected = it }) { _, _ -> }
                    setContent {
                        JetaProgTheme(darkTheme = dark) {
                            RemoteDashboardPanel(DashboardState(workspaces, false, target), null, emptyMap(), actions)
                        }
                    }
                    onNodeWithText("Pending sync · 2").performClick()
                    assertEquals(target, selected)
                }
                runDesktopComposeUiTest(if (dark) 950 else 500, 620) {
                    open(reopened, checkNotNull(selected), dark, true)
                    awaitLabel("Retry…")
                    onNodeWithText("Merge draft · 1 unresolved").assertIsDisplayed()
                    onRoot().saveUiArtifacts("pending-sync-$dark")
                    onNodeWithText("Retry…").performClick()
                    onNodeWithText("Keep reviewing").assertIsFocused().performClick()
                    assertEquals("base", source.readText())
                    onNodeWithText("Retry…").performClick()
                    onNodeWithText("Verify and retry").performClick()
                    awaitLabel("Uploaded Cart.kt")
                    onNodeWithText("Discard…").performClick()
                    onNodeWithText("Keep reviewing").assertIsFocused().performClick()
                    onNodeWithText("Discard…").performClick()
                    onNodeWithText("Discard item").performClick()
                    awaitLabel("No pending items.")
                }
                assertEquals("local", source.readText())
                assertEquals("here", local.resolveSibling("Tax.kt").readText())
                assertEquals("there", source.resolveSibling("Tax.kt").readText())
                assertEquals(0, runBlocking { reopened.overview().single().pending })
            }
        }
}
