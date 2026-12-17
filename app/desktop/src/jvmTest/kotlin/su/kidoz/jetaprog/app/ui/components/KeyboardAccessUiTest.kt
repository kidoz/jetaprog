package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.FileActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.project.ProjectFileActions
import su.kidoz.jetaprog.app.ui.MenuStrip
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.editor.CodeEditor
import su.kidoz.jetaprog.app.ui.panels.ProjectPanel
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.welcome.RecentProject
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KeyboardAccessUiTest {
    @Test
    fun fileMenuNavigatesFromEitherEndAndActivatesOnce() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val actions = mutableListOf<String>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(560.dp, 420.dp)) {
                            FileMenu({}, {}, {}, { actions += "save" }, {}, {}, {}, {}, emptyList(), {})
                        }
                    }
                }
                val file = onNodeWithText("File")
                file.performSemanticsAction(SemanticsActions.RequestFocus)
                file.performKeyInput { pressKey(Key.Enter) }
                onNode(isPopup()).performKeyInput { repeat(4) { pressKey(Key.DirectionDown) } }
                onNode(isPopup()).saveUiArtifacts("keys-file-$dark")
                onNodeWithText("Save").assertIsFocused().assertIsSelected().performKeyInput { pressKey(Key.Enter) }
                runOnIdle { assertEquals(listOf("save"), actions) }
                file.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
                onNodeWithText("Close Project").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                file.assertIsFocused()
            }
        }
    }

    @Test
    fun fileMenuOpensANewWindowOrTheSelectedRecentPath() =
        runComposeUiTest {
            val actions = mutableListOf<String>()
            val recents =
                listOf(
                    RecentProject("atlas", "/work/atlas", 2, 0),
                    RecentProject("atlas", "/other/atlas", 1, 0),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(560.dp, 420.dp)) {
                        FileMenu(
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                            {},
                            onNewWindow = { actions += "new" },
                            recentProjects = recents,
                            onOpenRecent = { actions += it },
                        )
                    }
                }
            }
            onNodeWithText("File").performClick()
            onNodeWithText("New Window").performClick()
            onNodeWithText("File").performClick()
            onNodeWithText("Recent Projects").performClick()
            onNodeWithText("/work/atlas", substring = true).assertIsSelected()
            onNode(isPopup()).saveUiArtifacts("file-recent-projects")
            onNodeWithText("/other/atlas", substring = true).performClick()
            runOnIdle { assertEquals(listOf("new", "/other/atlas"), actions) }
        }

    @Test
    fun dropdownCursorStartsAtTheSavedValueAndEscapePreservesIt() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val language = mutableStateOf("Kotlin")
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(520.dp, 420.dp)) {
                            Column(Modifier.width(300.dp)) {
                                IntelliJDropdown(
                                    language.value,
                                    listOf("Java", "Kotlin", "Rust", "Go"),
                                    { language.value = it },
                                    label = "Language",
                                )
                                IntelliJButton("Next", {})
                            }
                        }
                    }
                }
                val trigger = onNodeWithText("Kotlin")
                trigger.performSemanticsAction(SemanticsActions.RequestFocus)
                trigger.performKeyInput { pressKey(Key.Enter) }
                onNode(isPopup()).performKeyInput { pressKey(Key.DirectionDown) }
                onNode(isPopup()).saveUiArtifacts("keys-dropdown-$dark")
                onNodeWithText("Rust").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                trigger.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
                onNode(isPopup()).performKeyInput { pressKey(Key.MoveEnd) }
                onNodeWithText("Go").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                onNodeWithContentDescription("Language, Go, collapsed").assertIsFocused()
                runOnIdle { assertEquals("Go", language.value) }
            }
        }
    }

    @Test
    fun tabWrapsInBothDirectionsInsideTheDialogAndEscapeRestoresFocus() =
        runComposeUiTest {
            val open = mutableStateOf(false)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(550.dp, 310.dp)) {
                        IntelliJButton("Edit", { open.value = true })
                        DialogOverlay(open.value, { open.value = false }) {
                            DialogContainer(Modifier.width(350.dp)) {
                                Row {
                                    IntelliJButton("Cancel", { open.value = false })
                                    IntelliJButton("Apply", {})
                                }
                            }
                        }
                    }
                }
            }
            val edit = onNodeWithText("Edit")
            edit.performSemanticsAction(SemanticsActions.RequestFocus)
            edit.performClick()
            val apply = onNodeWithText("Apply")
            apply.performSemanticsAction(SemanticsActions.RequestFocus)
            apply.performKeyInput { pressKey(Key.Tab) }
            onRoot().saveUiArtifacts("keys-modal")
            onNodeWithText("Cancel").assertIsFocused().performKeyInput {
                keyDown(Key.ShiftLeft)
                pressKey(Key.Tab)
                keyUp(Key.ShiftLeft)
            }
            apply.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            edit.assertIsFocused()
        }

    @Test
    fun menuSkipsDisabledCommandsAndScrollsToTheLastEnabledRow() =
        runComposeUiTest {
            val actions = mutableListOf<Int>()
            val entries =
                (1..30).map { number ->
                    MenuEntry("Action $number", enabled = number != 2 && number != 30) { actions += number }
                }
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(540.dp, 450.dp)) { MenuBarItem("View", entries) }
                }
            }
            val view = onNodeWithText("View")
            view.performSemanticsAction(SemanticsActions.RequestFocus)
            view.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Action 2").assertIsNotEnabled()
            onNodeWithText("Action 1").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Action 3").assertIsFocused().performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Action 29").assertIsFocused().assertIsDisplayed()
            onNode(isPopup()).performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Action 1").assertIsFocused().assertIsDisplayed()
            onNode(isPopup()).performKeyInput { pressKey(Key.DirectionUp) }
            onNodeWithText("Action 29").assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            runOnIdle { assertEquals(listOf(29), actions) }
        }

    @Test
    fun projectFolderActionsReturnToTheRowWithoutExpandingIt() =
        runComposeUiTest {
            val root = createTempDirectory("keys").toFile()
            try {
                root.resolve("atlas").mkdir()
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        Box(Modifier.size(460.dp, 300.dp)) {
                            ProjectPanel(root.path, {}, fileActions = ProjectFileActions(JvmFileSystem()))
                        }
                    }
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("atlas").fetchSemanticsNodes().isNotEmpty() }
                val row = onNodeWithText("atlas")
                row.performSemanticsAction(SemanticsActions.RequestFocus)
                row.performKeyInput {
                    keyDown(Key.ShiftLeft)
                    pressKey(Key.Enter)
                    keyUp(Key.ShiftLeft)
                }
                onNode(isPopup()).performKeyInput { pressKey(Key.MoveHome) }
                onNodeWithText("New File…").assertIsFocused()
                onNode(isPopup()).saveUiArtifacts("keys-tree")
                onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
                row.assertIsFocused()
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun stripeShowsTheAssignedShortcutWithoutMovingFocus() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(510.dp, 480.dp).background(LocalIntelliJColors.current.background)) {
                        ActivityBar(ActivityBarItem.PROJECT, {}, shortcuts = mapOf(ActivityBarItem.SEARCH to "F8"))
                    }
                }
            }
            val search = onNodeWithContentDescription("Search")
            search.performSemanticsAction(SemanticsActions.RequestFocus)
            mainClock.advanceTimeBy(300)
            onNodeWithText("Search  F8").assertIsDisplayed()
            search.assertIsFocused()
            onNode(isPopup()).saveUiArtifacts("keys-hint")
            search.performKeyInput { pressKey(Key.Tab) }
            onNodeWithContentDescription("Build").assertIsFocused()
        }

    @Test
    fun f10ReachesMenusAndEscapeReturnsToThePreviouslyFocusedControl() =
        runComposeUiTest {
            val keymap = KeymapManager()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    val focus = remember { MenuFocus(keymap) }
                    Column(focus.workspaceModifier.size(540.dp, 380.dp)) {
                        MenuStrip(LocalIntelliJColors.current.toolWindowHeader, focus.stripModifier) {
                            FileMenu({}, {}, {}, {}, {}, {}, {}, {}, emptyList(), {}, modifier = focus.fileModifier)
                            MenuBarItem("Edit", listOf(MenuEntry("Copy")))
                        }
                        IntelliJButton("Run", {})
                        IntelliJTextField("atlas", {}, label = "Search")
                    }
                }
            }
            val origin = onNodeWithContentDescription("Search")
            origin.performSemanticsAction(SemanticsActions.RequestFocus)
            origin.performKeyInput { pressKey(Key.F10) }
            onNodeWithText("File").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            val edit = onNodeWithText("Edit")
            edit.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Copy").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            edit.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            origin.assertIsFocused()
            runOnIdle { keymap.setShortcut(FileActions.SAVE, KeyboardShortcut(Key.F10)) }
            origin.performKeyInput { pressKey(Key.F10) }
            origin.assertIsFocused()
        }

    @Test
    fun menuRestoresFocusInsideScrollableCodeEditor() =
        runComposeUiTest {
            val request = mutableStateOf(1)
            val state =
                EditorState(
                    content = "package atlas\n\ndata class Session(val project: String)\n",
                    languageId = LanguageId.KOTLIN,
                    activeDocumentUri = DocumentUri.file("/atlas/Session.kt"),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    val focus = remember { MenuFocus(KeymapManager()) { request.value++ } }
                    Column(focus.workspaceModifier.size(620.dp, 340.dp)) {
                        MenuStrip(LocalIntelliJColors.current.toolWindowHeader, focus.stripModifier) {
                            FileMenu({}, {}, {}, {}, {}, {}, {}, {}, emptyList(), {}, modifier = focus.fileModifier)
                            MenuBarItem("Edit", listOf(MenuEntry("Undo"), MenuEntry("Redo"), null, MenuEntry("Find")))
                        }
                        CodeEditor(
                            state,
                            onContentChange = {},
                            modifier = focus.editorModifier,
                            focusRequest = request.value,
                            onFocusRequestHandled = { request.value = 0 },
                        )
                    }
                }
            }
            val editor = onNode(hasSetTextAction())
            editor.assertIsFocused().performKeyInput { pressKey(Key.F10) }
            onNodeWithText("File").assertIsFocused()
            onRoot().saveUiArtifacts("keys-menu-focus")
            onNodeWithText("File").performKeyInput { pressKey(Key.DirectionRight) }
            onNodeWithText("Edit").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            onNode(isPopup()).performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText("Find").assertIsFocused()
            onNode(isPopup()).saveUiArtifacts("keys-edit-focus")
            onNode(isPopup()).performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Edit").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            editor.assertIsFocused()
        }
}
