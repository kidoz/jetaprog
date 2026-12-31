package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import su.kidoz.jetaprog.app.project.ProjectFileActions
import su.kidoz.jetaprog.app.ui.components.IntelliJEditorTabs
import su.kidoz.jetaprog.app.ui.dialogs.projectfile.DeleteTarget
import su.kidoz.jetaprog.app.ui.dialogs.projectfile.ProjectFileDeleteDialog
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.IntelliJLightColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.vcs.GitChangeType
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ProjectTreeUiTest {
    private fun ComposeUiTest.awaitRow(name: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.showWritableTree(root: File) {
        val actions = ProjectFileActions(JvmFileSystem())
        setContent {
            JetaProgTheme {
                ProjectPanel(root.path, {}, Modifier.size(320.dp, 320.dp), fileActions = actions)
            }
        }
    }

    private fun ComposeUiTest.startRename(name: String) {
        awaitRow(name)
        onNodeWithText(name).performMouseInput { click(button = MouseButton.Secondary) }
        onNodeWithText("Rename").performClick()
        onNode(hasSetTextAction()).assertIsDisplayed().assertIsFocused()
    }

    private fun SemanticsNodeInteraction.nameColor(): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        return layout.layoutInput.style.color
    }

    @Test
    fun projectTreeAndTabsShareGitColorsInBothThemes() {
        val temp = createTempDirectory("tree").toFile()
        try {
            val root = temp.resolve("Project").apply { mkdir() }
            val rules = root.resolve(".gitignore")
            val statuses =
                mapOf(
                    "New.md" to GitChangeType.UNTRACKED,
                    "Added.md" to GitChangeType.ADDED,
                    "Edited.md" to GitChangeType.MODIFIED,
                )
            val tabs =
                (statuses.keys + "Local.md").map { name ->
                    val file = root.resolve(name).apply { createNewFile() }
                    EditorTab(DocumentUri.file(file.path), name)
                }
            for (dark in listOf(true, false)) {
                runComposeUiTest {
                    rules.writeText("Local.md\n")
                    val version = mutableIntStateOf(0)
                    setContent {
                        JetaProgTheme(darkTheme = dark) {
                            Column(Modifier.size(620.dp, 260.dp).testTag("files")) {
                                IntelliJEditorTabs(
                                    tabs,
                                    0,
                                    {},
                                    {},
                                    gitStatuses = statuses,
                                    projectRoot = root.path,
                                    gitignoreVersion = version.intValue,
                                )
                                ProjectPanel(root.path, {}, gitStatuses = statuses, gitignoreVersion = version.intValue)
                            }
                        }
                    }
                    val ignored = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Ignored")
                    waitUntil(timeoutMillis = 5_000) { onAllNodes(ignored).fetchSemanticsNodes().size == 2 }
                    val colors = if (dark) IntelliJColors else IntelliJLightColors
                    onNodeWithTag("files").saveUiArtifacts("tree-git-status-$dark")
                    val expected =
                        mapOf(
                            "New.md" to colors.vcsUntracked,
                            "Added.md" to colors.success,
                            "Edited.md" to colors.info,
                            "Local.md" to colors.treeForegroundIgnored,
                        )
                    val starts = mutableSetOf<Float>()
                    for ((name, color) in expected) {
                        val labels = onAllNodesWithText(name, useUnmergedTree = true)
                        assertEquals(color, labels[0].nameColor(), "Tab $name")
                        assertEquals(color, labels[1].nameColor(), "Tree $name")
                        starts.add(labels[1].fetchSemanticsNode().boundsInRoot.left)
                    }
                    assertEquals(1, starts.size, "Tree filenames should align without status prefixes")
                    onAllNodesWithText("New.md")[1].performClick()
                    assertEquals(
                        colors.textPrimary,
                        onAllNodesWithText("New.md", useUnmergedTree = true)[1].nameColor(),
                    )
                    rules.writeText("")
                    version.intValue++
                    waitUntil(timeoutMillis = 5_000) { onAllNodes(ignored).fetchSemanticsNodes().isEmpty() }
                    val local = onAllNodesWithText("Local.md", useUnmergedTree = true)
                    assertEquals(colors.textPrimary, local[0].nameColor())
                    assertEquals(colors.treeForeground, local[1].nameColor())
                }
            }
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun windowModalKeepsFocusOnTheSafeChoiceAndMovesOnlyTheConfirmedFolder() =
        runDesktopComposeUiTest(1000, 520) {
            val root = createTempDirectory("tree").toFile()
            val bin = createTempDirectory("test-trash").toFile()
            try {
                val name = "ai-agents-standards-v3.25.1-update"
                val folder = root.resolve(name).apply { mkdir() }
                folder.resolve("note").writeText("recoverable")
                val keep = root.resolve("ai-agents-standards-v3.26.0-update").apply { mkdir() }
                val actions = ProjectFileActions(JvmFileSystem()) { File(it).renameTo(bin.resolve(name)) }
                val trash = checkNotNull(actions.trashName)
                val host = ProjectFileDialogHost()
                val removed = mutableListOf<String>()
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        Box(Modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
                            Row {
                                ProjectPanel(
                                    root.path,
                                    {},
                                    Modifier.size(340.dp, 520.dp),
                                    fileActions = actions,
                                    dialogHost = host,
                                    onPathRemoved = removed::add,
                                )
                            }
                            host.Render()
                        }
                    }
                }
                awaitRow(name)
                val row = onNodeWithText(name)
                row.performSemanticsAction(SemanticsActions.RequestFocus)
                row.performKeyInput { pressKey(Key.Delete) }
                onNodeWithText("Move folder to $trash?").assertIsDisplayed()
                val bounds = onNode(isDialog()).fetchSemanticsNode().boundsInRoot
                assertEquals(500f, bounds.center.x, 1f)
                assertEquals(260f, bounds.center.y, 1f)
                val cancel = onNodeWithText("Cancel")
                val move = onNodeWithText("Move to $trash")
                cancel.assertIsFocused()
                onRoot().saveUiArtifacts("tree-trash-folder")
                cancel.performKeyInput { pressKey(Key.Enter) }
                row.assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }
                onNodeWithText("Delete folder permanently?").assertIsDisplayed()
                onRoot().saveUiArtifacts("tree-permanent-folder")
                cancel.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                row.assertIsFocused().performMouseInput { click(button = MouseButton.Secondary) }
                onNodeWithText("Delete permanently…").performClick()
                onNodeWithText("Delete folder").assertIsDisplayed()
                onRoot().performMouseInput { click(Offset(12f, 18f)) }
                row.assertIsFocused()
                assertTrue(folder.exists() && removed.isEmpty())
                row.performMouseInput { click(button = MouseButton.Secondary) }
                onNodeWithText("Move to $trash…").performClick()
                cancel.assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
                move.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
                cancel.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
                move.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(name).fetchSemanticsNodes().isEmpty() }
                assertEquals(listOf(folder.path), removed)
                assertTrue(keep.exists())
                assertEquals("recoverable", bin.resolve(name).resolve("note").readText())
                onNodeWithText(root.name).assertIsFocused()
            } finally {
                root.deleteRecursively()
                bin.deleteRecursively()
            }
        }

    @Test
    fun failedTrashRestoresFocusAndRequiresANewConfirmationForPermanentDeletion() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val file = root.resolve("Keep.kt").apply { writeText("keep") }
                val actions = ProjectFileActions(JvmFileSystem()) { false }
                val messages = mutableListOf<String>()
                val removed = mutableListOf<String>()
                setContent {
                    JetaProgTheme {
                        ProjectPanel(
                            root.path,
                            {},
                            fileActions = actions,
                            onMessage = messages::add,
                            onPathRemoved = removed::add,
                        )
                    }
                }
                awaitRow(file.name)
                val row = onNodeWithText(file.name)
                row.performSemanticsAction(SemanticsActions.RequestFocus)
                row.performKeyInput { pressKey(Key.Delete) }
                onNodeWithText("Move to ${actions.trashName}").performClick()
                waitUntil(timeoutMillis = 5_000) { messages.isNotEmpty() }
                assertTrue(messages.single().contains(file.name))
                assertEquals("keep", file.readText())
                assertTrue(removed.isEmpty())
                row.assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Delete) } }
                onNodeWithText("Delete file permanently?").assertIsDisplayed()
                onNodeWithText("Cancel").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
                onNodeWithText("Delete file").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(file.name).fetchSemanticsNodes().isEmpty() }
                assertFalse(file.exists())
                assertEquals(listOf(file.path), removed)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun longFolderNameWrapsAndRetainsItsVersionOnNarrowScreens() =
        runDesktopComposeUiTest(360, 420) {
            val name = "tooling/" + "standards".repeat(7) + "-v3.25.1-update"
            setContent {
                JetaProgTheme(darkTheme = false) {
                    ProjectFileDeleteDialog(name, true, onConfirm = { error("Unexpected deletion") }, onDismiss = {})
                }
            }
            val label = onNodeWithText(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val button = onNodeWithText("Delete folder").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(label.height > 32f && label.bottom < button.top)
            onNodeWithText("Cancel").assertIsFocused()
            onRoot().saveUiArtifacts("tree-long-folder-light")
        }

    @Test
    fun shortWindowKeepsFolderWarningAndBothActionsVisible() =
        runDesktopComposeUiTest(640, 390) {
            val name = "ai-agents-standards-v3.25.1-update"
            setContent {
                JetaProgTheme(darkTheme = true, uiScale = 2f) {
                    ProjectFileDeleteDialog(name, true, onConfirm = { error("Unexpected deletion") }, onDismiss = {})
                }
            }
            onNodeWithText(name).assertIsDisplayed()
            onNodeWithText("cannot be undone", substring = true).assertIsDisplayed()
            onNodeWithText("Cancel").assertIsFocused().assertIsDisplayed()
            val confirm = onNodeWithText("Delete folder").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(confirm.bottom <= 390 && confirm.height >= 64)
            onRoot().saveUiArtifacts("tree-delete-short")
        }

    @Test
    fun keyboardCanInspectEveryDeletionTargetWithoutLeavingCancel() =
        runDesktopComposeUiTest(480, 330) {
            val targets = (1..80).map { DeleteTarget("src/Example$it.kt", false) }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    ProjectFileDeleteDialog(targets, null, onConfirm = { error("Unexpected deletion") }, onDismiss = {})
                }
            }
            val cancel = onNodeWithText("Cancel")
            cancel.assertIsFocused().performKeyInput { pressKey(Key.PageDown) }
            onNodeWithText(targets[7].path).assertIsDisplayed()
            cancel.assertIsFocused().performKeyInput { pressKey(Key.MoveEnd) }
            onNodeWithText(targets.last().path).assertIsDisplayed()
            cancel.assertIsFocused().performKeyInput { pressKey(Key.MoveHome) }
            onNodeWithText(targets.first().path).assertIsDisplayed()
            onNodeWithText("Delete 80 items").assertIsDisplayed()
            onRoot().saveUiArtifacts("tree-delete-many")
        }

    @Test
    fun rangeAndToggleClicksDoNotOpenFilesAndDeleteOnlyTheRemainingSelection() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val files = listOf("A.kt", "B.kt", "C.kt", "D.kt").map { root.resolve(it).apply { createNewFile() } }
                val opened = mutableListOf<String>()
                val removed = mutableListOf<String>()
                val actions = ProjectFileActions(JvmFileSystem())
                setContent {
                    JetaProgTheme {
                        ProjectPanel(root.path, opened::add, fileActions = actions, onPathRemoved = removed::add)
                    }
                }
                awaitRow("A.kt")
                onNodeWithText("C.kt").performMouseInput { click() }
                onRoot().performKeyInput {
                    withKeyDown(Key.ShiftLeft) { onNodeWithText("A.kt").performMouseInput { click() } }
                    withKeyDown(Key.MetaLeft) { onNodeWithText("B.kt").performMouseInput { click() } }
                }
                onNodeWithText("A.kt").assertIsSelected()
                onNodeWithText("C.kt").assertIsSelected()
                onRoot().saveUiArtifacts("tree-multiselect")
                onNodeWithText("B.kt").assertIsNotSelected().assertIsFocused().performKeyInput { pressKey(Key.Delete) }
                onNodeWithText("Delete 2 items permanently?").assertIsDisplayed()
                onNodeWithText("Cancel").performClick()
                assertTrue(files.all { it.exists() })
                assertEquals(listOf(files[2].path), opened)
                onNodeWithText("C.kt").performMouseInput { click(button = MouseButton.Secondary) }
                onNodeWithText("Delete 2 items…").performClick()
                onNodeWithText("Delete 2 items").performClick()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("C.kt").fetchSemanticsNodes().isEmpty() }
                assertEquals(listOf(files[0].path, files[2].path), removed)
                assertEquals(listOf("B.kt", "D.kt"), root.list()!!.sorted())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun keyboardSelectionSkipsRootAndDeletesEachSubtreeOnceEvenWhenAnotherPathFails() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val folder = root.resolve("src").apply { mkdir() }
                folder.resolve("Child.kt").createNewFile()
                val blocked = root.resolve("Blocked.kt").apply { createNewFile() }
                val other = root.resolve("Other.kt").apply { createNewFile() }
                val removed = mutableListOf<String>()
                val messages = mutableListOf<String>()
                val fs =
                    object : FileSystem by JvmFileSystem() {
                        override suspend fun deleteRecursively(path: String): Result<Unit> =
                            if (path == blocked.path) {
                                Result.failure(IllegalStateException("read-only"))
                            } else {
                                JvmFileSystem().deleteRecursively(path)
                            }
                    }
                val actions = ProjectFileActions(fs)
                setContent {
                    JetaProgTheme {
                        ProjectPanel(
                            root.path,
                            {},
                            fileActions = actions,
                            onPathRemoved = removed::add,
                            onMessage = messages::add,
                        )
                    }
                }
                awaitRow("src")
                val project = onNodeWithText(root.name)
                project.performSemanticsAction(SemanticsActions.RequestFocus)
                project.performKeyInput { pressKey(Key.Delete) }
                onNodeWithText("Delete").assertDoesNotExist()
                onNodeWithText("src").performClick()
                awaitRow("Child.kt")
                onNodeWithText("src").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.MoveEnd) } }
                onNodeWithText("Child.kt").assertIsSelected()
                onNodeWithText("Other.kt").assertIsSelected().performKeyInput { pressKey(Key.Delete) }
                onNodeWithText("Delete 3 items permanently?").assertIsDisplayed()
                onNodeWithText("everything inside", substring = true).assertIsDisplayed()
                onRoot().saveUiArtifacts("tree-delete")
                onNodeWithText("Delete 3 items").performClick()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Other.kt").fetchSemanticsNodes().isEmpty() }
                assertEquals(listOf(folder.path, other.path), removed)
                assertEquals(listOf("Could not delete \"Blocked.kt\": read-only"), messages)
                assertTrue(blocked.exists())
                assertFalse(folder.exists())
                assertFalse(other.exists())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun rightClickOutsideTheSelectionTargetsOnlyThatRow() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val folder = root.resolve("src").apply { mkdir() }
                folder.resolve("Child.kt").createNewFile()
                val keep = root.resolve("Keep.kt").apply { createNewFile() }
                val remove = root.resolve("Remove.kt").apply { createNewFile() }
                showWritableTree(root)
                awaitRow(keep.name)
                onNodeWithText(keep.name).performClick()
                onRoot().performKeyInput {
                    withKeyDown(Key.CtrlLeft) { onNodeWithText("src").performMouseInput { click() } }
                }
                onNodeWithText("src").assertIsSelected()
                onNodeWithText("Child.kt").assertDoesNotExist()
                onNodeWithText(remove.name).performMouseInput { click(button = MouseButton.Secondary) }
                onNodeWithText("Delete…").performClick()
                onNodeWithText("Delete file permanently?").assertIsDisplayed()
                onNodeWithText("Delete file").performClick()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(remove.name).fetchSemanticsNodes().isEmpty() }
                assertFalse(remove.exists())
                assertTrue(keep.exists())
                assertTrue(folder.resolve("Child.kt").exists())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun filteredSelectAllExcludesContextFoldersAndPreviouslySelectedHiddenFiles() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val folder = root.resolve("src").apply { mkdir() }
                val keep = folder.resolve("keep.txt").apply { writeText("keep") }
                val first = folder.resolve("First.kt").apply { createNewFile() }
                val last = root.resolve("Last.kt").apply { createNewFile() }
                showWritableTree(root)
                awaitRow("src")
                onNodeWithText("src").performClick()
                awaitRow(keep.name)
                onNodeWithText(keep.name).performClick()
                onRoot().performKeyInput {
                    withKeyDown(Key.CtrlLeft) { onNodeWithText(last.name).performMouseInput { click() } }
                }
                onNodeWithText(keep.name).assertIsSelected()
                onNodeWithText(last.name).assertIsSelected()
                onNodeWithContentDescription("Filter project tree").performClick()
                val filter = onNodeWithContentDescription("Filter by name")
                filter.performTextReplacement(".kt")
                filter.performKeyInput { pressKey(Key.DirectionDown) }
                val match = onNodeWithText(first.name)
                match.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.A) } }
                onNodeWithText("src").assertIsNotSelected()
                onNodeWithText(last.name).assertIsSelected()
                match.assertIsSelected().performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.Backspace) } }
                onNodeWithText("src/First.kt").assertIsDisplayed()
                onNodeWithText("Delete 2 items").performClick()
                awaitRow("No matches in expanded folders")
                assertEquals("keep", keep.readText())
                assertFalse(first.exists())
                assertFalse(last.exists())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun contextMenuRenameFocusesTheEditorAndCommitsOnEnter() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val original = root.resolve("Old.kt").apply { writeText("content") }
                val renamed = root.resolve("New.kt")
                showWritableTree(root)
                startRename(original.name)
                val editor = onNode(hasSetTextAction())
                editor.performTextReplacement(renamed.name)
                editor.performKeyInput { pressKey(Key.Enter) }
                editor.assertDoesNotExist()
                awaitRow(renamed.name)
                onNodeWithText(original.name).assertDoesNotExist()
                assertFalse(original.exists())
                assertEquals("content", renamed.readText())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun escapeAndFocusLossCancelFolderRename() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val folder = root.resolve("src").apply { mkdir() }
                showWritableTree(root)
                val editor = onNode(hasSetTextAction())
                startRename(folder.name)
                editor.performTextReplacement("draft")
                editor.performKeyInput { pressKey(Key.Escape) }
                editor.assertDoesNotExist()

                startRename(folder.name)
                editor.performTextReplacement("draft")
                onNodeWithText(root.name).performSemanticsAction(SemanticsActions.RequestFocus)
                editor.assertDoesNotExist()
                onNodeWithText(folder.name).assertIsDisplayed()
                assertTrue(folder.isDirectory)
                assertFalse(root.resolve("draft").exists())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun largeNestedFolderUsesLazyRowsAndNavigatesPastTheViewport() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val src = root.resolve("src").apply { mkdir() }
                val files = List(1_000) { src.resolve("File${1000 + it}.kt").apply { createNewFile() } }
                val opened = mutableListOf<String>()
                setContent {
                    JetaProgTheme {
                        ProjectPanel(
                            root.path,
                            opened::add,
                            Modifier.size(300.dp, 320.dp),
                            activePath = files.last().path,
                        )
                    }
                }
                awaitRow("src")
                val folder = onNodeWithText("src")
                folder.performSemanticsAction(SemanticsActions.RequestFocus)
                folder.performKeyInput { pressKey(Key.DirectionRight) }
                awaitRow(files.first().name)
                assertTrue(onAllNodes(hasText("File1", substring = true)).fetchSemanticsNodes().size in 1..30)
                folder.performKeyInput { pressKey(Key.DirectionRight) }
                for (file in files.take(15)) {
                    onNodeWithText(
                        file.name,
                    ).assertIsFocused().assertIsDisplayed().performKeyInput { pressKey(Key.DirectionDown) }
                    onNodeWithText(file.name).assertIsDisplayed()
                }
                onNodeWithText(files[15].name).assertIsFocused().performKeyInput { pressKey(Key.MoveEnd) }
                val last = onNodeWithText(files.last().name)
                last
                    .assertIsDisplayed()
                    .assertIsSelected()
                    .assertIsFocused()
                    .performKeyInput { pressKey(Key.Enter) }
                assertEquals(listOf(files.last().path), opened)
                last.performKeyInput { pressKey(Key.DirectionLeft) }
                folder.assertIsFocused().assertIsDisplayed().performKeyInput { pressKey(Key.DirectionLeft) }
                last.assertDoesNotExist()
                onNodeWithContentDescription("Reveal active file").performClick()
                awaitRow(files.last().name)
                last.assertIsDisplayed().assertIsSelected()
                last.performSemanticsAction(SemanticsActions.RequestFocus)
                last.performKeyInput { pressKey(Key.MoveHome) }
                onNodeWithText(root.name).assertIsFocused().assertIsDisplayed()
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun filterKeepsAncestorsAndReturnsFocusWithoutChangingExpansion() =
        runComposeUiTest {
            val temp = createTempDirectory("tree").toFile()
            try {
                val root = temp.resolve("Atlas")
                val src = root.resolve("src/main").apply { mkdirs() }
                val tests = root.resolve("tests").apply { mkdir() }
                root.resolve("build").mkdir()
                root.resolve(".gitignore").createNewFile()
                root.resolve("README.md").createNewFile()
                val active = src.resolve("Workspace.kt").apply { createNewFile() }
                src.resolve("Editor.kt").createNewFile()
                tests.resolve("WorkspaceTest.kt").createNewFile()
                val expanded = mutableStateMapOf(root.resolve("src").path to true, src.path to true, tests.path to true)
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        ProjectPanel(
                            root.path,
                            {},
                            Modifier.size(320.dp, 420.dp),
                            expandedDirs = expanded,
                            activePath = active.path,
                        )
                    }
                }
                awaitRow(active.name)
                awaitRow("WorkspaceTest.kt")
                onNodeWithText("build").assertDoesNotExist()
                onNodeWithText(".gitignore").assertIsDisplayed()
                val file = onNodeWithText(active.name)
                file.performSemanticsAction(SemanticsActions.RequestFocus)
                onRoot().saveUiArtifacts("tree-expanded")
                file.performKeyInput { pressKey(Key.Slash) }
                val filter = onNodeWithContentDescription("Filter by name")
                filter.assertIsFocused().performTextReplacement("workspace")
                onNodeWithText("Editor.kt").assertDoesNotExist()
                onNodeWithText("main").assertIsDisplayed()
                onNodeWithText("tests").assertIsDisplayed()
                onNodeWithText("WorkspaceTest.kt").assertIsDisplayed()
                file.assertIsSelected()
                onRoot().saveUiArtifacts("tree-filtered")
                filter.performTextReplacement("missing")
                onNodeWithText("No matches in expanded folders").assertIsDisplayed()
                filter.performKeyInput { pressKey(Key.Escape) }
                file.assertIsFocused().assertIsSelected()
                onNodeWithContentDescription("Filter project tree").performClick()
                filter.performTextReplacement("TEST.KT")
                filter.performKeyInput { pressKey(Key.DirectionDown) }
                onNodeWithText("WorkspaceTest.kt").assertIsFocused().performKeyInput { pressKey(Key.Slash) }
                filter.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                filter.assertDoesNotExist()
                onNodeWithText("WorkspaceTest.kt").assertIsFocused()
                onNodeWithText("Editor.kt").assertIsDisplayed()
                assertEquals(3, expanded.values.count { it })
            } finally {
                temp.deleteRecursively()
            }
        }

    @Test
    fun watcherKeepsFocusedFileWhenEarlierSiblingAppearsAndReloadsAfterCollapse() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val events = MutableSharedFlow<FileSystemEvent>(extraBufferCapacity = 8)
                val fs =
                    object : FileSystem by JvmFileSystem() {
                        override fun watch(
                            path: String,
                            recursive: Boolean,
                        ): Flow<FileSystemEvent> = events.filter { File(it.path).parent == path }
                    }
                val src = root.resolve("src").apply { mkdir() }
                val active = src.resolve("Main.kt").apply { createNewFile() }
                val expanded = mutableStateMapOf(src.path to true)
                setContent {
                    JetaProgTheme {
                        ProjectPanel(
                            root.path,
                            {
                            },
                            Modifier.size(
                                320.dp,
                                320.dp,
                            ),
                            fileSystem = fs,
                            expandedDirs = expanded,
                            activePath = active.path,
                        )
                    }
                }
                awaitRow(active.name)
                waitUntil(timeoutMillis = 5_000) { events.subscriptionCount.value == 2 }
                val file = onNodeWithText(active.name)
                file.performSemanticsAction(SemanticsActions.RequestFocus)
                val added = src.resolve("Added.kt").apply { createNewFile() }
                assertTrue(events.tryEmit(FileSystemEvent(FileSystemEventType.CREATED, added.path, false)))
                awaitRow(added.name)
                file.assertIsFocused().assertIsSelected()
                onNodeWithText("src").performClick()
                waitUntil(timeoutMillis = 5_000) { events.subscriptionCount.value == 1 }
                added.delete()
                src.resolve("Fresh.kt").createNewFile()
                onNodeWithText("src").performClick()
                awaitRow("Fresh.kt")
                onNodeWithText(added.name).assertDoesNotExist()
                file.assertIsSelected()
            } finally {
                root.deleteRecursively()
            }
        }
}
