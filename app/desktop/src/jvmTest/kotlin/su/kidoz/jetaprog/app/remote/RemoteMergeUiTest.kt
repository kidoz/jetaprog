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
import androidx.compose.ui.test.assertIsNotEnabled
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
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RemoteMergeUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun reviewEditConfirmAndRestoreInBothThemes() {
        val config = testConfig()
        for (dark in listOf(true, false)) {
            val root = createTempDirectory("merge-ui").toFile().canonicalFile
            try {
                val remote = root.resolve("shop").apply { mkdir() }
                val target = SshEndpoint("fixture", remote.path)
                val copies = RemoteCopies(SshTransport(TestHost(config)), root.resolve("cache"))
                val base = "val tax = 5\nval price = 100\nval city = \"Rome\"\n"
                val source = remote.resolve("Cart.kt").apply { writeText(base) }
                val local = runBlocking { copies.download(copies.compare(target)) { false }.single() }
                val left = base.replace("5", "7").replace("Rome", "Paris")
                val right = base.replace("5", "8").replace("100", "120")
                local.writeText(left)
                source.writeText(right)
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    setContent {
                        val scope = rememberCoroutineScope()
                        val model =
                            remember {
                                RemoteModel(copies, scope, { false }) { _, _ -> error("Unexpected open") }.also {
                                    it.dispatch(RemoteIntent.Edit(target))
                                }
                            }
                        val state by model.state.collectAsState()
                        JetaProgTheme(darkTheme = dark) { RemotePanel(state, model::dispatch, {}) }
                    }
                    onNodeWithText("Connect and compare").performClick()
                    awaitLabel("Resolve…")
                    onNodeWithText("Resolve…").performScrollTo().performClick()
                    awaitLabel("Merge…")
                    onNodeWithText("Merge…").assertIsDisplayed().performClick()
                    awaitLabel("1 unresolved")
                    onNodeWithText("Edit result").assertIsNotEnabled()
                    onNodeWithText("Next").performClick()
                    onNodeWithText("✓ Remote").assertIsDisplayed()
                    onNodeWithText("Next unresolved").performClick()
                    onNodeWithText("Base").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-merge-$dark")
                    onNodeWithText("Local").performClick()
                    onNodeWithText("Edit result").assertIsDisplayed().performClick()
                    val field = onNode(hasSetTextAction())
                    val combined = left.replace("100", "120")
                    assertEquals(combined, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                    val result = combined.replace("7", "9")
                    field.performTextReplacement(result)
                    onNodeWithText("Back to changes").performClick()
                    onNodeWithText("Discard edits").assertIsDisplayed()
                    onNodeWithText("Keep reviewing").assertIsFocused().performClick()
                    onNodeWithText("Save and upload…").performClick()
                    onNodeWithText("Keep reviewing").assertIsFocused().performClick()
                    assertEquals(left, local.readText())
                    assertEquals(right, source.readText())
                    onNodeWithText("Save and upload…").performClick()
                    onRoot().saveUiArtifacts("remote-merge-edit-$dark")
                    onNodeWithText("Save and upload").assertIsDisplayed().performClick()
                    awaitLabel("Merged Cart.kt")
                    awaitLabel("Open local copy")
                    assertEquals(result, local.readText())
                    assertEquals(result, source.readText())
                    onNodeWithText("Backups…").performScrollTo().performClick()
                    awaitLabel("Remote version…")
                    onNodeWithText("Remote version…").performClick()
                    onNodeWithText(right).assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-merge-restore-$dark")
                    onNodeWithText("Restore locally").assertIsDisplayed().performClick()
                    awaitLabel("Restored Cart.kt locally. Compare again before uploading.")
                    assertEquals(right, local.readText())
                    assertEquals(result, source.readText())
                }
            } finally {
                root.deleteRecursively()
            }
        }
    }
}
