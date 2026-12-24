package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import su.kidoz.jetaprog.app.ui.ProjectUriHandler
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AgentFileLinkUiTest {
    @Test
    fun replyLinksOpenInTheAgentCheckoutRegardlessOfTheActiveDocument() {
        val temp = Files.createTempDirectory("agent-links").toFile()
        try {
            val main = temp.resolve("main").apply { mkdir() }
            val active = main.resolve("nested/Active.kt").apply { parentFile.mkdirs() }
            active.writeText("open document")
            active.resolveSibling("README.md").writeText("wrong file")
            val checkout = temp.resolve("worktree").apply { mkdir() }
            val readme = checkout.resolve("README.md").apply { writeText("project") }
            val source = checkout.resolve("src/My File.kt").apply { parentFile.mkdirs() }
            source.writeText("one\ntwo\nthree")
            val reply =
                listOf(
                    "[Readme](README.md)",
                    "[Root](README.md:1:2)",
                    "[Relative](src/My%20File.kt:2)",
                    "[Absolute](${source.toURI().rawPath}#L3)",
                    "[Local](${source.toURI()}#L1-L2)",
                    "[Outside](../main/nested/README.md)",
                    "[Missing](missing.kt)",
                    "[Docs](https://example.org:8080/doc#L3)",
                ).joinToString("\n\n")
            val state =
                AgentUiState(
                    connection = AgentConnection.CONNECTED,
                    workspacePath = checkout.path,
                    turns = listOf(Turn.Agent("a1", "now", listOf(Block.Text("reply", reply)))),
                )
            val intents = mutableListOf<AgentIntent>()
            val external = mutableListOf<String>()
            val documentLinks = mutableListOf<String>()
            val browser =
                object : UriHandler {
                    override fun openUri(uri: String) {
                        external += uri
                    }
                }
            var blocked = 0
            val handler =
                ProjectUriHandler(
                    browser,
                    main,
                    document = { active },
                    open = { documentLinks += it.path },
                    blocked = { blocked++ },
                )
            runDesktopComposeUiTest(640, 800) {
                setContent {
                    CompositionLocalProvider(LocalUriHandler provides handler) {
                        JetaProgTheme { AgentSurfaceContent(state, { intents += it }, showRail = false) }
                    }
                }
                waitUntilExactlyOneExists(hasText("Readme"))
                for (label in listOf("Readme", "Root", "Relative", "Absolute", "Local", "Outside", "Missing", "Docs")) {
                    onNodeWithText(label).performScrollTo().performMouseInput { click() }
                }
                waitForIdle()
                assertEquals(
                    listOf(
                        AgentIntent.OpenFileLocation(readme.canonicalPath),
                        AgentIntent.OpenFileLocation(readme.canonicalPath, 1),
                        AgentIntent.OpenFileLocation(source.canonicalPath, 2),
                        AgentIntent.OpenFileLocation(source.canonicalPath, 3),
                        AgentIntent.OpenFileLocation(source.canonicalPath, 1),
                    ),
                    intents.filterIsInstance<AgentIntent.OpenFileLocation>(),
                )
                assertEquals(2, blocked)
                assertEquals(emptyList(), documentLinks)
                assertEquals(listOf("https://example.org:8080/doc#L3"), external)
            }
        } finally {
            temp.deleteRecursively()
        }
    }
}
