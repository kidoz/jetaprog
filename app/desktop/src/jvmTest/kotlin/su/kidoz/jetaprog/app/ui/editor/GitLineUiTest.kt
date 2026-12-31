package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.vcs.GitLineHistory
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GitLineUiTest {
    private val root = Files.createTempDirectory("editor-lines").toFile()
    private val file = root.resolve("Retry.kt")
    private val executor = JvmProcessExecutor()

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private fun git(vararg args: String) =
        runBlocking {
            val result =
                executor
                    .execute(
                        listOf(
                            "git",
                            "-c",
                            "user.name=Alex",
                            "-c",
                            "user.email=demo@example.invalid",
                            "-c",
                            "commit.gpgSign=false",
                            *args,
                        ),
                        workingDirectory = root.path,
                    ).getOrThrow()
            assertTrue(result.isSuccess, result.stderr)
        }

    @Test
    fun inspectLiveEditsAndPriorCommitsInBothThemes() {
        git("init")
        file.writeText("val tries = 1\nval delay = 50\nval unrelated = 0\n")
        git("add", "Retry.kt")
        git("commit", "-m", "Original")
        val disk = "val tries = 3\nval delay = 50\nval unrelated = 2\n"
        file.writeText(disk)
        git("commit", "-am", "Tune retries")
        val content = mutableStateOf(disk.replace("tries = 3", "tries = 5"))
        val dark = mutableStateOf(true)
        val commands = EditorLineCommands { GitLineHistory.observe(executor, file) }
        val uri = DocumentUri(file.toURI().toASCIIString())
        var breakpoint = 0
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    CompositionLocalProvider(LocalEditorLineCommands provides commands) {
                        CodeEditor(
                            state = EditorState(content = content.value, activeDocumentUri = uri),
                            onContentChange = { content.value = it },
                            modifier = Modifier.fillMaxSize(),
                            debug = EditorDebugInfo(emptySet(), null, emptyMap(), false, { breakpoint = it }),
                        )
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            waitUntilExactlyOneExists(hasContentDescription("Inspect change at line 1"), 10000)
            onNodeWithContentDescription("Inspect change at line 1").performMouseInput { click() }
            waitUntilExactlyOneExists(hasText("- val tries = 3"), 5000)
            onNodeWithText("+ val tries = 5").assertIsDisplayed()
            assertEquals(0, breakpoint)
            onNode(isRoot() and hasAnyDescendant(hasText("Blame previous lines"))).saveUiArtifacts("git-change-dark")
            onNodeWithText("Blame previous lines").performClick()
            waitUntilExactlyOneExists(hasText("- val tries = 1"), 5000)
            onNodeWithText("+ val tries = 3").assertIsDisplayed()
            onAllNodesWithText("- val unrelated = 0").assertCountEquals(0)
            onNodeWithText("Close").performClick()
            field.performMouseInput { click(Offset(20f, 35f), button = MouseButton.Secondary) }
            onNodeWithText("Show Git Blame").performClick()
            waitUntilExactlyOneExists(hasText("Uncommitted"), 5000)
            runOnIdle { dark.value = false }
            waitUntil(timeoutMillis = 5000) {
                onAllNodesWithText("Alex", substring = true).fetchSemanticsNodes().size == 2
            }
            onNode(isRoot() and hasAnyDescendant(hasText("Uncommitted"))).saveUiArtifacts("git-blame-light")
            onAllNodesWithText("Alex", substring = true)[0].performClick()
            waitUntilExactlyOneExists(hasText("+ val delay = 50"), 5000)
            onNode(isRoot() and hasAnyDescendant(hasText("Copy commit ID"))).performKeyInput { pressKey(Key.Escape) }
            onAllNodesWithText("Close").assertCountEquals(0)
            field.performTextInputSelection(TextRange(0, disk.indexOf("val unrelated")))
            runOnIdle { commands.inspect?.invoke() }
            waitUntilExactlyOneExists(hasText("1 / 2"), 5000)
            onNodeWithText("Next").performClick()
            waitUntilExactlyOneExists(hasText("+ val delay = 50"), 5000)
            onNode(isRoot() and hasAnyDescendant(hasText("Copy commit ID"))).saveUiArtifacts("git-commit-light")
            runOnIdle { content.value = disk }
            waitForIdle()
            onAllNodesWithText("Close").assertCountEquals(0)
            assertEquals(disk, file.readText())
        }
    }
}
