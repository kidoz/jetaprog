package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RemoteManagementUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(label).assertIsDisplayed()
    }

    private fun ComposeUiTest.open(
        fixture: ExplorerFixture,
        dark: Boolean,
    ) {
        fixture.host.allowChanges = true
        setContent {
            val scope = rememberCoroutineScope()
            val model = remember { fixture.model(scope) }
            val state by model.state.collectAsState()
            JetaProgTheme(darkTheme = dark) { RemotePanel(state, model::dispatch, {}) }
        }
        onNodeWithText("Browse files…").performScrollTo().performClick()
        awaitLabel("New folder…")
    }

    private fun ComposeUiTest.click(label: String) {
        onNodeWithText(label).assertIsDisplayed().performClick()
    }

    @Test
    fun createRenameMoveDeleteAndRestoreInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    val input = onNode(hasSetTextAction())
                    click("New folder…")
                    input.performTextReplacement("docs")
                    click("Create folder")
                    awaitLabel("Created docs")
                    click("New file…")
                    input.performTextReplacement("../bad")
                    onNodeWithText("Create file").assertIsNotEnabled()
                    input.performTextReplacement("notes")
                    click("Create file")
                    awaitLabel("Created notes")
                    onNodeWithContentDescription("Manage notes").performClick()
                    click("Rename…")
                    input.performTextReplacement("README.md")
                    click("Rename")
                    awaitLabel("Renamed to README.md")
                    onNodeWithContentDescription("Manage README.md").performClick()
                    click("Move…")
                    onNodeWithText("Move").assertIsNotEnabled()
                    input.performTextReplacement("docs")
                    onNodeWithText("To /docs/README.md").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-move-$dark")
                    click("Move")
                    awaitLabel("Moved to docs/README.md")
                    val file = remote.resolve("docs/README.md")
                    assertTrue(file.isFile)
                    file.writeText("a note")
                    click("docs")
                    awaitLabel("README.md")
                    onNodeWithContentDescription("Manage docs/README.md").performClick()
                    click("Delete…")
                    onNodeWithText("Keep reviewing").assertIsFocused().performClick()
                    assertEquals("a note", file.readText())
                    click("Delete…")
                    onRoot().saveUiArtifacts("remote-delete-$dark")
                    click("Move to Trash")
                    awaitLabel("Moved docs/README.md to Trash")
                    assertFalse(file.exists())
                    click("Trash…")
                    awaitLabel("Restore…")
                    onRoot().saveUiArtifacts("remote-trash-$dark")
                    click("Restore…")
                    assertFalse(file.exists())
                    click("Restore")
                    awaitLabel("Restored docs/README.md")
                    assertEquals("a note", file.readText())
                    assertFalse(local.exists())
                }
            }
        }
    }

    @Test
    fun folderDeletionWarnsAboutHiddenFilesAndRestoreSupportsAnotherName() =
        withExplorer {
            val fixture = this
            val sub = remote.resolve("src").apply { mkdir() }
            sub.resolve(".hidden").writeText("one")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithContentDescription("Manage src").performClick()
                click("Delete…")
                onNodeWithText("This affects the entire folder, including hidden files.").assertIsDisplayed()
                click("Move to Trash")
                awaitLabel("Moved src to Trash")
                sub.mkdir()
                sub.resolve("new").writeText("two")
                click("Trash…")
                awaitLabel("Restore…")
                click("Restore…")
                click("Restore")
                awaitLabel("The destination already exists. Choose another name.")
                onNode(hasSetTextAction()).performTextReplacement("recovered")
                click("Restore")
                awaitLabel("Restored recovered")
                assertEquals("one", remote.resolve("recovered/.hidden").readText())
                assertEquals("two", sub.resolve("new").readText())
                click("Trash…")
                awaitLabel("No items to restore in this folder.")
            }
        }
}
