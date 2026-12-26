package su.kidoz.jetaprog.app

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.BrowserHistory
import su.kidoz.jetaprog.app.ui.readPage
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.project.state.PanelLayout
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceRecoveryTest {
    @Test
    fun restartKeepsOnlyLayoutAndLocalTerminalMetadata() =
        runBlocking {
            val root = Files.createTempDirectory("workspace-layout").toFile().canonicalFile
            val project = root.resolve("repo").apply { mkdir() }
            val directory = project.resolve("space here").apply { mkdir() }
            val storage = root.resolve("private")

            fun store() = WorkspaceRecoveryStore(project.path, JvmFileSystem(), storage)
            try {
                val model = store()
                val tab =
                    TerminalTab(
                        1,
                        "Shell",
                        project.path,
                        lines = listOf("private output"),
                        terminalTitle = "secret",
                        runningProgram = "private command",
                        directorySource = directory.toURI().toASCIIString(),
                        customName = "Server",
                    )
                val terminals =
                    TerminalState(
                        listOf(
                            tab,
                            tab.copy(directorySource = "file://elsewhere/tmp"),
                            tab.copy(directorySource = "/absent"),
                        ),
                        1,
                    )
                val split = WorkspaceSplit(SplitTool.AGENT, below = true, percent = 34)
                val pair = ToolPair(ToolLeaf(SplitTool.DIFF), ToolLeaf(SplitTool.TERMINAL), below = false, percent = 41)
                val group = ToolPair(ToolLeaf(SplitTool.AGENT), pair, below = true, percent = 55)
                val preset = SavedLayout("Pair", split.withPanes(group), PanelLayout(activeBottomPanel = "BUILD"), true)
                model.state.value =
                    WorkspaceRecovery(split, terminals = terminals.locations())
                        .saveLayout(preset.copy(name = "pair"))
                        .saveLayout(preset)
                assertTrue(model.save())
                val text = storage.resolve("workspace-recovery.json").readText()
                assertFalse(listOf("secret", "private output", "private command").any { it in text })
                val reopened = store()
                reopened.load()
                val state = reopened.state.value
                assertEquals(split, state.split)
                assertEquals(listOf(preset), state.layouts)
                assertEquals(1, state.terminals.active)
                assertEquals(
                    "Server",
                    state.terminals.tabs
                        .first()
                        .label,
                )
                val expected = listOf(directory.path, project.path, project.path)
                assertEquals(expected, state.terminals.tabs.map { it.directory })
                storage.resolve("workspace-recovery.json").writeText("broken")
                val fallback = store()
                fallback.load()
                assertEquals(WorkspaceRecovery(), fallback.state.value)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun readerFollowsWebLinksAndHistoryWithoutExecutingScriptsOrLoadingAssets() =
        runBlocking {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val requested = mutableListOf<String>()
            server.createContext("/") { exchange ->
                requested.add(exchange.requestURI.path)
                val body =
                    """
                    <html><body><h1>Read me</h1><a href="/next">More</a>
                    <script>privateCode()</script><a href="file:///private">Local</a>
                    <img src="/unused"></body></html>
                    """.trimIndent().encodeToByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            try {
                val history = BrowserHistory()
                val first = readPage("http://127.0.0.1:${server.address.port}/")
                history.visit(first)
                assertTrue(first.lines.any { it.text == "Read me" && it.heading })
                assertFalse(first.lines.any { "privateCode" in it.text })
                history.visit(readPage(first.lines.mapNotNull { it.href }.single()))
                history.select(0)
                assertTrue(history.canForward)
                assertEquals(first, history.current)
                assertEquals(listOf("/", "/next"), requested)
                assertFailsWith<IllegalArgumentException> { readPage("file:///tmp/") }
                assertFailsWith<IllegalArgumentException> { readPage("https://user@localhost/") }
                Unit
            } finally {
                server.stop(0)
            }
        }
}
