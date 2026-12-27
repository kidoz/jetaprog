package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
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

@OptIn(ExperimentalTestApi::class)
class RemoteMonitorUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(label).assertIsDisplayed()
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
        awaitLabel("Cart.kt")
        onNodeWithText("Cart.kt").performClick()
        awaitLabel("Edit remote file…")
        onNodeWithText("Edit remote file…").performClick()
        onNodeWithText("Review save…").assertIsNotEnabled()
    }

    @Test
    fun automaticCheckOffersDiffAndRetainsDraftInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val file = remote.resolve("Cart.kt").apply { writeText("fun total() = 25\n") }
                val draft = "fun total() = 27\n"
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNode(hasSetTextAction()).performTextReplacement(draft)
                    file.writeText("fun total() = 30\n")
                    mainClock.advanceTimeBy(MONITOR_INTERVAL_MS)
                    awaitLabel("File changed on host.")
                    assertEquals(listOf("Cart.kt"), host.reads())
                    onRoot().saveUiArtifacts("remote-monitor-$dark")
                    onNodeWithText("Compare").performClick()
                    awaitLabel("Use latest as base")
                    onNodeWithText("Your edits").assertIsDisplayed()
                    onNodeWithText("Remote · current").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-monitor-diff-$dark")
                    onNodeWithText("Use latest as base").performClick()
                    awaitLabel("Review save…")
                    assertEquals(
                        draft,
                        onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
                    )
                    onNodeWithText("File changed on host.").assertDoesNotExist()
                    assertEquals("fun total() = 30\n", file.readText())
                    assertEquals(0, host.uploads)
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun manualCheckRetryReloadAndFolderRefreshWorkWhenMonitoringIsOff() =
        withExplorer {
            val fixture = this
            val file = remote.resolve("Cart.kt").apply { writeText("one") }
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false)
                onNodeWithText("Back to preview").performClick()
                onNodeWithText("Monitor").performClick()
                onNodeWithText("Automatic checks off").assertIsDisplayed()
                val count = host.requests.size
                file.writeText("two")
                mainClock.advanceTimeBy(MONITOR_INTERVAL_MS * 2)
                assertEquals(count, host.requests.size)
                host.failStatus = true
                onNodeWithText("Check now").performClick()
                awaitLabel("Retry check")
                host.failStatus = false
                onNodeWithText("Retry check").performClick()
                awaitLabel("File changed on host.")
                onNodeWithText("Compare").performClick()
                awaitLabel("Opened version")
                onNodeWithText("Reload preview").performClick()
                awaitLabel("two")
                onNodeWithText("Back to folder").performClick()
                remote.resolve("new.txt").writeText("three")
                onNodeWithText("Check now").performClick()
                awaitLabel("Folder changed. Refresh to see changes.")
                onRoot().saveUiArtifacts("remote-monitor-folder")
                onNodeWithText("Refresh").performClick()
                awaitLabel("new.txt")
                onNodeWithText("Folder changed. Refresh to see changes.").assertDoesNotExist()
                assertFalse(storage.exists())
            }
        }

    @Test
    fun saveReviewCannotWriteAfterAnExternalChange() =
        withExplorer {
            val fixture = this
            val file = remote.resolve("Cart.kt").apply { writeText("one") }
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNode(hasSetTextAction()).performTextReplacement("draft")
                onNodeWithText("Review save…").performClick()
                awaitLabel("Save over SSH")
                file.writeText("other")
                onNodeWithText("Check now").performClick()
                awaitLabel("File changed on host.")
                onNodeWithText("Save over SSH").assertDoesNotExist()
                onNodeWithText("Remote · reviewed").assertIsDisplayed()
                onNodeWithText("Remote · current").assertDoesNotExist()
                onRoot().saveUiArtifacts("remote-monitor-review")
                onNodeWithText("Compare").performClick()
                awaitLabel("Use latest as base")
                onNodeWithText("Back").performClick()
                onNodeWithText("Save over SSH").assertDoesNotExist()
                assertEquals(0, host.uploads)
                assertFalse(storage.exists())
            }
        }
}
