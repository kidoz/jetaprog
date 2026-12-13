package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.MatchRange
import su.kidoz.jetaprog.editor.navigation.NavigationSearchResult
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.UsageGroup
import su.kidoz.jetaprog.editor.navigation.UsageInfo
import su.kidoz.jetaprog.editor.navigation.UsageKind
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NavigationPopupUiTest {
    private val reader =
        NavigationTarget("Reader", "io.Reader", NavigationSymbolKind.CLASS, "/w/io/Reader.kt", TextPosition(0, 0))

    @Test
    fun foldAndReopenGroupsWithIdenticalFilenamesAndJumpToTheSelectedHit() =
        runComposeUiTest {
            val groups =
                listOf("client", "server").map { module ->
                    val path = "/w/$module/src/Main.kt"
                    val text = "val $module = Reader(stream)"
                    val column = text.indexOf("Reader")
                    val target = reader.copy(filePath = path, position = TextPosition(12, column))
                    val usage = UsageInfo(target, UsageKind.READ, text, 13, MatchRange(column, column + 5))
                    UsageGroup(path, "Main.kt", listOf(usage))
                }
            val result = FindUsagesResult(reader, groups, 2)
            var selected: UsageInfo? = null
            setContent {
                JetaProgTheme(darkTheme = true) {
                    UsagesPopup(
                        true,
                        result,
                        { selected = it },
                        {},
                        modifier = Modifier.testTag("usages"),
                        projectPath = "/w",
                    )
                }
            }
            val popup = onNodeWithTag("usages")
            onNodeWithText("client/src").assertIsDisplayed()
            onNodeWithText("server/src").assertIsDisplayed()
            onNodeWithText("val client = Reader(stream)").assertIsSelected()
            popup.saveUiArtifacts("navigation-usages")
            popup.performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("val client = Reader(stream)").assertDoesNotExist()
            popup.performKeyInput { pressKey(Key.DirectionRight) }
            onNodeWithText("val client = Reader(stream)").assertIsDisplayed()
            popup.performKeyInput { repeat(3) { pressKey(Key.DirectionDown) } }
            popup.performKeyInput { pressKey(Key.Enter) }
            assertEquals(groups.last().usages.single(), selected)
        }

    @Test
    fun keyboardExpansionSelectsTheFirstNewResultAndLoadingDoesNotOpenAnything() =
        runComposeUiTest {
            val results =
                listOf("Reader", "ReadBuffer", "ReadRequest", "ReadResponse").map { name ->
                    NavigationSearchResult(
                        reader.copy(name = name, filePath = "/w/io/$name.kt"),
                        listOf(MatchRange(0, 3)),
                    )
                }
            val loading = mutableStateOf(true)
            val limit = mutableStateOf(3)
            var opened: NavigationSearchResult? = null
            setContent {
                JetaProgTheme(darkTheme = false) {
                    SearchPopup(
                        true,
                        SearchMode.SYMBOLS,
                        "Read",
                        if (loading.value) emptyList() else results.take(limit.value),
                        {},
                        { opened = it },
                        {},
                        {},
                        Modifier.testTag("symbols"),
                        projectPath = "/w",
                        canShowMore = !loading.value && limit.value < results.size,
                        onExpand = { limit.value = results.size },
                        isSearching = loading.value,
                    )
                }
            }
            val popup = onNodeWithTag("symbols")
            onNodeWithText("Searching…").assertIsDisplayed()
            popup.performKeyInput { pressKey(Key.Enter) }
            assertEquals(null, opened)
            runOnIdle { loading.value = false }
            onNodeWithText("Reader").assertIsSelected()
            popup.saveUiArtifacts("navigation-symbols")
            popup.performKeyInput { pressKey(Key.PageDown) }
            onNodeWithText("Show more results").assertIsSelected()
            popup.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("ReadResponse").assertIsSelected()
            popup.performKeyInput { pressKey(Key.Enter) }
            assertEquals(results.last(), opened)
        }
}
