package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.Spacing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskChangesOnlyUiTest {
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
    fun changesOnlySkipsUnchangedLinesAndRestoresAllMatches() =
        runComposeUiTest {
            show()
            capture("scope-all")
            val scope = onNodeWithText("Changes only").assertIsOff()
            scope.performClick().assertIsOn()
            onNodeWithText("1 of 4 · Editor").assertIsDisplayed()
            val context = onAllNodesWithText("    val cacheKey = buildKey()").fetchSemanticsNodes()
            assertEquals(2, context.size)
            for (node in context) {
                val line = node.config[SemanticsProperties.Text].single()
                assertTrue(line.spanStyles.isEmpty())
            }
            capture("scope-changes")
            scope.performClick().assertIsOff()
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
        }

    @Test
    fun combinesWithBothFiltersToFindOnlyTheChangedDiskLine() =
        runComposeUiTest {
            show(dark = false)
            onNodeWithContentDescription("Match case").performClick()
            onNodeWithContentDescription("Whole words").performClick()
            onNodeWithText("1 of 3 · Disk").assertIsDisplayed()
            onNodeWithText("Changes only").performClick()
            onNodeWithText("1 of 1 · Disk").assertIsDisplayed()
            capture("scope-exact")
        }

    @Test
    fun keyboardScopeKeepsQueryAndResetsWhenFindCloses() =
        runComposeUiTest {
            show()
            val word = onNodeWithContentDescription("Whole words")
            word.performClick().assertIsOn()
            word.performKeyInput { pressKey(Key.Tab) }
            val scope = onNodeWithText("Changes only").assertIsFocused()
            scope.performKeyInput { pressKey(Key.Spacebar) }
            scope.assertIsOn()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            scope.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
            capture("scope-next")
            scope.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Keep editing").assertIsFocused()
            onNodeWithText("Find").performClick()
            scope.assertIsOff()
            onNodeWithContentDescription("Find in both panes").assertIsFocused()
        }

    @Test
    fun emptyScopeExplainsWhyUnchangedTextIsMissing() =
        runComposeUiTest {
            show(dark = false)
            val scope = onNodeWithText("Changes only").performClick()
            onNodeWithContentDescription("Find in both panes").performClick().performTextReplacement("buildKey")
            scope.assertIsOn()
            onNodeWithText("No matches in changes").assertIsDisplayed()
            onNodeWithContentDescription("Next match (F3)").assertIsNotEnabled()
            onNodeWithContentDescription("Previous match (Shift+F3)").assertIsNotEnabled()
            capture("scope-empty")
            scope.performClick()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
        }

    @Test
    fun changesFollowVisibleLineEndings() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Cache.kt", "cache()\r\ncache()", "cache()\ncache()", false, {}, {})
                }
            }
            onNodeWithText("Find").performClick()
            onNodeWithText("Changes only").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("cache")
            onNodeWithText("Only line endings differ").assertIsDisplayed()
            onNodeWithText("No matches in changes").assertIsDisplayed()
            val whitespace = onNodeWithText("Show whitespace").performClick()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onNodeWithText("CRLF").assertIsDisplayed()
            capture("scope-endings")
            whitespace.performClick()
            onNodeWithText("No matches in changes").assertIsDisplayed()
        }

    @Test
    fun minimumDialogWidthKeepsTheQueryAndEmptyMessageReadable() =
        runComposeUiTest {
            val search = DiskSearch().apply { open() }
            val safe = FocusRequester()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskSearchBar(search, DiskMatches(emptyList()), safe)
                    }
                }
            }
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("buildKey")
            val scope = onNodeWithText("Changes only").performClick()
            onNodeWithText("No matches in changes").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").assertIsDisplayed()
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("scope-compact")
            assertTrue(scope.getUnclippedBoundsInRoot().top >= field.getUnclippedBoundsInRoot().bottom)
        }

    @Test
    fun refreshAndScopeChangesReplaceBackgroundResults() =
        runComposeUiTest {
            val common = "val cache = load()\n".repeat(1500)
            val local = common + "return"
            val revision = mutableStateOf(common + "return cache")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Cache.kt", local, revision.value, false, {}, {})
                }
            }
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("cache")
            waitUntilExactlyOneExists(hasText("1 of 3001 · Editor"), timeoutMillis = 5000)
            val scope = onNodeWithText("Changes only").performClick()
            waitUntilExactlyOneExists(hasText("1 of 1 · Disk"), timeoutMillis = 5000)
            onNodeWithText("return cache").assertIsDisplayed()
            capture("scope-distant")
            runOnIdle { revision.value = local }
            waitUntilExactlyOneExists(hasText("No matches in changes"), timeoutMillis = 5000)
            scope.assertIsOn().performClick()
            waitUntilExactlyOneExists(hasText("1 of 3000 · Editor"), timeoutMillis = 5000)
        }
}
