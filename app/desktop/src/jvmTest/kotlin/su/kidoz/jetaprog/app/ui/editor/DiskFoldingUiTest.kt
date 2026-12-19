package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.test.withKeyDown
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DiskFoldingUiTest {
    private val local =
        """
        object RetryPolicy {
            const val enabled = true
            const val attempts = 3
            const val delayMs = 100
            const val jitter = true
            const val factor = 2
            const val retryTimeouts = true
            const val retryDisconnects = true
            const val retryConflicts = false
            const val checkNetwork = true
            const val cacheWindow = 30
            const val logRetries = true
            const val traceRequests = false
            const val warnAfter = 2
            const val respectRetryAfter = true
            const val backoff = true
            const val minDelayMs = 50
            const val maxDelayMs = 5000
            const val connectMs = 2000
            const val readMs = 3000
            const val writeMs = 3000
        }
        """.trimIndent()
    private val disk = local.replace("attempts = 3", "attempts = 5").replace("readMs = 3000", "readMs = 8000")

    private fun ComposeUiTest.show(dark: Boolean = true) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                DiskComparison("/atlas/src/RetryPolicy.kt", local, disk, false, {}, {})
            }
        }
    }

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts(name)
    }

    private fun ComposeUiTest.assertAligned(text: String) {
        val nodes = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, nodes.size)
        assertEquals(nodes.first().boundsInRoot.top, nodes.last().boundsInRoot.top)
    }

    @Test
    fun keepsContextOnBothSidesOfEachDifference() =
        runComposeUiTest {
            show()
            capture("fold-all")
            onNodeWithText("Collapse unchanged lines").assertIsOff().performClick().assertIsOn()
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            assertAligned("    const val factor = 2")
            assertAligned("    const val minDelayMs = 50")
            onNodeWithText("    const val cacheWindow = 30").assertDoesNotExist()
            onNodeWithText("    const val attempts = 5").assertIsDisplayed()
            onNodeWithText("    const val readMs = 8000").assertIsDisplayed()
            capture("fold-compact")
        }

    @Test
    fun opensAndClosesOneSectionWithTheKeyboard() =
        runComposeUiTest {
            show(dark = false)
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Show 10 unchanged lines").performClick()
            assertAligned("    const val cacheWindow = 30")
            capture("fold-expanded")
            onNodeWithText("Hide 10 unchanged lines").assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            onNodeWithText("Show 10 unchanged lines").assertIsFocused()
            onNodeWithText("    const val cacheWindow = 30").assertDoesNotExist()
        }

    @Test
    fun differenceNavigationSurvivesFolding() =
        runComposeUiTest {
            show(dark = false)
            val fold = onNodeWithText("Collapse unchanged lines").performClick()
            fold.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            onNodeWithText("    const val readMs = 8000").assertIsDisplayed()
            capture("fold-next")
            fold.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F7) } }
            onNodeWithText("Difference 1 of 2").assertIsDisplayed()
            fold.performClick().assertIsOff()
            onNodeWithText("Show 10 unchanged lines").assertDoesNotExist()
            assertAligned("    const val cacheWindow = 30")
        }

    @Test
    fun searchTemporarilyRevealsMatchingLinesAndRestoresTheFold() =
        runComposeUiTest {
            show()
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cacheWindow")
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            assertAligned("    const val cacheWindow = 30")
            field.assertIsFocused().performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
            capture("fold-search")
            val changes = onNodeWithText("Changes only").performClick()
            onNodeWithText("No matches in changes").assertIsDisplayed()
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            capture("fold-changes")
            changes.performClick()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            changes.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            onNodeWithText("Keep editing").assertIsFocused()
        }

    @Test
    fun lineEndingChangesAreNeverHiddenWhenWhitespaceIsVisible() =
        runComposeUiTest {
            val revised = disk.replace("cacheWindow = 30\n", "cacheWindow = 30\r\n")
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DiskComparison("RetryPolicy.kt", local, revised, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            val whitespace = onNodeWithText("Show whitespace").performClick()
            onNodeWithText("Show 10 unchanged lines").assertDoesNotExist()
            onNodeWithText("CRLF").assertIsDisplayed()
            whitespace.performClick()
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
        }

    @Test
    fun eachSectionOpensIndependentlyAndSurvivesSearch() =
        runComposeUiTest {
            val text = List(25) { "entry $it" }.joinToString("\n")
            val revised = text.replace("entry 11", "updated")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Entries.txt", text, revised, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            capture("fold-sections")
            onNodeWithText("Show 8 unchanged lines").performClick()
            onNodeWithText("Hide 8 unchanged lines").assertIsDisplayed()
            val list = onNode(hasScrollToIndexAction())
            list.performScrollToIndex(16)
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("18")
            assertAligned("entry 18")
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            list.performScrollToIndex(0)
            onNodeWithText("Hide 8 unchanged lines").assertIsDisplayed()
        }

    @Test
    fun shortAndIdenticalComparisonsKeepTheOriginalToolbar() =
        runComposeUiTest {
            val text = mutableStateOf("short")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Short.kt", "one", text.value, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").assertDoesNotExist()
            runOnIdle { text.value = "one" }
            onNodeWithText("Both versions have the same text").assertIsDisplayed()
            onNodeWithText("Collapse unchanged lines").assertDoesNotExist()
        }

    @Test
    fun keepsTheSecondDifferenceWhenSwitchingBetweenLayouts() =
        runComposeUiTest {
            show()
            onNodeWithText("Keep editing").performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            val collapse = onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            collapse.performClick()
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            onNodeWithText("    const val readMs = 8000").assertIsDisplayed()
        }

    @Test
    fun backgroundSearchAndNewRevisionsUseTheCurrentRowMapping() =
        runComposeUiTest {
            val shared = List(2000) { if (it == 1499) "val needle = true" else "val entry$it = $it" }.joinToString("\n")
            val editor = "val a = 1\n$shared\nval b = 2"
            val revision = mutableStateOf("val a = 3\n$shared\nval b = 4")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Large.kt", editor, revision.value, false, {}, {})
                }
            }
            waitUntilExactlyOneExists(hasText("Collapse unchanged lines"), timeoutMillis = 5000)
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Show 1994 unchanged lines").assertIsDisplayed()
            onNodeWithText("val b = 4").assertIsDisplayed()
            capture("fold-distant")
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("needle")
            waitUntilExactlyOneExists(hasText("1 of 2 · Editor"), timeoutMillis = 5000)
            assertAligned("val needle = true")
            capture("fold-reveal")
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Show 1994 unchanged lines").assertIsDisplayed()
            runOnIdle { revision.value = editor.replace("needle = true", "needle = false") }
            waitUntilExactlyOneExists(hasText("val needle = false"), timeoutMillis = 5000)
            onNodeWithText("Show 1994 unchanged lines").assertDoesNotExist()
            onNodeWithText("Collapse unchanged lines").assertIsOn()
        }
}
