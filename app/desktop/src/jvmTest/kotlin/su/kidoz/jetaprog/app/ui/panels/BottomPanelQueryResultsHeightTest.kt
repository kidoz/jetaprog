package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/** Measures the panel through its content slot, which sits below the drag handle and the tab strip. */
@OptIn(ExperimentalTestApi::class)
class BottomPanelQueryResultsHeightTest {
    @Test
    fun `selecting Query Results grows the panel to half the available height`() =
        runComposeUiTest {
            val selectedTab = mutableStateOf(BottomTab.TERMINAL)
            showPanel(selectedTab, containerHeight = 900)

            assertTrue(bodyHeight() < DEFAULT_BODY_MAX, "Terminal starts at the default height: ${bodyHeight()}")

            selectedTab.value = BottomTab.DATABASE

            assertTrue(bodyHeight() > GROWN_BODY_MIN, "Query Results must leave room for rows: ${bodyHeight()}")
        }

    @Test
    fun `other tabs keep their own height when Query Results is left`() =
        runComposeUiTest {
            val selectedTab = mutableStateOf(BottomTab.DATABASE)
            showPanel(selectedTab, containerHeight = 900)
            assertTrue(bodyHeight() > GROWN_BODY_MIN, "Query Results must leave room for rows: ${bodyHeight()}")

            selectedTab.value = BottomTab.TERMINAL

            assertTrue(bodyHeight() < DEFAULT_BODY_MAX, "Terminal keeps the default height: ${bodyHeight()}")
        }

    @Test
    fun `a short window keeps the default height`() =
        runComposeUiTest {
            showPanel(mutableStateOf(BottomTab.DATABASE), containerHeight = 480)

            assertTrue(bodyHeight() < DEFAULT_BODY_MAX, "Half of a short window is below the default: ${bodyHeight()}")
        }

    private fun ComposeUiTest.showPanel(
        selectedTab: MutableState<BottomTab>,
        containerHeight: Int,
    ) {
        setContent {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.requiredSize(600.dp, containerHeight.dp)) {
                    BottomPanel(
                        selectedTab = selectedTab.value,
                        problemsCount = 0,
                        onSelectTab = {},
                        onClose = {},
                    ) {
                        Box(Modifier.fillMaxSize().testTag(BODY_TAG))
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.bodyHeight(): Dp {
        val bounds = onNodeWithTag(BODY_TAG).getBoundsInRoot()
        return bounds.bottom - bounds.top
    }

    private companion object {
        const val BODY_TAG = "body"

        /** Content height of the default 260dp panel once handle and tab strip are subtracted. */
        val DEFAULT_BODY_MAX = 240.dp

        /** Content height of half a 900dp window: enough for the toolbar, SQL editor, summary and rows. */
        val GROWN_BODY_MIN = 380.dp
    }
}
