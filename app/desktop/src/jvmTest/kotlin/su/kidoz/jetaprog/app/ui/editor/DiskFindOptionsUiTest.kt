package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.text.style.TextDecoration
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskFindOptionsUiTest {
    private val source =
        """
        fun load(): Entry {
            val cacheKey = buildKey()
            val entry = Cache.get(cacheKey)

            return entry ?: cache.load()
        }
        """.trimIndent()
    private val revision = source.replace("Cache.get", "cache.get")

    private fun ComposeUiTest.show(dark: Boolean = true) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                DiskComparison("/atlas/src/Entry.kt", source, revision, false, {}, {})
            }
        }
        onNodeWithText("Find").performClick()
        onNodeWithContentDescription("Find in both panes").performTextInput("cache")
        onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
    }

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts(name)
    }

    @Test
    fun matchingCaseExcludesTheCapitalizedName() =
        runComposeUiTest {
            show()
            capture("options-default")
            onNodeWithContentDescription("Match case").assertIsOff().performClick().assertIsOn()
            onNodeWithText("1 of 7 · Editor").assertIsDisplayed()
            capture("options-case")
        }

    @Test
    fun wholeWordsExcludeLongerIdentifiersAndCanBeReversed() =
        runComposeUiTest {
            show(dark = false)
            val word = onNodeWithContentDescription("Whole words").assertIsOff()
            word.performClick().assertIsOn()
            onNodeWithText("1 of 4 · Editor").assertIsDisplayed()
            capture("options-word")
            word.performClick().assertIsOff()
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
        }

    @Test
    fun combinedOptionsMoveToDiskAndNavigateOnlyRemainingMatches() =
        runComposeUiTest {
            show()
            onNodeWithContentDescription("Match case").performClick()
            val word = onNodeWithContentDescription("Whole words").performClick()
            onNodeWithText("1 of 3 · Disk").assertIsDisplayed()
            capture("options-both")
            word.assertIsFocused().performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 3 · Editor").assertIsDisplayed()
        }

    @Test
    fun keyboardTogglesKeepQueryAndResetWhenFindCloses() =
        runComposeUiTest {
            show()
            val field = onNodeWithContentDescription("Find in both panes")
            val case = onNodeWithContentDescription("Match case")
            val word = onNodeWithContentDescription("Whole words")
            field.performKeyInput { pressKey(Key.Tab) }
            case.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            case.assertIsOn().performKeyInput { pressKey(Key.Tab) }
            word.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            word.assertIsOn()
            onNodeWithText("1 of 3 · Disk").assertIsDisplayed()
            word.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Keep editing").assertIsFocused()
            onNodeWithText("Find").performClick()
            field.assertIsFocused()
            word.assertIsOff()
            case.assertIsOff()
            onNodeWithText("1 of 3 · Disk").assertDoesNotExist()
        }

    @Test
    fun editingTheQueryRetainsOptionsAndClearsStaleHighlights() =
        runComposeUiTest {
            show(dark = false)
            val field = onNodeWithContentDescription("Find in both panes")
            val case = onNodeWithContentDescription("Match case").performClick()
            val word = onNodeWithContentDescription("Whole words").performClick()
            field.performClick().performTextReplacement("CACHE")
            onNodeWithText("No matches").assertIsDisplayed()
            onNodeWithContentDescription("Next match (F3)").assertIsNotEnabled()
            onNodeWithContentDescription("Previous match (Shift+F3)").assertIsNotEnabled()
            case.assertIsOn()
            word.assertIsOn()
            capture("options-empty")
            case.performClick().assertIsOff()
            onNodeWithText("1 of 4 · Editor").assertIsDisplayed()
            onNodeWithContentDescription("Next match (F3)").assertIsEnabled()
        }

    @Test
    fun filtersOnlyHighlightMatchingSourceSpans() =
        runComposeUiTest {
            show()
            onNodeWithContentDescription("Match case").performClick()
            onNodeWithContentDescription("Whole words").performClick()
            val change = onNodeWithText("    val entry = cache.get(cacheKey)").fetchSemanticsNode()
            val code = change.config[SemanticsProperties.Text].single()
            val selected = code.spanStyles.single { it.item.textDecoration == TextDecoration.Underline }
            assertEquals("cache", code.text.substring(selected.start, selected.end))
            assertTrue(code.spanStyles.none { it.end > code.text.indexOf("cacheKey") })
            for (node in onAllNodesWithText("    val cacheKey = buildKey()").fetchSemanticsNodes()) {
                assertTrue(
                    node.config[SemanticsProperties.Text]
                        .single()
                        .spanStyles
                        .isEmpty(),
                )
            }
        }

    @Test
    fun changingOptionsReplacesBackgroundResultsAndRevealsTheOnlyHit() =
        runComposeUiTest {
            val prefix = "val cacheKey = CACHE\n".repeat(1500)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Cache.kt", prefix + "return", prefix + "return cache", false, {}, {})
                }
            }
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("cache")
            waitUntilExactlyOneExists(hasText("1 of 6001 · Editor"), timeoutMillis = 5000)
            onNodeWithContentDescription("Match case").performClick()
            onNodeWithContentDescription("Whole words").performClick()
            waitUntilExactlyOneExists(hasText("1 of 1 · Disk"), timeoutMillis = 5000)
            onNodeWithText("return cache").assertIsDisplayed()
            capture("options-distant")
            onNodeWithContentDescription("Whole words").performClick()
            waitUntilExactlyOneExists(hasText("1 of 3001 · Editor"), timeoutMillis = 5000)
        }
}
