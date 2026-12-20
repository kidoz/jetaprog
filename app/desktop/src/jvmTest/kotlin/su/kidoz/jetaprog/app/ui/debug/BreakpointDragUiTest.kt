package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class BreakpointDragUiTest {
    private val first = BreakpointView("/src/Cart.kt", 8, true, true, null, triggerKey = "a")
    private val branch =
        BreakpointView(
            "/src/Checkout.cs",
            12,
            true,
            false,
            "qty > 1",
            hitCount = 3,
            group = "Checkout",
            triggerKey = "b",
            dependsOn = "a",
        )
    private val leaf = BreakpointView("/src/Payment.kt", 24, false, false, null, dependsOn = "b")
    private val other = BreakpointView("/src/Submit.kt", 31, true, true, null, triggerKey = "d")
    private val commands = mutableListOf<DebugIntent>()

    @Test
    fun draggingABranchPreviewsThenCommitsOnlyOnReleaseAndHeaderClearsTheLink() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val state =
                DebugUiState(
                    status = DebugStatus.PAUSED,
                    hasSession = true,
                    frames =
                        listOf(
                            FrameView(1, "validate", "Cart.kt:8", true, first.location),
                            FrameView(2, "submitOrder", "Order.kt:42", false),
                        ),
                    selectedFrameId = 1,
                    breakpoints = listOf(first, branch, leaf, other),
                )
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    DebugSidePanel(
                        state,
                        commands::add,
                        Modifier.size(300.dp, 420.dp).testTag("panel"),
                        onOpenLocation = { error("Drag must not navigate") },
                    )
                }
            }
            onNodeWithContentDescription("Breakpoint view").performClick()
            onNodeWithText("Dependencies").performClick()
            val handle = onNodeWithContentDescription("Drag Checkout.cs:12 to change trigger")
            val panel = onNodeWithTag("panel")
            val from = handle.fetchSemanticsNode().boundsInRoot.center
            val to = onNodeWithText(other.where).fetchSemanticsNode().boundsInRoot.center
            val header = onNodeWithText("Breakpoints").fetchSemanticsNode().boundsInRoot.center
            handle.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center + (to - from))
            }
            onNodeWithText("Set trigger").assertIsDisplayed()
            onNodeWithText("Drop here to clear trigger").assertIsDisplayed()
            runOnIdle { assertTrue(commands.isEmpty()) }
            panel.saveUiArtifacts("breakpoint-drag-dark")
            runOnIdle { dark.value = false }
            panel.saveUiArtifacts("breakpoint-drag-light")
            panel.performMouseInput { release() }
            val expected =
                DebugIntent.SetBreakpointProperties(
                    branch.file,
                    12,
                    true,
                    false,
                    "qty > 1",
                    3,
                    false,
                    "Checkout",
                    other.id,
                )
            runOnIdle { assertEquals(expected, commands.single()) }
            handle.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center + (header - from))
                release()
            }
            runOnIdle { assertEquals(listOf<DebugIntent>(expected, expected.copy(triggerId = null)), commands) }
        }

    @Test
    fun invalidTargetsOutsideDropsEscapeAndLiveRemovalAreSafe() =
        runComposeUiTest {
            val log = other.copy(logMessage = "submit", triggerKey = null)
            val temporary = first.copy(line = 40, temporaryId = "once", triggerKey = null)
            val markers = mutableStateOf(listOf(first, branch, leaf, log, temporary))
            setContent {
                JetaProgTheme {
                    DebugSidePanel(
                        DebugUiState(breakpoints = markers.value),
                        commands::add,
                        Modifier.size(300.dp, 440.dp).testTag("panel"),
                    )
                }
            }
            onNodeWithContentDescription("Breakpoint view").performClick()
            onNodeWithText("Dependencies").performClick()
            onNodeWithContentDescription("Drag Submit.kt:31 to change trigger").assertDoesNotExist()
            val panel = onNodeWithTag("panel")
            val handle = onNodeWithContentDescription("Drag Checkout.cs:12 to change trigger")
            val from = handle.fetchSemanticsNode().boundsInRoot.center
            for (bp in listOf(first, leaf, log, temporary)) {
                val to = onNodeWithText(bp.where).fetchSemanticsNode().boundsInRoot.center
                handle.performMouseInput {
                    updatePointerTo(center)
                    press()
                    moveTo(center + (to - from))
                }
                onNodeWithText(if (bp == first) "Current trigger" else "Not allowed").assertIsDisplayed()
                panel.performMouseInput { release() }
            }
            handle.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center.copy(x = -center.x))
                release()
            }
            runOnIdle {
                assertTrue(commands.isEmpty())
                markers.value = listOf(first, branch, leaf, other)
            }
            val to = onNodeWithText(other.where).fetchSemanticsNode().boundsInRoot.center
            repeat(2) { index ->
                handle.performMouseInput {
                    updatePointerTo(center)
                    press()
                    moveTo(center + (to - from))
                }
                onNodeWithText("Set trigger").assertIsDisplayed()
                if (index == 0) {
                    panel.performKeyInput { pressKey(Key.Escape) }
                } else {
                    runOnIdle { markers.value = listOf(first, other) }
                }
                onNodeWithText("Set trigger").assertDoesNotExist()
                panel.performMouseInput { release() }
                runOnIdle { assertTrue(commands.isEmpty()) }
            }
        }

    @Test
    fun droppingOnACollapsedTriggerRevealsItsChildrenAndKeepsTheMovedBranch() =
        runComposeUiTest {
            val existing = leaf.copy(line = 18, dependsOn = "d")
            val markers = mutableStateOf(listOf(first, branch, leaf, other, existing))
            setContent {
                JetaProgTheme {
                    DebugSidePanel(
                        DebugUiState(breakpoints = markers.value),
                        { intent ->
                            commands.add(intent)
                            val move = intent as DebugIntent.SetBreakpointProperties
                            val target = markers.value.single { it.id == move.triggerId }
                            markers.value =
                                listOf(first, branch.copy(dependsOn = target.triggerKey), leaf, other, existing)
                        },
                        Modifier.size(300.dp, 440.dp),
                    )
                }
            }
            onNodeWithContentDescription("Breakpoint view").performClick()
            onNodeWithText("Dependencies").performClick()
            onNodeWithContentDescription("Collapse Submit.kt:31").performClick()
            onNodeWithText(existing.where).assertDoesNotExist()
            val handle = onNodeWithContentDescription("Drag Checkout.cs:12 to change trigger")
            val from = handle.fetchSemanticsNode().boundsInRoot.center
            val to = onNodeWithText(other.where).fetchSemanticsNode().boundsInRoot.center
            handle.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center + (to - from))
                release()
            }
            onNodeWithContentDescription("Collapse Submit.kt:31").assertIsDisplayed()
            onNodeWithText(existing.where).assertIsDisplayed()
            onNodeWithContentDescription("Collapse Checkout.cs:12").performClick()
            onNodeWithText(leaf.where).assertDoesNotExist()
            runOnIdle { assertEquals(branch.withTrigger(other), commands.single()) }
        }

    @Test
    fun edgeScrollKeepsTheOriginalSourceWhenItLeavesTheViewport() =
        runComposeUiTest {
            val rows = List(20) { first.copy(line = it + 1, triggerKey = null) }
            setContent {
                JetaProgTheme {
                    DebugSidePanel(
                        DebugUiState(breakpoints = rows),
                        commands::add,
                        Modifier.size(300.dp, 440.dp).testTag("panel"),
                    )
                }
            }
            onNodeWithContentDescription("Breakpoint view").performClick()
            onNodeWithText("Dependencies").performClick()
            val panel = onNodeWithTag("panel")
            val handle = onNodeWithContentDescription("Drag Cart.kt:1 to change trigger")
            val grip = handle.fetchSemanticsNode().boundsInRoot.center
            val start = grip - panel.fetchSemanticsNode().boundsInRoot.topLeft
            panel.performMouseInput {
                updatePointerTo(start)
                press()
                moveTo(bottomCenter)
            }
            mainClock.advanceTimeBy(2_000)
            onNodeWithText("Cart.kt:20").assertIsDisplayed()
            panel.performMouseInput { release() }
            runOnIdle { assertEquals(rows.first().withTrigger(rows.last()), commands.single()) }
        }
}
