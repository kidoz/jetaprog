package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class BreakpointSearchUiTest {
    private val first = BreakpointView("/api/Order.kt", 2, true, true, null, group = "Checkout", triggerKey = "a")
    private val child = BreakpointView("/src/Payment.kt", 5, true, false, null, group = "Checkout", dependsOn = "a")
    private val other = first.copy(file = "/ui/Order.kt", line = 8, group = null, enabled = false, triggerKey = null)
    private val state =
        DebugUiState(
            status = DebugStatus.PAUSED,
            hasSession = true,
            frames = listOf(FrameView(1, "validate", "Cart.kt:14", true)),
            breakpoints = listOf(first, child, other),
        )
    private val commands = mutableListOf<DebugIntent>()

    @Test
    fun searchFollowsViewChangesRestoresCollapsedBranchesAndScopesGroupActions() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val opened = mutableListOf<SourceLocation>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    DebugSidePanel(
                        state,
                        commands::add,
                        Modifier.size(264.dp, 480.dp).testTag("panel"),
                        onShowBreakpoints = {},
                        onOpenLocation = opened::add,
                    )
                }
            }
            val picker = onNodeWithContentDescription("Breakpoint view")
            picker.performClick()
            onNodeWithText("Dependencies").performClick()
            onNodeWithContentDescription("Collapse Order.kt:2").performClick()
            val primary = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
            picker.requestFocus().performKeyInput { withKeyDown(primary) { pressKey(Key.F) } }
            val field = onNodeWithContentDescription("Search breakpoint locations")
            field.assertIsFocused().performTextReplacement("PAY")
            onNodeWithText("1 of 3").assertIsDisplayed()
            onNodeWithText("Order.kt:2").assertIsDisplayed()
            onNodeWithText("Order.kt:8").assertDoesNotExist()
            onNodeWithText("Payment.kt:5").performClick()
            assertEquals(listOf(child.location), opened)
            onNodeWithTag("panel").saveUiArtifacts("breakpoint-search-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("panel").saveUiArtifacts("breakpoint-search-light")
            picker.performClick()
            onNodeWithText("Grouped").performClick()
            onNodeWithContentDescription("Disable matches in Checkout").performClick()
            assertEquals(DebugIntent.SetBreakpointGroupEnabled("Checkout", false, setOf(child.id)), commands.single())
            picker.performClick()
            onNodeWithText("Dependencies").performClick()
            field.performTextReplacement("nowhere")
            onNodeWithText("No matching breakpoints").assertIsDisplayed()
            field.requestFocus().performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Payment.kt:5").assertDoesNotExist()
            onNodeWithContentDescription("Expand Order.kt:2").assertIsDisplayed()
            field.performKeyInput { pressKey(Key.Escape) }
            field.assertDoesNotExist()
        }

    @Test
    fun combinesFileGroupAndStatusFiltersAndRespondsToLiveChanges() =
        runComposeUiTest {
            val current = mutableStateOf(state)
            setContent {
                JetaProgTheme {
                    DebugSidePanel(current.value, commands::add, Modifier.size(300.dp, 520.dp).testTag("panel"))
                }
            }
            onNodeWithContentDescription("Search breakpoints").performClick()
            onNodeWithContentDescription("Filter breakpoints").performClick()
            onNodeWithText("All files").performClick()
            onNodeWithText("ui/Order.kt").assertIsDisplayed()
            onNodeWithText("api/Order.kt").performClick()
            onNodeWithText("All groups").performClick()
            onNode(hasText("Checkout") and hasAnyAncestor(isPopup())).performClick()
            onNodeWithText("All statuses").performClick()
            onNode(hasText("Verified") and hasAnyAncestor(isPopup())).performClick()
            onNodeWithText("Done").performClick()
            onNodeWithText("1 of 3").assertIsDisplayed()
            onNodeWithText("Order.kt:2").assertIsDisplayed()
            onNodeWithText("Payment.kt:5").assertDoesNotExist()
            onNodeWithTag("panel").saveUiArtifacts("breakpoint-filters")
            runOnIdle { current.value = state.copy(breakpointsMuted = true) }
            onNodeWithText("No matching breakpoints").assertIsDisplayed()
            onNodeWithContentDescription("Clear breakpoint filters").performClick()
            onNodeWithText("3 of 3").assertIsDisplayed()
            assertEquals(emptyList(), commands)
        }

    @Test
    fun dialogRetainsHiddenDraftsAndValidationAndRemovesOnlyMatches() =
        runComposeUiTest {
            setContent {
                JetaProgTheme {
                    Box(
                        Modifier
                            .width(
                                Dimensions.dialogMinWidth.dp,
                            ).background(LocalIntelliJColors.current.toolWindowBackground),
                    ) {
                        BreakpointEditor(state, commands::add, {}, dotNetWorkspace = false)
                    }
                }
            }
            val count = onNodeWithContentDescription("Hit count for Order.kt:2")
            count.performTextReplacement("0")
            onNodeWithContentDescription("Search breakpoints").performClick()
            val field = onNodeWithContentDescription("Search breakpoint locations")
            field.performTextReplacement("pay")
            onNodeWithText("Clear filters to check Order.kt:2").assertIsDisplayed()
            onNodeWithText("Apply").assertIsNotEnabled()
            onNodeWithContentDescription("Clear breakpoint filters").performClick()
            count.performTextReplacement("4")
            field.performTextReplacement("pay")
            onNodeWithContentDescription("Remove matches in Checkout").performClick()
            onNodeWithText("1 breakpoint marked for removal").assertIsDisplayed()
            onNodeWithText("Apply").performClick()
            assertEquals(
                DebugIntent.ApplyBreakpoints(listOf(first.copy(hitCount = 4)), emptySet(), setOf(child.id)),
                commands.single(),
            )
        }
}
