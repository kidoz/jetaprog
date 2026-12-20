package su.kidoz.jetaprog.app.ui.debug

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
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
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
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class BreakpointPresetsUiTest {
    private val first = BreakpointView("/api/Order.kt", 2, true, true, null, group = "Checkout", triggerKey = "a")
    private val child = BreakpointView("/src/Payment.kt", 5, true, false, null, group = "Checkout", dependsOn = "a")
    private val other = first.copy(file = "/ui/Order.kt", line = 8, group = null, enabled = false, triggerKey = null)
    private val waiting = BreakpointFilter("pay", child.file, "Checkout", BreakpointStatusFilter.WAITING)
    private val state =
        DebugUiState(
            status = DebugStatus.PAUSED,
            hasSession = true,
            frames = listOf(FrameView(1, "validate", "Cart.kt:14", true)),
            breakpoints = listOf(first, child, other),
            breakpointFilters =
                mapOf(
                    "Pending payments" to waiting,
                    "API orders" to BreakpointFilter(file = first.file, status = BreakpointStatusFilter.VERIFIED),
                    "Disabled stops" to BreakpointFilter(status = BreakpointStatusFilter.DISABLED),
                ),
        )
    private val commands = mutableListOf<DebugIntent>()

    @Test
    fun starAndRenameKeepTheCurrentSearchAndRejectDuplicateNames() =
        runComposeUiTest {
            val current = mutableStateOf(state)
            setContent {
                JetaProgTheme {
                    DebugSidePanel(current.value, commands::add, Modifier.size(264.dp, 520.dp))
                }
            }
            onNodeWithContentDescription("Search breakpoints").performClick()
            val field = onNodeWithContentDescription("Search breakpoint locations")
            field.performTextReplacement("api")
            onNodeWithContentDescription("Breakpoint filter presets").performClick()
            onNodeWithContentDescription("Add Pending payments to favorites").performClick()
            assertEquals(DebugIntent.SetBreakpointFilterFavorite("Pending payments", true, waiting), commands.single())
            runOnIdle { current.value = state.copy(favoriteBreakpointFilters = listOf("Pending payments")) }
            onNodeWithContentDescription("Remove Pending payments from favorites").assertIsDisplayed()
            onNodeWithContentDescription("Rename preset Pending payments").performClick()
            val name = onNodeWithContentDescription("Preset name")
            name.assertIsFocused().assertTextContains("Pending payments")
            onNodeWithText("Rename").assertIsNotEnabled()
            name.performTextReplacement("   ")
            onNodeWithText("Rename").assertIsNotEnabled()
            name.performTextReplacement(" api ORDERS ")
            onNodeWithText("A preset with this name already exists").assertIsDisplayed()
            name.performKeyInput { pressKey(Key.Enter) }
            assertEquals(1, commands.size)
            name.performTextReplacement(" Billing ")
            name.performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.RenameBreakpointFilter("Pending payments", "Billing", waiting), commands.last())
            field.assertTextContains("api")
            onNodeWithText("Order.kt:2").assertIsDisplayed()
        }

    @Test
    fun numberedShortcutsApplyTheDisplayedPresetFromPanelAndPopup() =
        runComposeUiTest {
            val current = state.copy(favoriteBreakpointFilters = listOf("Pending payments"))
            setContent {
                JetaProgTheme {
                    DebugSidePanel(current, commands::add, Modifier.size(264.dp, 520.dp))
                }
            }
            val firstKey = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
            val secondKey = if (DefaultKeymap.isMac) Key.AltLeft else Key.ShiftLeft
            onNodeWithContentDescription("Breakpoint view").requestFocus().performKeyInput {
                withKeyDown(firstKey) { withKeyDown(secondKey) { pressKey(Key.One) } }
            }
            val field = onNodeWithContentDescription("Search breakpoint locations")
            field.assertIsFocused().assertTextContains("pay")
            onNodeWithText("Payment.kt:5").assertIsDisplayed()
            onNodeWithContentDescription("Breakpoint filter presets").performClick()
            val firstRow = onNodeWithText("Pending payments")
            firstRow.assertTextContains(if (DefaultKeymap.isMac) "⌥⌘1" else "Ctrl+Shift+1")
            firstRow.performKeyInput {
                withKeyDown(firstKey) { withKeyDown(secondKey) { pressKey(Key.Two) } }
            }
            onNodeWithText("Filter presets").assertDoesNotExist()
            onNodeWithText("Order.kt:2").assertIsDisplayed()
            field.performKeyInput {
                withKeyDown(firstKey) { withKeyDown(secondKey) { pressKey(Key.Three) } }
            }
            onNodeWithText("Order.kt:8").assertIsDisplayed()
            onNodeWithText("Order.kt:2").assertDoesNotExist()
            assertEquals(emptyList(), commands)
        }

    @Test
    fun quickSwitchInTheEditorPreservesHiddenDrafts() =
        runComposeUiTest {
            val current = state.copy(favoriteBreakpointFilters = listOf("Pending payments"))
            setContent {
                JetaProgTheme {
                    Box(Modifier.width(Dimensions.dialogMinWidth.dp)) {
                        BreakpointEditor(current, commands::add, {}, dotNetWorkspace = false)
                    }
                }
            }
            val count = onNodeWithContentDescription("Hit count for Order.kt:2")
            count.performTextReplacement("5")
            count.requestFocus().performKeyInput {
                withKeyDown(if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft) {
                    withKeyDown(if (DefaultKeymap.isMac) Key.AltLeft else Key.ShiftLeft) { pressKey(Key.One) }
                }
            }
            onNodeWithContentDescription("Search breakpoint locations").assertIsFocused().assertTextContains("pay")
            count.assertDoesNotExist()
            onNodeWithText("Apply").performClick()
            val changes = listOf(first.copy(hitCount = 5))
            assertEquals(DebugIntent.ApplyBreakpoints(changes, emptySet()), commands.single())
        }

    @Test
    fun savedTextSearchIsAvailableInTheOtherViewWithoutApplyingBreakpointEdits() =
        runComposeUiTest {
            val dialog = mutableStateOf(true)
            val current = mutableStateOf(state.copy(breakpointFilters = emptyMap()))
            val dispatch: (DebugIntent) -> Unit = { intent ->
                commands.add(intent)
                if (intent is DebugIntent.SaveBreakpointFilter) {
                    current.value = current.value.copy(breakpointFilters = mapOf(intent.name to intent.filter))
                }
            }
            setContent {
                JetaProgTheme {
                    if (dialog.value) {
                        Box(Modifier.width(Dimensions.dialogMinWidth.dp)) {
                            BreakpointEditor(current.value, dispatch, { dialog.value = false }, dotNetWorkspace = false)
                        }
                    } else {
                        DebugSidePanel(current.value, dispatch, Modifier.size(264.dp, 520.dp))
                    }
                }
            }
            val search = onNodeWithContentDescription("Search breakpoints")
            val presets = onNodeWithContentDescription("Breakpoint filter presets")
            search.performClick()
            onNodeWithContentDescription("Search breakpoint locations").performTextReplacement("Payment")
            presets.performClick()
            onNodeWithContentDescription("Save current filter").performClick()
            onNodeWithContentDescription("Preset name").performTextReplacement("Billing")
            onNodeWithText("Save").performClick()
            onNodeWithText("Cancel").performClick()
            search.performClick()
            presets.performClick()
            onNodeWithText("Billing").performClick()
            onNodeWithText("Payment.kt:5").assertIsDisplayed()
            onNodeWithText("Order.kt:2").assertDoesNotExist()
            assertEquals(DebugIntent.SaveBreakpointFilter("Billing", BreakpointFilter("Payment")), commands.single())
        }

    @Test
    fun presetRestoresAllCriteriaAndCanBeSavedWithEnter() =
        runComposeUiTest {
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    DebugSidePanel(
                        state.copy(favoriteBreakpointFilters = listOf("Pending payments")),
                        commands::add,
                        Modifier.size(264.dp, 520.dp).testTag("panel"),
                    )
                }
            }
            onNodeWithContentDescription("Search breakpoints").performClick()
            val presets = onNodeWithContentDescription("Breakpoint filter presets")
            presets.performClick()
            onNodeWithContentDescription("Save current filter").assertIsNotEnabled()
            onNodeWithText("Pending payments").performClick()
            onNodeWithText("1 of 3").assertIsDisplayed()
            onNodeWithText("Payment.kt:5").assertIsDisplayed()
            onNodeWithText("Order.kt:2").assertDoesNotExist()
            onNodeWithText("Payment.kt · Checkout · Waiting").assertIsDisplayed()
            onNodeWithTag("panel").saveUiArtifacts("breakpoint-preset-applied")
            presets.performClick()
            onNodeWithText("Pending payments").assertIsSelected()
            onNodeWithContentDescription("Replace preset Pending payments").assertIsNotEnabled()
            val menu = onNodeWithText("Filter presets").onParent()
            menu.saveUiArtifacts("breakpoint-presets-dark")
            runOnIdle { dark.value = false }
            menu.saveUiArtifacts("breakpoint-presets-light")
            onNodeWithContentDescription("Save current filter").performClick()
            val name = onNodeWithContentDescription("Preset name")
            name.assertIsFocused()
            name.performTextReplacement("  ")
            onNodeWithText("Save").assertIsNotEnabled()
            name.performTextReplacement(" pending PAYMENTS ")
            onNodeWithText("A preset with this name already exists").assertIsDisplayed()
            name.performKeyInput { pressKey(Key.Enter) }
            assertEquals(emptyList(), commands)
            name.performTextReplacement("  Payment review  ")
            name.performKeyInput { pressKey(Key.Enter) }
            assertEquals(DebugIntent.SaveBreakpointFilter("Payment review", waiting), commands.single())
            onNodeWithText("Filter presets").assertDoesNotExist()
        }

    @Test
    fun replaceAndDeleteRequireConfirmationAndDoNotChangeTheSearch() =
        runComposeUiTest {
            setContent {
                JetaProgTheme {
                    DebugSidePanel(state, commands::add, Modifier.size(300.dp, 520.dp))
                }
            }
            onNodeWithContentDescription("Search breakpoints").performClick()
            onNodeWithContentDescription("Search breakpoint locations").performTextReplacement("api")
            val presets = onNodeWithContentDescription("Breakpoint filter presets")
            presets.performClick()
            val replace = onNodeWithContentDescription("Replace preset Pending payments")
            replace.performClick()
            onNodeWithText("Cancel").performClick()
            assertEquals(emptyList(), commands)
            replace.performClick()
            onNodeWithText("Replace").performClick()
            val expected = DebugIntent.SaveBreakpointFilter("Pending payments", BreakpointFilter("api"), waiting)
            assertEquals(expected, commands.single())
            presets.performClick()
            val delete = onNodeWithContentDescription("Delete preset Pending payments")
            delete.performClick()
            onNodeWithText("Cancel").performClick()
            assertEquals(1, commands.size)
            delete.performClick()
            onNodeWithText("Delete").performClick()
            assertEquals(DebugIntent.RemoveBreakpointFilter("Pending payments", waiting), commands.last())
            onNodeWithText("Order.kt:2").assertIsDisplayed()
            onNodeWithText("Payment.kt:5").assertDoesNotExist()
        }

    @Test
    fun dialogAppliesSavedSearchWithoutSavingDraftsAndKeepsMissingFilesScoped() =
        runComposeUiTest {
            val missing = BreakpointFilter(file = "/missing/Order.kt")
            val current = state.copy(breakpointFilters = state.breakpointFilters + ("Missing" to missing))
            setContent {
                JetaProgTheme {
                    Box(Modifier.width(Dimensions.dialogMinWidth.dp)) {
                        BreakpointEditor(current, commands::add, {}, dotNetWorkspace = false)
                    }
                }
            }
            val count = onNodeWithContentDescription("Hit count for Order.kt:2")
            count.performTextReplacement("4")
            onNodeWithContentDescription("Search breakpoints").performClick()
            val presets = onNodeWithContentDescription("Breakpoint filter presets")
            presets.performClick()
            onNodeWithText("Missing").performClick()
            onNodeWithText("No matching breakpoints").assertIsDisplayed()
            onNodeWithText("missing/Order.kt").assertIsDisplayed()
            presets.performClick()
            onNodeWithText("Pending payments").performClick()
            count.assertDoesNotExist()
            onNodeWithText("Payment.kt:5").assertIsDisplayed()
            assertEquals(emptyList(), commands)
            onNodeWithText("Apply").performClick()
            val changes = listOf(first.copy(hitCount = 4))
            assertEquals(DebugIntent.ApplyBreakpoints(changes, emptySet()), commands.single())
        }
}
