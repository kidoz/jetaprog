package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.ProjectTreeActions
import su.kidoz.jetaprog.app.project.ProjectFileActions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class ProjectTreeClipboardUiTest {
    private val work = createTempDirectory("tree-clipboard").toFile()
    private val root = work.resolve("project").apply { mkdir() }
    private val board = java.awt.datatransfer.Clipboard("tree")
    private val messages = mutableListOf<String>()

    @AfterTest
    fun cleanup() {
        work.deleteRecursively()
    }

    private fun ComposeUiTest.showTree(
        dark: Boolean = true,
        keymap: KeymapManager = KeymapManager(mac = false),
    ) {
        val actions = ProjectFileActions(JvmFileSystem())
        val clipboard =
            object : Clipboard {
                @Deprecated("Use awtClipboard")
                override val nativeClipboard: Any = board

                override suspend fun getClipEntry(): ClipEntry? = board.getContents(null)?.let { ClipEntry(it) }

                override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                    board.setContents(checkNotNull(clipEntry?.asAwtTransferable), null)
                }
            }
        setContent {
            JetaProgTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalClipboard provides clipboard, LocalKeymapManager provides keymap) {
                    ProjectPanel(root.path, {}, fileActions = actions, onMessage = messages::add)
                }
            }
        }
    }

    private fun ComposeUiTest.awaitRow(name: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun contextMenuPastesFilesAndFoldersIntoACollapsedDirectoryAndSkipsConflicts() =
        runComposeUiTest {
            val folder = root.resolve("src").apply { mkdir() }
            folder.resolve("keep").writeText("original")
            val keep = work.resolve("keep").apply { writeText("different") }
            val file = work.resolve("A B.kt").apply { writeText("hello") }
            val pkg = work.resolve("pkg").apply { mkdir() }
            pkg.resolve("child").writeText("nested")
            board.setContents(ProjectFileList(listOf(keep, file, pkg)), null)
            showTree()
            awaitRow("src")
            onNodeWithText("src").performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Paste").performClick()
            awaitRow(file.name)
            awaitRow(pkg.name)
            assertEquals("hello", folder.resolve(file.name).readText())
            assertEquals("nested", folder.resolve("pkg/child").readText())
            assertEquals("original", folder.resolve("keep").readText())
            assertTrue(messages.single().contains("already exists"))
            assertTrue(file.exists() && pkg.exists())
        }

    @Test
    fun macPasteUsesTheFilesCopiedThroughTheTreeMenu() =
        runComposeUiTest {
            val source = root.resolve("Original.kt").apply { writeText("content") }
            val folder = root.resolve("dest").apply { mkdir() }
            showTree(dark = false, keymap = KeymapManager(mac = true))
            awaitRow(source.name)
            onNodeWithText(source.name).performMouseInput { click(button = MouseButton.Secondary) }
            onNodeWithText("Copy").performClick()
            onNodeWithText(folder.name).performClick().performKeyInput {
                withKeyDown(Key.MetaLeft) { pressKey(Key.V) }
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(source.name).fetchSemanticsNodes().size == 2 }
            assertEquals(source.readText(), folder.resolve(source.name).readText())
            assertTrue(messages.isEmpty())
        }

    @Test
    fun copyingSelectedParentAndChildPastesOneSubtreeBesideFocusedFile() =
        runComposeUiTest {
            val src = root.resolve("src").apply { mkdir() }
            src.resolve("Child.kt").writeText("source")
            val target = root.resolve("dest").apply { mkdir() }
            target.resolve("Other.kt").createNewFile()
            val keymap = KeymapManager(mac = false)
            keymap.setShortcut(ProjectTreeActions.PASTE, KeyboardShortcut(Key.F6))
            showTree(dark = false, keymap = keymap)
            awaitRow("src")
            onNodeWithText("src").performClick()
            awaitRow("Child.kt")
            onNodeWithText("src").performKeyInput {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionDown) }
            }
            onNodeWithText("Child.kt").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
            waitForIdle()
            assertEquals(listOf(src), board.getData(DataFlavor.javaFileListFlavor))
            onNodeWithText("dest").performClick()
            awaitRow("Other.kt")
            val other = onNodeWithText("Other.kt")
            other.performSemanticsAction(SemanticsActions.RequestFocus)
            other.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.V) }
                pressKey(Key.F6)
            }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("src").fetchSemanticsNodes().size == 2 }
            assertEquals("source", target.resolve("src/Child.kt").readText())
            assertEquals(listOf("Other.kt", "src"), target.list()!!.sorted())
            assertTrue(messages.isEmpty())
        }

    @Test
    fun rootPasteIgnoresTextPathsAndUsesTheCurrentFileList() =
        runComposeUiTest {
            val file = work.resolve("text.txt").apply { writeText("hello") }
            board.setContents(StringSelection(file.path), null)
            showTree()
            val project = onNodeWithText(root.name)
            project.performClick()
            project.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
            waitUntil(timeoutMillis = 5_000) { messages.isNotEmpty() }
            assertTrue(root.list()!!.isEmpty())
            board.setContents(ProjectFileList(listOf(file)), null)
            project.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
            awaitRow(file.name)
            assertEquals("hello", root.resolve(file.name).readText())
        }
}
