package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.test.withKeyDown
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DiskComparisonUiTest {
    private val local =
        """
        package atlas

        import atlas.net.Client

        val retries = 3
        val delayMs = 100
        val region = "east"

        fun connect() {
            client.open(region)
        }
        """.trimIndent()
    private val disk =
        """
        package atlas

        import atlas.net.Client
        import atlas.net.Trace

        val retries = 5
        val delayMs = 250
        val region = "east"

        fun connect() {
            Trace.start()
            client.open(region)
        }
        """.trimIndent()

    private fun ComposeUiTest.show(
        dark: Boolean = true,
        left: String = local,
        right: String = disk,
    ) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                DiskComparison("/atlas/src/Retry.kt", left, right, false, {}, {}, {})
            }
        }
    }

    private fun ComposeUiTest.assertAligned(text: String) {
        val nodes = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, nodes.size)
        assertEquals(nodes.first().boundsInRoot.top, nodes.last().boundsInRoot.top)
    }

    @Test
    fun insertionAlignsUnchangedFollowingLines() =
        runComposeUiTest {
            show()
            onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
                .saveUiArtifacts("aligned-dark")
            assertAligned("val region = \"east\"")
            assertAligned("    client.open(region)")
        }

    @Test
    fun deletionAlignsUnchangedFollowingLines() =
        runComposeUiTest {
            show(dark = false, left = disk, right = local)
            onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
                .saveUiArtifacts("aligned-light")
            assertAligned("val region = \"east\"")
        }

    @Test
    fun highlightsOnlyTheEditedValue() =
        runComposeUiTest {
            show(left = "val retries = 3", right = "val retries = 5")
            for (value in listOf("3", "5")) {
                val line = "val retries = $value"
                val node = onNodeWithText(line, useUnmergedTree = true).fetchSemanticsNode()
                val text = node.config[SemanticsProperties.Text].single()
                assertEquals(listOf(value), text.spanStyles.map { line.substring(it.start, it.end) })
            }
        }

    @Test
    fun keyboardMovesByContiguousChangesWithoutMovingFocus() =
        runComposeUiTest {
            show()
            onNodeWithText("Back").assertIsFocused().performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 3").assertIsDisplayed()
            onNodeWithText("Back").assertIsFocused()
            onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
                .saveUiArtifacts("aligned-next")
        }

    @Test
    fun shortcutsWrapAndButtonsWorkWhenEveryChangeFitsOnOnePage() =
        runComposeUiTest {
            show()
            onNodeWithText("Back").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F7) } }
            onNodeWithText("Difference 3 of 3").assertIsDisplayed()
            onNodeWithContentDescription("Next difference (F7)").performClick()
            onNodeWithText("Difference 1 of 3").assertIsDisplayed()
            onNodeWithContentDescription("Previous difference (Shift+F7)").performClick()
            onNodeWithText("Difference 3 of 3").assertIsDisplayed()
        }

    @Test
    fun navigationScrollsToDistantChangesAfterBackgroundComparison() =
        runComposeUiTest {
            val lines = List(10000) { "val item$it = $it" }
            val changed = lines.toMutableList()
            changed.add(4, "val first = 0")
            changed[9998] = "val last = 9"
            show(left = lines.joinToString("\n"), right = changed.joinToString("\n"))
            waitUntilExactlyOneExists(hasText("Difference 1 of 2"), timeoutMillis = 5000)
            onNodeWithText("Back").assertIsFocused().performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            onNodeWithText("val last = 9").assertIsDisplayed()
            assertAligned("val item9999 = 9999")
            onNodeWithText("10001").assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
                .saveUiArtifacts("aligned-distant")
            onNodeWithText("Back").performKeyInput { pressKey(Key.F7) }
            onNodeWithText("val first = 0").assertIsDisplayed()
        }

    @Test
    fun lineEndingAndIdenticalVersionsHaveNoNavigation() =
        runComposeUiTest {
            val right = mutableStateOf("a\r\nb")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Retry.kt", "a\nb", right.value, false, {}, {})
                }
            }
            onNodeWithText("Only line endings differ").assertIsDisplayed()
            onNodeWithContentDescription("Next difference (F7)").assertDoesNotExist()
            runOnIdle { right.value = "a\nb" }
            onNodeWithText("Both versions have the same text").assertIsDisplayed()
            onNodeWithText("Keep editing").assertIsFocused()
        }

    @Test
    fun wrapsLongLinesWithoutDisplacingFollowingCode() =
        runComposeUiTest {
            val source = "val label = \"test\"\n\nfun run() = start()"
            val revision = source.replace("test", "A longer label that spans several lines in the comparison viewer")
            show(left = source, right = revision)
            assertAligned("fun run() = start()")
        }

    @Test
    fun newRevisionResetsTheSelectedDifference() =
        runComposeUiTest {
            val revision = mutableStateOf(disk)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Retry.kt", local, revision.value, false, {}, {})
                }
            }
            onNodeWithText("Keep editing").performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 3").assertIsDisplayed()
            runOnIdle { revision.value = disk.replace("250", "500") }
            onNodeWithText("Difference 1 of 3").assertIsDisplayed()
            onNodeWithText("val delayMs = 500").assertIsDisplayed()
        }
}
