package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ProjectTreeUiTest {
    private fun ComposeUiTest.awaitRow(name: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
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
