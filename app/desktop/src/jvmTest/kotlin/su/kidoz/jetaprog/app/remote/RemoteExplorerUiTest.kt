package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RemoteExplorerUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.open(
        fixture: ExplorerFixture,
        dark: Boolean,
    ) {
        setContent {
            val scope = rememberCoroutineScope()
            val model = remember { fixture.model(scope) }
            val state by model.state.collectAsState()
            JetaProgTheme(darkTheme = dark) { RemotePanel(state, model::dispatch, {}) }
        }
        onNodeWithText("Browse files…").performScrollTo().performClick()
    }

    @Test
    fun previewsAndSelectsAcrossFoldersInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val code = "fun total() = 27\n"
                val src = remote.resolve("src").apply { mkdir() }
                src.resolve("Cart.kt").writeText(code)
                remote.resolve("tests").mkdir()
                remote.resolve("README.md").writeText("shop")
                remote.resolve("settings.gradle.kts").writeText("build")
                remote.resolve(".env").writeText("hidden")
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    awaitLabel("README.md")
                    onNodeWithText(".env").assertDoesNotExist()
                    onNodeWithText("Review downloads…").assertIsNotEnabled()
                    onNodeWithContentDescription("Select README.md").performClick()
                    onRoot().saveUiArtifacts("remote-files-$dark")
                    onNodeWithText("src").performClick()
                    awaitLabel("Cart.kt")
                    assertTrue(host.reads().isEmpty())
                    onNodeWithText("Cart.kt").performClick()
                    awaitLabel("Read-only preview")
                    onNodeWithText(code).assertIsDisplayed()
                    assertEquals(listOf("src/Cart.kt"), host.reads())
                    assertFalse(storage.exists())
                    onNodeWithText("Include in download").performClick()
                    onRoot().saveUiArtifacts("remote-preview-$dark")
                    onNodeWithText("Back to folder").performClick()
                    onNodeWithContentDescription("Select src/Cart.kt").assertIsOn()
                    onNodeWithText("Up").performClick()
                    awaitLabel("README.md")
                    onNodeWithContentDescription("Select README.md").assertIsOn()
                    onNodeWithText("Review downloads…").performClick()
                    awaitLabel("Download 2")
                    onNodeWithText("src/Cart.kt").assertIsDisplayed()
                    onNodeWithContentDescription("Remove README.md").performClick()
                    onNodeWithText("Download 1").assertIsDisplayed()
                    onNodeWithText("Back to folder").performClick()
                    onNodeWithContentDescription("Select README.md").performClick()
                    onNodeWithText("Review downloads…").performClick()
                    awaitLabel("Download 2")
                    onRoot().saveUiArtifacts("remote-selection-$dark")
                    assertFalse(local.exists())
                    onNodeWithText("Download 2").performClick()
                    awaitLabel("Downloaded 2 files")
                    assertEquals("shop", local.resolve("README.md").readText())
                    assertEquals(code, local.resolve("src/Cart.kt").readText())
                    assertFalse(local.resolve("settings.gradle.kts").exists())
                    assertTrue(host.reads().all { it in setOf("README.md", "src/Cart.kt") })
                    onNodeWithText("Open local copy").assertIsDisplayed().performClick()
                    assertEquals(local, opened)
                }
            }
        }
    }

    @Test
    fun truncatedPreviewDownloadsTheEntireFile() =
        withExplorer {
            val fixture = this
            val preview = "abcdefghijklmno\n".repeat(4096)
            val text = preview + "end"
            remote.resolve("large.txt").writeText(text)
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false)
                awaitLabel("large.txt")
                onNodeWithText("large.txt").performClick()
                awaitLabel("UTF-8 · 65 KiB · Preview truncated")
                onNodeWithText(preview).assertIsDisplayed()
                onNodeWithText("Include in download").performClick()
                onNodeWithText("Back to folder").performClick()
                onNodeWithText("Review downloads…").performClick()
                awaitLabel("Download 1")
                onNodeWithText("Download 1").performClick()
                awaitLabel("Downloaded 1 file")
                assertEquals(text, local.resolve("large.txt").readText())
            }
        }

    @Test
    fun dashboardRoutesToTheChosenWorkspaceWithoutComparing() =
        withExplorer {
            val workspaces = listOf(SavedWorkspace(target, local.path, true))
            val state = DashboardState(workspaces, false, target)
            var selected: SshEndpoint? = null
            runDesktopComposeUiTest(950, 740) {
                val actions =
                    DashboardActions({}, {}, { error("Unexpected compare") }, browse = { selected = it }) { _, _ -> }
                setContent { JetaProgTheme { RemoteDashboardPanel(state, null, emptyMap(), actions) } }
                onNodeWithText("Browse files…").assertIsDisplayed().performClick()
                assertEquals(target, selected)
                assertTrue(host.requests.isEmpty())
            }
        }

    @Test
    fun binaryPreviewFailureAllowsReturningToAnEmptyFolder() =
        withExplorer {
            val fixture = this
            remote.resolve("empty").mkdir()
            remote.resolve("binary").writeBytes(byteArrayOf(0, 1))
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                awaitLabel("binary")
                onNodeWithText("binary").performClick()
                awaitLabel("Cannot read binary. Choose UTF-8 text up to 1 MiB.")
                onNodeWithText("empty").performClick()
                awaitLabel("No visible entries · 0 skipped")
                onNodeWithText("Root").performClick()
                awaitLabel("binary")
                onNodeWithText("Back to workspace").performClick()
                onNodeWithText("Connect and compare").assertIsDisplayed()
                assertFalse(storage.exists())
            }
        }
}
