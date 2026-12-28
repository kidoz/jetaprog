package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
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
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.mcp.McpEdit
import su.kidoz.jetaprog.app.mcp.McpEditPart
import su.kidoz.jetaprog.app.mcp.McpEditRange
import su.kidoz.jetaprog.app.mcp.McpMergeBlock
import su.kidoz.jetaprog.app.mcp.McpMergeDiff
import su.kidoz.jetaprog.app.mcp.McpMergeFile
import su.kidoz.jetaprog.app.mcp.McpMergeResults
import su.kidoz.jetaprog.app.mcp.McpMergeReview
import su.kidoz.jetaprog.app.mcp.mcpActions
import su.kidoz.jetaprog.app.mcp.mcpDatabaseTools
import su.kidoz.jetaprog.app.mcp.mcpResources
import su.kidoz.jetaprog.app.mcp.preview
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.McpFilterHistoryPopup
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.McpMergeBrowser
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.McpMergePathFilter
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.MergeResultGroup
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.MergeSearch
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.PinnedFileFilter
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.findMergeMatches
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import su.kidoz.jetaprog.mcp.server.McpRequest
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.model.McpServerConfig
import su.kidoz.jetaprog.settings.model.ToolsSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class McpSettingsUiTest {
    @Test
    fun darkServerPanel() = checkPanel(true, "dark")

    @Test
    fun lightServerPanel() = checkPanel(false, "light")

    @Test
    fun largePreviewNavigatesOnlyMatchingChanges() =
        runComposeUiTest {
            val files =
                listOf(
                    McpMergeDiff("same.kt", emptyList()),
                    McpMergeDiff("start.kt", listOf("@@ first @@", "- old") + List(32) { "+ line $it" }),
                    McpMergeDiff("end.kt", listOf("@@ middle @@", "- removed", "@@ last @@", "+ inserted")),
                )
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }
            val next = onNodeWithText("Next file")
            next.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F7) } }
            onNodeWithText("@@ last @@").assertIsSelected().assertIsDisplayed()
            next.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("@@ first @@").assertIsSelected().assertIsDisplayed()
            onNodeWithText("Full diff").performClick()
            onNodeWithText("Changed files").performClick()
            onNodeWithText("All files (2)").assertExists()
            onNodeWithText("same.kt · Unchanged").assertDoesNotExist()
            onNodeWithText("Changed files").performClick()
            onNodeWithText("Additions only").performClick()
            next.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("@@ first @@").assertIsSelected()
            next.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("@@ last @@").assertIsSelected().assertIsDisplayed()
            onNodeWithText("@@ middle @@").assertDoesNotExist()
            onNodeWithText("Change 2 of 2", substring = true).assertExists()
            onNodeWithText("Additions only").performClick()
            onNodeWithText("Unchanged files").performClick()
            onNodeWithText("same.kt · Unchanged").assertIsDisplayed()
            next.assertIsNotEnabled()
            next.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionLeft) } }
            onNodeWithText("All files (1)").assertExists()
            onNodeWithText("Unchanged files").performClick()
            onNodeWithText("Full diff").performClick()
            onNodeWithText("All files (3)").assertExists()
            onNodeWithText("- old").assertIsDisplayed()
        }

    @Test
    fun searchJoinsContinuedFragmentsAndSkipsDiffMetadata() {
        val lines = listOf("@@ saved @@", "- \"abcA\"", "- ↳ \"bcAb\"", "- ↳ \"c\"", "+ \"ab\"", "+ \"c\"")
        val files = listOf(McpMergeDiff("ABC.kt", lines))
        val hits = findMergeMatches(files, TextSearchQuery("abc"))
        assertEquals(4, hits.count)
        assertEquals(0, hits.target())
        hits.move(-1)
        assertEquals(3, hits.target())
        assertEquals(3, hits.row(4)?.first)
        assertEquals(listOf(3, 6), hits.row(2)?.starts?.toList())
        assertEquals(listOf(4, 7), hits.row(3)?.starts?.toList())
        assertEquals(1, findMergeMatches(files, TextSearchQuery("abc", caseSensitive = true)).count)
        assertEquals(0, findMergeMatches(files, TextSearchQuery("@@")).count)
        assertEquals(0, findMergeMatches(files, TextSearchQuery(".*")).count)
    }

    @Test
    fun perFileCountsAndNavigationSurviveHidingFilesWithoutMatches() {
        val first = McpMergeDiff("same.kt", emptyList())
        val continued = McpMergeDiff("hit.kt", listOf("@@ hit @@", "+ \"hi\"", "+ ↳ \"t hit\""))
        val gap = McpMergeDiff("gap.kt", listOf("- old"))
        val last = McpMergeDiff("end.kt", listOf("+ HIT"))
        val files = listOf(first, continued, gap, last)
        val hits = findMergeMatches(files, TextSearchQuery("hit"))
        assertEquals(listOf(0, 3, 0, 1), files.map(hits::countIn))
        val groups = hits.resultGroups()
        assertEquals(listOf("hit.kt", "end.kt"), groups.map { it.path })
        assertEquals(listOf(0, 3), groups.map { it.first })
        assertEquals(listOf(3, 1), groups.map { it.count })
        assertEquals(null, hits.result(0).line)
        assertEquals(1, findMergeMatches(files, TextSearchQuery("same")).countIn(first))
        hits.move(-1)
        assertEquals(8, hits.target())
        val filtered = hits.showing(listOf(continued, last))
        assertEquals(4, filtered.count)
        assertEquals(3, filtered.index)
        assertEquals(5, filtered.target())
        assertEquals(3, filtered.row(5)?.first)
        filtered.move(1)
        assertEquals(0, filtered.target())
        assertEquals(1, hits.target())
        val single = hits.showing(listOf(last))
        assertEquals(1, single.count)
        assertEquals(1, single.target())
        assertEquals(0, single.row(1)?.first)
    }

    private fun previewDiff(
        disk: String,
        blocks: List<McpMergeBlock>,
    ): McpMergeDiff {
        val file = McpMergeFile("test.kt", "test.kt", disk, blocks)
        val edit = McpEdit("edit_files", listOf(file.relative), "")
        return McpMergeReview(edit, true, listOf(file)).preview(McpMergeResults(emptyMap())).single()
    }

    private fun matchLines(diff: McpMergeDiff): List<Int?> {
        val hits = findMergeMatches(listOf(diff), TextSearchQuery("needle"))
        return List(hits.count) { hits.result(it).line }
    }

    @Test
    fun lineNumbersUseSavedAndMergedCoordinatesEvenAfterFiltering() {
        val prefix = "x".repeat(511)
        val old = "head\nold needle\nkeep\n" + prefix + "needle old"
        val new = "head\nnew needle\ninsert needle\nkeep\n" + prefix + "needle new needle"
        val diff = previewDiff(old, listOf(McpMergeBlock(1, old, old, new, listOf(0), 0)))
        assertEquals(listOf(2, 2, 3, 4, 5, 5), matchLines(diff))
        assertEquals(listOf(2, 4), matchLines(requireNotNull(diff.only("- "))))
        assertEquals(listOf(2, 3, 5, 5), matchLines(requireNotNull(diff.only("+ "))))
    }

    @Test
    fun largeReplacementNumbersAccountForCrLfEscapedBackslashesAndEarlierInsertions() {
        val old = "old\r\n".repeat(1500) + "literal\\n needle\r\n"
        val new = "new\r\n".repeat(1502) + "literal\\r\\n needle\r\n"
        val prefix = "head\n" + old + "gap\r"
        val blocks =
            listOf(
                McpMergeBlock(2, old, old, new, listOf(0), 5),
                McpMergeBlock(1504, "old needle", "old needle", "new needle", listOf(1), prefix.length),
            )
        val diff = previewDiff(prefix + "old needle", blocks)
        assertEquals("@@ Saved offset 5 · UTF-16 @@", diff.lines.first())
        assertEquals(listOf(1502, 1504, 1504, 1506), matchLines(diff))
        assertEquals(listOf(1504, 1506), matchLines(requireNotNull(diff.only("+ "))))
    }

    @Test
    fun resultSnippetsFollowLogicalMatchesAcrossRowsAndFilteredFiles() {
        val path = McpMergeDiff("hit.kt", emptyList())
        val changes = McpMergeDiff("config", listOf("@@ hit @@", "- \"hi\"", "- ↳ \"t h\"", "- ↳ \"iT\"", "+ \"  \""))
        val hits = findMergeMatches(listOf(path, changes), TextSearchQuery("h.t", regex = true))
        val style = SpanStyle(textDecoration = TextDecoration.Underline)
        assertEquals(3, hits.count)
        assertEquals(null, hits.result(0).sign)
        assertEquals("hit.kt", hits.result(0).snippet(style).text)
        val filtered = hits.showing(listOf(changes))
        for (index in 0..1) {
            val result = filtered.result(index)
            assertEquals("config", result.path)
            assertEquals('-', result.sign)
            assertEquals(index + 2, result.target)
            val snippet = result.snippet(style)
            assertEquals("hit hiT", snippet.text)
            val match = snippet.spanStyles.single()
            assertEquals(index * 4, match.start)
            assertEquals(match.start + 3, match.end)
        }
        val spaces = findMergeMatches(listOf(changes), TextSearchQuery("  "))
        assertEquals("··", spaces.result(0).snippet(style).text)
    }

    @Test
    fun longSnippetsKeepTheMatchInViewAndPreserveSurrogatePairs() {
        val text = "a".repeat(90) + "🔎" + "b".repeat(15) + "needle" + "c".repeat(73) + "🔎tail"
        val files = listOf(McpMergeDiff("test", listOf("+ \"$text\"")))
        val result = findMergeMatches(files, TextSearchQuery("needle")).result(0)
        val snippet = result.snippet(SpanStyle(textDecoration = TextDecoration.Underline))
        assertEquals("…" + "b".repeat(15) + "needle" + "c".repeat(73) + "…", snippet.text)
        val span = snippet.spanStyles.single()
        assertEquals("needle", snippet.text.substring(span.start, span.end))
    }

    @Test
    fun wholeWordsAndRegexUseTheCompleteLogicalTextAndActualMatchWidths() {
        val lines = listOf("+ \"a b\"", "+ ↳ \"bbb cc\"", "- \"bb\"")
        val files = listOf(McpMergeDiff("X.kt", lines))
        val query = TextSearchQuery("a|b+|cc", regex = true, wholeWord = true)
        val hits = findMergeMatches(files, query)
        assertEquals(4, hits.count)
        assertEquals(listOf(3, 5), hits.row(1)?.starts?.toList())
        assertEquals(listOf(4, 6), hits.row(1)?.ends?.toList())
        assertEquals(listOf(4, 9), hits.row(2)?.starts?.toList())
        assertEquals(listOf(8, 11), hits.row(2)?.ends?.toList())
        hits.move(1)
        assertEquals(1, hits.target())
        hits.move(1)
        assertEquals(2, hits.target())
        assertEquals(0, findMergeMatches(files, TextSearchQuery("b", wholeWord = true)).count)
        assertEquals(0, findMergeMatches(files, query.copy(query = "B+", caseSensitive = true)).count)
        assertEquals(2, findMergeMatches(files, query.copy(query = "B+")).count)
    }

    @Test
    fun invalidPatternsAndEmptyMatchesHaveNoNavigationTargets() {
        val files = listOf(McpMergeDiff("port.kt", listOf("+ \"support port PORT port_id\"")))
        val words = TextSearchQuery("port", wholeWord = true)
        assertEquals(3, findMergeMatches(files, words).count)
        assertEquals(2, findMergeMatches(files, words.copy(caseSensitive = true)).count)
        val invalid = findMergeMatches(files, TextSearchQuery("[", regex = true))
        assertEquals("Invalid regular expression", invalid.error)
        assertEquals(null, invalid.target())
        assertEquals(null, findMergeMatches(files, TextSearchQuery("[")).error)
        val empty = findMergeMatches(files, TextSearchQuery("^|(?=port)|$", regex = true))
        assertEquals(null, empty.error)
        assertEquals(0, empty.count)
        assertEquals(null, empty.target())
        val mixed = findMergeMatches(files, TextSearchQuery("^|PORT|$", regex = true, caseSensitive = true))
        assertEquals(1, mixed.count)
        assertEquals(1, mixed.target())
    }

    @Test
    fun aLongRegexScanChecksCancellationInsideTheMatch() {
        val files = listOf(McpMergeDiff("test.kt", listOf("+ " + "x".repeat(32_768))))
        var checks = 0
        assertFailsWith<CancellationException> {
            findMergeMatches(files, TextSearchQuery("x+", regex = true)) {
                if (++checks == 4) throw CancellationException("Query changed")
            }
        }
    }

    @Test
    fun searchTracksVisibleFilesAndScrollsToTheActiveOccurrence() =
        runComposeUiTest {
            val files =
                listOf(
                    McpMergeDiff("first.kt", listOf("- port PORT") + List(32) { "+ line $it" }),
                    McpMergeDiff("last.kt", listOf("+ port")),
                )
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }

            fun status(value: String) {
                waitUntil(timeoutMillis = 5000) { onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
            }
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in preview")
            field.assertIsFocused().performTextReplacement("port")
            status("1 of 3")
            field.performKeyInput { pressKey(Key.Enter) }
            status("2 of 3")
            val spans =
                onNodeWithText(
                    "- port PORT",
                ).fetchSemanticsNode().config[SemanticsProperties.Text].single().spanStyles
            assertEquals(2, spans.size)
            assertEquals(7, spans.single { it.item.textDecoration == TextDecoration.Underline }.start)
            field.performKeyInput { pressKey(Key.F3) }
            status("3 of 3")
            onNodeWithText("+ port").assertIsDisplayed()
            onNodeWithContentDescription("Next match (F3)").performClick()
            status("1 of 3")
            onNodeWithText("- port PORT").assertIsDisplayed()
            onNodeWithContentDescription("Previous match (Shift+F3)").performClick()
            status("3 of 3")
            onNodeWithContentDescription("Match case").performClick()
            status("1 of 2")
            onNodeWithText("Next file").performClick()
            status("1 of 1")
            field.assertTextEquals("port")
            onNodeWithText("Full diff").performClick()
            onNodeWithText("Additions only").performClick()
            status("1 of 1")
            onNodeWithText("+ port").assertIsDisplayed()
            field.performTextReplacement("unmatched")
            status("No matches")
            onNodeWithContentDescription("Next match (F3)").assertIsNotEnabled()
            field.performTextReplacement("last.")
            status("1 of 1")
            onNodeWithText("last.kt").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").performClick()
            field.assertDoesNotExist()
        }

    @Test
    fun matchingFilesKeepContextAndSkipNonMatchingFilesDuringNavigation() =
        runComposeUiTest {
            val files =
                listOf(
                    McpMergeDiff("first.kt", listOf("- port", "+ port")),
                    McpMergeDiff("skip.kt", listOf("+ ignored")),
                    McpMergeDiff("port.kt", listOf("+ context")),
                )
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in preview")
            val toggle = onNodeWithText("Matching files only")
            toggle.assertIsNotEnabled()
            field.performTextReplacement("port")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 3").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("All files (3)").performClick()
            onNodeWithText("2 · skip.kt · 0 matches").assertExists()
            onNodeWithText("1 · first.kt · 2 matches").performClick()
            onNodeWithText("1 of 2").assertExists()
            toggle.performClick()
            onNodeWithText("Matching files (2 of 3)").assertExists()
            onNodeWithText("+ ignored").assertDoesNotExist()
            onNodeWithText("+ context").assertExists()
            val next = onNodeWithText("Next file")
            next.performClick()
            next.performClick()
            onNodeWithText("2 · port.kt · 1 match").assertExists()
            onNodeWithText("1 of 1").assertExists()
            field.performTextReplacement("")
            toggle.assertIsNotEnabled()
            onNodeWithText("All files (3)").assertExists()
            onNodeWithText("+ ignored").assertExists()
        }

    @Test
    fun pickerJumpsToIndividualOccurrencesAndDistantFiles() =
        runComposeUiTest {
            val files =
                listOf(
                    McpMergeDiff(
                        "first.kt",
                        listOf("- \"port PORT\"") + List(48) { "+ \"port $it\"" },
                        listOf(1) + (1..48),
                    ),
                    McpMergeDiff("port.kt", emptyList()),
                )
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in preview")
            val results = onNodeWithText("Results")
            results.assertDoesNotExist()
            field.performTextReplacement("port")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 51").fetchSemanticsNodes().isNotEmpty() }
            results.performClick()
            onNodeWithText("Match 1").assertIsSelected()
            onNodeWithText("Match 2").performClick()
            onNodeWithText("2 of 51").assertExists()
            val line = onNodeWithText("- \"port PORT\"").fetchSemanticsNode().config[SemanticsProperties.Text].single()
            assertEquals(8, line.spanStyles.single { it.item.textDecoration == TextDecoration.Underline }.start)
            field.assertIsFocused().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            val popup = onNode(isPopup())
            onNodeWithText("Match 2").assertIsSelected()
            popup.performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Path").assertIsSelected().assertIsDisplayed()
            onNode(hasText("port.kt") and hasText("1 match")).assertIsDisplayed()
            popup.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Match 50").assertIsSelected().assertIsDisplayed()
            val heading = onNode(hasText("first.kt") and hasText("50 matches"))
            heading.assertIsDisplayed()
            popup.performKeyInput { repeat(10) { pressKey(Key.DirectionUp) } }
            val row = onNode(hasText("Match 40") and hasText("Line 38")).assertIsSelected()
            assertTrue(row.fetchSemanticsNode().boundsInRoot.top >= heading.fetchSemanticsNode().boundsInRoot.bottom)
            popup.saveUiArtifacts("mcp-groups-scrolled")
            val filter = onNodeWithContentDescription("Filter files")
            filter.performTextReplacement("port.kt")
            onNodeWithText("Path").assertIsSelected().assertIsDisplayed()
            row.assertDoesNotExist()
            onNodeWithContentDescription("Clear file filter").performClick()
            row.assertIsSelected().assertIsDisplayed()
            popup.performKeyInput { pressKey(Key.DirectionLeft) }
            heading.assertIsSelected()
            row.assertDoesNotExist()
            popup.performKeyInput { pressKey(Key.DirectionRight) }
            row.assertIsSelected().assertIsDisplayed()
            assertTrue(row.fetchSemanticsNode().boundsInRoot.top >= heading.fetchSemanticsNode().boundsInRoot.bottom)
            popup.performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Path").assertIsSelected()
            popup.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("51 of 51").assertExists()
            onNodeWithText("port.kt · Unchanged").assertIsDisplayed()
            results.performClick()
            popup.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Match 1").assertIsSelected().assertIsDisplayed()
            popup.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("51 of 51").assertExists()
            field.assertIsFocused().performTextReplacement("missing")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("No matches").fetchSemanticsNodes().isNotEmpty() }
            results.assertDoesNotExist()
        }

    @Test
    fun collapsedFilesPreserveMatchNumbersAndNeverAcceptAHiddenResult() =
        runComposeUiTest {
            val files =
                listOf(
                    McpMergeDiff("a.kt", listOf("- port", "+ port")),
                    McpMergeDiff("b.kt", listOf("+ port")),
                    McpMergeDiff("c.kt", listOf("+ port port")),
                )
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in preview")
            field.performTextReplacement("port")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 5").fetchSemanticsNodes().isNotEmpty() }
            field.performKeyInput { pressKey(Key.Enter) }
            val results = onNodeWithText("Results")
            results.performClick()
            val popup = onNode(isPopup())
            val first = onNode(hasText("a.kt") and hasText("2 matches"))
            val second = onNode(hasText("b.kt") and hasText("1 match"))
            val third = onNode(hasText("c.kt") and hasText("2 matches"))
            onNodeWithText("Expand all").assertIsNotEnabled()
            second.performClick()
            onNodeWithText("Match 3").assertDoesNotExist()
            onNodeWithText("Match 2").assertIsSelected()
            popup.performKeyInput { pressKey(Key.DirectionDown) }
            second.assertIsSelected()
            popup.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Match 4").assertIsSelected()
            popup.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionLeft) } }
            third.assertIsSelected()
            onNodeWithText("Collapse all").assertIsNotEnabled()
            popup.performKeyInput { pressKey(Key.DirectionDown) }
            first.assertIsSelected()
            popup.performKeyInput { pressKey(Key.MoveEnd) }
            third.assertIsSelected()
            popup.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Match 5").assertIsSelected()
            popup.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("2 of 5").assertExists()
            results.performClick()
            first.assertIsSelected()
            onNodeWithText("Match 3").assertDoesNotExist()
            popup.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionRight) } }
            onNodeWithText("Match 2").assertIsSelected()
            onNodeWithText("Match 3").assertExists()
            onNodeWithText("Collapse all").performClick()
            second.performClick()
            onNodeWithText("Match 3").performClick()
            onNodeWithText("3 of 5").assertExists()
            field.assertIsFocused().performTextReplacement("por")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 5").fetchSemanticsNodes().isNotEmpty() }
            results.performClick()
            onNodeWithText("Expand all").assertIsNotEnabled()
            onNodeWithText("Match 1").assertIsSelected()
        }

    @Test
    fun pathFilterHighlightsLiteralSpansAndMatchesWildcardsAtPathBoundaries() {
        fun fragments(
            query: String,
            path: String,
        ): List<String>? = McpMergePathFilter(query).match(path)?.map { path.substring(it) }

        assertEquals(listOf("Config", "config"), fragments("CONFIG", "Config/config.kt"))
        assertEquals(listOf("src\\Main"), fragments("src/main", "src\\Main.kt"))
        assertEquals(listOf(".KT"), fragments("*.kt", "src/util/Thing.KT"))
        assertEquals(null, fragments("*.kt", "src/Thing.kt.bak"))
        assertEquals(null, fragments("*.kt", "module.kt/readme"))
        assertEquals(listOf("src"), fragments("src/*", "src/Main.kt"))
        assertEquals(null, fragments("src/*", "src/main/Main.kt"))
        assertEquals(null, fragments("src/*", "other/src/Main.kt"))
        assertEquals(listOf("src", ".kt"), fragments("src/**/*.kt", "src/Main.kt"))
        assertEquals(listOf("SRC", "Main", ".kt"), fragments("src\\**\\Main*.kt", "SRC/a/b/MainTest.kt"))
        assertEquals(listOf("a", "z.kt"), fragments("a?z.kt", "a🔎z.kt"))
        assertEquals(null, fragments("a?z.kt", "a/z.kt"))
        assertEquals(listOf("[v1]+", ".kt"), fragments("[v1]+*.kt", "src/[v1]+.kt"))
        assertEquals(listOf("a", "b"), fragments("*a*b", "aaabb"))
        assertEquals(emptyList(), fragments("*", "src/Any.kt"))
        assertEquals(null, fragments("*a".repeat(150) + "b", "a".repeat(500)))
    }

    @Test
    fun filePatternsCombineInPathOrderWithExclusionsTakingPriority() {
        val filter = McpMergePathFilter(" !*Test.kt, *.kt, *.md, !src\\generated\\**, ")
        assertEquals(listOf(8..10), filter.match("src/Main.kt"))
        assertEquals(listOf(16..18), filter.match("docs/Quick Start.md"))
        assertEquals(null, filter.match("src/MainTest.KT"))
        assertEquals(null, filter.match("src/generated/sub/Main.kt"))
        assertEquals(null, filter.match("src/Main.java"))
        assertEquals(null, McpMergePathFilter("*.kt, !*").match("Main.kt"))
        assertEquals(emptyList(), McpMergePathFilter("!tests/, !*.md").match("src/Main.kt"))
        assertEquals(null, McpMergePathFilter("!tests/, !*.md").match("Tests/Main.kt"))
        assertEquals(emptyList(), McpMergePathFilter(" , !, , ").match("Main.kt"))
        assertEquals(listOf(4..7), McpMergePathFilter("*, Main, !").match("src/Main.kt"))
        assertEquals(listOf(0..2, 4..12), McpMergePathFilter("*.kt, Config., src, Config").match("src/Config.kt"))
    }

    @Test
    fun quotedFilePatternsPreserveCommasAndLeadingExclamationMarks() {
        val path = "docs/!Notes, draft.md"
        val filter = McpMergePathFilter("\"!Notes, draft\", *.kt")
        assertEquals(listOf(5..17), filter.match(path))
        assertEquals(null, filter.match("docs/draft.md"))
        assertEquals(null, McpMergePathFilter("*.md, !\"!Notes, draft\"").match(path))
    }

    @Test
    fun recentFiltersAreDistinctBoundedAndLocalToOnePreview() {
        val search = MergeSearch()
        repeat(12) { search.recordFilter("file$it") }
        assertEquals((11 downTo 2).map { "file$it" }, search.recentFilters)
        search.recordFilter("  file3  ")
        search.recordFilter(" ")
        search.recordFilter(", !, ")
        assertEquals(listOf("file3") + (11 downTo 4).map { "file$it" } + "file2", search.recentFilters)
        assertTrue(MergeSearch().recentFilters.isEmpty())
        search.clearRecentFilters()
        assertTrue(search.recentFilters.isEmpty())
    }

    @Test
    fun pinnedFiltersStaySeparateFromTheTenMostRecentFilters() {
        val search = MergeSearch()
        search.toggleFilterPin(", !, ")
        search.recordFilter("*.kt")
        search.toggleFilterPin("  *.kt  ")
        assertTrue(search.recentFilters.isEmpty())
        search.toggleFilterPin("!tests/")
        repeat(12) { search.recordFilter("file$it") }
        search.recordFilter("*.kt")
        assertEquals(listOf("!tests/", "*.kt"), search.pinnedFilters)
        assertEquals((11 downTo 2).map { "file$it" }, search.recentFilters)
        search.toggleFilterPin(" *.kt")
        assertEquals(listOf("*.kt") + (11 downTo 3).map { "file$it" }, search.recentFilters)
        search.clearRecentFilters()
        assertEquals(listOf("!tests/"), search.pinnedFilters)
        assertTrue(search.hasFilterHistory)
        assertTrue(!MergeSearch().hasFilterHistory)
    }

    @Test
    fun editingAPinPreservesItsPositionAndNameAcrossReordering() {
        val search = MergeSearch()
        listOf("*.java", "src/*", "*.md").forEach(search::toggleFilterPin)
        search.recordFilter("*.kt")
        val original = search.pins[1]
        assertEquals(null, search.editPin(original, " , ! ", "Empty"))
        assertEquals(null, search.editPin(original, " *.md ", "Duplicate"))
        assertEquals(listOf("*.md", "src/*", "*.java"), search.pinnedFilters)
        val saved = checkNotNull(search.editPin(original, " *.kt ", " Kotlin sources "))
        assertEquals(PinnedFileFilter("*.kt", "Kotlin sources"), saved)
        assertEquals(listOf("*.md", "*.kt", "*.java"), search.pinnedFilters)
        assertTrue(search.recentFilters.isEmpty())
        assertEquals(null, search.editPin(original, "other", "Stale"))
        assertEquals(listOf(saved), search.matchingPins("SOURCES"))
        search.movePinnedFilter("*.kt", "*.md")
        assertEquals(saved, search.pins.first())
        assertEquals(PinnedFileFilter("*.kt"), search.editPin(saved, "*.kt", "  "))
        assertTrue(search.matchingPins("sources").isEmpty())
        search.toggleFilterPin("*.kt")
        assertEquals(listOf("*.kt"), search.recentFilters)
    }

    @Test
    fun darkEditPinnedFileFilter() = checkPinEditor(true, "dark")

    @Test
    fun lightEditPinnedFileFilter() = checkPinEditor(false, "light")

    private fun checkPinEditor(
        dark: Boolean,
        theme: String,
    ) = runComposeUiTest {
        val files =
            listOf(
                McpMergeDiff("src/App.kt", listOf("+ flag flag")),
                McpMergeDiff("src/tests/AppTest.kt", listOf("- flag")),
                McpMergeDiff("README.md", listOf("+ flag")),
                McpMergeDiff("src/Other.kt", listOf("+ unrelated")),
            )
        setContent { JetaProgTheme(darkTheme = dark) { McpMergeBrowser(files, false) {} } }
        onNodeWithText("Find").performClick()
        onNodeWithContentDescription("Find in preview").performTextReplacement("flag")
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 4").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Results").performClick()
        val app = onNode(hasText("src/App.kt") and hasText("2 matches"))
        app.performClick()
        onNodeWithText("Match 1").assertDoesNotExist()
        val filter = onNodeWithContentDescription("Filter files")
        val history = onNodeWithContentDescription("Recent file filters")
        val search = onNodeWithContentDescription("Search filters")
        val name = onNodeWithContentDescription("Name (optional)")
        val pattern = onNodeWithContentDescription("File pattern")
        val save = onNodeWithText("Save")
        for (pin in listOf("src/*", "*.md")) {
            filter.performTextReplacement(pin)
            onNodeWithContentDescription("Pin file filter").performClick()
        }
        filter.performTextReplacement("draft")
        onNodeWithText("0 of 3 files · 0 matches").assertIsDisplayed()
        history.performClick()
        onNodeWithContentDescription("Edit pinned filter src/*").performMouseInput { click() }
        val summary = "1 of 3 files · 2 matches"
        val preview = onNodeWithText("Preview · $summary")
        val matchingFiles = onNodeWithContentDescription("Matching files")
        val testFile = onNode(hasText("src/tests/AppTest.kt") and hasText("1 match"))
        val readme = onNode(hasText("README.md") and hasText("1 match"))
        matchingFiles.assertDoesNotExist()
        name.assertIsFocused().performTextReplacement("Kotlin sources")
        preview.performClick()
        matchingFiles.assertIsDisplayed()
        app.assertIsDisplayed().assertHasNoClickAction()
        testFile.assertDoesNotExist()
        readme.assertDoesNotExist()
        pattern.assertTextEquals("src/*").performTextReplacement(" , ! ")
        onNodeWithText("Enter a file pattern.").assertIsDisplayed()
        onNodeWithText("Preview ·", substring = true).assertDoesNotExist()
        matchingFiles.assertDoesNotExist()
        save.assertIsNotEnabled()
        pattern.performTextReplacement("*.md")
        pattern.performKeyInput { pressKey(Key.Enter) }
        onNodeWithText("This pattern is already pinned.").assertIsDisplayed()
        onNodeWithText("Preview ·", substring = true).assertDoesNotExist()
        save.assertIsNotEnabled()
        pattern.performTextReplacement("*")
        onNodeWithText("Preview · 3 of 3 files · 4 matches").assertIsDisplayed()
        app.assertIsDisplayed()
        testFile.assertIsDisplayed()
        readme.assertIsDisplayed()
        pattern.performTextReplacement("!*.kt")
        onNodeWithText("Preview · 1 of 3 files · 1 match").assertIsDisplayed()
        app.assertDoesNotExist()
        testFile.assertDoesNotExist()
        readme.assertIsDisplayed()
        pattern.performTextReplacement("*.kt, src/**")
        onNodeWithText("Preview · 2 of 3 files · 3 matches").assertIsDisplayed()
        app.assertIsDisplayed()
        testFile.assertIsDisplayed()
        readme.assertDoesNotExist()
        val editor = onNode(isPopup() and hasAnyDescendant(hasText("Edit pinned filter")))
        editor.saveUiArtifacts("mcp-preview-files-$theme")
        val updated = "src/**/*.kt, !*Test.kt"
        pattern.performTextReplacement(updated)
        app.assertIsDisplayed()
        testFile.assertDoesNotExist()
        preview.performClick()
        matchingFiles.assertDoesNotExist()
        editor.saveUiArtifacts("mcp-edit-pin-$theme")
        save.performClick()
        search.assertIsFocused()
        val named = onNode(hasText("Kotlin sources") and hasText(updated))
        named.assertIsSelected()
        onNodeWithText("src/*").assertDoesNotExist()
        onNode(isPopup() and hasAnyDescendant(hasText("Pinned filters"))).saveUiArtifacts("mcp-named-pin-$theme")
        search.performTextReplacement("SOURCES")
        named.assertIsSelected()
        search.performKeyInput { pressKey(Key.F2) }
        name.assertTextEquals("Kotlin sources").performTextReplacement("Canceled")
        preview.performClick()
        pattern.performTextReplacement("*.txt")
        onNodeWithText("Preview · 0 of 3 files · 0 matches").assertIsDisplayed().assertHasNoClickAction()
        matchingFiles.assertDoesNotExist()
        save.assertIsEnabled()
        pattern.performKeyInput { pressKey(Key.Escape) }
        search.assertIsFocused()
        named.assertIsSelected()
        search.performKeyInput { pressKey(Key.F2) }
        pattern.assertTextEquals(updated)
        preview.assertIsDisplayed()
        name.performTextReplacement("Production Kotlin")
        name.performKeyInput { pressKey(Key.Enter) }
        search.assertIsFocused()
        onNodeWithText("Production Kotlin").assertIsSelected()
        onNodeWithText("*.md").assertIsDisplayed()
        search.performKeyInput { pressKey(Key.Escape) }
        filter.assertIsFocused().assertTextEquals("draft")
        history.performClick()
        search.performTextReplacement("production")
        search.performKeyInput { pressKey(Key.Enter) }
        filter.assertIsFocused().assertTextEquals(updated)
        onNodeWithText(summary).assertIsDisplayed()
        app.assertIsSelected()
        onNodeWithText("Expand all").performClick()
        onNodeWithText("Match 1").assertIsSelected()
    }

    @Test
    fun pinnedFilePreviewScrollsAndResetsOnlyWhenPatternChanges() =
        runComposeUiTest {
            val search = MergeSearch()
            search.toggleFilterPin("*.kt")
            val groups = List(25) { MergeResultGroup("src/File$it.kt", it, 1) }
            setContent {
                JetaProgTheme(darkTheme = false) {
                    val width = with(LocalDensity.current) { Dimensions.popupListWidth.dp.roundToPx() }
                    McpFilterHistoryPopup(search, IntSize(width, 0), groups, { error("Unexpected filter selection") }) {
                        error("Unexpected dismissal")
                    }
                }
            }
            onNodeWithContentDescription("Search filters").performKeyInput { pressKey(Key.F2) }
            onNodeWithContentDescription("Name (optional)").performKeyInput { pressKey(Key.Tab) }
            val pattern = onNodeWithContentDescription("File pattern")
            pattern.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            val preview = onNodeWithText("Preview · 25 of 25 files · 25 matches")
            preview.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            val list = onNodeWithContentDescription("Matching files")
            preview.performKeyInput { pressKey(Key.PageDown) }
            onNodeWithText("src/File7.kt").assertIsDisplayed()
            preview.performKeyInput { pressKey(Key.PageUp) }
            onNodeWithText("src/File0.kt").assertIsDisplayed()
            preview.performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("src/File24.kt").assertIsDisplayed()
            preview.performKeyInput { pressKey(Key.Spacebar) }
            list.assertDoesNotExist()
            preview.performKeyInput { pressKey(Key.Spacebar) }
            onNodeWithText("src/File24.kt").assertIsDisplayed()
            preview.performKeyInput { pressKey(Key.MoveHome) }
            onNodeWithText("src/File0.kt").assertIsDisplayed()
            list.performScrollToIndex(groups.lastIndex)
            onNodeWithText("src/File24.kt").assertIsDisplayed()
            onNodeWithContentDescription("Name (optional)").performTextReplacement("All Kotlin files")
            onNodeWithText("src/File24.kt").assertIsDisplayed()
            onNodeWithText("Save").assertIsDisplayed()
            pattern.performTextReplacement("src/**")
            onNodeWithText("src/File0.kt").assertIsDisplayed()
            onNodeWithText("src/File24.kt").assertDoesNotExist()
            onNodeWithText("Cancel").performClick()
            assertEquals(listOf(PinnedFileFilter("*.kt")), search.pins)
        }

    @Test
    fun movingPinsNeverReordersRecentFiltersOrAcceptsStaleTargets() {
        val search = MergeSearch()
        listOf("c", "b", "a").forEach(search::toggleFilterPin)
        search.recordFilter("recent")
        search.movePinnedFilter("a", "c")
        assertEquals(listOf("b", "c", "a"), search.pinnedFilters)
        search.movePinnedFilter("recent", "b")
        search.movePinnedFilter("c", "recent")
        search.movePinnedFilter("a", "a")
        assertEquals(listOf("b", "c", "a"), search.pinnedFilters)
        search.movePinnedFilter("a", "b")
        assertEquals(listOf("a", "b", "c"), search.pinnedFilters)
        assertEquals(listOf("recent"), search.recentFilters)
    }

    @Test
    fun pinnedFileFiltersMoveOnDropAndByKeyboardWithoutApplyingTheFilter() =
        runComposeUiTest {
            val files =
                listOf(McpMergeDiff("src/App.kt", listOf("+ flag")), McpMergeDiff("README.md", listOf("+ flag")))
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in preview").performTextReplacement("flag")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 2").fetchSemanticsNodes().isNotEmpty() }
            val results = onNodeWithText("Results")
            val filter = onNodeWithContentDescription("Filter files")
            val history = onNodeWithContentDescription("Recent file filters")
            results.performClick()
            for (pattern in listOf("*.md", "src/*", "*.kt")) {
                filter.performTextReplacement(pattern)
                onNodeWithContentDescription("Pin file filter").performClick()
            }
            filter.performTextReplacement("README")
            filter.performKeyInput { pressKey(Key.Enter) }
            results.performClick()
            filter.performTextReplacement("draft")
            history.performClick()
            val popup = onNode(isPopup() and hasAnyDescendant(hasText("Pinned filters")))

            fun order() =
                listOf("*.kt", "src/*", "*.md").sortedBy { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }

            fun startDrag(target: String) {
                val grip = onNodeWithContentDescription("Reorder pin *.kt")
                val start = grip.fetchSemanticsNode().boundsInRoot.center
                val end = onNodeWithText(target).fetchSemanticsNode().boundsInRoot.center
                grip.performMouseInput {
                    updatePointerTo(center)
                    press()
                    moveTo(center + (end - start))
                }
            }
            val grip = onNodeWithContentDescription("Reorder pin *.kt")
            onNodeWithContentDescription("Reorder pin README").assertDoesNotExist()
            startDrag("README")
            grip.performMouseInput { release() }
            assertEquals(listOf("*.kt", "src/*", "*.md"), order())
            startDrag("*.md")
            popup.saveUiArtifacts("mcp-pin-drag")
            assertEquals(listOf("*.kt", "src/*", "*.md"), order())
            grip.performMouseInput { release() }
            assertEquals(listOf("src/*", "*.md", "*.kt"), order())
            onNodeWithText("*.kt").assertIsSelected()
            popup.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            assertEquals(listOf("src/*", "*.md", "*.kt"), order())
            popup.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
            assertEquals(listOf("src/*", "*.kt", "*.md"), order())
            onNodeWithText("*.kt").assertIsSelected()
            popup.performKeyInput { pressKey(Key.Escape) }
            filter.assertIsFocused().assertTextEquals("draft")
            history.performClick()
            assertEquals(listOf("src/*", "*.kt", "*.md"), order())
            onNodeWithText("src/*").assertIsSelected()
            popup.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            onNodeWithText("src/*").assertIsSelected().performKeyInput { pressKey(Key.Enter) }
            filter.assertIsFocused().assertTextEquals("src/*")
            onNodeWithText("Match 1").assertIsSelected()
        }

    @Test
    fun pinDragScrollsAndRepeatedKeysKeepTheMovedFilterVisible() =
        runComposeUiTest {
            val search = MergeSearch()
            val pins = List(25) { "path$it" }
            pins.asReversed().forEach(search::toggleFilterPin)
            search.recordFilter("recent")
            setContent {
                JetaProgTheme(darkTheme = false) {
                    val width = with(LocalDensity.current) { Dimensions.popupListWidth.dp.roundToPx() }
                    McpFilterHistoryPopup(
                        search,
                        IntSize(width, 0),
                        emptyList(),
                        { error("Unexpected filter selection") },
                    ) {
                        error("Unexpected dismissal")
                    }
                }
            }
            val list = onNode(hasScrollToIndexAction())
            val grip = onNodeWithContentDescription("Reorder pin path0")
            val start = grip.fetchSemanticsNode().boundsInRoot.center - list.fetchSemanticsNode().boundsInRoot.topLeft
            list.performMouseInput {
                updatePointerTo(start)
                press()
                moveTo(bottomCenter)
            }
            mainClock.advanceTimeBy(2_000)
            onNodeWithText("path24").assertIsDisplayed()
            list.performMouseInput { release() }
            onNodeWithText("path0").assertIsSelected().assertIsDisplayed()
            runOnIdle { assertEquals(pins.drop(1) + "path0", search.pinnedFilters) }
            list.performKeyInput {
                withKeyDown(Key.AltLeft) { repeat(pins.size) { pressKey(Key.DirectionUp) } }
            }
            onNodeWithText("path0").assertIsSelected().assertIsDisplayed()
            runOnIdle { assertEquals(pins, search.pinnedFilters) }
        }

    @Test
    fun searchingHistoryKeepsHiddenPinsInPlaceDuringDragAndKeyboardMoves() =
        runComposeUiTest {
            val search = MergeSearch()
            val first = "src/**/*.kt"
            val last = "lib/**/*.KT"
            val hidden = "samples/".repeat(12) + "docs/Quick Start.md"
            val recent = "*.kt, !*Test.kt"
            val original = listOf(first, hidden, last)
            original.asReversed().forEach(search::toggleFilterPin)
            search.recordFilter(recent)
            search.recordFilter("*.java")
            var applied: String? = null
            setContent {
                JetaProgTheme(darkTheme = true) {
                    val width = with(LocalDensity.current) { Dimensions.popupListWidth.dp.roundToPx() }
                    McpFilterHistoryPopup(search, IntSize(width, 0), emptyList(), { applied = it }) {}
                }
            }
            val field = onNodeWithContentDescription("Search filters")
            field.assertIsFocused().performTextReplacement("*.Kt")
            onNodeWithText("3 filters").assertIsDisplayed()
            onNodeWithText(hidden).assertDoesNotExist()
            onNodeWithText("*.java").assertDoesNotExist()
            onNodeWithText("Clear recent filters").assertDoesNotExist()
            onNodeWithText(first).assertIsSelected()
            val grip = onNodeWithContentDescription("Reorder pin $first")
            val start = grip.fetchSemanticsNode().boundsInRoot.center
            val end = onNodeWithText(last).fetchSemanticsNode().boundsInRoot.center
            grip.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(center + (end - start))
                release()
            }
            runOnIdle { assertEquals(listOf(last, hidden, first), search.pinnedFilters) }
            onNodeWithText(first).assertIsSelected()
            field.assertIsFocused().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
            runOnIdle { assertEquals(original, search.pinnedFilters) }
            field.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText(recent).assertIsSelected()
            field.performTextReplacement("quick start")
            val compact = onNodeWithContentDescription(hidden).assertIsSelected().assertIsDisplayed()
            val label = compact.fetchSemanticsNode().config[SemanticsProperties.Text].first()
            val span = label.spanStyles.single()
            assertEquals("Quick Start", label.text.substring(span.start, span.end))
            onNodeWithContentDescription("Reorder pin $hidden").assertDoesNotExist()
            field.performTextReplacement("! *")
            onNodeWithText("No matching filters").assertIsDisplayed()
            field.performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.DirectionUp)
                pressKey(Key.Enter)
            }
            runOnIdle {
                assertEquals(null, applied)
                assertEquals(listOf("*.java", recent), search.recentFilters)
            }
            field.assertIsFocused().performTextReplacement(", !*")
            onNodeWithText("1 filter").assertIsDisplayed()
            onNodeWithText(recent).assertIsSelected()
            field.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(recent, applied) }
        }

    @Test
    fun darkPinnedFileFilters() = checkPinnedFileFilters(true, "dark")

    @Test
    fun lightPinnedFileFilters() = checkPinnedFileFilters(false, "light")

    private fun checkPinnedFileFilters(
        dark: Boolean,
        theme: String,
    ) = runComposeUiTest {
        val files =
            listOf(
                McpMergeDiff("src/App.kt", listOf("+ flag")),
                McpMergeDiff("tests/AppTest.kt", listOf("+ flag")),
                McpMergeDiff("README.md", listOf("+ flag")),
            )
        setContent { JetaProgTheme(darkTheme = dark) { McpMergeBrowser(files, false) {} } }
        onNodeWithText("Find").performClick()
        onNodeWithContentDescription("Find in preview").performTextReplacement("flag")
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 3").fetchSemanticsNodes().isNotEmpty() }
        val results = onNodeWithText("Results")
        val filter = onNodeWithContentDescription("Filter files")
        val history = onNodeWithContentDescription("Recent file filters")
        val pin = onNodeWithContentDescription("Pin file filter")
        val unpin = onNodeWithContentDescription("Unpin file filter")
        val primary = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
        val pattern = "*.kt, !*Test.kt"
        results.performClick()
        pin.assertDoesNotExist()
        filter.performTextReplacement(pattern)
        pin.performMouseInput { click() }
        unpin.assertIsDisplayed()
        filter.assertIsFocused().assertTextEquals(pattern)
        onNodeWithText("Match 1").assertIsSelected()
        filter.performTextReplacement("*.md")
        filter.performKeyInput { pressKey(Key.Enter) }
        onNodeWithText("3 of 3").assertExists()

        results.performClick()
        history.performClick()
        onNodeWithText(pattern).assertIsSelected()
        onNode(isPopup() and hasAnyDescendant(hasText("Pinned filters"))).saveUiArtifacts("mcp-pins-$theme")
        val search = onNodeWithContentDescription("Search filters")
        search.assertIsFocused().performTextReplacement("*.")
        onNodeWithText("2 filters").assertIsDisplayed()
        onNode(isPopup() and hasAnyDescendant(hasText("Pinned filters"))).saveUiArtifacts("mcp-filter-search-$theme")
        search.performTextReplacement(".KT")
        val label = onNodeWithText(pattern).fetchSemanticsNode().config[SemanticsProperties.Text].first()
        assertEquals(listOf(".kt", ".kt"), label.spanStyles.map { label.text.substring(it.start, it.end) })
        onNodeWithText("*.md").assertDoesNotExist()
        onNodeWithContentDescription("Clear filter search").performClick()
        search.assertIsFocused()
        onNodeWithText(pattern).performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithText("*.md").assertIsSelected()
        val clear = onNodeWithText("Clear recent filters")
        clear.performClick()
        filter.assertIsFocused().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
        clear.assertDoesNotExist()
        onNodeWithText(pattern).assertIsSelected().performKeyInput { pressKey(Key.Enter) }
        filter.assertIsFocused().assertTextEquals(pattern)
        onNodeWithText("Match 1").assertIsSelected()
        unpin.assertIsDisplayed()
        onNode(isPopup()).saveUiArtifacts("mcp-pinned-filter-$theme")
        filter.performKeyInput { withKeyDown(primary) { pressKey(Key.P) } }
        pin.assertIsDisplayed()
        filter.performKeyInput { pressKey(Key.Escape) }
        history.performClick()
        onNodeWithText("Pinned filters").assertDoesNotExist()
        onNodeWithText(pattern).assertIsSelected()
        clear.performClick()
        history.assertDoesNotExist()
        onNodeWithText("Match 3").assertIsSelected()
    }

    @Test
    fun recentFiltersRestoreOnlyChosenPatternsAndPreserveDraftsOnDismissal() =
        runComposeUiTest {
            val files =
                listOf(
                    McpMergeDiff("src/App.kt", listOf("+ flag new")),
                    McpMergeDiff("tests/AppTest.kt", listOf("+ flag new")),
                    McpMergeDiff("README.md", listOf("+ flag new")),
                )
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }
            onNodeWithText("Find").performClick()
            val find = onNodeWithContentDescription("Find in preview")
            find.performTextReplacement("flag")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 3").fetchSemanticsNodes().isNotEmpty() }
            val results = onNodeWithText("Results")
            val filter = onNodeWithContentDescription("Filter files")
            val history = onNodeWithContentDescription("Recent file filters")
            val clear = onNodeWithText("Clear recent filters")
            results.performClick()
            filter.performTextReplacement("tests/")
            filter.performKeyInput { pressKey(Key.Escape) }
            history.assertDoesNotExist()
            val kotlin = "*.kt, !*Test.kt"
            filter.performTextReplacement(kotlin)
            onNodeWithText("Match 1").performClick()
            results.performClick()
            onNodeWithText("3 files · 3 matches").assertIsDisplayed()
            filter.performTextReplacement("*.md")
            filter.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("3 of 3").assertExists()

            find.performTextReplacement("new")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 3").fetchSemanticsNodes().isNotEmpty() }
            results.performClick()
            filter.performTextReplacement("draft")
            onNodeWithText("No files match this filter.").assertIsDisplayed()
            filter.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
            onNodeWithText("*.md").assertIsSelected()
            onNodeWithText("tests/").assertDoesNotExist()
            onNode(
                isPopup() and hasAnyDescendant(hasText("Clear recent filters")),
            ).saveUiArtifacts("mcp-recent-filters")
            val historySearch = onNodeWithContentDescription("Search filters")
            historySearch.performTextReplacement("!*test")
            onNodeWithText(kotlin).assertIsSelected()
            historySearch.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("*.md").assertIsSelected()
            clear.performKeyInput { pressKey(Key.Escape) }
            filter.assertIsFocused().assertTextEquals("draft")
            history.performMouseInput { click() }
            clear.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText(kotlin).assertIsSelected().performKeyInput { pressKey(Key.Enter) }
            filter.assertIsFocused().assertTextEquals(kotlin)
            onNodeWithText("1 of 3 files · 1 match").assertIsDisplayed()
            onNodeWithText("Match 1").assertIsSelected()
            history.performClick()
            onNodeWithText("*.md").performClick()
            filter.assertIsFocused().assertTextEquals("*.md")
            onNodeWithText("Match 3").assertIsSelected()
            history.performClick()
            clear.performClick()
            history.assertDoesNotExist()
            filter.assertIsFocused().assertTextEquals("*.md")
            filter.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Match 1").assertIsSelected()
            filter.performKeyInput { pressKey(Key.Escape) }
            find.assertIsFocused().assertTextEquals("new")
            onNodeWithText("1 of 3").assertExists()
        }

    @Test
    fun fileFilterKeepsAMatchedDirectoryVisibleInLongPaths() =
        runComposeUiTest {
            val path = "parent/".repeat(12) + "Module42/" + "source/".repeat(12) + "Config.kt"
            val files = listOf(McpMergeDiff(path, listOf("+ flag")), McpMergeDiff("test.kt", listOf("- flag")))
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in preview").performTextReplacement("flag")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 2").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Results").performClick()
            onNodeWithContentDescription("Filter files").performTextReplacement("module42")
            val header = onNodeWithContentDescription(path).assertIsDisplayed()
            val label = header.fetchSemanticsNode().config[SemanticsProperties.Text].first()
            assertEquals("…Module42/…/Config.kt", label.text)
            val span = label.spanStyles.single()
            assertEquals("Module42", label.text.substring(span.start, span.end))
            onNode(isPopup()).saveUiArtifacts("mcp-long-path")
            onNodeWithContentDescription("Filter files").performTextReplacement("*.kt")
            val suffix = header.fetchSemanticsNode().config[SemanticsProperties.Text].first()
            assertTrue(suffix.text.endsWith("Config.kt"))
            val extension = suffix.spanStyles.single()
            assertEquals(".kt", suffix.text.substring(extension.start, extension.end))
        }

    @Test
    fun fileFilterNavigatesOriginalMatchNumbersAcrossNonAdjacentFiles() =
        runComposeUiTest {
            val files =
                listOf(
                    McpMergeDiff("src/Config.kt", listOf("- flag", "+ flag")),
                    McpMergeDiff("src/Other.kt", listOf("+ flag")),
                    McpMergeDiff("tests/Config.kt", listOf("+ flag")),
                    McpMergeDiff("docs/Quick Start.md", listOf("+ flag")),
                )
            setContent { JetaProgTheme(darkTheme = true) { McpMergeBrowser(files, false) {} } }
            onNodeWithText("Find").performClick()
            val find = onNodeWithContentDescription("Find in preview")
            find.performTextReplacement("flag")
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 5").fetchSemanticsNodes().isNotEmpty() }
            val results = onNodeWithText("Results")
            results.performClick()
            val filter = onNodeWithContentDescription("Filter files")
            filter.assertIsFocused().performTextReplacement("CONFIG.kt")
            onNodeWithText("2 of 4 files · 3 matches").assertIsDisplayed()
            onNodeWithText("Match 3").assertDoesNotExist()
            filter.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Match 4").assertIsSelected()
            filter.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Match 1").assertIsSelected()
            filter.performTextReplacement("src/*")
            onNodeWithText("2 of 4 files · 3 matches").assertIsDisplayed()
            onNodeWithText("Match 3").assertExists()
            onNodeWithText("Match 4").assertDoesNotExist()
            filter.performTextReplacement("*.md")
            onNodeWithText("Match 5").assertIsSelected()
            filter.performTextReplacement("*.md, *.kt, !tests/, !Other")
            onNodeWithText("2 of 4 files · 3 matches").assertIsDisplayed()
            onNodeWithText("Match 1").assertIsSelected()
            onNodeWithText("Match 3").assertDoesNotExist()
            onNodeWithText("Match 4").assertDoesNotExist()
            filter.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Match 5").assertIsSelected()
            filter.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Match 1").assertIsSelected()
            filter.performTextReplacement("**/c?nfig.kt")
            onNodeWithText("Match 1").assertIsSelected()
            filter.performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Match 4").assertIsSelected()
            filter.performTextReplacement("tests\\config")
            onNodeWithText("1 of 4 files · 1 match").assertIsDisplayed()
            filter.performKeyInput { pressKey(Key.Enter) }
            find.assertIsFocused().assertTextEquals("flag")
            onNodeWithText("4 of 5").assertExists()

            results.performClick()
            onNodeWithText("Match 4").assertIsSelected()
            filter.performTextReplacement("Quick Start")
            onNodeWithText("Match 5").assertIsSelected()
            filter.performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("Match 5").assertIsSelected()
            filter.performKeyInput { pressKey(Key.Escape) }
            filter.assertIsFocused()
            onNodeWithText("Match 4").assertIsSelected()
            filter.performTextReplacement("flag")
            onNodeWithText("0 of 4 files · 0 matches").assertIsDisplayed()
            onNodeWithText("No files match this filter.").assertIsDisplayed()
            onNodeWithText("Collapse all").assertIsNotEnabled()
            onNodeWithText("Expand all").assertIsNotEnabled()
            filter.performKeyInput {
                pressKey(Key.DirectionUp)
                pressKey(Key.DirectionDown)
                pressKey(Key.Enter)
            }
            filter.assertIsFocused()
            onNodeWithContentDescription("Clear file filter").performMouseInput { click() }
            onNodeWithText("Match 4").assertIsSelected()
            filter.performKeyInput { pressKey(Key.Escape) }
            find.assertIsFocused().assertTextEquals("flag")
            onNodeWithText("4 of 5").assertExists()
        }

    private fun checkPanel(
        dark: Boolean,
        theme: String,
    ) = runComposeUiTest {
        val server = McpServerConfig(name = "Local docs", command = "helper", args = listOf("two words"))
        val history = MutableStateFlow(listOf(McpRequest(12345, "tools/list", 8, 12340, 200)))
        val edit =
            McpEdit(
                "edit_files",
                listOf("src/Main.kt", "src/Config.kt"),
                "--- src/Main.kt\n@@ line 1 @@\n- val port = 9000\n+ val port = 9100\n" +
                    "@@ line 5 @@\n- start()\n+ run()\n--- src/Config.kt\n- debug = true\n+ debug = false",
                parts =
                    listOf(
                        McpEditPart(0, McpEditRange(0, 1, 0, 1, "Line 1")),
                        McpEditPart(0, McpEditRange(3, 4, 3, 4, "Line 5")),
                        McpEditPart(1, McpEditRange(0, 1, 0, 1, "Line 1")),
                    ),
            )
        val edits = MutableStateFlow(listOf(edit))
        val pending = MutableStateFlow<McpMergeReview?>(null)
        val state =
            SettingsState(
                isVisible = true,
                mcpHistory = history,
                mcpEdits = edits,
                mcpMerge = pending,
                selectedCategory = SettingsCategory.TOOLS,
                mcpEndpoint = "Listening at http://127.0.0.1:3000/mcp",
                tools =
                    ToolsSettings(
                        mcpServers = mapOf("local" to server),
                        disabledMcpEntries = setOf("read_file", "build_status"),
                    ),
                mcpStatus = mapOf("local" to "Needs approval"),
                editingMcpServer = EditingMcpServer("local", false, server),
            )
        val selection = mutableStateOf(state.selectedSubItem)
        var intent: SettingsIntent? = null
        setContent {
            JetaProgTheme(darkTheme = dark) {
                SettingsDialog(state.copy(selectedSubItem = selection.value), { action ->
                    intent = action
                    if (action is SettingsIntent.SelectSubItem) selection.value = action.subItem
                })
            }
        }
        onNodeWithText("Build Systems").performClick()
        onNodeWithText("Auto-detect Build Systems").assertIsDisplayed()
        onNodeWithText("EMBEDDED MCP SERVER").assertDoesNotExist()
        onNodeWithText("External Tools").performClick()
        onNodeWithText("No external tools configured.").assertIsDisplayed()
        onNodeWithText("MCP Servers").performClick()
        onNodeWithText("MCP Servers").assertIsSelected()
        onNodeWithText("EMBEDDED MCP SERVER").assertIsDisplayed()
        onNodeWithText("EXTERNAL MCP SERVERS").assertExists()
        onNodeWithText("Auto-detect Build Systems").assertDoesNotExist()
        onNode(isRoot() and hasAnyDescendant(hasText("EMBEDDED MCP SERVER"))).saveUiArtifacts("mcp-servers-$theme")
        onNodeWithText("Multi-file edits require both read_file and write_file.").performScrollTo().assertIsDisplayed()
        onNodeWithText("Enable build_status", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("Compact MCP catalog and results").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.CompactMcp(true), intent) }
        onNodeWithText("Inspection + Java").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.RestrictMcp(mcpActions + mcpResources + mcpDatabaseTools), intent) }
        onNode(isRoot() and hasAnyDescendant(hasText("Inspection + Java"))).saveUiArtifacts("mcp-$theme")
        onNodeWithText("Test connection").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.TestMcp, intent) }
        onNodeWithText("Request history").performScrollTo().performClick()
        onNodeWithText("tools/list").assertExists()
        runOnIdle {
            history.value = listOf(
                McpRequest(17345, "read_file", 2, 203, 200, toolError = true),
                McpRequest(14345, "POST", 0, 0, 401),
            ) + history.value
        }
        onNodeWithText("3 requests · 2 failed").assertExists()
        onNodeWithText("12340 B").performScrollTo()
        onNode(isRoot() and hasAnyDescendant(hasText("Failures only"))).saveUiArtifacts("mcp-diagnostics-$theme")
        onNodeWithText("Failures only").performScrollTo().performClick()
        onNodeWithText("tools/list").assertDoesNotExist()
        onNodeWithText("read_file").assertExists()
        onNodeWithText("Clear history").performClick()
        runOnIdle { assertEquals(SettingsIntent.ClearMcpHistory, intent) }
        onNodeWithText("Hide request history").performScrollTo().performClick()
        onNodeWithText("Edit history").performScrollTo().performClick()
        onNodeWithText("Review").performScrollTo().performClick()
        onNodeWithText("Deselect all").performScrollTo().performClick()
        onNodeWithText("Undo…").performScrollTo().assertIsNotEnabled()
        onNodeWithText("Line 5").performScrollTo().performClick()
        onNodeWithText("src/Config.kt").performScrollTo().performClick()
        onNode(isRoot() and hasAnyDescendant(hasText("Line 5"))).saveUiArtifacts("mcp-selection-$theme")
        onNodeWithText("Selected for undo · 2 of 3").assertExists()
        onNodeWithText("Undo…").performScrollTo().performClick()
        onNodeWithText("Confirm undo").performScrollTo()
        onNodeWithText("Undo 2 selected changes in 2 files now?").assertExists()
        onNode(isRoot() and hasAnyDescendant(hasText("Confirm undo"))).saveUiArtifacts("mcp-edits-$theme")
        onNodeWithText("Keep changes").performClick()
        onNodeWithText("Confirm undo").assertDoesNotExist()
        onNodeWithText("Undo…").performScrollTo().performClick()
        onNodeWithText("Confirm undo").performScrollTo().performClick()
        runOnIdle {
            assertEquals(SettingsIntent.UndoMcpEdit(edit.id, setOf(1, 2)), intent)
            edits.value =
                listOf(
                    McpEdit(edit.tool, edit.paths, edit.diff, id = edit.id, parts = edit.parts, restored = setOf(1, 2)),
                )
        }
        onNodeWithText("Undo…").performScrollTo().assertIsNotEnabled()
        onNodeWithText("Line 5 · Undone").assertIsNotEnabled()
        onNodeWithText("src/Config.kt · Undone").assertIsNotEnabled()
        onNodeWithText("Select all").performScrollTo().performClick()
        onNodeWithText("Selected for undo · 1 of 1").assertExists()
        onNodeWithText("Undo…").performScrollTo().performClick()
        onNodeWithText("Switch to redo").performScrollTo().performClick()
        onNodeWithText("Confirm undo").assertDoesNotExist()
        onNodeWithText("Redo…").performScrollTo().assertIsNotEnabled()
        onNodeWithText("Line 1 · Applied").assertIsNotEnabled()
        onNodeWithText("Line 5").performScrollTo().performClick()
        onNodeWithText("Selected for redo · 1 of 2").assertExists()
        onNodeWithText("Redo…").performScrollTo().performClick()
        onNodeWithText("Confirm redo").performScrollTo()
        onNodeWithText("Redo 1 selected change in 1 file now?").assertExists()
        onNode(isRoot() and hasAnyDescendant(hasText("Confirm redo"))).saveUiArtifacts("mcp-redo-$theme")
        onNodeWithText("Cancel redo").performScrollTo().performClick()
        onNodeWithText("Confirm redo").assertDoesNotExist()
        onNodeWithText("Redo…").performScrollTo().performClick()
        onNodeWithText("Confirm redo").performScrollTo().performClick()
        runOnIdle {
            assertEquals(SettingsIntent.RedoMcpEdit(edit.id, setOf(1)), intent)
            edits.value =
                listOf(
                    McpEdit(
                        edit.tool,
                        edit.paths,
                        edit.diff,
                        id = edit.id,
                        parts = edit.parts,
                        restored = setOf(0, 1, 2),
                    ),
                )
        }
        onNodeWithText("Switch to redo").assertDoesNotExist()
        onNodeWithText("Selected for redo · 3 of 3").assertExists()
        onNodeWithText("Redo…").performScrollTo().performClick()
        onNodeWithText("Confirm redo").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.RedoMcpEdit(edit.id, setOf(0, 1, 2)), intent) }
        val disk = "val port = 9200\n"
        val block = McpMergeBlock(1, "val port = 9000\n", disk, "val port = 9100\n", listOf(0), 0)
        val file = McpMergeFile("src/Main.kt", "src/Main.kt", disk, listOf(block))
        val merge = McpMergeReview(edits.value.single(), true, listOf(file))
        runOnIdle { pending.value = merge }

        fun previewMerge() {
            onNodeWithText("Confirm merge").assertDoesNotExist()
            onNodeWithText("Preview merge").performScrollTo().performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Confirm merge").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Confirm merge").performScrollTo()
        }
        onNodeWithText("Preview merge").performScrollTo().assertIsNotEnabled()
        onNodeWithText("Expected").assertExists()
        onNodeWithText("Current").assertExists()
        onNodeWithText("Proposed redo").assertExists()
        onNodeWithText("Keep current").performScrollTo().performClick()
        onNodeWithText("Keep current files").assertExists()
        onNodeWithText("Use proposed").performScrollTo().performClick()
        onNodeWithText("Preview merge").performScrollTo()
        onNode(isRoot() and hasAnyDescendant(hasText("Preview merge"))).saveUiArtifacts("mcp-merge-$theme")
        previewMerge()
        onNodeWithText("- \"val port = 9200\\n\"").assertExists()
        onNodeWithText("+ \"val port = 9100\\n\"").assertExists()
        runOnIdle { assertEquals(SettingsIntent.RedoMcpEdit(edit.id, setOf(0, 1, 2)), intent) }
        onNodeWithText("Confirm merge").performClick()
        val config = McpMergeBlock(1, "debug = true", "debug = true", "debug = false", listOf(2), 0)
        val second = McpMergeFile("src/Config.kt", "src/Config.kt", config.current, listOf(config))
        val manual = McpMergeReview(merge.edit, true, listOf(file, second))
        runOnIdle {
            assertEquals(SettingsIntent.ApplyMcpMerge(merge.id, mapOf(0 to true)), intent)
            pending.value = manual
        }
        onNodeWithText("Edit result").performScrollTo().performClick()
        val field = onNodeWithContentDescription("Merge result at line 1")
        field.assertTextEquals(disk)
        onNodeWithText("Insert proposed").performScrollTo().performClick()
        field.assertTextEquals(disk + block.proposed)
        val selected = TextRange(disk.length, disk.length + block.proposed.length)
        field.performTextInputSelection(selected)
        assertEquals(selected, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        onNodeWithText("Insert current").performScrollTo().performClick()
        field.assertTextEquals(disk + disk)
        field.performKeyInput { withKeyDown(if (dark) Key.CtrlLeft else Key.MetaLeft) { pressKey(Key.F) } }
        onNodeWithContentDescription("Search settings").assertIsFocused()
        field.performScrollTo()
        val combined = "val port = 9200\nval fallbackPort = 9100\n"
        field.performTextReplacement(combined)
        onNodeWithText("Keep current").performScrollTo().performClick()
        onNodeWithText("Selected for redo · 1").assertExists()
        onNodeWithText("Edit result").performScrollTo().performClick()
        field.assertTextEquals(combined)
        onNodeWithText("Preview merge").performScrollTo()
        onNode(isRoot() and hasAnyDescendant(hasText("Preview merge"))).saveUiArtifacts("mcp-custom-$theme")
        previewMerge()
        onNodeWithText("+ \"val fallbackPort = 9100\\n\"").assertExists()
        onNodeWithText("src/Config.kt").assertExists()
        onNodeWithText("+ \"debug = false\"").assertExists()
        onNode(isRoot() and hasAnyDescendant(hasText("Confirm merge"))).saveUiArtifacts("mcp-preview-$theme")
        val next = onNodeWithText("Next file")
        next.performKeyInput { withKeyDown(if (dark) Key.CtrlLeft else Key.MetaLeft) { pressKey(Key.F) } }
        val find = onNodeWithContentDescription("Find in preview")
        find.assertIsFocused().performTextReplacement("fallbackPort|debug")
        val regex = onNodeWithContentDescription("Regular expression")
        regex.performClick()
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 3").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Results").performClick()
        onNode(hasText("src/Main.kt") and hasText("1 match")).assertIsDisplayed()
        onNode(hasText("src/Config.kt") and hasText("2 matches")).assertIsDisplayed()
        onNode(hasText("Match 1") and hasText("Line 2")).assertIsSelected()
        onNode(isPopup()).saveUiArtifacts("mcp-groups-$theme")
        onNode(hasText("src/Main.kt") and hasText("1 match")).performMouseInput { click() }
        onNodeWithText("Match 1").assertDoesNotExist()
        onNodeWithText("Match 2").assertIsDisplayed()
        onNode(isPopup()).saveUiArtifacts("mcp-collapsed-$theme")
        val fileFilter = onNodeWithContentDescription("Filter files")
        fileFilter.assertIsFocused().performTextReplacement("config")
        onNodeWithText("1 of 2 files · 2 matches").assertIsDisplayed()
        onNode(hasText("src/Main.kt") and hasText("1 match")).assertDoesNotExist()
        onNodeWithText("Match 2").assertIsSelected()
        onNode(isPopup()).saveUiArtifacts("mcp-file-filter-$theme")

        fun markedParts(): List<String> {
            val header = onNode(hasText("src/Config.kt") and hasText("2 matches"))
            val path = header.fetchSemanticsNode().config[SemanticsProperties.Text].first()
            return path.spanStyles
                .filter { it.item.textDecoration == TextDecoration.Underline }
                .map { path.text.substring(it.start, it.end) }
        }
        assertEquals(listOf("Config"), markedParts())
        fileFilter.performTextReplacement("C*g.kt")
        assertEquals(listOf("C", "g.kt"), markedParts())
        fileFilter.performTextReplacement("src/*.KT")
        onNodeWithText("2 of 2 files · 3 matches").assertIsDisplayed()
        assertEquals(listOf("src", ".kt"), markedParts())
        onNodeWithText("Match 1").assertDoesNotExist()
        onNode(isPopup()).saveUiArtifacts("mcp-wildcard-$theme")
        fileFilter.performTextReplacement("*.kt, Config, !Main")
        onNodeWithText("1 of 2 files · 2 matches").assertIsDisplayed()
        assertEquals(listOf("Config", ".kt"), markedParts())
        onNode(isPopup()).saveUiArtifacts("mcp-patterns-$theme")
        fileFilter.performTextReplacement("!Main")
        assertEquals(emptyList(), markedParts())
        onNodeWithText("Match 2").assertIsSelected()
        fileFilter.performTextReplacement("src/C*.kt")
        onNodeWithText("Expand all").assertIsNotEnabled()
        onNodeWithText("Collapse all").performClick()
        onNodeWithText("Match 2").assertDoesNotExist()
        onNodeWithText("Expand all").performClick()
        fileFilter.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        assertEquals(emptyList(), markedParts())
        onNodeWithText("Match 1").assertDoesNotExist()
        onNodeWithText("Match 2").assertIsDisplayed()
        onNodeWithText("Collapse all").performClick()
        onNodeWithText("Match 2").assertDoesNotExist()
        onNodeWithText("Expand all").performClick()
        onNodeWithText("Match 1").assertIsSelected()
        onNode(isPopup()).performKeyInput { pressKey(Key.DirectionDown) }
        onNode(hasText("Match 2") and hasText("Line 1")).assertIsSelected()
        onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
        regex.performClick()
        find.performTextReplacement("debug")
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 2").fetchSemanticsNodes().isNotEmpty() }
        find.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        onNodeWithText("2 of 2").assertExists()
        onNode(isRoot() and hasAnyDescendant(hasText("Confirm merge"))).saveUiArtifacts("mcp-find-$theme")
        onNodeWithText("0 matches").assertExists()
        onNodeWithText("2 matches").assertExists()
        val onlyMatches = onNodeWithText("Matching files only")
        onlyMatches.performClick().assertIsOn()
        onNodeWithText("Matching files (1 of 2)").assertExists()
        onNodeWithText("src/Main.kt").assertDoesNotExist()
        onNodeWithText("2 of 2").assertExists()
        next.assertIsNotEnabled()
        onNode(isRoot() and hasAnyDescendant(hasText("Confirm merge"))).saveUiArtifacts("mcp-matching-$theme")
        find.assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
        onNodeWithText("1 of 2").assertExists()
        find.performTextReplacement("deb")
        val words = onNodeWithContentDescription("Whole words")
        words.performClick().assertIsOn()
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("No matches").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("No files match this search.").assertExists()
        find.performTextReplacement("[")
        regex.performClick().assertIsOn()
        waitUntil(
            timeoutMillis = 5000,
        ) { onAllNodesWithText("Invalid regular expression").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Next match (F3)").assertIsNotEnabled()
        onNodeWithText("No files match this search.").assertDoesNotExist()
        find.assertIsFocused().performTextReplacement("true|false")
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 2").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Results").performClick()
        onNode(hasText("debug = true") and hasText("Line 1")).assertIsSelected()
        onNode(isPopup()).saveUiArtifacts("mcp-results-$theme")
        onNodeWithText("debug = false", useUnmergedTree = true).performMouseInput { click() }
        find.assertIsFocused()
        onNodeWithText("2 of 2").assertExists()
        find.performKeyInput { pressKey(Key.F3) }
        onNodeWithText("1 of 2").assertExists()
        find.performKeyInput { pressKey(Key.F3) }
        onNodeWithText("2 of 2").assertExists()
        val added = onNodeWithText("+ \"debug = false\"").fetchSemanticsNode().config[SemanticsProperties.Text].single()
        val selectedMatch = added.spanStyles.single { it.item.textDecoration == TextDecoration.Underline }
        assertEquals("false", added.text.substring(selectedMatch.start, selectedMatch.end))
        onNode(isRoot() and hasAnyDescendant(hasText("Confirm merge"))).saveUiArtifacts("mcp-regex-$theme")
        find.performKeyInput { pressKey(Key.Escape) }
        find.assertDoesNotExist()
        onNodeWithText("All files (2)").assertExists()
        next.performKeyInput { pressKey(Key.F7) }
        onNodeWithText("@@ -2,0 +2 @@").assertIsSelected()
        next.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F7) } }
        onNodeWithText("@@ -1 +1 @@").assertIsSelected()
        next.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionRight) } }
        onNodeWithText("1 · src/Main.kt").assertExists()
        onNodeWithText("src/Config.kt").assertDoesNotExist()
        next.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionLeft) } }
        onNodeWithText("2 · src/Config.kt").assertExists()
        next.performClick()
        onNodeWithText("1 · src/Main.kt").assertExists()
        onNodeWithText("Previous file").performClick()
        onNodeWithText("2 · src/Config.kt").performClick()
        onNodeWithText("All files (2)").performClick()
        onNodeWithText("src/Main.kt").assertExists()
        onNodeWithText("Full diff").performClick()
        onNodeWithText("Removals only").performClick()
        onNodeWithText("- \"debug = true\"").assertExists()
        onNodeWithText("+ \"debug = false\"").assertDoesNotExist()
        onNodeWithText("src/Main.kt").assertDoesNotExist()
        next.assertIsNotEnabled()
        onNodeWithText("Removals only").performClick()
        onNodeWithText("Unchanged files").performClick()
        onNodeWithText("No files match this filter.").assertExists()
        onNodeWithText("Back to review").performClick()
        field.assertTextEquals(combined)
        val revised = "val port = 9300"
        field.performTextReplacement(revised)
        previewMerge()
        onNodeWithText("+ \"val fallbackPort = 9100\\n\"").assertDoesNotExist()
        onNodeWithText("+ \"val port = 9300\"").assertExists()
        onNodeWithText("Full diff").performClick()
        onNodeWithText("Additions only").performClick()
        onNodeWithText("- \"val port = 9200\\n\"").assertDoesNotExist()
        onNodeWithText("All files (2)").performClick()
        onNodeWithText("2 · src/Config.kt").performClick()
        onNodeWithText("+ \"val port = 9300\"").assertDoesNotExist()
        onNodeWithText("+ \"debug = false\"").assertExists()
        onNodeWithText("Confirm merge includes all files", substring = true).assertExists()
        onNode(isRoot() and hasAnyDescendant(hasText("Confirm merge"))).saveUiArtifacts("mcp-filtered-$theme")
        onNodeWithText("Find").performScrollTo().performClick()
        find.performTextReplacement("debug")
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("1 of 1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("1 match").assertExists()
        onNodeWithText("Results").performClick()
        onNodeWithText("debug = false").assertIsSelected()
        onNodeWithText("debug = true").assertDoesNotExist()
        onNodeWithText("Match 2").assertDoesNotExist()
        onNodeWithText("Match 1").performClick()
        onlyMatches.performClick()
        onNodeWithText("Matching files (1 of 2)").assertExists()
        onNodeWithText("Confirm merge").performScrollTo().performClick()
        runOnIdle {
            assertEquals(SettingsIntent.ApplyMcpMerge(manual.id, emptyMap(), mapOf(0 to revised)), intent)
            pending.value = manual.submittedCopy()
        }
        field.assertTextEquals(revised)
        onNodeWithText("Confirm merge").assertDoesNotExist()
        onNodeWithText("Close review").performScrollTo().performClick()
        val matching = McpMergeBlock(1, block.expected, disk, disk, listOf(0), 0)
        val unchanged = McpMergeFile(file.path, file.relative, disk, listOf(matching))
        val noWrite = McpMergeReview(merge.edit, false, listOf(unchanged))
        runOnIdle {
            assertEquals(SettingsIntent.CancelMcpMerge(manual.id), intent)
            pending.value = noWrite
        }
        previewMerge()
        onNodeWithText("Preview undo · Final changes").assertExists()
        onNodeWithText("src/Main.kt · Unchanged").assertExists()
        onNodeWithText("The saved files already match. Only edit history will change.").assertExists()
        onNodeWithText("Cancel merge").performClick()
        runOnIdle {
            assertEquals(SettingsIntent.CancelMcpMerge(noWrite.id), intent)
            pending.value = null
        }
        onNodeWithText("Clear edit history…").performScrollTo().performClick()
        onNodeWithText("Confirm clear").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.ClearMcpEdits, intent) }
        onNodeWithText("Hide edit history").performScrollTo().performClick()
        onNodeWithText("Restart server…").performScrollTo().performClick()
        onNodeWithText("Restart server").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.RestartMcp, intent) }
        onNodeWithText("Show individual tools and resources").performScrollTo().performClick()
        onNodeWithText("Ask for write_file").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.ReviewMcp(setOf("write_file")), intent) }
        onNodeWithText("Show individual tools and resources").performScrollTo().performClick()
        onNodeWithText("Approve for this project").performScrollTo().performClick()
        runOnIdle { assertEquals(SettingsIntent.TrustMcp("local", server, true), intent) }
        onNode(isRoot() and hasAnyDescendant(hasText("Add argument"))).saveUiArtifacts("mcp-edit-$theme")
    }
}
