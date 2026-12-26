package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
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
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RemoteQueueUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.openQueue(
        fixture: QueueFixture,
        dark: Boolean,
    ) {
        setContent {
            val scope = rememberCoroutineScope()
            val model = remember { fixture.model(scope) }
            val state by model.state.collectAsState()
            JetaProgTheme(darkTheme = dark) { RemotePanel(state, model::dispatch, {}) }
        }
        onNodeWithText("Connect and compare").performClick()
        awaitLabel("Sync queue…")
        onNodeWithText("Sync queue…").performScrollTo().performClick()
        onNodeWithText("Review selection").assertIsNotEnabled()
        onNodeWithText("conflict.kt").assertDoesNotExist()
        onNodeWithText("missing.kt").assertDoesNotExist()
        onNodeWithText("Select uploads").performClick()
    }

    @Test
    fun reviewMixedTransfersAndRetryOneLostReply() {
        for (dark in listOf(true, false)) {
            withQueue {
                val fixture = this
                host.lostReply = "b.kt"
                runDesktopComposeUiTest(if (dark) 950 else 500, if (dark) 740 else 560) {
                    openQueue(fixture, dark)
                    onNodeWithContentDescription("Queue Upload c.kt").assertIsOn().performClick()
                    onNodeWithContentDescription("Queue Upload c.kt").assertIsOff()
                    onNodeWithContentDescription("Queue Download d.kt").assertIsOff().performClick()
                    onRoot().saveUiArtifacts("queue-select-$dark")
                    onNodeWithText("Review selection").performClick()
                    onNodeWithText("c.kt").assertDoesNotExist()
                    onNodeWithText("Edit selection").assertIsFocused().performClick()
                    onNodeWithContentDescription("Queue Download d.kt").assertIsOn()
                    onNodeWithText("Review selection").performClick()
                    onRoot().saveUiArtifacts("queue-review-$dark")
                    assertTrue(host.sent.isEmpty())
                    onNodeWithText("Start sync").assertIsDisplayed().performClick()
                    awaitLabel("Refresh files")
                    onNodeWithText("2 of 3 complete · 1 failed").assertIsDisplayed()
                    val progress = ProgressBarRangeInfo(2f / 3f, 0f..1f)
                    onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, progress))
                        .assertIsDisplayed()
                    onRoot().saveUiArtifacts("queue-failed-$dark")
                    onNodeWithContentDescription("Retry b.kt").assertIsDisplayed().performClick()
                    awaitLabel("3 of 3 complete")
                    onNodeWithText("Refresh files").performClick()
                    awaitLabel("Sync queue…")
                    assertEquals(listOf("a.kt", "b.kt"), host.sent.toList())
                    assertEquals("base", remote.resolve("c.kt").readText())
                    assertEquals("incoming", local.resolve("d.kt").readText())
                    assertEquals(listOf("d.kt"), reloaded)
                }
            }
        }
    }

    @Test
    fun cancelDuringSecondUploadAndResumeOnlyWaitingFiles() =
        withQueue {
            val fixture = this
            host.pause = "b.kt"
            runDesktopComposeUiTest(950, 740) {
                openQueue(fixture, true)
                onNodeWithText("Review selection").performClick()
                onNodeWithText("Start sync").performClick()
                waitUntil(timeoutMillis = 15000) { host.started.isCompleted }
                onNodeWithText("Uploading b.kt").assertIsDisplayed()
                onRoot().saveUiArtifacts("queue-running")
                onNodeWithText("Cancel queue").performClick()
                awaitLabel("Resume remaining")
                onNodeWithText("Interrupted").assertIsDisplayed()
                onNodeWithText("Cancelled").assertIsDisplayed()
                onRoot().saveUiArtifacts("queue-cancelled")
                onNodeWithText("Resume remaining").performClick()
                awaitLabel("2 of 3 complete · 1 unfinished")
                assertEquals(listOf("a.kt", "c.kt"), host.sent.toList())
                host.proceed.complete(Unit)
                onNodeWithContentDescription("Retry b.kt").performClick()
                awaitLabel("3 of 3 complete")
                assertEquals(listOf("a.kt", "c.kt", "b.kt"), host.sent.toList())
            }
        }
}
