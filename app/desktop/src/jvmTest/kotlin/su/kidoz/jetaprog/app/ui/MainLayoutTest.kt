package su.kidoz.jetaprog.app.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import su.kidoz.jetaprog.app.keymap.FileActions
import su.kidoz.jetaprog.app.keymap.IdeActions
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.keymap.ToolWindowActions
import su.kidoz.jetaprog.app.keymap.keyDown
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.state.BuildResult
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.build.gradle.state.OutputLine
import su.kidoz.jetaprog.build.gradle.state.OutputType
import su.kidoz.jetaprog.build.gradle.test.GradleTestRun
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * Tests the layout rules behind tool-window shortcuts and the editor taking the
 * main area back from the Git and Agent perspectives.
 */
class MainLayoutTest {
    @Test
    fun workspaceIgnoresTypingAndDirtyFlagsButTracksNavigationAndSelection() {
        val uri = DocumentUri.file("/workspace/a.kt")
        val tab = EditorTab(uri, "a.kt", isDirty = true)
        val editor = EditorState(tabs = listOf(tab), activeTabIndex = 0, activeDocumentUri = uri)
        val workspace = editor.workspaceEditor()
        val typed = editor.copy(content = "x", cursor = Cursor(TextPosition(0, 1)), documentVersion = 2)
        assertEquals(workspace, typed.workspaceEditor())
        assertEquals(uri, workspace.activeTabUri)
        assertNotEquals(
            workspace,
            typed.copy(cursor = Cursor(TextPosition(0, 1), anchor = TextPosition(0, 0))).workspaceEditor(),
        )
        assertEquals(workspace, typed.copy(tabs = listOf(tab.copy(isDirty = false))).workspaceEditor())
        assertNotEquals(workspace, typed.copy(cursor = Cursor(TextPosition(1, 0))).workspaceEditor())
        assertNotEquals(workspace, typed.copy(languageId = LanguageId.STARROCKS).workspaceEditor())
        assertNotEquals(workspace, typed.copy(caretSyncVersion = 1).workspaceEditor())
        assertNull(typed.copy(activeTabIndex = -1).workspaceEditor().activeTabUri)
    }

    @Test
    fun buildLogUpdatesLeaveWorkspaceControlsAloneButResultsAndAvailabilityPropagate() {
        val running = GradleState(project = GradleProject("/workspace"), isRunning = true)
        val state = running.workspaceBuild()
        val withLog = running.copy(output = listOf(OutputLine("Compiling", OutputType.STDOUT)))
        assertEquals(state, withLog.workspaceBuild())
        assertNotEquals(state, running.copy(project = null).workspaceBuild())
        assertNotEquals(state, running.copy(isRunning = false).workspaceBuild())
        assertNotEquals(state, running.copy(testRun = GradleTestRun(emptyList())).workspaceBuild())
        val result = BuildResult(true, 0, "build", 42, 0)
        assertEquals(result, running.copy(lastBuildResult = result).workspaceBuild().lastBuildResult)
    }

    @Test
    fun toolWindowActionsSelectTheirActivityBarItem() {
        val expected =
            mapOf(
                ToolWindowActions.PROJECT to ActivityBarItem.PROJECT,
                ToolWindowActions.FIND_IN_FILES to ActivityBarItem.SEARCH,
                ToolWindowActions.DEBUG to ActivityBarItem.DEBUG,
                ToolWindowActions.VCS to ActivityBarItem.VCS,
                ToolWindowActions.DATABASE to ActivityBarItem.DATABASE,
                ToolWindowActions.AGENT to ActivityBarItem.AGENT,
                ToolWindowActions.TERMINAL to ActivityBarItem.TERMINAL,
            )

        expected.forEach { (action, item) ->
            assertEquals(item, toolWindowItemFor(action), action)
        }
    }

    @Test
    fun fileAndRunActionsSelectNoToolWindow() {
        assertNull(toolWindowItemFor(FileActions.SAVE))
        assertNull(toolWindowItemFor(FileActions.OPEN_FILE))
        assertNull(toolWindowItemFor(RunActions.RUN))
        assertNull(toolWindowItemFor(RunActions.STOP))
        assertNull(toolWindowItemFor("navigation.gotoFile"))
    }

    @Test
    fun activatingTheSelectedToolWindowHidesIt() {
        assertNull(toggledActivityItem(current = ActivityBarItem.PROJECT, target = ActivityBarItem.PROJECT))
        assertEquals(ActivityBarItem.VCS, toggledActivityItem(current = null, target = ActivityBarItem.VCS))
        assertEquals(
            ActivityBarItem.DATABASE,
            toggledActivityItem(current = ActivityBarItem.PROJECT, target = ActivityBarItem.DATABASE),
        )
    }

    @Test
    fun projectShortcutSwitchesFromGitToTheProjectToolWindowOnEveryPlatform() {
        platforms().forEach { platform ->
            val action = platform.actions.onKeyEvent(platform.stripeChord(Key.One))
            val target = requireNotNull(toolWindowItemFor(requireNotNull(action) { platform.name }))

            assertEquals(ActivityBarItem.PROJECT, target, platform.name)
            assertEquals(
                ActivityBarItem.PROJECT,
                toggledActivityItem(current = ActivityBarItem.VCS, target = target),
                platform.name,
            )
        }
    }

    @Test
    fun cmdDigitSwitchesToTheGitToolWindowOnEveryPlatform() {
        // Cmd+digit is the chord on macOS and a second chord on Windows and Linux.
        platforms().forEach { platform ->
            val action = platform.actions.onKeyEvent(keyDown(Key.Six, isMetaPressed = true))
            val target = requireNotNull(toolWindowItemFor(requireNotNull(action) { platform.name }))

            assertEquals(ActivityBarItem.VCS, target, platform.name)
            assertEquals(ActivityBarItem.VCS, toggledActivityItem(current = null, target = target), platform.name)
        }
    }

    @Test
    fun terminalShortcutTargetsTheTerminalButtonOnEveryPlatform() {
        platforms().forEach { platform ->
            val action = platform.actions.onKeyEvent(keyDown(Key.F12, isAltPressed = true))

            assertEquals(ToolWindowActions.TERMINAL, action, platform.name)
            assertEquals(ActivityBarItem.TERMINAL, toolWindowItemFor(ToolWindowActions.TERMINAL), platform.name)
        }
    }

    @Test
    fun gitPerspectiveGivesWayToTheProjectToolWindow() {
        assertEquals(
            EditorReveal.SelectActivityItem(ActivityBarItem.PROJECT),
            editorRevealFor(selectedItem = ActivityBarItem.VCS, agentDocked = false),
        )
        assertEquals(
            EditorReveal.SelectActivityItem(ActivityBarItem.PROJECT),
            editorRevealFor(selectedItem = ActivityBarItem.VCS, agentDocked = true),
        )
    }

    @Test
    fun agentPerspectiveIsDockedBesideTheEditor() {
        assertEquals(
            EditorReveal.DockAgent,
            editorRevealFor(selectedItem = ActivityBarItem.AGENT, agentDocked = false),
        )
    }

    @Test
    fun dockedAgentKeepsItsPlaceBesideTheEditor() {
        assertNull(editorRevealFor(selectedItem = ActivityBarItem.AGENT, agentDocked = true))
    }

    @Test
    fun layoutsThatAlreadyShowTheEditorNeedNoChange() {
        assertNull(editorRevealFor(selectedItem = null, agentDocked = false))
        assertNull(editorRevealFor(selectedItem = ActivityBarItem.PROJECT, agentDocked = false))
        assertNull(editorRevealFor(selectedItem = ActivityBarItem.SEARCH, agentDocked = true))
        assertNull(editorRevealFor(selectedItem = ActivityBarItem.DATABASE, agentDocked = false))
        assertNull(editorRevealFor(selectedItem = ActivityBarItem.SETTINGS, agentDocked = false))
    }
}

/** A shortcut resolver over one platform's default keymap, with that platform's tool-window chord. */
private class PlatformKeys(
    val name: String,
    val actions: IdeActions,
    val stripeChord: (Key) -> KeyEvent,
)

/** Both platforms: Cmd+digit is the tool-window chord on macOS, Alt+digit on Windows and Linux. */
private fun platforms(): List<PlatformKeys> =
    listOf(
        PlatformKeys("macOS", IdeActions(KeymapManager(mac = true))) { key -> keyDown(key, isMetaPressed = true) },
        PlatformKeys(
            "Windows/Linux",
            IdeActions(KeymapManager(mac = false)),
        ) { key -> keyDown(key, isAltPressed = true) },
    )
