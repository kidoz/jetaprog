package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class BreakpointTreeUiTest {
    private val root = BreakpointView("/src/Cart.kt", 8, true, true, null, triggerKey = "a", group = "Checkout")
    private val child = BreakpointView("/src/Checkout.kt", 12, true, false, null, triggerKey = "b", dependsOn = "a")
    private val leaf = BreakpointView("/src/Payment.kt", 24, false, false, null, dependsOn = "b")
    private val state =
        DebugUiState(
            status = DebugStatus.PAUSED,
            hasSession = true,
            frames =
                listOf(
                    FrameView(1, "validate", "Cart.kt:8", true, root.location),
                    FrameView(2, "submitOrder", "Order.kt:42", false),
                    FrameView(3, "main", "App.kt:14", false),
                ),
            selectedFrameId = 1,
            breakpoints = listOf(root, child, leaf),
        )

    @Test
    fun undoAndRedoUsePanelFocusAfterADropAndRevealRestoredChildren() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val other = root.copy(file = "/src/Submit.kt", triggerKey = "d")
            val sibling = leaf.copy(file = "/src/Inventory.kt", dependsOn = "a")
            val panelState = mutableStateOf(state.copy(breakpoints = state.breakpoints + other + sibling))
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    DebugSidePanel(
                        panelState.value,
                        { intent ->
                            commands.add(intent)
                            val current = panelState.value
                            panelState.value =
                                when (intent) {
                                    is DebugIntent.SetBreakpointProperties -> {
                                        assertEquals(child.withTrigger(other), intent)
                                        val moved = child.copy(dependsOn = other.triggerKey)
                                        current.copy(
                                            breakpoints = current.breakpoints.map { if (it == child) moved else it },
                                            triggerHistory = current.triggerHistory.record(child.dependsOn, moved),
                                        )
                                    }

                                    DebugIntent.UndoTrigger -> {
                                        checkNotNull(current.restoreTrigger(false))
                                    }

                                    DebugIntent.RedoTrigger -> {
                                        checkNotNull(current.restoreTrigger(true))
                                    }

                                    else -> {
                                        error("Unexpected action $intent")
                                    }
                                }
                        },
                        Modifier.size(264.dp, 420.dp).testTag("panel"),
                        onShowBreakpoints = {},
                    )
                }
            }
            val panel = onNodeWithTag("panel")
            val picker = onNodeWithContentDescription("Breakpoint view")
            val undo = onNodeWithContentDescription("Undo trigger change")
            val redo = onNodeWithContentDescription("Redo trigger change")
            val primary = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
            picker.performClick()
            onNodeWithText("Dependencies").performClick()
            undo.assertDoesNotExist()
            val handle = onNodeWithContentDescription("Drag Checkout.kt:12 to change trigger")
            val from = handle.fetchSemanticsNode().boundsInRoot.center
            val to = onNodeWithText(other.where).fetchSemanticsNode().boundsInRoot.center
            handle.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center + (to - from))
                release()
            }
            undo.assertIsDisplayed()
            onNodeWithText("Tree").assertIsDisplayed()
            redo.assertIsNotEnabled()
            panel.performKeyInput { withKeyDown(primary) { pressKey(Key.Z) } }
            undo.assertIsNotEnabled()
            panel.performKeyInput { withKeyDown(primary) { withKeyDown(Key.ShiftLeft) { pressKey(Key.Z) } } }
            redo.assertIsNotEnabled()
            onNodeWithContentDescription("Collapse Cart.kt:8").performClick()
            onNodeWithText("Inventory.kt:24").assertDoesNotExist()
            undo.performClick()
            onNodeWithText("Inventory.kt:24").assertIsDisplayed()
            onNodeWithText("Checkout.kt:12").assertIsDisplayed()
            panel.performMouseInput { moveTo(topLeft) }
            panel.saveUiArtifacts("breakpoint-history-dark")
            runOnIdle { dark.value = false }
            panel.saveUiArtifacts("breakpoint-history-light")
            picker.performClick()
            onNodeWithText("Grouped").performClick()
            redo.performClick()
            runOnIdle {
                assertEquals(5, commands.size)
                assertEquals(other.triggerKey, panelState.value.breakpoints[1].dependsOn)
            }
        }

    @Test
    fun switchesViewsNavigatesAndKeepsGroupAndBranchExpansionIndependent() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            val opened = mutableListOf<SourceLocation>()
            val sibling = leaf.copy(file = "/src/Inventory.kt", line = 15, dependsOn = "a")
            val panelState =
                state.copy(
                    breakpoints =
                        listOf(
                            root,
                            child.copy(activated = true, verified = true),
                            leaf.copy(enabled = true),
                            sibling,
                        ),
                )
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    DebugSidePanel(
                        panelState,
                        { error("Unexpected debug action $it") },
                        Modifier.size(264.dp, 420.dp).testTag("tree"),
                        onOpenLocation = opened::add,
                        onShowBreakpoints = {},
                    )
                }
            }
            val picker = onNodeWithContentDescription("Breakpoint view")
            onNodeWithText("Grouped").assertIsDisplayed()
            onNodeWithContentDescription("Collapse group Checkout").performClick()
            picker.requestFocus().performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Dependencies").performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.Enter)
            }
            onNodeWithTag("tree").performMouseInput { moveTo(center) }
            onNodeWithText("Verified").assertIsDisplayed()
            onNodeWithText("Active").assertIsDisplayed()
            onNodeWithText("Waiting").assertIsDisplayed()
            onNodeWithText("Disabled").assertIsDisplayed()
            onNodeWithTag("tree").saveUiArtifacts("breakpoint-tree-dark")
            runOnIdle { dark.value = false }
            onNodeWithTag("tree").saveUiArtifacts("breakpoint-tree-light")
            onNodeWithText("Payment.kt:24").performClick()
            val parent = onNodeWithText("Checkout.kt:12")
            parent.requestFocus().performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("Payment.kt:24").assertDoesNotExist()
            onNodeWithContentDescription("Collapse Cart.kt:8").performClick()
            parent.assertDoesNotExist()
            picker.performClick()
            onNodeWithText("Grouped").performClick()
            onNodeWithContentDescription("Expand group Checkout").assertIsDisplayed()
            picker.performClick()
            onNodeWithText("Dependencies").performClick()
            onNodeWithContentDescription("Expand Cart.kt:8").performClick()
            onNodeWithText("Payment.kt:24").assertDoesNotExist()
            parent.requestFocus().performKeyInput {
                pressKey(Key.DirectionRight)
                pressKey(Key.Enter)
            }
            onNodeWithText("Payment.kt:24").assertIsDisplayed()
            runOnIdle { assertEquals(listOf(leaf.location, child.location), opened) }
        }

    @Test
    fun liveStatesAndMissingTriggersUpdateWhileTheTreeIsOpen() =
        runComposeUiTest {
            val current = mutableStateOf(state.copy(breakpoints = listOf(root, child)))
            val opened = mutableListOf<SourceLocation>()
            setContent {
                JetaProgTheme {
                    DebugSidePanel(
                        current.value,
                        { error("Unexpected debug action $it") },
                        Modifier.size(300.dp, 420.dp).testTag("orphans"),
                        onOpenLocation = opened::add,
                    )
                }
            }
            onNodeWithContentDescription("Breakpoint view").performClick()
            onNodeWithText("Dependencies").performClick()
            onNodeWithText("Waiting").assertIsDisplayed()
            val active = child.copy(activated = true, verified = true)
            runOnIdle { current.value = state.copy(breakpoints = listOf(root, active)) }
            onNodeWithText("Active").assertIsDisplayed()
            runOnIdle { current.value = state.copy(breakpoints = listOf(root, active.copy(verified = false))) }
            onNodeWithText("Unverified").assertIsDisplayed()
            runOnIdle { current.value = state.copy(breakpointsMuted = true, breakpoints = listOf(root)) }
            onNodeWithText("Muted").assertIsDisplayed()
            val moved = child.copy(line = 41)
            runOnIdle { current.value = state.copy(breakpoints = listOf(moved, leaf)) }
            onNodeWithText("Missing triggers").assertIsDisplayed()
            onNodeWithTag("orphans").performMouseInput { moveTo(center) }
            onNodeWithTag("orphans").saveUiArtifacts("breakpoint-tree-missing")
            onNodeWithText("Checkout.kt:41").performClick()
            onNodeWithContentDescription("Collapse Checkout.kt:41").performClick()
            runOnIdle {
                assertEquals(listOf(SourceLocation("/src/Checkout.kt", 41)), opened)
                current.value = state.copy(breakpoints = listOf(root, child, leaf))
            }
            onNodeWithText("Missing triggers").assertDoesNotExist()
            onNodeWithContentDescription("Expand Checkout.kt:12").assertIsDisplayed()
            onNodeWithText("Payment.kt:24").assertDoesNotExist()
        }

    @Test
    fun treeMenuEditsPropertiesWithoutOpeningSourceAndKeepsTheTrigger() =
        runComposeUiTest {
            val bp = child.copy(file = "/src/Checkout.cs", condition = "qty > 1", hitCount = 2, group = "Checkout")
            val commands = mutableListOf<DebugIntent>()
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(
                        Modifier
                            .size(502.dp, 434.dp)
                            .background(LocalIntelliJColors.current.editorBackground)
                            .testTag("tree-actions"),
                    ) {
                        DebugSidePanel(
                            state.copy(breakpoints = listOf(root, bp, leaf)),
                            commands::add,
                            Modifier.size(284.dp, 396.dp),
                            onOpenLocation = { error("Unexpected navigation") },
                        )
                    }
                }
            }
            onNodeWithContentDescription("Breakpoint view").performClick()
            onNodeWithText("Dependencies").performClick()
            val row = onNodeWithText(bp.where)
            row.performMouseInput { click(centerRight, button = MouseButton.Secondary) }
            val panel = onNodeWithTag("tree-actions")
            panel.saveUiArtifacts("tree-actions-dark")
            runOnIdle { dark.value = false }
            panel.saveUiArtifacts("tree-actions-light")
            onNodeWithText("Breakpoint Properties…").performClick()
            val condition = onNodeWithContentDescription("C# condition on line 12")
            condition.assertTextEquals("qty > 1")
            onNodeWithContentDescription("Group").assertTextEquals("Checkout")
            onNodeWithText("Remove after first pause").assertIsNotEnabled()
            condition.performTextReplacement("qty > 3")
            onNodeWithText("Cancel").performClick()
            runOnIdle { assertTrue(commands.isEmpty()) }
            row.requestFocus().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            onNode(isPopup()).performKeyInput { pressKey(Key.Enter) }
            condition.assertTextEquals("qty > 1")
            condition.performTextReplacement("qty > 4")
            onNodeWithContentDescription("Hit count on line 12").performTextReplacement("5")
            onNode(isPopup()).saveUiArtifacts("tree-properties-light")
            onNodeWithText("Apply").performClick()
            val edit =
                DebugIntent.SetBreakpointProperties(bp.file, 12, true, false, "qty > 4", 5, false, "Checkout", root.id)
            runOnIdle { assertEquals(edit, commands.single()) }
            row.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Disable Breakpoint").performClick()
            runOnIdle { assertEquals(DebugIntent.SetBreakpointEnabled(bp.id, false), commands.last()) }
        }

    @Test
    fun treeTriggerMenuExcludesCyclesAndRepairsMissingTriggersWithoutChangingOtherSettings() =
        runComposeUiTest {
            val other = root.copy(file = "/src/Order.kt", enabled = false, triggerKey = null)
            val bp = child.copy(hitCount = 3, group = "Billing")
            val current = mutableStateOf(state.copy(breakpoints = listOf(root, bp, leaf, other)))
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme {
                    Box(
                        Modifier
                            .size(502.dp, 434.dp)
                            .background(LocalIntelliJColors.current.editorBackground)
                            .testTag("trigger-menu"),
                    ) {
                        DebugSidePanel(current.value, commands::add, Modifier.size(284.dp, 396.dp))
                    }
                }
            }
            onNodeWithContentDescription("Breakpoint view").performClick()
            onNodeWithText("Dependencies").performClick()
            val row = onNodeWithText(bp.where)
            row.performMouseInput { click(centerRight, button = MouseButton.Secondary) }
            val change = onNodeWithText("Change Trigger…")
            change.performClick()
            onNode(hasAnyAncestor(isPopup()) and hasText(bp.where)).assertDoesNotExist()
            onNode(hasAnyAncestor(isPopup()) and hasText(leaf.where)).assertDoesNotExist()
            onNode(hasAnyAncestor(isPopup()) and hasText(root.where)).assertIsSelected()
            onNodeWithTag("trigger-menu").saveUiArtifacts("tree-trigger-menu")
            onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertTrue(commands.isEmpty()) }
            row.performMouseInput { click(button = MouseButton.Secondary) }
            change.performClick()
            onNodeWithText("Order.kt:8 (disabled)").performClick()
            val expected =
                DebugIntent.SetBreakpointProperties(bp.file, 12, true, false, null, 3, false, "Billing", other.id)
            runOnIdle {
                assertEquals(expected, commands.single())
                current.value = state.copy(breakpoints = listOf(bp, leaf))
            }
            onNodeWithText("Missing triggers").assertIsDisplayed()
            row.performMouseInput { click(button = MouseButton.Secondary) }
            change.performClick()
            onNodeWithText("Immediately").performClick()
            runOnIdle { assertEquals(expected.copy(triggerId = null), commands.last()) }
        }

    @Test
    fun temporaryStopsCanBeLinkedAndLogpointsOnlyOfferRelevantActions() =
        runComposeUiTest {
            val once = leaf.copy(dependsOn = null, temporaryId = "once", hitCount = 4)
            val log = child.copy(dependsOn = null, triggerKey = null, logMessage = "total={total}")
            val current = mutableStateOf(state.copy(breakpoints = listOf(root, once, log)))
            val commands = mutableListOf<DebugIntent>()
            setContent {
                JetaProgTheme {
                    DebugSidePanel(current.value, commands::add, Modifier.size(360.dp, 440.dp))
                }
            }
            onNodeWithContentDescription("Breakpoint view").performClick()
            onNodeWithText("Dependencies").performClick()
            val row = onNodeWithText(once.where)
            row.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Enable Breakpoint").performClick()
            runOnIdle { assertEquals(DebugIntent.SetBreakpointEnabled(once.id, true), commands.single()) }
            row.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Set Trigger…").performClick()
            onNode(hasAnyAncestor(isPopup()) and hasText(log.where)).assertDoesNotExist()
            onNode(hasAnyAncestor(isPopup()) and hasText(root.where)).performClick()
            val expected =
                DebugIntent.SetBreakpointProperties(once.file, 24, false, true, null, 4, false, triggerId = root.id)
            runOnIdle { assertEquals(expected, commands.last()) }
            row.performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Breakpoint Properties…").performClick()
            runOnIdle { current.value = state.copy(breakpoints = listOf(root, log)) }
            onNodeWithText("Apply").assertDoesNotExist()
            onNodeWithText(log.where).performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Set Trigger…").assertDoesNotExist()
            onNodeWithText("Disable Logpoint").assertIsDisplayed()
            onNodeWithText("Edit Logpoint…").performClick()
            onNodeWithContentDescription("Log message on line 12").performTextReplacement("qty={qty}")
            onNodeWithText("Apply").performClick()
            runOnIdle {
                assertEquals(3, commands.size)
                assertEquals(DebugIntent.SetLogpoint(log.file, log.line, "qty={qty}"), commands.last())
            }
        }
}
