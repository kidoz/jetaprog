package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class RemoteFileReviewUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun selectInListAndDiffThenDownloadSubset() {
        val config = testConfig()
        val root = createTempDirectory("review-ui").toFile().canonicalFile
        try {
            val remote = root.resolve("shop").apply { mkdir() }
            val target = SshEndpoint("fixture", remote.path)
            val copies = RemoteCopies(SshTransport(TestHost(config)), root.resolve("cache"))
            remote.resolve("a.kt").writeText("one")
            remote.resolve("b.kt").writeText("two")
            var opened: List<File>? = null
            runDesktopComposeUiTest(950, 740) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model =
                        remember {
                            RemoteModel(copies, scope, { false }) { _, files -> opened = files }.also {
                                it.dispatch(RemoteIntent.Edit(target))
                            }
                        }
                    val state by model.state.collectAsState()
                    JetaProgTheme { RemotePanel(state, model::dispatch, {}) }
                }
                onNodeWithText("Connect and compare").performClick()
                awaitLabel("Download 2 and open")
                onNodeWithText("Clear selection").performClick()
                onNodeWithText("Open local copy").assertIsDisplayed()
                onNodeWithText("Select all").performClick()
                onNodeWithContentDescription("Download a.kt").assertIsOn().performClick()
                onNodeWithContentDescription("Download a.kt").assertIsOff()
                onRoot().saveUiArtifacts("remote-select")
                onNodeWithContentDescription("Diff a.kt").performClick()
                awaitLabel("Include in download")
                onNodeWithText("Local · missing").assertIsDisplayed()
                onNodeWithText("Include in download").performClick()
                onNodeWithText("Back to files").performClick()
                onNodeWithText("Download 2 and open").assertIsDisplayed()
                onNodeWithContentDescription("Download b.kt").performClick()
                onNodeWithText("Download 1 and open").performClick()
                waitUntil(timeoutMillis = 15000) { opened != null }
                assertEquals("a.kt", checkNotNull(opened).single().name)
                assertFalse(copies.directory(target).resolve("b.kt").exists())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun returnsToSameFileInLongReviewAndShowsEndingChanges() {
        val config = testConfig()
        val root = createTempDirectory("review-list").toFile().canonicalFile
        try {
            val remote = root.resolve("shop").apply { mkdir() }
            val target = SshEndpoint("fixture", remote.path)
            val copies = RemoteCopies(SshTransport(TestHost(config)), root.resolve("cache"))
            val source = remote.resolve("z.txt").apply { writeText("same\n") }
            runBlocking { copies.download(copies.compare(target)) { false } }
            source.writeText("same\r\n")
            repeat(30) { remote.resolve("file$it").writeText("new") }
            runDesktopComposeUiTest(950, 740) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model =
                        remember {
                            RemoteModel(copies, scope, { false }) { _, _ -> error("Unexpected open") }.also {
                                it.dispatch(RemoteIntent.Edit(target))
                            }
                        }
                    val state by model.state.collectAsState()
                    JetaProgTheme { RemotePanel(state, model::dispatch, {}) }
                }
                onNodeWithText("Connect and compare").performClick()
                awaitLabel("Download 31 and open")
                onNode(hasScrollToIndexAction()).performScrollToNode(hasText("z.txt"))
                onNodeWithText("z.txt").performScrollTo().assertIsDisplayed()
                onNodeWithContentDescription("Diff z.txt").performClick()
                awaitLabel("Include in download")
                onNodeWithText("Show whitespace").assertIsOn().performClick()
                onNodeWithText("Only line endings differ").assertIsDisplayed()
                onNodeWithText("Back to files").performClick()
                onNodeWithText("z.txt").assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-long-review")
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun reviewsBothThemesAndConfirmsOnlyChosenDirection() {
        val config = testConfig()
        for (dark in listOf(true, false)) {
            val root = createTempDirectory("resolve-ui").toFile().canonicalFile
            try {
                val remote = root.resolve("shop").apply { mkdir() }
                val target = SshEndpoint("fixture", remote.path)
                val copies = RemoteCopies(SshTransport(TestHost(config)), root.resolve("cache"))
                val source = remote.resolve("Cart.kt").apply { writeText("base") }
                val local = runBlocking { copies.download(copies.compare(target)) { false }.single() }
                val left = "val tax = 7\nval code = 123\nval total = 27"
                val right = "val tax = 8\nval code = 123\nval total = 28"
                local.writeText(left)
                source.writeText(right)
                var reloaded = emptyList<File>()
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    setContent {
                        val scope = rememberCoroutineScope()
                        val model =
                            remember {
                                RemoteModel(copies, scope, { false }, { _, files -> reloaded = files }) { _, _ ->
                                    error("Unexpected open")
                                }.also { it.dispatch(RemoteIntent.Edit(target)) }
                            }
                        val state by model.state.collectAsState()
                        JetaProgTheme(darkTheme = dark) { RemotePanel(state, model::dispatch, {}) }
                    }
                    onNodeWithText("Connect and compare").performClick()
                    awaitLabel("Resolve…")
                    onNodeWithText("Resolve…").performScrollTo().performClick()
                    awaitLabel("Use remote…")
                    onNodeWithText("Local · saved").assertIsDisplayed()
                    onNodeWithText("Remote · snapshot").assertIsDisplayed()
                    onNodeWithText("Next").performClick()
                    awaitLabel("Change 2 of 2")
                    onNodeWithText("Previous").performClick()
                    awaitLabel("Change 1 of 2")
                    onRoot().saveUiArtifacts("remote-review-$dark")
                    onNodeWithText("Use remote…").performClick()
                    onNodeWithText("Replace local file").assertIsDisplayed()
                    onNodeWithText("Keep reviewing").assertIsFocused().performClick()
                    assertEquals(left, local.readText())
                    assertEquals(right, source.readText())
                    onNodeWithText(if (dark) "Use remote…" else "Use local…").performClick()
                    onRoot().saveUiArtifacts("remote-resolve-$dark")
                    onNodeWithText(if (dark) "Replace local file" else "Replace remote file").performClick()
                    awaitLabel("Resolved Cart.kt")
                    awaitLabel("Open local copy")
                    assertEquals(if (dark) right else left, local.readText())
                    assertEquals(local.readText(), source.readText())
                    assertEquals(if (dark) listOf(local) else emptyList(), reloaded)
                }
            } finally {
                root.deleteRecursively()
            }
        }
    }
}
