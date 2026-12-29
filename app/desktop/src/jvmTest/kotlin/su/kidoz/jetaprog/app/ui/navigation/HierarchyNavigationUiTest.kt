package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.components.BreadcrumbSegment
import su.kidoz.jetaprog.app.ui.components.BreadcrumbType
import su.kidoz.jetaprog.app.ui.components.Breadcrumbs
import su.kidoz.jetaprog.app.ui.panels.ProjectPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class HierarchyNavigationUiTest {
    private val reader =
        NavigationTarget("Reader", "Reader", NavigationSymbolKind.CLASS, "/w/Reader.kt", TextPosition(3, 0))

    @Test
    fun impactFiltersAndOutgoingSitesOpenTheCaller() =
        runComposeUiTest {
            val parent = reader.copy(name = "refresh", languageId = "kotlin")
            val child = reader.copy(name = "load", filePath = "/w/Data.java", languageId = "java")
            val sites = listOf(3, 10).map { TextRange(TextPosition(9, it), TextPosition(9, it + 4)) }
            val edge = HierarchyEdge(parent, HierarchyNode(child, callSites = sites), 1, false)
            val other = HierarchyEdge(child, HierarchyNode(parent), 2, true)
            val page = HierarchyPage(HierarchyMode.CALLEES, HierarchyNode(parent), impact = listOf(edge, other))
            val events = mutableListOf<NavigationIntent>()
            setContent {
                JetaProgTheme {
                    HierarchyPopup(page, Modifier.testTag("graph"), projectPath = "/w", onIntent = events::add)
                }
            }
            val popup = onNodeWithTag("graph")
            onNodeWithText("refresh → load").assertIsDisplayed()
            popup.saveUiArtifacts("navigation-impact")
            onNodeWithText("Languages").performClick()
            onNodeWithText("1 of 2 edges").assertIsDisplayed()
            onNodeWithText("Sites (2)").performClick()
            onNodeWithText("Line 10, column 11").performClick()
            val intent = events.last() as NavigationIntent.OpenHierarchyTarget
            assertEquals(parent.filePath, intent.target.filePath)
            assertEquals(sites.last().start, intent.target.position)
        }

    @Test
    fun typeHierarchySelectExploreOpenAndDismiss() =
        runComposeUiTest {
            val parent = HierarchyNode(reader.copy(name = "Source"), isSupertype = true)
            val child = HierarchyNode(reader.copy(name = "FileReader", position = TextPosition(21, 0)))
            val page = HierarchyPage(HierarchyMode.TYPES, HierarchyNode(reader, listOf(parent, child)))
            val events = mutableListOf<NavigationIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    HierarchyPopup(page, Modifier.testTag("types"), projectPath = "/w", onIntent = events::add)
                }
            }
            val popup = onNodeWithTag("types")
            onNodeWithText("Supertype").assertIsDisplayed()
            onNodeWithText("Subtype").assertIsDisplayed()
            onNodeWithText("Reader.kt:22").assertIsDisplayed()
            popup.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("FileReader").assertIsSelected()
            popup.saveUiArtifacts("navigation-types")
            popup.performKeyInput { pressKey(Key.DirectionRight) }
            assertEquals(NavigationIntent.ExploreHierarchy(child.target), events.last())
            popup.performKeyInput { pressKey(Key.Enter) }
            assertEquals(NavigationIntent.OpenHierarchyTarget(child.target), events.last())
            popup.performKeyInput { pressKey(Key.Escape) }
            assertEquals(NavigationIntent.HideHierarchy, events.last())
        }

    @Test
    fun choosePreparedRootByKeyboardOrClick() =
        runComposeUiTest {
            val alternative = reader.copy(name = "Writer", position = TextPosition(10, 0))
            val choices = listOf(HierarchyNode(reader), HierarchyNode(alternative))
            val page = HierarchyPage(HierarchyMode.TYPES, HierarchyNode(reader, choices, chooseRoot = true))
            val events = mutableListOf<NavigationIntent>()
            setContent {
                JetaProgTheme {
                    HierarchyPopup(page, Modifier.testTag("choices"), projectPath = "/w", onIntent = events::add)
                }
            }
            onNodeWithText("Choose a symbol").assertIsDisplayed()
            val popup = onNodeWithTag("choices")
            popup.saveUiArtifacts("navigation-roots")
            popup.performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.Enter)
            }
            assertEquals(NavigationIntent.ExploreHierarchy(alternative), events.last())
            onNodeWithText("Reader").performClick()
            assertEquals(NavigationIntent.ExploreHierarchy(reader), events.last())
        }

    @Test
    fun syntaxCallHierarchyShowsEvidenceAndRepeatedSites() =
        runComposeUiTest {
            val sites = listOf(4, 12).map { TextRange(TextPosition(5, it), TextPosition(5, it + 4)) }
            val caller = HierarchyNode(reader.copy(name = "refresh"), callSites = sites)
            val root = HierarchyNode(reader.copy(name = "read"), listOf(caller), approximate = true)
            val page = HierarchyPage(HierarchyMode.CALLERS, root)
            setContent {
                JetaProgTheme {
                    HierarchyPopup(page, Modifier.testTag("sites"), projectPath = "/w", onIntent = {})
                }
            }
            onNodeWithText("Call Hierarchy · read (syntax matches)").assertIsDisplayed()
            onNodeWithText("refresh · 2 calls").assertIsDisplayed()
            onNodeWithTag("sites").saveUiArtifacts("navigation-sites")
        }

    @Test
    fun emptyCallHierarchyOffersDirectionAndBack() =
        runComposeUiTest {
            val page =
                HierarchyPage(
                    HierarchyMode.CALLERS,
                    HierarchyNode(reader.copy(name = "read")),
                    HierarchyPage(HierarchyMode.CALLERS),
                )
            val events = mutableListOf<NavigationIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    HierarchyPopup(page, Modifier.testTag("calls"), onIntent = events::add)
                }
            }
            onNodeWithText("No callers found").assertIsDisplayed()
            onNodeWithTag("calls").saveUiArtifacts("navigation-calls")
            onNodeWithText("Show callees").performClick()
            assertEquals(NavigationIntent.ToggleCallDirection, events.last())
            onNodeWithTag("calls").performKeyInput { pressKey(Key.DirectionLeft) }
            assertEquals(NavigationIntent.HierarchyBack, events.last())
        }

    @Test
    fun navigationBarFocusMovesBetweenSegmentsAndEscapes() =
        runComposeUiTest {
            val dir = BreadcrumbSegment("src", "/w/src")
            val file = BreadcrumbSegment("Reader.kt", reader.filePath, BreadcrumbType.FILE)
            var opened: BreadcrumbSegment? = null
            var escaped = false
            setContent {
                JetaProgTheme {
                    Breadcrumbs(listOf(dir, file), { opened = it }, focusRequest = 1, onEscape = { escaped = true })
                }
            }
            onNodeWithText(file.name).assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText(dir.name).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            assertEquals(dir, opened)
            onNodeWithText(dir.name).performKeyInput { pressKey(Key.Escape) }
            assertTrue(escaped)
        }

    @Test
    fun selectInProjectExpandsAndFocusesNestedFileWithoutOpeningIt() =
        runComposeUiTest {
            val root = createTempDirectory("select-in").toFile()
            try {
                val file = root.resolve("src/main/Reader.kt")
                file.parentFile.mkdirs()
                file.createNewFile()
                val opened = mutableListOf<String>()
                setContent {
                    JetaProgTheme {
                        ProjectPanel(root.path, opened::add, activePath = file.path, revealRequest = 1)
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(file.name).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(file.name).assertIsSelected().assertIsFocused()
                assertTrue(opened.isEmpty())
            } finally {
                root.deleteRecursively()
            }
        }
}
