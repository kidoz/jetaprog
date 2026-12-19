package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.ui.panels.DiffKind
import su.kidoz.jetaprog.app.ui.panels.DiffLine
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.state.DiskChange
import su.kidoz.jetaprog.editor.state.EditorTab
import java.awt.Canvas
import java.awt.datatransfer.DataFlavor
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import java.awt.event.KeyEvent as AwtKeyEvent

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class DiskFoldMarkerUiTest {
    private val current = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Contains current match")
    private val policy =
        """
        const val attempts = 3
        const val jitter = true
        const val cacheWindow = 30
        const val retryTimeouts = true
        const val retryDisconnects = true
        const val retryConflicts = false
        const val checkNetwork = true
        const val logRetries = true
        const val traceRequests = false
        const val warnAfter = 2
        const val backoff = true
        const val minDelayMs = 50
        const val maxDelayMs = 5000
        const val connectMs = 2000
        const val readMs = 3000
        const val writeMs = 3000
        const val idleMs = 12000
        const val resetMs = 100
        const val reportErrors = true
        const val cacheLimit = 64
        const val cacheExpiry = 60
        const val cacheFallback = true
        const val cancelOnClose = true
        const val retryDns = false
        const val maxRedirects = 5
        """.trimIndent()

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts("marker-$name")
    }

    private fun ComposeUiTest.show(lower: Boolean = false) {
        val disk = policy.replace("minDelayMs = 50", "minDelayMs = 200")
        setContent {
            JetaProgTheme(darkTheme = !lower) {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    DiskComparison("/atlas/src/RetryPolicy.kt", policy, disk, false, {}, {})
                }
            }
        }
        onNodeWithText("Collapse unchanged lines").performClick()
        onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
        onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
        onAllNodesWithText(if (lower) "Show last 5" else "Show first 5")[if (lower) 1 else 0].performClick()
        onNodeWithText("Find").performClick()
        val field = onNodeWithContentDescription("Find in both panes")
        field.performTextInput("cache")
        onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
        if (lower) {
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
            onNodeWithText("8 of 8 · Disk").assertIsDisplayed()
        }
        onAllNodes(current).assertCountEquals(0)
        onNodeWithText("Reset section").performClick()
        val pane = if (lower) "8 of 8 · Disk line\u00A022" else "1 of 8 · Editor line\u00A03"
        onNodeWithText("$pane · Folded").assertIsDisplayed()
    }

    @Test
    fun marksOnlyTheUpperSectionEvenWhenBothContainResults() =
        runComposeUiTest {
            show()
            capture("upper")
            onNode(current).assertIsDisplayed().assertIsFocused().assertTextEquals("Show 8 unchanged lines")
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            onNodeWithText("Reveal match").performClick()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            capture("revealed")
        }

    @Test
    fun marksTheLowerSectionForTheSelectedDiskMatch() =
        runComposeUiTest {
            show(lower = true)
            capture("lower")
            onNode(current).assertIsDisplayed().assertIsFocused().assertTextEquals("Show 10 unchanged lines")
            onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").performClick()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            capture("closed")
        }

    @Test
    fun manualExpansionClearsTheMarkerAsSoonAsTheHitAppears() =
        runComposeUiTest {
            show()
            onNode(current).assertIsDisplayed()
            onAllNodesWithText("Show first 5")[0].performClick()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Show 3 unchanged lines").assertIsDisplayed()
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            capture("manual")
        }

    @Test
    fun openingTheOtherEdgeKeepsTheMarkerUntilKeyboardExpansion() =
        runComposeUiTest {
            show()
            onAllNodesWithText("Show last 5")[0].performClick()
            val marked = onNode(current).assertIsFocused().assertTextEquals("Show 3 unchanged lines")
            capture("partial")
            marked.performKeyInput { pressKey(Key.Spacebar) }
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Hide 8 unchanged lines").assertIsFocused()
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            capture("opened")
            onNodeWithText("Hide 8 unchanged lines").performClick()
            onNode(current).assertIsFocused().assertTextEquals("Show 8 unchanged lines")
        }

    @Test
    fun f3WrapsToTheEditorAndClearsTheDiskMarker() =
        runComposeUiTest {
            show(lower = true)
            onNode(current).performKeyInput { pressKey(Key.F3) }
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            onNodeWithContentDescription("Find in both panes").assertIsFocused()
            capture("next")
        }

    @Test
    fun restrictingSearchToChangesClearsTheMarkerWithoutOpeningEitherFold() =
        runComposeUiTest {
            show()
            onNode(current).assertIsDisplayed()
            onNodeWithText("Changes only").performClick()
            onNodeWithText("No matches in changes").assertIsDisplayed()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            capture("scope")
        }

    @Test
    fun clickingTheMarkerUsesTheExistingFoldButton() =
        runComposeUiTest {
            show(lower = true)
            onNodeWithText("Current match", useUnmergedTree = true).assertIsDisplayed().performMouseInput { click() }
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Hide 10 unchanged lines").assertIsFocused()
            onNodeWithText("8 of 8 · Disk").assertIsDisplayed()
            onAllNodesWithText("const val cacheFallback = true")[1].assertIsDisplayed()
            capture("clicked")
        }

    @Test
    fun openingAMarkedSectionScrollsToADistantMatchAndKeepsItOpenAfterFind() =
        runComposeUiTest {
            val text = List(100) { if (it == 97) "cache(key)" else "entry $it" }.joinToString("\n")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Entries.txt", text, text.replace("entry 0", "updated"), false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Show last 5").performClick()
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("cache")
            onNodeWithText("Reset section").performClick()
            onNode(current).assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            onAllNodesWithText("cache(key)")[0].assertIsDisplayed()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").performClick()
            onAllNodesWithText("cache(key)")[0].assertIsDisplayed()
            capture("distant")
        }

    @Test
    fun compactMarkerLeavesRoomForSixDigitsAndReset() =
        runComposeUiTest {
            val fold = mutableStateOf(DiskFold(0 until 123456).showLast())
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskFoldButton(fold.value, hasCurrentMatch = 1 in fold.value.hidden) { fold.value = it }
                    }
                }
            }
            onNode(current).assertIsDisplayed().assertTextEquals("Show 123451 lines")
            onNodeWithText("Current match", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithContentDescription("Reset section").assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            val label = onNodeWithText("Show 123451 lines", useUnmergedTree = true)
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertFalse(layouts.single().isLineEllipsized(0))
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("marker-compact")
            onNodeWithText("Show first 5").performClick()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Show 123446 lines").assertIsDisplayed()
        }

    private fun ComposeUiTest.countLabel(count: Int) = onNodeWithText("$count matches", useUnmergedTree = true)

    @Test
    fun bothFoldCountsAddUpToTheSearchTotal() =
        runComposeUiTest {
            show()
            capture("counts")
            countLabel(2).assertIsDisplayed()
            countLabel(6).assertIsDisplayed()
            onNode(current).assertIsFocused().assertTextEquals("Show 8 unchanged lines")
            onNodeWithText("1 of 8 · Editor line\u00A03 · Folded").assertIsDisplayed()
        }

    @Test
    fun partialFoldCountsOnlyOccurrencesStillHidden() =
        runComposeUiTest {
            show(lower = true)
            capture("counts-light")
            onAllNodesWithText("Show first 5")[1].performClick()
            onNode(current).assertTextEquals("Show 5 unchanged lines")
            capture("counts-partial")
            countLabel(4).assertIsDisplayed()
            countLabel(6).assertDoesNotExist()
            onNodeWithText("Reset section").performClick()
            countLabel(6).assertIsDisplayed()
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            capture("counts-reset")
        }

    @Test
    fun countsRemainOnOtherFoldsWhenTheCurrentMatchIsVisible() =
        runComposeUiTest {
            show()
            onNodeWithText("Reveal match").performClick()
            onAllNodes(current).assertCountEquals(0)
            countLabel(2).assertDoesNotExist()
            onNodeWithText("Show 10 unchanged lines").performScrollTo()
            countLabel(6).assertIsDisplayed()
            capture("counts-reveal")
        }

    @Test
    fun countIsPartOfTheFoldActionAndDoesNotAdvanceTheMatch() =
        runComposeUiTest {
            show()
            onNodeWithContentDescription("Show 8 unchanged lines, 2 matches hidden").assertIsFocused()
            onNodeWithContentDescription("Show 10 unchanged lines, 6 matches hidden").assertIsDisplayed()
            countLabel(6).performMouseInput { click() }
            onNodeWithText("Hide 10 unchanged lines").assertIsFocused()
            countLabel(6).assertDoesNotExist()
            countLabel(2).assertIsDisplayed()
            onNodeWithText("1 of 8 · Editor line\u00A03 · Folded").assertIsDisplayed()
            capture("counts-click")
        }

    @Test
    fun countsClearWithScopeAndClosingFind() =
        runComposeUiTest {
            show()
            countLabel(2).assertIsDisplayed()
            val changes = onNodeWithText("Changes only").performClick()
            onNodeWithText("No matches in changes").assertIsDisplayed()
            countLabel(2).assertDoesNotExist()
            countLabel(6).assertDoesNotExist()
            nextFold().assertDoesNotExist()
            onNodeWithText("Fold 1 of 2").assertDoesNotExist()
            capture("counts-scope")
            changes.performClick()
            countLabel(6).assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").performClick()
            countLabel(6).assertDoesNotExist()
            nextFold().assertDoesNotExist()
            capture("counts-closed")
        }

    @Test
    fun compactCountDoesNotClipTheFoldLabelOrReset() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskFoldButton(
                            DiskFold(0 until 123456).showLast(),
                            hasCurrentMatch = true,
                            hiddenMatches = 246902,
                        ) {}
                    }
                }
            }
            val count = countLabel(246902).assertIsDisplayed()
            val label = onNodeWithText("Show 123451 lines", useUnmergedTree = true)
            onNodeWithContentDescription("Reset section").assertIsDisplayed()
            val labels = mutableListOf<TextLayoutResult>()
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(labels)) }
            count.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(labels)) }
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("marker-counts-compact")
            for (layout in labels) {
                assertTrue(layout.lineCount == 1)
                assertFalse(layout.isLineEllipsized(0))
                assertTrue(layout.getLineRight(0) <= layout.size.width)
            }
            val first = onNodeWithText("Show first 5").fetchSemanticsNode().boundsInRoot
            assertTrue(first.top == onNode(current).fetchSemanticsNode().boundsInRoot.top)
            assertTrue(count.fetchSemanticsNode().boundsInRoot.top >= label.fetchSemanticsNode().boundsInRoot.bottom)
        }

    private fun ComposeUiTest.nextFold() = onNodeWithContentDescription("Next matching fold")

    private fun ComposeUiTest.previousFold() = onNodeWithContentDescription("Previous matching fold")

    @Test
    fun nextFoldSkipsTheOtherPaneAndKeepsTheDestinationClosed() =
        runComposeUiTest {
            show()
            capture("groups-start")
            nextFold().assertIsDisplayed().performClick()
            onNode(current).assertIsFocused().assertTextEquals("Show 10 unchanged lines")
            onNodeWithText("3 of 8 · Editor line\u00A020 · Folded").assertIsDisplayed()
            countLabel(2).assertIsDisplayed()
            countLabel(6).assertIsDisplayed()
            onNodeWithContentDescription("Return to previous position").assertDoesNotExist()
            capture("groups-next")
            onNode(current).performKeyInput { pressKey(Key.F3) }
            onNodeWithText("4 of 8 · Disk").assertIsDisplayed()
            onNodeWithContentDescription("Find in both panes").assertIsFocused()
            capture("groups-single")
        }

    @Test
    fun previousFoldLandsOnTheLastHitInThePrecedingSection() =
        runComposeUiTest {
            show(lower = true)
            previousFold().assertIsDisplayed().performClick()
            onNode(current).assertIsFocused().assertTextEquals("Show 8 unchanged lines")
            onNodeWithText("2 of 8 · Disk line\u00A03 · Folded").assertIsDisplayed()
            onNodeWithText("Fold 1 of 2").assertIsDisplayed()
            capture("groups-previous")
            onNodeWithText("Reveal match").performClick()
            onNodeWithText("2 of 8 · Disk").assertIsDisplayed()
            capture("groups-reveal")
        }

    @Test
    fun keyboardFoldNavigationWrapsInBothDirections() =
        runComposeUiTest {
            show()
            onNode(current).performKeyInput {
                withKeyDown(Key.AltLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
            }
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            capture("groups-last")
            onNode(current).assertIsFocused().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.F3) } }
            onNodeWithText("1 of 8 · Editor line\u00A03 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused().assertTextEquals("Show 8 unchanged lines")
            capture("groups-first")
        }

    @Test
    fun navigationSkipsExposedLinesAndPreservesPartialSections() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show first 5")[1].performClick()
            previousFold().performClick()
            nextFold().performClick()
            onNodeWithText("5 of 8 · Editor line\u00A021 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused().assertTextEquals("Show 5 unchanged lines")
            countLabel(4).assertIsDisplayed()
            onNodeWithText("Reset section").assertIsDisplayed()
            onNodeWithText("Fold 2 of 2").assertIsDisplayed()
            capture("groups-partial")
        }

    @Test
    fun noGroupControlsWhenOtherResultsAreAlreadyOpen() =
        runComposeUiTest {
            show()
            countLabel(6).performMouseInput { click() }
            nextFold().assertDoesNotExist()
            previousFold().assertDoesNotExist()
            countLabel(2).assertIsDisplayed()
            onNodeWithText("Fold 1 of 2").assertDoesNotExist()
            capture("groups-open")
        }

    @Test
    fun jumpFromPreviewUsesTheClosedRowMapAndRespectsCustomBack() =
        runComposeUiTest {
            val lines = List(100) { if (it == 2 || it == 97) "cache.$it = 30" else "retry.delay.$it = 100" }
            val local = lines.joinToString("\n")
            val disk = lines.mapIndexed { i, line -> if (i in 15..79) "retry.delay.$i = 200" else line }
            val keymap = KeymapManager()
            keymap.setShortcut(NavigationActions.BACK, KeyboardShortcut(Key.F3, alt = true))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalKeymapManager provides keymap) {
                        DiskComparison("Retry.properties", local, disk.joinToString("\n"), false, {}, {})
                    }
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cache")
            onNodeWithText("1 of 4 · Editor").assertIsDisplayed()
            field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.F3) } }
            onNodeWithText("3 of 4 · Editor line\u00A098 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused().assertTextEquals("Show 17 unchanged lines")
            val back = onNodeWithContentDescription("Return to previous position")
            back.assertIsDisplayed()
            capture("groups-away")
            onNode(current).performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.F3) } }
            field.assertIsFocused()
            back.assertDoesNotExist()
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
            onNodeWithText("3 of 4 · Editor line\u00A098 · Folded").assertIsDisplayed()
            onNodeWithText("Fold 2 of 2").assertIsDisplayed()
            capture("groups-back")
        }

    @Test
    fun compactTitleKeepsBothButtonsVisibleBesideALongPath() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskComparisonTitle("/atlas/src/main/kotlin/network/client/retry/RetryPolicy.kt") {
                            MatchingFoldButtons(12345, 12345, null, false, {}) {}
                        }
                    }
                }
            }
            val title = onNodeWithText("Compare · …/RetryPolicy.kt").assertIsDisplayed()
            val titleLayout = mutableListOf<TextLayoutResult>()
            title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(titleLayout)) }
            assertFalse(titleLayout.single().isLineEllipsized(0))
            val trigger = onNodeWithContentDescription("Choose matching fold").assertIsDisplayed()
            assertTrue(trigger.fetchSemanticsNode().config[SemanticsProperties.LiveRegion] == LiveRegionMode.Polite)
            val label = onNodeWithText("Fold 12345 of 12345", useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            previousFold().assertIsDisplayed()
            nextFold().assertIsDisplayed()
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("marker-groups-compact")
            val layout = layouts.single()
            assertTrue(layout.lineCount == 1)
            assertFalse(layout.isLineEllipsized(0))
            assertTrue(layout.getLineRight(0) <= layout.size.width)
        }

    private val cacheSettings =
        mapOf(
            2 to "cache.ttl.products = 300",
            16 to "cache.maxEntries = 2048",
            30 to "cache.refreshAfterWrite = 60s",
            44 to "cache.staleIfError = true",
            60 to "cache.timeout = 250ms",
        )

    private fun ComposeUiTest.showFive(keymap: KeymapManager = KeymapManager()) {
        val changes = setOf(11, 25, 39, 53)
        val lines = List(65) { cacheSettings[it] ?: "retry.ms.$it = 100" }
        val local = lines.joinToString("\n")
        val disk = lines.mapIndexed { i, line -> if (i in changes) "retry.ms.$i = 200" else line }
        setContent {
            JetaProgTheme(darkTheme = true) {
                CompositionLocalProvider(LocalKeymapManager provides keymap) {
                    DiskComparison("Retry.properties", local, disk.joinToString("\n"), false, {}, {})
                }
            }
        }
        onNodeWithText("Collapse unchanged lines").performClick()
        onNodeWithText("Find").performClick()
        onNodeWithContentDescription("Find in both panes").performTextInput("cache")
        onNodeWithText("1 of 10 · Editor").assertIsDisplayed()
        nextFold().performClick()
        onNodeWithText("3 of 10 · Editor line\u00A017 · Folded").assertIsDisplayed()
    }

    @Test
    fun foldPositionIsIndependentOfTheResultNumberAndWraps() =
        runComposeUiTest {
            showFive()
            capture("position-second")
            onNodeWithText("Fold 2 of 5").assertIsDisplayed()
            onNode(current).assertIsFocused().performKeyInput { pressKey(Key.F3) }
            onNodeWithText("4 of 10 · Disk").assertIsDisplayed()
            onNodeWithText("Fold 2 of 5").assertIsDisplayed()
            capture("position-preview")
            previousFold().performClick()
            onNodeWithText("Fold 1 of 5").assertIsDisplayed()
            previousFold().performClick()
            onNodeWithText("Fold 5 of 5").assertIsDisplayed()
            onNodeWithText("10 of 10 · Disk line\u00A061 · Folded").assertIsDisplayed()
            capture("position-last")
            onNode(current).assertIsFocused().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.F3) } }
            onNodeWithText("Fold 1 of 5").assertIsDisplayed()
            onNodeWithText("1 of 10 · Editor line\u00A03 · Folded").assertIsDisplayed()
            capture("position-wrap")
        }

    @Test
    fun exposingTheSelectedLineShowsOnlyTheRemainingFoldCount() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show last 5")[1].performClick()
            onNodeWithText("8 of 8 · Disk").assertIsDisplayed()
            onNodeWithText("2 matching folds").assertIsDisplayed()
            capture("position-exposed")
            onNodeWithText("Reset section").performClick()
            onNodeWithText("Fold 2 of 2").assertIsDisplayed()
            capture("position-reset")
        }

    @Test
    fun openingASectionDropsItFromTheTotalAndClosingItRestoresTheOrdinal() =
        runComposeUiTest {
            show()
            countLabel(2).performMouseInput { click() }
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            onNodeWithText("1 matching fold").assertIsDisplayed()
            capture("position-single")
            onNodeWithText("Hide 8 unchanged lines").performClick()
            onNodeWithText("Fold 1 of 2").assertIsDisplayed()
            capture("position-restored")
        }

    private fun ComposeUiTest.openPicker() {
        onNode(current).performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
    }

    @Test
    fun pickerJumpsDirectlyToTheChosenFoldWithoutOpeningIt() =
        runComposeUiTest {
            showFive()
            capture("picker-anchor")
            onNodeWithText("Fold 2 of 5").performMouseInput { click() }
            onNodeWithText("Lines 16–22").assertIsSelected()
            onNode(isPopup()).saveUiArtifacts("marker-picker-dark")
            onNodeWithText("Lines 58–65").performMouseInput { click() }
            onNodeWithText("Lines 58–65").assertDoesNotExist()
            onNodeWithText("Fold 5 of 5").assertIsDisplayed()
            onNodeWithText("9 of 10 · Editor line\u00A061 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused().assertTextEquals("Show 8 unchanged lines")
            capture("picker-jump")
            onNodeWithContentDescription("Return to previous position").performClick()
            onNodeWithText("Fold 5 of 5").assertIsDisplayed()
            onNodeWithText("9 of 10 · Editor line\u00A061 · Folded").assertIsDisplayed()
            capture("picker-back")
        }

    @Test
    fun browsingAndCancellingLeavesTheResultAndKeyboardFocusIntact() =
        runComposeUiTest {
            showFive()
            openPicker()
            onNodeWithText("Lines 16–22").assertIsSelected()
            val picker = onNode(isPopup() and hasAnyDescendant(hasText("Lines 16–22")))
            picker.performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Lines 58–65").assertIsSelected()
            onNodeWithText("3 of 10 · Editor line\u00A017 · Folded").assertIsDisplayed()
            picker.saveUiArtifacts("marker-picker-browse")
            picker.performKeyInput { pressKey(Key.Escape) }
            picker.assertDoesNotExist()
            onNodeWithContentDescription("Choose matching fold").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Fold 2 of 5, collapsed"),
            )
            onNodeWithText("Fold 2 of 5").assertIsDisplayed()
            onNode(current).assertIsFocused()
            onNodeWithText("3 of 10 · Editor line\u00A017 · Folded").assertIsDisplayed()
            capture("picker-cancel")
        }

    @Test
    fun partialSectionShowsOnlyItsRemainingRangeAndHits() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show first 5")[1].performClick()
            previousFold().performClick()
            openPicker()
            onNodeWithText("Lines 21–25")
                .assertIsDisplayed()
                .assertTextEquals("Fold 2", "Lines 21–25", "4 matches", "const val cacheExpiry = 60")
            onNode(isPopup()).saveUiArtifacts("marker-picker-light")
            onNode(isPopup()).performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.Enter)
            }
            onNodeWithText("5 of 8 · Editor line\u00A021 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused().assertTextEquals("Show 5 unchanged lines")
            onNodeWithText("Reset section").assertIsDisplayed()
            capture("picker-partial")
        }

    @Test
    fun choosingTheCurrentSectionRetainsTheLastDiskOccurrence() =
        runComposeUiTest {
            show(lower = true)
            openPicker()
            onNodeWithText("Lines 16–25").assertIsSelected()
            onNode(isPopup()).performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
            onNodeWithContentDescription("Return to previous position").assertDoesNotExist()
            capture("picker-same")
        }

    @Test
    fun pickerShowsBothRangesAfterAnInsertionAndSupportsFieldFocus() =
        runComposeUiTest {
            val lines = List(25) { if (it == 2 || it == 20) "cache.$it = 30" else "retry.ms.$it = 100" }
            val local = lines.joinToString("\n")
            val disk = lines.toMutableList().apply { add(11, "timeout = 200") }.joinToString("\n")
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DiskComparison("Retry.properties", local, disk, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cache")
            field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            onNodeWithText("Editor 15–25\nDisk 16–26").assertIsDisplayed()
            onNode(isPopup()).saveUiArtifacts("marker-picker-offsets")
            onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
            field.assertIsFocused()
            field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            onNodeWithText("Editor 15–25\nDisk 16–26").performClick()
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
            capture("picker-inserted")
        }

    private fun ComposeUiTest.openLongPicker() {
        val lines = List(281) { if (it % 14 == 2) "cache.$it = 30" else "retry.ms.$it = 100" }
        val disk = lines.mapIndexed { i, line -> if (i % 14 == 10) "retry.ms.$i = 200" else line }
        setContent {
            JetaProgTheme(darkTheme = true) {
                DiskComparison("Retry.properties", lines.joinToString("\n"), disk.joinToString("\n"), false, {}, {})
            }
        }
        onNodeWithText("Collapse unchanged lines").performClick()
        onNodeWithText("Find").performClick()
        onNodeWithContentDescription("Find in both panes").performTextInput("cache")
        nextFold().performClick()
        openPicker()
    }

    @Test
    fun longPickerScrollsToTheKeyboardCursorAndWraps() =
        runComposeUiTest {
            openLongPicker()
            onNode(isPopup()).performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Fold 20").assertIsSelected().assertIsDisplayed()
            onNode(isPopup()).saveUiArtifacts("marker-picker-long")
            onNode(isPopup()).performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Fold 1").assertIsSelected().assertIsDisplayed()
            onNode(isPopup()).performKeyInput {
                pressKey(Key.DirectionUp)
                pressKey(Key.Enter)
            }
            onNodeWithText("Fold 20 of 20").assertIsDisplayed()
            onNodeWithText("39 of 40 · Editor line\u00A0269 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
            capture("picker-twenty")
        }

    @Test
    fun focusedTriggerWorksWhenBackOwnsThePickerShortcut() =
        runComposeUiTest {
            val keymap = KeymapManager()
            keymap.setShortcut(NavigationActions.BACK, KeyboardShortcut(Key.DirectionDown, alt = true))
            showFive(keymap)
            val trigger = onNodeWithContentDescription("Choose matching fold")
            trigger.performSemanticsAction(SemanticsActions.RequestFocus)
            trigger.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            val popup = onNode(isPopup() and hasAnyDescendant(hasText("Lines 16–22")))
            popup.performKeyInput {
                pressKey(Key.MoveEnd)
                pressKey(Key.Enter)
            }
            onNodeWithText("Fold 5 of 5").assertIsDisplayed()
            val back = onNodeWithContentDescription("Return to previous position")
            back.assertIsDisplayed()
            onNode(current).assertIsFocused().performKeyInput {
                withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) }
            }
            back.assertDoesNotExist()
            onNodeWithContentDescription("Find in both panes").assertIsFocused()
            onNodeWithText("Lines 58–65").assertDoesNotExist()
            onNodeWithText("Fold 5 of 5").assertIsDisplayed()
        }

    @Test
    fun previewsIdentifyEachSectionAndClickingTheCodeJumpsToItsFirstHit() =
        runComposeUiTest {
            showFive()
            openPicker()
            onNode(isPopup()).saveUiArtifacts("marker-preview-five")
            onNodeWithText("Lines 16–22").assertIsSelected()
            for (line in cacheSettings.values) {
                onNodeWithText(line, useUnmergedTree = true).assertIsDisplayed()
            }
            onNodeWithText("cache.timeout = 250ms", useUnmergedTree = true).performMouseInput { click() }
            onNodeWithText("Fold 5 of 5").assertIsDisplayed()
            onNodeWithText("9 of 10 · Editor line\u00A061 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused().assertTextEquals("Show 8 unchanged lines")
            capture("preview-jump")
        }

    @Test
    fun firstHiddenLineUpdatesWhenASectionIsPartiallyExposedAndReset() =
        runComposeUiTest {
            show(lower = true)
            openPicker()
            onNode(isPopup()).saveUiArtifacts("marker-preview-first")
            onNodeWithText("const val cacheLimit = 64").assertIsSelected()
            onNodeWithText("const val cacheFallback = true").assertDoesNotExist()
            onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
            onAllNodesWithText("Show first 5")[1].performClick()
            openPicker()
            onNodeWithText("const val cacheExpiry = 60").assertIsSelected()
            onNode(isPopup()).saveUiArtifacts("marker-preview-exposed")
            onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Reset section").performClick()
            openPicker()
            onNodeWithText("const val cacheLimit = 64").assertIsSelected()
            onNode(isPopup()).performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
        }

    @Test
    fun longPrefixKeepsTheMatchedTextVisibleOnOneLine() =
        runComposeUiTest {
            val prefix = "module.".repeat(120)
            val lines =
                List(25) {
                    when (it) {
                        2 -> "cache.ttl = 30"
                        20 -> prefix + "client.read.CachePolicy = " + "fallback, ".repeat(120)
                        else -> "retry.ms.$it = 100"
                    }
                }
            val local = lines.joinToString("\n")
            val disk = local.replace("retry.ms.11 = 100", "retry.ms.11 = 200")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Retry.properties", local, disk, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("cache")
            nextFold().performClick()
            openPicker()
            onNode(isPopup()).saveUiArtifacts("marker-preview-long")
            val preview = onNodeWithText("CachePolicy", substring = true, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            preview.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            val layout = layouts.single()
            val source = layout.layoutInput.text
            assertTrue(source.text.startsWith("…"))
            assertTrue(layout.lineCount == 1)
            val highlight = source.spanStyles.single()
            assertTrue(source.text.substring(highlight.start, highlight.end) == "Cache")
            assertTrue(highlight.end <= layout.getLineEnd(0, visibleEnd = true))
            onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
            onNode(current).assertIsFocused()
        }

    private fun ComposeUiTest.filterPopup() =
        onNode(isPopup() and hasAnyDescendant(hasContentDescription("Filter fold previews")))

    private fun ComposeUiTest.previewFilter() = onNodeWithContentDescription("Filter fold previews")

    @Test
    fun filteringKeepsOriginalFoldNumbersAndChoosesOnlyFromVisibleRows() =
        runComposeUiTest {
            showFive()
            openPicker()
            filterPopup().saveUiArtifacts("marker-filter-open")
            val field = previewFilter().assertIsFocused()
            field.performTextInput("Cache.t")
            onNodeWithText("2 of 5 folds").assertIsDisplayed()
            onNodeWithText("Fold 2").assertDoesNotExist()
            onNodeWithText("Fold 1").assertIsSelected()
            filterPopup().saveUiArtifacts("marker-filter-two")
            field.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Fold 5").assertIsSelected()
            onNodeWithText("3 of 10 · Editor line\u00A017 · Folded").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-filter-wrap")
            field.performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.MoveEnd)
                pressKey(Key.Enter)
            }
            field.assertDoesNotExist()
            onNodeWithText("Fold 5 of 5").assertIsDisplayed()
            onNodeWithText("9 of 10 · Editor line\u00A061 · Folded").assertIsDisplayed()
            onNodeWithContentDescription("Find in both panes").assert(hasText("cache"))
            onNode(current).assertIsFocused()
            capture("filter-chosen")
        }

    @Test
    fun emptyFilterResultsIgnoreNavigationAndClearRestoresTheCurrentFold() =
        runComposeUiTest {
            showFive()
            openPicker()
            val field = previewFilter().assertIsFocused()
            field.performTextInput("timeoutz")
            onNodeWithText("No matching previews").assertIsDisplayed()
            onNodeWithText("0 of 5 folds").assertIsDisplayed()
            onNodeWithText("Fold 2").assertDoesNotExist()
            field.performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.DirectionUp)
                pressKey(Key.Enter)
            }
            field.assertIsFocused()
            filterPopup().saveUiArtifacts("marker-filter-empty")
            field.performKeyInput { pressKey(Key.Backspace) }
            onNodeWithText("Fold 5").assertIsSelected()
            filterPopup().saveUiArtifacts("marker-filter-recovered")
            onNodeWithContentDescription("Clear fold filter").performMouseInput { click() }
            field.assertIsFocused()
            onNodeWithText("Fold 2").assertIsSelected()
            onNodeWithText("Fold 5").assertIsDisplayed()
            onNodeWithContentDescription("Clear fold filter").assertDoesNotExist()
            field.performTextInput("refresh")
            onNodeWithText("Fold 3").assertIsSelected()
            field.performKeyInput { pressKey(Key.Escape) }
            field.assertDoesNotExist()
            onNode(current).assertIsFocused()
            onNodeWithText("3 of 10 · Editor line\u00A017 · Folded").assertIsDisplayed()
            onNodeWithContentDescription("Find in both panes").assert(hasText("cache"))
            openPicker()
            onNodeWithText("Fold 2").assertIsSelected()
            onNodeWithText("Fold 5").assertIsDisplayed()
            onNodeWithContentDescription("Clear fold filter").assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-filter-reopened")
        }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun filterUsesOnlyTheRemainingPreviewAndClickPreservesTheCurrentDiskHit() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show first 5")[1].performClick()
            openPicker()
            val field = previewFilter().assertIsFocused()
            field.performTextInput("Limit")
            onNodeWithText("No matching previews").assertIsDisplayed()
            onNodeWithContentDescription("Clear fold filter").performClick()
            field.performTextInput("Expiry")
            // Desktop inserts text on KEY_TYPED, separately from the spacebar shortcut.
            val root = checkNotNull(field.fetchSemanticsNode().root)
            runOnIdle {
                val space = AwtKeyEvent(Canvas(), AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, ' ')
                root.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyDown))
                val typed = KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = ' '.code, nativeEvent = space)
                root.sendKeyEvent(typed)
                root.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyUp))
            }
            field.performTextInput("= 60")
            field.assert(hasText("Expiry = 60"))
            onNodeWithText("1 of 2 folds").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-filter-light")
            onNodeWithText("const val cacheExpiry = 60", useUnmergedTree = true).performMouseInput { click() }
            field.assertDoesNotExist()
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            onNodeWithContentDescription("Find in both panes").assert(hasText("cache"))
            onNodeWithText("Reset section").assertIsDisplayed()
            onNode(current).assertIsFocused()
            capture("filter-retained")
        }

    @Test
    fun filteringAScrolledListRevealsTheRemainingRowAndClearingRestoresTheOriginalPosition() =
        runComposeUiTest {
            openLongPicker()
            val field = previewFilter().assertIsFocused()
            field.performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Fold 20").assertIsSelected().assertIsDisplayed()
            field.performTextInput(".26")
            onNodeWithText("1 of 20 folds").assertIsDisplayed()
            onNodeWithText("Fold 20").assertIsSelected().assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-filter-long")
            onNodeWithContentDescription("Clear fold filter").performClick()
            onNodeWithText("Fold 2").assertIsSelected().assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-filter-cleared")
            field.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            onNode(current).assertIsFocused()
        }

    private fun ComposeUiTest.previewLayout(fragment: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(fragment, substring = true, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        return layouts.single()
    }

    private fun TextLayoutResult.checkHighlights(
        find: String,
        filter: String,
    ) {
        val source = layoutInput.text
        val background = source.spanStyles.single { it.item.background != Color.Unspecified }
        assertTrue(source.text.substring(background.start, background.end) == find)
        val underline = source.spanStyles.single { it.item.textDecoration == TextDecoration.Underline }
        assertTrue(source.text.substring(underline.start, underline.end) == filter)
        assertTrue(lineCount == 1)
        assertTrue(underline.end <= getLineEnd(0, visibleEnd = true))
        assertTrue(getBoundingBox(underline.end - 1).right <= size.width)
    }

    @Test
    fun overlappingFilterKeepsFindVisibleOnSelectedAndUnselectedRows() =
        runComposeUiTest {
            showFive()
            openPicker()
            val field = previewFilter().assertIsFocused()
            field.performTextInput("HE.T")
            filterPopup().saveUiArtifacts("marker-highlight-overlap")
            previewLayout("cache.ttl.products").checkHighlights("cache", "he.t")
            previewLayout("cache.timeout").checkHighlights("cache", "he.t")
            field.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Fold 5").assertIsSelected()
            previewLayout("cache.timeout").checkHighlights("cache", "he.t")
            filterPopup().saveUiArtifacts("marker-highlight-wrap")
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("3 of 10 · Editor line\u00A017 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
        }

    @Test
    fun clearingAFilterRemovesOnlyTheUnderlineFromAPartialFold() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show first 5")[1].performClick()
            openPicker()
            val field = previewFilter().assertIsFocused()
            field.performTextInput("expiry = 60")
            filterPopup().saveUiArtifacts("marker-highlight-light")
            previewLayout("cacheExpiry").checkHighlights("cache", "Expiry = 60")
            onNodeWithContentDescription("Clear fold filter").performClick()
            val restored = previewLayout("cacheExpiry").layoutInput.text
            val find = restored.spanStyles.single()
            assertTrue(find.item.textDecoration == null)
            assertTrue(find.item.background != Color.Unspecified)
            onNodeWithText("Fold 2").assertIsSelected()
            filterPopup().saveUiArtifacts("marker-highlight-clear")
            field.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
        }

    @Test
    fun filteringBeyondTheVisibleEndBringsTheWholeMatchIntoViewAndRestoresTheLine() =
        runComposeUiTest {
            val setting = "cache.endpoint = https://api.example.test/catalog/inventory/products/RefreshPolicy?region=eu"
            val lines =
                List(25) {
                    when (it) {
                        2 -> "cache.ttl = 30"
                        20 -> setting
                        else -> "retry.ms.$it = 100"
                    }
                }
            val local = lines.joinToString("\n")
            val disk = local.replace("retry.ms.11 = 100", "retry.ms.11 = 200")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Retry.properties", local, disk, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("cache")
            nextFold().performClick()
            openPicker()
            val field = previewFilter().assertIsFocused()
            val original = previewLayout("RefreshPolicy")
            assertTrue(original.layoutInput.text.text == setting)
            filterPopup().saveUiArtifacts("marker-highlight-before")
            field.performTextInput("refreshpolicy")
            filterPopup().saveUiArtifacts("marker-highlight-distant")
            val filtered = previewLayout("RefreshPolicy")
            filtered.checkHighlights("cache", "RefreshPolicy")
            val excerpt = filtered.layoutInput.text.text
            assertTrue(excerpt.startsWith("cache…/products/RefreshPolicy"))
            assertTrue(excerpt.length < setting.length)
            onNodeWithContentDescription("Clear fold filter").performClick()
            assertTrue(original.layoutInput.text == previewLayout("RefreshPolicy").layoutInput.text)
            field.performTextInput("endpoint")
            previewLayout("cache.endpoint").checkHighlights("cache", "endpoint")
            filterPopup().saveUiArtifacts("marker-highlight-near")
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithContentDescription("Find in both panes").assert(hasText("cache"))
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
            capture("highlight-return")
        }

    private val firstEndpoint =
        "cache.products = https://api.example.test/catalog/inventory/products/RefreshPolicy?region=eu"
    private val secondEndpoint =
        "cache.accounts = https://api.example.test/identity/sessions/users/SessionPolicy?region=us&retry=3&timeout=250"

    private fun ComposeUiTest.openEndpoints(second: String = secondEndpoint) {
        val lines =
            List(25) {
                when (it) {
                    2 -> firstEndpoint
                    20 -> second
                    else -> "retry.ms.$it = 100"
                }
            }
        val local = lines.joinToString("\n")
        val disk = local.replace("retry.ms.11 = 100", "retry.ms.11 = 200")
        setContent {
            JetaProgTheme(darkTheme = true) {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    DiskComparison("Retry.properties", local, disk, false, {}, {})
                }
            }
        }
        onNodeWithText("Collapse unchanged lines").performClick()
        onNodeWithText("Find").performClick()
        onNodeWithContentDescription("Find in both panes").performTextInput("cache")
        nextFold().performClick()
        openPicker()
    }

    private fun ComposeUiTest.fullLine(fold: Int) = onNodeWithContentDescription("Full line for fold $fold")

    @Test
    fun inspectingFilteredLinesFollowsTheCursorAndEscapeRestoresThePicker() =
        runComposeUiTest {
            openEndpoints()
            val field = previewFilter().assertIsFocused()
            field.performTextInput("policy")
            filterPopup().saveUiArtifacts("marker-line-filtered")
            field.performKeyInput { pressKey(Key.F1) }
            filterPopup().saveUiArtifacts("marker-line-key")
            fullLine(2).assertIsDisplayed()
            onNodeWithText(secondEndpoint).assertIsDisplayed()
            field.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
            fullLine(1).assertIsDisplayed()
            fullLine(2).assertDoesNotExist()
            onNodeWithText(firstEndpoint).assertIsDisplayed()
            onNodeWithText("Fold 1").assertIsSelected()
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-line-browse")
            field.performKeyInput { pressKey(Key.Escape) }
            fullLine(1).assertDoesNotExist()
            field.assertIsFocused().assert(hasText("policy"))
            onNodeWithText("Fold 1").assertIsSelected()
            filterPopup().saveUiArtifacts("marker-line-dismiss")
            field.performKeyInput { pressKey(Key.Escape) }
            field.assertDoesNotExist()
            onNodeWithContentDescription("Find in both panes").assert(hasText("cache"))
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
            capture("line-return")
        }

    @Test
    fun hoveringATruncatedRowInspectsItWithoutMovingTheKeyboardSelection() =
        runComposeUiTest {
            openEndpoints()
            val field = previewFilter().assertIsFocused()
            onNodeWithText("Fold 1").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(100)
            fullLine(1).assertDoesNotExist()
            mainClock.advanceTimeBy(500)
            filterPopup().saveUiArtifacts("marker-line-hover")
            fullLine(1).assertIsDisplayed().performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(1).assertIsDisplayed()
            onNodeWithText("Fold 2").assertIsSelected()
            field.assertIsFocused().performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(1).assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-line-leave")
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
        }

    @Test
    fun inspectingAPartialFoldShowsTheFirstRemainingHitAndKeepsTheDiskSelection() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show first 5")[1].performClick()
            openPicker()
            val field = previewFilter().assertIsFocused()
            field.performTextInput("expiry")
            onNodeWithText("Fold 2").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(2).assertDoesNotExist()
            field.performKeyInput { pressKey(Key.F1) }
            filterPopup().saveUiArtifacts("marker-line-light")
            fullLine(2).assertIsDisplayed()
            onNodeWithText("Fold 2 · Line 21").assertIsDisplayed()
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            field.assertIsFocused().performKeyInput { pressKey(Key.F1) }
            fullLine(2).assertDoesNotExist()
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            onNodeWithText("Reset section").assertIsDisplayed()
            onNode(current).assertIsFocused()
            capture("line-partial")
        }

    @Test
    fun fullLineButtonKeepsFocusAndAnEmptyFilterCannotOpenStaleCode() =
        runComposeUiTest {
            openEndpoints()
            val field = previewFilter().assertIsFocused()
            onNodeWithContentDescription("Full line (F1)").performMouseInput { click() }
            fullLine(2).assertIsDisplayed()
            field.assertIsFocused().performTextInput("refresh")
            fullLine(1).assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-line-refilter")
            field.performTextInput("z")
            onNodeWithText("No matching previews").assertIsDisplayed()
            field.performKeyInput { pressKey(Key.F1) }
            fullLine(1).assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-line-empty")
            field.performKeyInput { pressKey(Key.Backspace) }
            fullLine(1).assertDoesNotExist()
            onNodeWithText("Fold 1").assertIsSelected()
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("1 of 4 · Editor line\u00A03 · Folded").assertIsDisplayed()
            onNode(current).assertIsFocused()
        }

    @Test
    fun pagingThroughAGeneratedLineKeepsTheFilterAndFoldInPlace() =
        runComposeUiTest {
            val line = "start " + "section.".repeat(80) + "cache.lookup " + "fallback ".repeat(80) + "end-of-line"
            openEndpoints(line)
            val field = previewFilter().assertIsFocused()
            field.performTextInput("lookup")
            field.performKeyInput { pressKey(Key.F1) }
            fullLine(2).assertIsDisplayed()
            onNodeWithText("PgUp / PgDn").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-line-long")
            repeat(6) {
                field.performKeyInput { pressKey(Key.PageDown) }
                waitForIdle()
            }
            onNodeWithText("end-of-line", substring = true).assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-line-end")
            repeat(10) {
                field.performKeyInput { pressKey(Key.PageUp) }
                waitForIdle()
            }
            onNodeWithText("start ", substring = true).assertIsDisplayed()
            field.assertIsFocused().assert(hasText("lookup"))
            onNodeWithText("Fold 2").assertIsSelected()
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-line-start")
        }

    private val copied = mutableListOf<String>()
    private var clipboardBusy = false
    private val clipboard =
        object : Clipboard {
            @Deprecated("Use awtClipboard")
            override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("Fold picker")

            override suspend fun getClipEntry(): ClipEntry? = null

            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                check(!clipboardBusy)
                copied += checkNotNull(clipEntry?.asAwtTransferable).getTransferData(DataFlavor.stringFlavor) as String
            }
        }

    private val primary = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft

    private fun ComposeUiTest.copyLine() {
        previewFilter().assertIsFocused().performKeyInput {
            withKeyDown(primary) { withKeyDown(Key.ShiftLeft) { pressKey(Key.C) } }
        }
        waitForIdle()
    }

    @Test
    fun lineCopyIgnoresPlainCopyAndEmptyResults() =
        runComposeUiTest {
            openEndpoints()
            val field = previewFilter().assertIsFocused()
            field.performKeyInput { withKeyDown(primary) { pressKey(Key.C) } }
            waitForIdle()
            assertTrue(copied.isEmpty())
            clipboardBusy = true
            copyLine()
            onNodeWithText("Clipboard busy · Line text").assertIsDisplayed()
            mainClock.advanceTimeBy(2500)
            onNodeWithText("Clipboard busy · Line text").assertIsDisplayed()
            clipboardBusy = false
            field.performTextInput("missing")
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            onNodeWithText("No matching previews").assertIsDisplayed()
            copyLine()
            assertTrue(copied.isEmpty())
            onNodeWithText("Copied").assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-copy-empty")
        }

    @Test
    fun lineCopyPreservesTheScrollPositionAndIncludesOffscreenText() =
        runComposeUiTest {
            val source = "\t  " + "section.".repeat(80) + "cache.lookup " + "fallback ".repeat(80) + "end-of-line   "
            openEndpoints(source)
            val field = previewFilter().assertIsFocused()
            field.performTextInput("lookup")
            field.performKeyInput { pressKey(Key.F1) }
            repeat(6) {
                field.performKeyInput { pressKey(Key.PageDown) }
                waitForIdle()
            }
            onNodeWithText("end-of-line", substring = true).assertIsDisplayed()
            copyLine()
            assertEquals(listOf(source), copied)
            onNodeWithText("Copied").assertIsDisplayed()
            onNodeWithText("end-of-line", substring = true).assertIsDisplayed()
            field.assertIsFocused().assert(hasText("lookup"))
            filterPopup().saveUiArtifacts("marker-copy-end")
            mainClock.advanceTimeBy(2500)
            onNodeWithText("Copy line").assertIsDisplayed()
        }

    @Test
    fun copyButtonPreservesTheOriginalLineAndRestoresFilterFocus() =
        runComposeUiTest {
            val source = "\t  $secondEndpoint&lang=日本語  \t"
            openEndpoints(source)
            val field = previewFilter().assertIsFocused()
            field.performTextInput("policy")
            field.performKeyInput { pressKey(Key.F1) }
            filterPopup().saveUiArtifacts("marker-copy-ready")
            onNodeWithText("Copy line").performMouseInput { click() }
            onNodeWithText("Copied").assertIsDisplayed()
            assertEquals(listOf(source), copied)
            fullLine(2).assertIsDisplayed()
            field.assertIsFocused().assert(hasText("policy"))
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-copy-done")
            field.performKeyInput { pressKey(Key.DirectionUp) }
            fullLine(1).assertIsDisplayed()
            onNodeWithText("Copied").assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-copy-next")
            copyLine()
            assertEquals(listOf(source, firstEndpoint), copied)
            field.performKeyInput {
                pressKey(Key.Escape)
                pressKey(Key.Escape)
            }
            onNodeWithContentDescription("Find in both panes").assert(hasText("cache"))
            onNode(current).assertIsFocused()
            capture("copy-return")
        }

    @Test
    fun shortcutCopiesTheHoveredLineWithoutMovingTheSelectedRow() =
        runComposeUiTest {
            openEndpoints()
            onNodeWithText("Fold 1").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(1).assertIsDisplayed()
            copyLine()
            assertEquals(listOf(firstEndpoint), copied)
            onNodeWithText("Copied").assertIsDisplayed()
            fullLine(1).assertIsDisplayed()
            onNodeWithText("Fold 2").assertIsSelected()
            filterPopup().saveUiArtifacts("marker-copy-hover")
            previewFilter().performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(1).assertDoesNotExist()
            copyLine()
            assertEquals(listOf(firstEndpoint, secondEndpoint), copied)
            fullLine(2).assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-copy-compact")
        }

    @Test
    fun busyClipboardCanRetryTheFirstRemainingHitWithoutChangingTheDiskResult() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show first 5")[1].performClick()
            openPicker()
            val field = previewFilter().assertIsFocused()
            field.performTextInput("expiry")
            field.performKeyInput { pressKey(Key.F1) }
            clipboardBusy = true
            copyLine()
            onNodeWithText("Retry copy").assertIsDisplayed()
            assertTrue(copied.isEmpty())
            filterPopup().saveUiArtifacts("marker-copy-busy")
            clipboardBusy = false
            onNodeWithText("Retry copy").performMouseInput { click() }
            onNodeWithText("Copied").assertIsDisplayed()
            assertEquals(listOf("const val cacheExpiry = 60"), copied)
            field.assertIsFocused().assert(hasText("expiry"))
            fullLine(2).assertIsDisplayed()
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-copy-retry")
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            onNodeWithText("Reset section").assertIsDisplayed()
            onNode(current).assertIsFocused()
            capture("copy-partial")
        }

    private val sourcePath = Path.of("/atlas/Client #1/100% 日本語/Retry.properties").toAbsolutePath().toString()

    private fun ComposeUiTest.openLocations(
        inserted: Boolean = true,
        dark: Boolean = false,
        path: String = sourcePath,
    ) {
        val lines = List(25) { if (it == 2 || it == 20) "cache.$it = 30" else "retry.ms.$it = 100" }
        val original = lines.joinToString("\n")
        val changed = lines.toMutableList().apply { add(11, "timeout = 200") }.joinToString("\n")
        val disk = if (inserted) changed else original
        val local = if (inserted) original else changed
        val tab = EditorTab(DocumentUri.file(path), "Retry.properties", diskChange = DiskChange(disk))
        setContent {
            JetaProgTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    DiskChangeBar(tab, 1, local, {}, {})
                }
            }
        }
        onNodeWithText("Compare").performClick()
        onNodeWithText("Compare · Retry.properties").assertIsDisplayed()
        onNodeWithText("Collapse unchanged lines").performClick()
        onNodeWithText("Find").performClick()
        onNodeWithContentDescription("Find in both panes").performTextInput("cache")
        nextFold().performClick()
        openPicker()
        previewFilter().performKeyInput { pressKey(Key.F1) }
        fullLine(2).assertIsDisplayed()
    }

    private fun ComposeUiTest.copyLocation(disk: Boolean = false) {
        previewFilter().assertIsFocused().performKeyInput {
            withKeyDown(Key.AltLeft) {
                withKeyDown(primary) {
                    if (disk) withKeyDown(Key.ShiftLeft) { pressKey(Key.C) } else pressKey(Key.C)
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun locationButtonsUseBothGuttersAndTheOriginalFilePath() =
        runComposeUiTest {
            openLocations()
            filterPopup().saveUiArtifacts("marker-location-split")
            onNodeWithText("Editor 21").performMouseInput { click() }
            waitForIdle()
            assertEquals(listOf("$sourcePath:21"), copied)
            previewFilter().assertIsFocused()
            filterPopup().saveUiArtifacts("marker-location-editor")
            onNodeWithText("Disk 22").performMouseInput { click() }
            waitForIdle()
            assertEquals(listOf("$sourcePath:21", "$sourcePath:22"), copied)
            previewFilter().assertIsFocused()
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-location-disk")
            copyLine()
            assertEquals("cache.20 = 30", copied.last())
            onNodeWithText("Copied").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-location-line")
        }

    @Test
    fun locationShortcutsFollowThePreviewAfterADeletion() =
        runComposeUiTest {
            openLocations(inserted = false, dark = true)
            copyLocation(disk = true)
            assertEquals(listOf("$sourcePath:21"), copied)
            filterPopup().saveUiArtifacts("marker-location-deletion")
            copyLocation()
            assertEquals("$sourcePath:22", copied.last())
            val field = previewFilter().assertIsFocused()
            field.performKeyInput { pressKey(Key.DirectionUp) }
            fullLine(1).assertIsDisplayed()
            onNodeWithText("Copy location").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-location-same")
            onNodeWithText("Copy location").performMouseInput { click() }
            waitForIdle()
            assertEquals("$sourcePath:3", copied.last())
            field.assertIsFocused()
            filterPopup().saveUiArtifacts("marker-location-copied")
            field.performKeyInput { pressKey(Key.Escape) }
            copyLocation()
            assertEquals(listOf(21, 22, 3, 3).map { "$sourcePath:$it" }, copied)
            fullLine(1).assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-location-compact")
        }

    @Test
    fun locationRetryKeepsTheFilterAndPartialDiskFold() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show first 5")[1].performClick()
            openPicker()
            val field = previewFilter().assertIsFocused()
            field.performTextInput("expiry")
            field.performKeyInput { pressKey(Key.F1) }
            clipboardBusy = true
            copyLocation()
            onNodeWithText("Retry copy").assertIsDisplayed()
            onNodeWithText("Copy line").assertIsDisplayed()
            assertTrue(copied.isEmpty())
            filterPopup().saveUiArtifacts("marker-location-busy")
            clipboardBusy = false
            onNodeWithText("Retry copy").performMouseInput { click() }
            waitForIdle()
            assertEquals(listOf("/atlas/src/RetryPolicy.kt:21"), copied)
            field.assertIsFocused().assert(hasText("expiry"))
            filterPopup().saveUiArtifacts("marker-location-retry")
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            onNodeWithText("Reset section").assertIsDisplayed()
            onNode(current).assertIsFocused()
            capture("location-partial")
        }

    @Test
    fun locationCopiesTheHoveredPreviewAndIgnoresEmptyResults() =
        runComposeUiTest {
            openEndpoints()
            onNodeWithText("Fold 1").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(1).assertIsDisplayed()
            copyLocation()
            assertEquals(listOf("Retry.properties:3"), copied)
            onNodeWithText("Fold 2").assertIsSelected()
            onNodeWithText("Copied").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-location-hover")
            val field = previewFilter().assertIsFocused()
            field.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            copyLocation(disk = true)
            onNodeWithText("Location copied").assertIsDisplayed()
            assertEquals("Retry.properties:21", copied.last())
            field.performTextInput("missing")
            onNodeWithText("No matching previews").assertIsDisplayed()
            copyLocation()
            copyLocation(disk = true)
            assertEquals(listOf("Retry.properties:3", "Retry.properties:21"), copied)
            onNodeWithText("Location copied").assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-location-empty")
        }

    @Test
    fun locationCopyKeepsTheLongLineScrolledAndReturnsToIdle() =
        runComposeUiTest {
            val source = "cache.lookup " + "section.".repeat(180) + "last-parameter"
            openEndpoints(source)
            val field = previewFilter().assertIsFocused()
            field.performTextInput("lookup")
            field.performKeyInput { pressKey(Key.F1) }
            repeat(6) {
                field.performKeyInput { pressKey(Key.PageDown) }
                waitForIdle()
            }
            onNodeWithText("last-parameter", substring = true).assertIsDisplayed()
            copyLocation(disk = true)
            assertEquals(listOf("Retry.properties:21"), copied)
            onNodeWithText("Copied").assertIsDisplayed()
            onNodeWithText("last-parameter", substring = true).assertIsDisplayed()
            field.assertIsFocused().assert(hasText("lookup"))
            filterPopup().saveUiArtifacts("marker-location-long")
            mainClock.advanceTimeBy(2500)
            onNodeWithText("Copy location").assertIsDisplayed()
            onNodeWithText("Copy line").assertIsDisplayed()
        }

    private fun ComposeUiTest.previewTab(reverse: Boolean = false) {
        filterPopup().performKeyInput {
            if (reverse) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab)
        }
        waitForIdle()
    }

    @Test
    fun previewTabCyclesThroughVisibleActionsAndEnterCopiesTheDiskLocation() =
        runComposeUiTest {
            openLocations()
            filterPopup().saveUiArtifacts("marker-focus-start")
            previewTab()
            val editor = onNodeWithText("Editor 21").assertIsFocused()
            filterPopup().saveUiArtifacts("marker-focus-editor")
            previewTab()
            val disk = onNodeWithText("Disk 22").assertIsFocused()
            filterPopup().saveUiArtifacts("marker-focus-disk")
            previewTab()
            val line = onNodeWithText("Copy line").assertIsFocused()
            filterPopup().saveUiArtifacts("marker-focus-line")
            previewTab()
            previewFilter().assertIsFocused()
            previewTab(reverse = true)
            line.assertIsFocused()
            previewTab(reverse = true)
            disk.assertIsFocused()
            previewTab(reverse = true)
            editor.assertIsFocused()
            previewTab(reverse = true)
            previewFilter().assertIsFocused()
            assertTrue(copied.isEmpty())
            previewTab()
            previewTab()
            disk.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            previewFilter().assertIsFocused()
            assertEquals(listOf("$sourcePath:22"), copied)
            fullLine(2).assertIsDisplayed()
            onNodeWithText("3 of 4 · Editor line\u00A021 · Folded").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-focus-copied")
        }

    @Test
    fun previewTabReverseAndSpaceCopyTheLineWithAnActiveFilter() =
        runComposeUiTest {
            openEndpoints()
            val filter = previewFilter().assertIsFocused()
            filter.performTextInput("policy")
            filter.performKeyInput { pressKey(Key.F1) }
            previewTab(reverse = true)
            val line = onNodeWithText("Copy line").assertIsFocused()
            filterPopup().saveUiArtifacts("marker-focus-reverse")
            previewTab(reverse = true)
            onNodeWithText("Copy location").assertIsFocused()
            filterPopup().saveUiArtifacts("marker-focus-location")
            previewTab()
            line.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            filter.assertIsFocused().assert(hasText("policy"))
            assertEquals(listOf(secondEndpoint), copied)
            fullLine(2).assertIsDisplayed()
            onNodeWithText("Fold 2").assertIsSelected()
            filterPopup().saveUiArtifacts("marker-focus-space")
        }

    @Test
    fun previewTabEscapeClosesOnlyThePreviewThenReturnsToTheCurrentFold() =
        runComposeUiTest {
            show(lower = true)
            onAllNodesWithText("Show first 5")[1].performClick()
            openPicker()
            val filter = previewFilter().assertIsFocused()
            filter.performTextInput("expiry")
            filter.performKeyInput { pressKey(Key.F1) }
            previewTab()
            val location = onNodeWithText("Copy location").assertIsFocused()
            filterPopup().saveUiArtifacts("marker-focus-partial")
            location.performKeyInput { pressKey(Key.Escape) }
            fullLine(2).assertDoesNotExist()
            filter.assertIsFocused().assert(hasText("expiry"))
            filterPopup().saveUiArtifacts("marker-focus-escape")
            filter.performKeyInput { pressKey(Key.Escape) }
            filter.assertDoesNotExist()
            onNode(current).assertIsFocused()
            onNodeWithText("8 of 8 · Disk line\u00A022 · Folded").assertIsDisplayed()
            onNodeWithText("Reset section").assertIsDisplayed()
            assertTrue(copied.isEmpty())
            capture("focus-return")
        }

    @Test
    fun previewTabKeepsAHoveredTargetStableUntilActivation() =
        runComposeUiTest {
            openEndpoints()
            onNodeWithText("Fold 1").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(1).assertIsDisplayed()
            previewTab(reverse = true)
            val button = onNodeWithText("Copy line").assertIsFocused()
            onNodeWithText("Fold 2").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(1).assertIsDisplayed()
            onNodeWithText("Fold 2").assertIsSelected()
            filterPopup().saveUiArtifacts("marker-focus-hover")
            button.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            previewFilter().assertIsFocused()
            assertEquals(listOf(firstEndpoint), copied)
            mainClock.advanceTimeBy(500)
            fullLine(2).assertIsDisplayed()
            onNodeWithText("Copied").assertDoesNotExist()
        }

    @Test
    fun previewTabKeepsRetryFocusedUntilTheKeyboardCopySucceeds() =
        runComposeUiTest {
            openEndpoints()
            previewFilter().performKeyInput { pressKey(Key.F1) }
            previewTab()
            clipboardBusy = true
            onNodeWithText("Copy location").assertIsFocused().performKeyInput { pressKey(Key.NumPadEnter) }
            val retry = onNodeWithText("Retry copy").assertIsFocused()
            assertTrue(copied.isEmpty())
            filterPopup().saveUiArtifacts("marker-focus-retry")
            clipboardBusy = false
            retry.performKeyInput { pressKey(Key.Enter) }
            previewFilter().assertIsFocused()
            assertEquals(listOf("Retry.properties:21"), copied)
            fullLine(2).assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-focus-success")
        }

    @Test
    fun previewTabRestoresTheFilterWhenBrowsingRemovesTheDiskButton() =
        runComposeUiTest {
            openLocations(inserted = false, dark = true)
            previewTab()
            previewTab()
            onNodeWithText("Disk 21").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
            previewFilter().assertIsFocused()
            fullLine(1).assertIsDisplayed()
            onNodeWithText("Disk 21").assertDoesNotExist()
            previewTab()
            onNodeWithText("Copy location").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            previewFilter().assertIsFocused()
            assertEquals(listOf("$sourcePath:3"), copied)
            previewTab()
            previewTab()
            val line = onNodeWithText("Copy line").assertIsFocused()
            filterPopup().saveUiArtifacts("marker-focus-browse")
            line.performKeyInput { pressKey(Key.F1) }
            fullLine(1).assertDoesNotExist()
            previewFilter().assertIsFocused()
            assertEquals(listOf("$sourcePath:3"), copied)
            previewTab()
            previewFilter().assertDoesNotExist()
            onNode(current).assertIsFocused()
        }

    @Test
    fun previewTabWithNoResultsStillClosesTheCompactPicker() =
        runComposeUiTest {
            openEndpoints()
            val filter = previewFilter().assertIsFocused()
            filter.performKeyInput { pressKey(Key.F1) }
            filter.performTextInput("absent")
            onNodeWithText("No matching previews").assertIsDisplayed()
            previewTab(reverse = true)
            filter.assertDoesNotExist()
            onNode(current).assertIsFocused()
            assertTrue(copied.isEmpty())
        }

    private val deepPath =
        Path
            .of("/atlas/Client #1/100% 日本語/services/identity/session-management/configuration/Retry.properties")
            .toAbsolutePath()
            .toString()

    private fun ComposeUiTest.locationHint(reference: String) =
        onNodeWithText(reference, substring = true, useUnmergedTree = true)

    @Test
    fun locationTooltipLeavesTheSelectedRowVisibleForBothGutters() =
        runComposeUiTest {
            openLocations(path = deepPath)
            val panel = fullLine(2).fetchSemanticsNode().boundsInWindow
            previewTab()
            mainClock.advanceTimeBy(300)
            filterPopup().saveUiArtifacts("marker-tip-editor")
            val editor = locationHint("$deepPath:21").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            assertTrue(editor.right <= panel.left, "Editor hint $editor must sit beside $panel")
            onNodeWithText("Editor 21").assertIsFocused()
            previewTab()
            mainClock.advanceTimeBy(300)
            filterPopup().saveUiArtifacts("marker-tip-disk")
            val disk = locationHint("$deepPath:22").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            assertTrue(disk.right <= panel.left, "Disk hint $disk must sit beside $panel")
            onNodeWithText("Disk 22").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            previewFilter().assertIsFocused()
            assertEquals(listOf("$deepPath:22"), copied)
            mainClock.advanceTimeBy(300)
            locationHint("$deepPath:22").assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-tip-copied")
        }

    @Test
    fun locationTooltipMovesBelowThePickerWhenNeitherSideFits() =
        runDesktopComposeUiTest(600, 768) {
            openLocations(dark = true, path = deepPath)
            val panel = fullLine(2).fetchSemanticsNode().boundsInWindow
            previewTab()
            mainClock.advanceTimeBy(300)
            filterPopup().saveUiArtifacts("marker-tip-narrow")
            val hint = locationHint("$deepPath:21").assertIsDisplayed()
            val bounds = hint.fetchSemanticsNode().boundsInWindow
            assertTrue(bounds.top >= panel.bottom, "Narrow hint $bounds must sit below $panel")
            assertTrue(bounds.left >= 0 && bounds.right <= 600 && bounds.bottom <= 768)
            val layouts = mutableListOf<TextLayoutResult>()
            hint.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertFalse(layouts.single().hasVisualOverflow)
            onNodeWithText("Editor 21").assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            previewFilter().assertIsFocused()
            assertEquals(listOf("$deepPath:21"), copied)
            filterPopup().saveUiArtifacts("marker-tip-narrow-copy")
        }

    @Test
    fun locationTooltipOnHoverKeepsTheFilterAndRowInPlace() =
        runComposeUiTest {
            openLocations(inserted = false, dark = true, path = deepPath)
            val panel = fullLine(2).fetchSemanticsNode().boundsInWindow
            val disk = onNodeWithText("Disk 21")
            previewFilter().performMouseInput { moveTo(center) }
            disk.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            filterPopup().saveUiArtifacts("marker-tip-hover")
            val bounds = locationHint("$deepPath:21").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            assertTrue(bounds.right <= panel.left, "Hover hint $bounds must sit beside $panel")
            previewFilter().assertIsFocused()
            assertEquals(panel, fullLine(2).fetchSemanticsNode().boundsInWindow)
            disk.performMouseInput { click() }
            waitForIdle()
            assertEquals(listOf("$deepPath:21"), copied)
            previewFilter().assertIsFocused()
            filterPopup().saveUiArtifacts("marker-tip-click")
        }

    @Test
    fun locationTooltipWaitsForHoverAndStaysClosedAfterCopy() =
        runComposeUiTest {
            openLocations(path = deepPath)
            val button = onNodeWithText("Editor 21")
            val hint = locationHint("$deepPath:21")
            button.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(100)
            hint.assertDoesNotExist()
            previewFilter().performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            hint.assertDoesNotExist()
            button.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            hint.assertIsDisplayed()
            button.performMouseInput { click() }
            mainClock.advanceTimeBy(3000)
            hint.assertDoesNotExist()
            assertEquals(listOf("$deepPath:21"), copied)
            filterPopup().saveUiArtifacts("marker-tip-rest")
        }

    @Test
    fun locationTooltipTracksTheSharedLineAndClearsOnEscape() =
        runComposeUiTest {
            openLocations(dark = true, path = deepPath)
            previewFilter().performKeyInput { pressKey(Key.DirectionUp) }
            previewTab()
            val location = onNodeWithText("Copy location").assertIsFocused()
            mainClock.advanceTimeBy(2500)
            val hint = locationHint("$deepPath:3").assertIsDisplayed()
            val panel = fullLine(1).fetchSemanticsNode().boundsInWindow
            assertTrue(hint.fetchSemanticsNode().boundsInWindow.right <= panel.left)
            filterPopup().saveUiArtifacts("marker-tip-shared")
            location.performKeyInput { pressKey(Key.Escape) }
            hint.assertDoesNotExist()
            fullLine(1).assertDoesNotExist()
            previewFilter().assertIsFocused()
            assertTrue(copied.isEmpty())
            filterPopup().saveUiArtifacts("marker-tip-escape")
        }

    @Test
    fun locationTooltipUsesFreeSpaceOnTheRightAndAbove() {
        val picker = IntRect(10, 250, 410, 550)
        val position = FoldLocationPosition(picker, gap = 8)
        val button = IntRect(290, 480, 340, 504)
        val hint = IntSize(320, 100)

        fun at(width: Int) = position.calculatePosition(button, IntSize(width, 600), LayoutDirection.Ltr, hint)

        assertEquals(IntOffset(418, 442), at(800))
        assertEquals(IntOffset(50, 142), at(480))
    }

    private fun ComposeUiTest.assertPreviewHints(
        next: String,
        previous: String,
    ) {
        for (text in listOf("Tab → $next", "Shift+Tab → $previous", "Esc Hide preview")) {
            assertSingleLineLabel(text)
        }
    }

    private fun ComposeUiTest.assertSingleLineLabel(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text, useUnmergedTree = true)
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        with(layouts.single()) {
            assertEquals(1, lineCount, text)
            assertFalse(isLineEllipsized(0), text)
            // FlowRow can measure the paragraph wider than the label. Check the actual line bounds.
            assertTrue(getLineLeft(0) >= 0 && getLineRight(0) <= size.width, text)
            assertTrue(getLineBottom(0) <= size.height, text)
        }
    }

    @Test
    fun previewHintsFollowFocusThroughBothGuttersAndBackToTheFilter() =
        runComposeUiTest {
            openLocations()
            filterPopup().saveUiArtifacts("marker-keys-start")
            assertPreviewHints("Editor", "Copy line")
            previewTab()
            onNodeWithText("Editor 21").assertIsFocused()
            assertPreviewHints("Disk", "Filter")
            filterPopup().saveUiArtifacts("marker-keys-editor")
            previewTab()
            onNodeWithText("Disk 22").assertIsFocused()
            assertPreviewHints("Copy line", "Editor")
            filterPopup().saveUiArtifacts("marker-keys-disk")
            previewTab()
            onNodeWithText("Copy line").assertIsFocused()
            assertPreviewHints("Filter", "Disk")
            filterPopup().saveUiArtifacts("marker-keys-line")
            previewTab()
            previewFilter().assertIsFocused()
            assertPreviewHints("Editor", "Copy line")
            assertTrue(copied.isEmpty())
        }

    @Test
    fun previewHintsDescribeTheSharedLocationAndDisappearOnEscape() =
        runComposeUiTest {
            openEndpoints()
            val filter = previewFilter().assertIsFocused()
            filter.performTextInput("policy")
            onNodeWithText("Esc Hide preview").assertDoesNotExist()
            filter.performKeyInput { pressKey(Key.F1) }
            filterPopup().saveUiArtifacts("marker-keys-shared")
            assertPreviewHints("Location", "Copy line")
            previewTab(reverse = true)
            onNodeWithText("Copy line").assertIsFocused()
            assertPreviewHints("Filter", "Location")
            filterPopup().saveUiArtifacts("marker-keys-reverse")
            previewTab(reverse = true)
            val button = onNodeWithText("Copy location").assertIsFocused()
            assertPreviewHints("Copy line", "Filter")
            button.performKeyInput { pressKey(Key.Escape) }
            filter.assertIsFocused().assert(hasText("policy"))
            onNodeWithText("Esc Hide preview").assertDoesNotExist()
            fullLine(2).assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-keys-escape")
            assertTrue(copied.isEmpty())
        }

    @Test
    fun previewHintsRemainVisibleWithTheNarrowLocationTooltipAndAfterCopy() =
        runDesktopComposeUiTest(600, 768) {
            openLocations(dark = true, path = deepPath)
            previewTab()
            val button = onNodeWithText("Editor 21").assertIsFocused()
            val path = locationHint("$deepPath:21").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-keys-narrow")
            assertPreviewHints("Disk", "Filter")
            val bottom = onNodeWithText("Esc Hide preview").fetchSemanticsNode().boundsInWindow.bottom
            assertTrue(bottom < path.fetchSemanticsNode().boundsInWindow.top)
            button.performKeyInput { pressKey(Key.Enter) }
            previewFilter().assertIsFocused()
            assertEquals(listOf("$deepPath:21"), copied)
            assertPreviewHints("Editor", "Copy line")
            filterPopup().saveUiArtifacts("marker-keys-after")
        }

    @Test
    fun previewHintsFitWithFiveDigitGuttersAndThePagingLabel() =
        runDesktopComposeUiTest(Dimensions.popupCompletionWidth, 320) {
            val text = "cache.lookup " + "section.".repeat(180) + "last-parameter"
            val editor = DiffLine(12345, ' ', text, DiffKind.CONTEXT)
            val disk = editor.copy(number = 12346)
            val diff = DiskDiff(listOf(editor), listOf(disk), listOf(null), listOf(null)) {}
            val hit = DiskHit(0, false, FindMatch(0, 5))
            val source = FoldSource("/atlas/Retry.properties", diff, hit)
            val line = FoldLine(text, hit)
            val inspection = FoldInspection()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    FoldFullLine(12344, source, "lookup", line, rememberLazyListState(), inspection, null) {}
                }
            }
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("marker-keys-large")
            assertPreviewHints("Editor", "Copy line")
            for (label in listOf("Fold 12345", "Editor 12345", "Disk 12346", "PgUp / PgDn", "Copy line")) {
                assertSingleLineLabel(label)
            }
        }

    @Test
    fun previewHintsStayBelowTheScrolledLineAndLeaveNoStaleHints() =
        runComposeUiTest {
            openEndpoints("cache.lookup " + "section.".repeat(180) + "last-parameter")
            val filter = previewFilter().assertIsFocused()
            filter.performTextInput("lookup")
            filter.performKeyInput { pressKey(Key.F1) }
            val hint = onNodeWithText("Esc Hide preview")
            assertPreviewHints("Location", "Copy line")
            val bounds = hint.fetchSemanticsNode().boundsInWindow
            filterPopup().saveUiArtifacts("marker-keys-long")
            repeat(6) {
                filter.performKeyInput { pressKey(Key.PageDown) }
                waitForIdle()
            }
            val end = onNodeWithText("last-parameter", substring = true).assertIsDisplayed()
            assertTrue(end.fetchSemanticsNode().boundsInWindow.bottom <= bounds.top)
            assertEquals(bounds, hint.fetchSemanticsNode().boundsInWindow)
            onNodeWithText("PgUp / PgDn").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-keys-end")
            filter.assertIsFocused().performTextInput("missing")
            onNodeWithText("No matching previews").assertIsDisplayed()
            hint.assertDoesNotExist()
            onNodeWithText("PgUp / PgDn").assertDoesNotExist()
            filterPopup().saveUiArtifacts("marker-keys-empty")
        }

    @Test
    fun previewHintsExplainFocusOnHoverWithoutMovingTheSelectedRow() =
        runComposeUiTest {
            openEndpoints()
            onNodeWithText("Fold 1").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            fullLine(1).assertIsDisplayed()
            onNodeWithContentDescription("Tab focuses Location").assertIsDisplayed()
            onNodeWithContentDescription("Shift+Tab focuses Copy line").assertIsDisplayed()
            onNodeWithContentDescription("Escape hides the preview").assertIsDisplayed()
            previewFilter().assertIsFocused()
            onNodeWithText("Fold 2").assertIsSelected()
            filterPopup().saveUiArtifacts("marker-keys-hover")
            previewFilter().performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            onNodeWithText("Esc Hide preview").assertDoesNotExist()
            onNodeWithText("Fold 2").assertIsSelected()
            assertTrue(copied.isEmpty())
        }

    @Test
    fun copyRecoveryNamesTheDiskLineAndTracksFocusUntilRetry() =
        runComposeUiTest {
            openLocations()
            previewTab()
            previewTab()
            clipboardBusy = true
            onNodeWithText("Disk 22").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            filterPopup().saveUiArtifacts("marker-retry-disk")
            assertSingleLineLabel("Clipboard busy · Disk 22")
            assertSingleLineLabel("Enter to retry")
            mainClock.advanceTimeBy(5000)
            onNodeWithText("Disk 22").assertIsFocused()
            onNodeWithText("Enter to retry").assertIsDisplayed()
            previewTab()
            onNodeWithText("Copy line").assertIsFocused()
            onNodeWithText("Enter to retry").assertDoesNotExist()
            assertSingleLineLabel("${FoldCopy.DISK.keys} to retry")
            filterPopup().saveUiArtifacts("marker-retry-away")
            previewTab(reverse = true)
            onNodeWithText("Disk 22").assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            assertTrue(copied.isEmpty())
            onNodeWithText("Enter to retry").assertIsDisplayed()
            clipboardBusy = false
            onNodeWithText("Disk 22").performKeyInput { pressKey(Key.Enter) }
            previewFilter().assertIsFocused()
            assertEquals(listOf("$sourcePath:22"), copied)
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            assertPreviewHints("Editor", "Copy line")
            filterPopup().saveUiArtifacts("marker-retry-success")
        }

    @Test
    fun copyRecoveryKeepsTheFilterShortcutAndTheExactLine() =
        runComposeUiTest {
            val text = "  $secondEndpoint\t"
            openEndpoints(text)
            val filter = previewFilter().assertIsFocused()
            filter.performTextInput("policy")
            filter.performKeyInput { pressKey(Key.F1) }
            clipboardBusy = true
            copyLine()
            filterPopup().saveUiArtifacts("marker-retry-line")
            assertSingleLineLabel("Clipboard busy · Line text")
            assertSingleLineLabel("${FoldCopy.LINE.keys} to retry")
            onNodeWithText("Enter to retry").assertDoesNotExist()
            filter.assertIsFocused().assert(hasText("policy"))
            previewTab(reverse = true)
            onNodeWithText("Retry copy").assertIsFocused()
            assertSingleLineLabel("Enter to retry")
            filterPopup().saveUiArtifacts("marker-retry-focused")
            clipboardBusy = false
            onNodeWithText("Retry copy").performKeyInput { pressKey(Key.NumPadEnter) }
            waitForIdle()
            assertEquals(listOf(text), copied)
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            onNodeWithText("Copied").assertIsDisplayed()
            filter.assertIsFocused().assert(hasText("policy"))
            fullLine(2).assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-retry-copied")
        }

    @Test
    fun copyRecoveryShowsTheSharedShortcutInTheCompactPicker() =
        runComposeUiTest {
            openEndpoints()
            val filter = previewFilter().assertIsFocused()
            clipboardBusy = true
            copyLocation(disk = true)
            filterPopup().saveUiArtifacts("marker-retry-compact")
            assertSingleLineLabel("Clipboard busy · Location at line 21")
            assertSingleLineLabel("${FoldCopy.EDITOR.keys} to retry")
            mainClock.advanceTimeBy(5000)
            filter.assertIsFocused()
            fullLine(2).assertDoesNotExist()
            onNodeWithText("Fold 2").assertIsSelected()
            onNodeWithText("Clipboard busy · Location at line 21").assertIsDisplayed()
            clipboardBusy = false
            copyLocation()
            assertEquals(listOf("Retry.properties:21"), copied)
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            onNodeWithText("Location copied").assertIsDisplayed()
            filterPopup().saveUiArtifacts("marker-retry-compact-ok")
            mainClock.advanceTimeBy(2500)
            onNodeWithText("Location copied").assertDoesNotExist()
        }

    @Test
    fun copyRecoveryFollowsTheLastFailedActionInANarrowWindow() =
        runDesktopComposeUiTest(600, 768) {
            openLocations(dark = true, path = deepPath)
            clipboardBusy = true
            previewTab()
            onNodeWithText("Editor 21").performKeyInput { pressKey(Key.Enter) }
            val description = "Clipboard busy. Press Enter to retry copying the editor location at line 21."
            val warning = onNodeWithContentDescription(description)
            val config = warning.assertIsDisplayed().fetchSemanticsNode().config
            assertEquals(LiveRegionMode.Polite, config[SemanticsProperties.LiveRegion])
            onNodeWithText("Editor 21").assertIsFocused()
            filterPopup().saveUiArtifacts("marker-retry-editor")
            previewTab()
            warning.assertDoesNotExist()
            assertSingleLineLabel("${FoldCopy.EDITOR.keys} to retry")
            val path = locationHint("$deepPath:22").assertIsDisplayed()
            val bottom = onNodeWithText("Esc Hide preview").fetchSemanticsNode().boundsInWindow.bottom
            assertTrue(bottom < path.fetchSemanticsNode().boundsInWindow.top)
            filterPopup().saveUiArtifacts("marker-retry-tooltip")
            onNodeWithText("Disk 22").assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            onNodeWithText("Clipboard busy · Editor 21").assertDoesNotExist()
            assertSingleLineLabel("Clipboard busy · Disk 22")
            assertSingleLineLabel("Enter to retry")
            onNodeWithText("Disk 22").performKeyInput { pressKey(Key.Escape) }
            previewFilter().assertIsFocused()
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            onNodeWithText("Fold 2").assertIsSelected()
            assertTrue(copied.isEmpty())
        }

    @Test
    fun copyRecoveryClearsWhenTheRowOrQueryChanges() =
        runComposeUiTest {
            openEndpoints()
            val filter = previewFilter().assertIsFocused()
            clipboardBusy = true
            copyLocation()
            onNodeWithText("Clipboard busy · Location at line 21").assertIsDisplayed()
            filter.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Fold 1").assertIsSelected()
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            copyLocation()
            onNodeWithText("Clipboard busy · Location at line 3").assertIsDisplayed()
            filter.performTextInput("products")
            onNodeWithText("Fold 1").assertIsSelected()
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            filter.assertIsFocused()
            assertTrue(copied.isEmpty())
            filterPopup().saveUiArtifacts("marker-retry-filter")
        }

    @Test
    fun copyRecoveryKeepsTheLongLineScrolledForTheShortcutRetry() =
        runComposeUiTest {
            val text = "cache.lookup " + "section.".repeat(180) + "last-parameter"
            openEndpoints(text)
            val filter = previewFilter().assertIsFocused()
            filter.performTextInput("lookup")
            filter.performKeyInput { pressKey(Key.F1) }
            repeat(6) {
                filter.performKeyInput { pressKey(Key.PageDown) }
                waitForIdle()
            }
            val end = onNodeWithText("last-parameter", substring = true).assertIsDisplayed()
            val bounds = end.fetchSemanticsNode().boundsInWindow
            clipboardBusy = true
            copyLine()
            val warning = onNodeWithText("Clipboard busy · Line text").assertIsDisplayed()
            assertTrue(bounds.bottom <= warning.fetchSemanticsNode().boundsInWindow.top)
            assertEquals(bounds, end.fetchSemanticsNode().boundsInWindow)
            assertPreviewHints("Location", "Copy line")
            filterPopup().saveUiArtifacts("marker-retry-long")
            clipboardBusy = false
            copyLine()
            assertEquals(listOf(text), copied)
            assertEquals(bounds, end.fetchSemanticsNode().boundsInWindow)
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            filter.assertIsFocused().assert(hasText("lookup"))
        }
}
