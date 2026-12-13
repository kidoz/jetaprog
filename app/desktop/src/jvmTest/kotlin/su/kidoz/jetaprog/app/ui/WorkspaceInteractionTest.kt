package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.CommandActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.ToolWindowActions
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.app.ui.components.IntelliJEditorTabs
import su.kidoz.jetaprog.app.ui.editor.CodeEditor
import su.kidoz.jetaprog.app.ui.editor.EmptyEditorPlaceholder
import su.kidoz.jetaprog.app.ui.navigation.RecentFilesPopup
import su.kidoz.jetaprog.app.ui.navigation.SearchMode
import su.kidoz.jetaprog.app.ui.navigation.SearchPopup
import su.kidoz.jetaprog.app.ui.panels.BottomPanel
import su.kidoz.jetaprog.app.ui.panels.BottomTab
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.navigation.NavigationHistoryEntry
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.project.state.PanelLayout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Checks resizing, document selection and keyboard navigation across the workspace. */
@OptIn(ExperimentalTestApi::class)
class WorkspaceInteractionTest {
    @Test
    fun explicitlyHiddenSidebarStaysClosedWhileAFreshProjectShowsTheTree() {
        val layout = PanelLayout()
        assertEquals(ActivityBarItem.PROJECT, layout.restoredSidebar())
        assertNull(layout.withSidebar(null).restoredSidebar())
        assertEquals(ActivityBarItem.DATABASE, layout.withSidebar(ActivityBarItem.DATABASE).restoredSidebar())
        assertEquals(ActivityBarItem.PROJECT, layout.copy(sidebarItem = "SETTINGS").restoredSidebar())
    }

    @Test
    fun bottomPanelRestoresUserHeightAcrossReopenAndResetsWithEnter() =
        runComposeUiTest {
            val open = mutableStateOf(true)
            var saved: Int? = 160
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(720.dp, 600.dp)) {
                        if (open.value) {
                            BottomPanel(
                                modifier = Modifier.testTag("panel"),
                                selectedTab = BottomTab.BUILD,
                                problemsCount = 0,
                                onSelectTab = {},
                                onClose = {},
                                initialHeight = saved,
                                onHeightChange = { saved = it },
                            ) {}
                        }
                    }
                }
            }
            val handle = onNodeWithContentDescription("Resize bottom panel")
            val original = onNodeWithTag("panel").getBoundsInRoot().let { it.bottom - it.top }
            handle.performSemanticsAction(SemanticsActions.RequestFocus)
            handle.performKeyInput { pressKey(Key.DirectionUp) }
            runOnIdle { assertEquals(176, saved) }
            runOnIdle { open.value = false }
            handle.assertDoesNotExist()
            runOnIdle { open.value = true }
            assertEquals(176.dp, onNodeWithTag("panel").getBoundsInRoot().let { it.bottom - it.top })
            handle.performSemanticsAction(SemanticsActions.RequestFocus)
            handle.performKeyInput { pressKey(Key.DirectionDown) }
            runOnIdle { assertEquals(160, saved) }
            assertEquals(original, onNodeWithTag("panel").getBoundsInRoot().let { it.bottom - it.top })
            handle.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertNull(saved) }
        }

    @Test
    fun shrinkingTheWindowNeverOverwritesThePreferredPanelHeight() =
        runComposeUiTest {
            var saved = 300
            val height = mutableStateOf(720.dp)
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(640.dp, height.value)) {
                        BottomPanel(
                            BottomTab.TERMINAL,
                            problemsCount = 0,
                            onSelectTab = {},
                            onClose = {},
                            modifier = Modifier.testTag("panel"),
                            initialHeight = saved,
                            onHeightChange = { saved = requireNotNull(it) },
                        ) {}
                    }
                }
            }
            val panel = onNodeWithTag("panel")
            val handle = onNodeWithContentDescription("Resize bottom panel")
            val original = panel.getBoundsInRoot().let { it.bottom - it.top }
            runOnIdle { height.value = 260.dp }
            val clamped = panel.getBoundsInRoot().let { it.bottom - it.top }
            assertTrue(clamped < original)
            handle.performSemanticsAction(SemanticsActions.RequestFocus)
            handle.performKeyInput { pressKey(Key.DirectionUp) }
            runOnIdle {
                assertEquals(300, saved)
                height.value = 720.dp
            }
            assertEquals(original, panel.getBoundsInRoot().let { it.bottom - it.top })
        }

    @Test
    fun focusedTabsMoveSelectionAndFocusTogetherBeyondTheViewport() =
        runComposeUiTest {
            val tabs = (1..12).map { EditorTab(uri = DocumentUri.file("/src/$it.kt"), name = "$it.kt") }
            val selected = mutableStateOf(0)
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(320.dp, 60.dp)) {
                        IntelliJEditorTabs(tabs, selected.value, { selected.value = it }, {})
                    }
                }
            }
            onNodeWithText("1.kt").performSemanticsAction(SemanticsActions.RequestFocus)
            onNodeWithText("1.kt").performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("12.kt")
                .assertIsSelected()
                .assertIsFocused()
                .assertIsDisplayed()
                .performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("11.kt")
                .assertIsSelected()
                .assertIsFocused()
                .assertIsDisplayed()
                .performKeyInput { pressKey(Key.MoveHome) }
            onNodeWithText("1.kt").assertIsSelected().assertIsFocused().assertIsDisplayed()
        }

    @Test
    fun wheelOverLineNumbersMovesTheDocument() =
        runComposeUiTest {
            val state = EditorState(content = (1..100).joinToString("\n") { "line $it" })
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(600.dp, 300.dp)) {
                        CodeEditor(state, {})
                    }
                }
            }
            onRoot().performMouseInput { moveTo(Offset(38f, 150f)) }
            waitForIdle()
            onRoot().performMouseInput { scroll(120f) }
            waitForIdle()
            val field = onNode(hasSetTextAction()).fetchSemanticsNode()
            assertTrue(field.config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f)
        }

    @Test
    fun emptyEditorShowsRemappedShortcutAndDispatchesTheChosenAction() =
        runComposeUiTest {
            val actions = mutableListOf<String>()
            val override = mapOf(NavigationActions.GOTO_FILE to KeyboardShortcut(Key.F8))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(320.dp, 240.dp)) {
                        EmptyEditorPlaceholder(shortcuts = override, onAction = actions::add)
                    }
                }
            }
            onNodeWithText("F8").assertIsDisplayed()
            for (label in listOf("Go to File", "Recent Files", "Find in Files", "Command Palette")) {
                onNodeWithText(label).assertIsDisplayed().performClick()
            }
            runOnIdle {
                assertEquals(
                    listOf(
                        NavigationActions.GOTO_FILE,
                        NavigationActions.RECENT_FILES,
                        ToolWindowActions.FIND_IN_FILES,
                        CommandActions.COMMAND_PALETTE,
                    ),
                    actions,
                )
            }
        }

    @Test
    fun recentFilesCanBeDisambiguatedByParentDirectory() =
        runComposeUiTest {
            val entries =
                listOf("src", "test").map {
                    NavigationHistoryEntry("C:\\atlas\\$it\\Session.kt", TextPosition(0, 0), 0L)
                }
            var chosen: NavigationHistoryEntry? = null
            setContent {
                JetaProgTheme {
                    RecentFilesPopup(true, entries, { chosen = it }, {}, projectPath = "C:/atlas")
                }
            }
            onNode(hasSetTextAction()).assertIsFocused().performTextInput("test/session")
            onNodeWithText("src").assertDoesNotExist()
            onNodeWithText("test").assertIsDisplayed()
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(entries.last(), chosen) }
        }

    @Test
    fun searchCanSwitchModesAndOpenCommands() =
        runComposeUiTest {
            val mode = mutableStateOf(SearchMode.ALL)
            var commands = 0
            setContent {
                JetaProgTheme {
                    SearchPopup(
                        isVisible = true,
                        mode = mode.value,
                        query = "",
                        results = emptyList(),
                        onQueryChange = {},
                        onResultSelect = {},
                        onDismiss = {},
                        onModeChange = { mode.value = it },
                        showTabs = true,
                        onOpenCommands = { commands++ },
                    )
                }
            }
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("Classes").assertIsSelected()
            onNodeWithText("Commands").performClick()
            runOnIdle { assertEquals(1, commands) }
        }

    @Test
    fun selectedBottomTabFollowsTheVisibleAreaOnResize() =
        runComposeUiTest {
            val width = mutableStateOf(800.dp)
            val current = mutableStateOf(BottomTab.DATABASE)
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(width.value, 480.dp)) {
                        BottomPanel(current.value, 0, onSelectTab = {}, onClose = {}) {}
                    }
                }
            }
            runOnIdle { width.value = 320.dp }
            onNodeWithText("Query Results").assertIsSelected().assertIsDisplayed()
            runOnIdle { current.value = BottomTab.TERMINAL }
            onNodeWithText("Terminal").assertIsSelected().assertIsDisplayed()
        }

    @Test
    fun movingWithinVisibleResultsKeepsTheListStationary() =
        runComposeUiTest {
            val entries =
                (1..40).map {
                    NavigationHistoryEntry("/atlas/$it.kt", TextPosition(0, 0), 0L)
                }
            setContent {
                JetaProgTheme {
                    RecentFilesPopup(true, entries, {}, {}, projectPath = "/atlas")
                }
            }
            val first = onNodeWithText("1.kt")
            val top = first.getBoundsInRoot().top
            val input = onNode(hasSetTextAction())
            input.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("2.kt").assertIsSelected()
            assertEquals(top, first.getBoundsInRoot().top)
            input.performKeyInput { repeat(24) { pressKey(Key.DirectionDown) } }
            onNodeWithText("26.kt").assertIsSelected().assertIsDisplayed()
        }
}
