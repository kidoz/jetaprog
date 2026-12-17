package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.welcome.RecentProject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RecentProjectsUiTest {
    private val projects =
        listOf(
            RecentProject("jetaprog", "/work/jetaprog", 8, 4, pinned = true),
            RecentProject("atlas", "/work/client/atlas", 7, 2),
            RecentProject("atlas", "/work/sandbox/atlas", 6, 0),
            RecentProject("NaturalLanguage", "/work/languages/samples/DotProlog/samples/NaturalLanguage", 5, 1),
            RecentProject("archive", "/volumes/offline/archive", 4, 3, available = false),
        )

    private val events = mutableListOf<String>()
    private val actions =
        RecentProjectActions(
            refresh = {},
            newWindow = { events += "new $it" },
            reveal = { events += "reveal $it" },
            pin = { path, pin -> events += "pin $path $pin" },
            remove = { events += "remove $it" },
            manage = { events += "manage" },
        )

    private fun ComposeUiTest.showFile(
        dark: Boolean = true,
        rows: List<RecentProject> = projects,
    ) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                Box(Modifier.size(900.dp, 680.dp)) {
                    FileMenu({}, {}, {}, {}, {}, {}, {}, {}, rows, { events += it }, recentActions = actions)
                }
            }
        }
        onNodeWithText("File").performClick()
    }

    @Test
    fun keyboardReturnsOneLevelAndOpensTheExactPath() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                showFile(dark)
                val popup = onNode(isPopup())
                val parent = onNodeWithText("Recent Projects")
                popup.performKeyInput {
                    repeat(3) { pressKey(Key.DirectionDown) }
                    pressKey(Key.DirectionRight)
                }
                parent.assertIsSelected()
                onNodeWithContentDescription(projects.first().path).assertIsSelected().assertIsFocused()
                onNodeWithText("Unavailable").assertIsDisplayed()
                popup.saveUiArtifacts("recent-projects-$dark")
                popup.performKeyInput { pressKey(Key.DirectionLeft) }
                parent.assertIsFocused()
                onNodeWithText("jetaprog").assertDoesNotExist()
                parent.performKeyInput { pressKey(Key.Enter) }
                popup.performKeyInput { pressKey(Key.Escape) }
                parent.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
                popup.performKeyInput {
                    repeat(2) { pressKey(Key.DirectionDown) }
                    pressKey(Key.Enter)
                }
                popup.assertDoesNotExist()
                runOnIdle {
                    assertEquals(listOf("/work/sandbox/atlas"), events)
                    events.clear()
                }
            }
        }
    }

    @Test
    fun hoverOpensAndRightClickTargetsTheProjectUnderThePointer() =
        runComposeUiTest {
            showFile()
            onNodeWithText("Recent Projects").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(250)
            onNodeWithContentDescription(
                "/work/client/atlas",
            ).performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Open in New Window").performClick()
            runOnIdle { assertEquals(listOf("new /work/client/atlas"), events) }
        }

    @Test
    fun unavailableProjectOffersRemovalWithoutOpeningIt() =
        runComposeUiTest {
            showFile()
            onNodeWithText("Recent Projects").performClick()
            onNodeWithText("Unavailable").performClick()
            onNodeWithText("Open in New Window").assertIsNotEnabled()
            onNodeWithText("Remove from Recent Projects").performClick()
            runOnIdle { assertEquals(listOf("remove /volumes/offline/archive"), events) }
        }

    @Test
    fun footerRemainsVisibleWithLongHistory() =
        runComposeUiTest {
            showFile(rows = List(15) { RecentProject("repo-$it", "/work/repo-$it", it.toLong(), it % 7) })
            onNodeWithText("Recent Projects").performClick()
            val popup = onNode(isPopup())
            popup.performKeyInput {
                pressKey(Key.MoveEnd)
                pressKey(Key.DirectionUp)
            }
            onNodeWithText("repo-14").assertIsDisplayed().assertIsSelected()
            onNodeWithText("Manage Recent Projects…").assertIsDisplayed().performClick()
            runOnIdle { assertEquals(listOf("manage"), events) }
        }

    @Test
    fun managerSupportsPinAndRemoveWithoutOpeningProjects() =
        runComposeUiTest {
            val shown = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    if (shown.value) ManageRecentProjects(projects, actions) { shown.value = false }
                }
            }
            onRoot().saveUiArtifacts("manage-recent-projects")
            onNodeWithContentDescription("Unpin /work/jetaprog").performClick()
            onNodeWithContentDescription("Remove /work/sandbox/atlas").performClick()
            onNodeWithText("Done").performClick()
            onNodeWithText("Manage Recent Projects").assertDoesNotExist()
            runOnIdle { assertEquals(listOf("pin /work/jetaprog false", "remove /work/sandbox/atlas"), events) }
        }

    @Test
    fun homeReplacementOnlyMatchesWholeDirectories() {
        val home = File("/home/me").path
        assertEquals("~", recentParent("/home/me/repo", home))
        assertEquals(File("~/work").path, recentParent("/home/me/work/repo", home))
        assertEquals(File("/home/mentor").path, recentParent("/home/mentor/repo", home))
    }
}
