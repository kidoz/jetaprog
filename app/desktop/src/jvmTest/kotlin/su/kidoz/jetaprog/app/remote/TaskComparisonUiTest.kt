package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.gallery.TaskComparisonSpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.awt.datatransfer.DataFlavor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
internal class PlanClipboard : Clipboard {
    var text = ""

    @Deprecated("Use awtClipboard")
    override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("comparison")

    override suspend fun getClipEntry(): ClipEntry? = null

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val data = checkNotNull(clipEntry?.asAwtTransferable)
        text = data.getTransferData(DataFlavor.stringFlavor) as String
    }
}

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class TaskComparisonUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 20000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun threeResultsSupportOrderingAndFilteringAtBothWidths() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 730) {
                setContent { JetaProgTheme(darkTheme = dark) { TaskComparisonSpecimen() } }
                onNodeWithText("3 paths · 2 overlapping").assertIsDisplayed()
                onNodeWithText("3. agent/order").assertIsDisplayed()
                onRoot().saveUiArtifacts("task-comparison-$dark")
                onNodeWithContentDescription("Move agent/order earlier").performClick()
                onNodeWithText("2. agent/order").assertIsDisplayed()
                onNodeWithContentDescription("Move agent/order earlier").performClick()
                onNodeWithText("1. agent/order").assertIsDisplayed()
                onNodeWithText("Overlaps only").performClick()
                onNodeWithText("tests/Checkout.kt").assertDoesNotExist()
                onNodeWithContentDescription("Compare 2 and 3 for src/Cart.kt").performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun navigatesFromHistoryToReadOnlyComparisonAndBack() =
        withExplorer {
            val journal = comparisonFixture()
            val board = PlanClipboard()
            runDesktopComposeUiTest(950, 710) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model =
                        remember {
                            DashboardModel(copies, scope, journal = journal) { error("Unexpected open") }
                        }
                    LaunchedEffect(model) { model.load(local.path) }
                    val state by model.state.collectAsState()
                    val archive by journal.state.collectAsState()
                    CompositionLocalProvider(LocalClipboard provides board) {
                        JetaProgTheme(darkTheme = true) {
                            RemoteDashboardPanel(
                                state.copy(archive = archive),
                                local.path,
                                emptyMap(),
                                DashboardActions(model::dispatch, {}, {}) { _, _ -> },
                            )
                        }
                    }
                }
                awaitLabel("Worktree agents…")
                onNodeWithText("Task history").performClick()
                onNodeWithText("Compare tasks…").performClick()
                onNodeWithContentDescription("Select main for comparison").performClick()
                onNodeWithText("Read results").assertIsNotEnabled()
                onNodeWithContentDescription("Select agent/cart for comparison").performClick()
                onNodeWithText("2 selected").assertIsDisplayed()
                onRoot().saveUiArtifacts("task-comparison-select")
                assertTrue(host.requests.isEmpty())
                onNodeWithText("Read results").performClick()
                awaitLabel("2 paths · 1 overlapping")
                onNodeWithText("Only.kt").assertIsDisplayed()
                onNodeWithText("Possible conflict").assertIsDisplayed()
                onNodeWithText("private task").assertDoesNotExist()
                val count = host.requests.size
                onNodeWithText("Move earlier").performClick()
                onNodeWithText("1. agent/cart").assertIsDisplayed()
                onNodeWithText("Overlaps only").performClick()
                onNodeWithText("Only.kt").assertDoesNotExist()
                assertEquals(count, host.requests.size)
                onRoot().saveUiArtifacts("task-comparison-overlap")
                onNodeWithText("Copy order").performClick()
                awaitLabel("Order copied")
                assertTrue(board.text.contains("1. agent/cart"))
                assertTrue(board.text.contains("2. main"))
                assertTrue("private task" !in board.text)
                assertEquals(count, host.requests.size)
                onNodeWithContentDescription("Compare 1 and 2 for Cart.kt").performClick()
                awaitLabel("Possible conflict near starting line 1")
                onNodeWithText("Change 1 of 1").assertIsDisplayed()
                onNodeWithText("Stage file").assertDoesNotExist()
                onNodeWithText("Merge").assertDoesNotExist()
                onRoot().saveUiArtifacts("task-comparison-diff")
                onNodeWithText("Back to results").performClick()
                onNodeWithText("Only.kt").assertDoesNotExist()
                onNodeWithText("Change tasks").performClick()
                onNodeWithText("2 selected").assertIsDisplayed()
                onNodeWithText("Back to history").performClick()
                onNodeWithText("Compare tasks…").assertIsDisplayed()
            }
        }
}
