package su.kidoz.jetaprog.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorTab
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The editor tabs' context menu: Close, Close Others, Close All and Copy Path, each
 * reporting the tab it was opened on, on the IDE's shared menu.
 */
@OptIn(ExperimentalTestApi::class)
class IntelliJTabsContextMenuUiTest {
    private val tabs =
        listOf(
            EditorTab(uri = DocumentUri.file("/project/A.kt"), name = "A.kt"),
            EditorTab(uri = DocumentUri.file("/project/B.kt"), name = "B.kt"),
            EditorTab(uri = DocumentUri.untitled(1), name = "Untitled"),
        )

    /** What the shell would do with each action. */
    private class Host {
        val clicks = mutableListOf<Int>()
        val closes = mutableListOf<Int>()
        val closeOthers = mutableListOf<Int>()
        var closeAll = 0
        val copiedPaths = mutableListOf<String>()
    }

    /** Opens the menu on the tab named [tabName], away from its close button. */
    private fun ComposeUiTest.rightClick(
        tabName: String,
        x: Float = 20f,
    ) {
        onNodeWithText(tabName).performMouseInput { click(Offset(x, center.y), button = MouseButton.Secondary) }
        waitForIdle()
    }

    @Composable
    private fun TabStrip(host: Host) {
        JetaProgTheme(darkTheme = true) {
            IntelliJEditorTabs(
                tabs = tabs,
                activeTabIndex = 0,
                onTabClick = host.clicks::add,
                onTabClose = host.closes::add,
                onTabCloseOthers = host.closeOthers::add,
                onTabCloseAll = { host.closeAll++ },
                onTabCopyPath = host.copiedPaths::add,
            )
        }
    }

    @Test
    fun rightClickListsCloseCloseOthersCloseAllAndCopyPath() =
        runComposeUiTest {
            setContent { TabStrip(Host()) }

            rightClick(tabName = "B.kt")

            onNodeWithText("Close").assertIsEnabled()
            onNodeWithText("Close Others").assertIsEnabled()
            onNodeWithText("Close All").assertIsEnabled()
            onNodeWithText("Copy Path").assertIsEnabled()
        }

    @Test
    fun closeOthersCloseAllAndCloseReportTheirTab() =
        runComposeUiTest {
            val host = Host()
            setContent { TabStrip(host) }

            rightClick(tabName = "B.kt")
            onNodeWithText("Close Others").performClick()
            waitForIdle()
            assertEquals(listOf(1), host.closeOthers, "the others of the tab the menu was opened on")

            rightClick(tabName = "A.kt")
            onNodeWithText("Close All").performClick()
            waitForIdle()
            assertEquals(1, host.closeAll)

            rightClick(tabName = "Untitled")
            onNodeWithText("Close").performClick()
            waitForIdle()
            assertEquals(listOf(2), host.closes)
        }

    @Test
    fun copyPathReportsTheFilesAbsolutePathAndIsDisabledForAnUnsavedDocument() =
        runComposeUiTest {
            val host = Host()
            setContent { TabStrip(host) }

            rightClick(tabName = "B.kt")
            onNodeWithText("Copy Path").performClick()
            waitForIdle()
            assertEquals(listOf("/project/B.kt"), host.copiedPaths)

            rightClick(tabName = "Untitled")
            onNodeWithText("Copy Path").assertIsNotEnabled()
        }

    @Test
    fun arrowsStayInTheTabStripUntilEnterActivatesTheFile() =
        runComposeUiTest {
            val navigated = mutableListOf<Int>()
            val activated = mutableListOf<Int>()
            setContent {
                JetaProgTheme {
                    IntelliJEditorTabs(
                        tabs = tabs,
                        activeTabIndex = 0,
                        onTabClick = activated::add,
                        onTabClose = {},
                        onTabNavigate = navigated::add,
                    )
                }
            }
            val first = onNodeWithText("A.kt")
            first.performSemanticsAction(SemanticsActions.RequestFocus)
            first.performKeyInput { pressKey(Key.DirectionRight) }
            val second = onNodeWithText("B.kt")
            second.assertIsFocused()
            assertEquals(listOf(1), navigated)
            assertEquals(emptyList(), activated)
            second.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(listOf(1), activated) }
        }

    @Test
    fun aPlainClickStillSwitchesTabs() =
        runComposeUiTest {
            val host = Host()
            setContent { TabStrip(host) }

            onNodeWithText("B.kt").performClick()
            waitForIdle()

            assertEquals(listOf(1), host.clicks)
            onAllNodesWithText("Close Others").assertCountEquals(0)
        }

    @Test
    fun keyboardMenuTargetsTheFocusedTabAndSkipsUnavailableCopy() =
        runComposeUiTest {
            val host = Host()
            setContent { TabStrip(host) }
            val tab = onNodeWithText("B.kt")
            tab.performSemanticsAction(SemanticsActions.RequestFocus)
            tab.performKeyInput { pressKey(Key.Menu) }
            onNode(isPopup()).performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Copy Path").assertIsFocused()
            onNode(isPopup()).saveUiArtifacts("keys-tab")
            onNode(isPopup()).performKeyInput { pressKey(Key.Enter) }
            tab.assertIsFocused()
            runOnIdle {
                assertEquals(listOf("/project/B.kt"), host.copiedPaths)
                assertEquals(emptyList(), host.clicks)
            }
            val untitled = onNodeWithText("Untitled")
            untitled.performSemanticsAction(SemanticsActions.RequestFocus)
            untitled.performKeyInput {
                keyDown(Key.ShiftLeft)
                pressKey(Key.Enter)
                keyUp(Key.ShiftLeft)
            }
            onNode(isPopup()).performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Close All").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            untitled.assertIsFocused()
            runOnIdle { assertEquals(0, host.closeAll) }
        }
}
