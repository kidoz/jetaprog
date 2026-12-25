package su.kidoz.jetaprog.app

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class ProjectMcpSuggestionTest {
    @Test
    fun onlyChangesTheJetaProgEntryAndAcceptsAnUpToDateConfig() =
        runTest {
            val root = Files.createTempDirectory("mcp-suggestion").toFile()
            val file = root.resolve(".mcp.json")
            val endpoint = "http://127.0.0.1:1234/mcp"
            val other = """{"command":"helper","args":["a:b"],"env":{"X":"one"}}"""
            val stale =
                """{"url":"http://127.0.0.1:9/mcp","headers":{"Authorization":"Bearer old-token"}}"""
            try {
                for (entry in listOf("", ""","jetaprog":$stale""")) {
                    val before = """{"extra":[{"k":true}],"mcpServers":{"other":$other$entry}}"""
                    file.writeText(before)
                    var change: McpProjectChange? = null
                    val notice = assertNotNull(projectMcpSuggestion(root.path, endpoint) { change = it })
                    assertFalse(notice.toString().contains("old-token"))
                    assertEquals(if (entry.isEmpty()) "Add" else "Update", notice.actions.first().label)
                    notice.actions.last().onClick()
                    assertNull(change)
                    assertEquals(before, file.readText())
                    notice.actions.first().onClick()
                    val update = assertNotNull(change)
                    assertEquals(before, update.before)
                    assertFalse(update.after.contains("old-token"))
                    val document = Json.parseToJsonElement(update.after).jsonObject
                    val servers = document.getValue("mcpServers").jsonObject
                    assertEquals(Json.parseToJsonElement(other), servers["other"])
                    assertEquals(Json.parseToJsonElement(before).jsonObject["extra"], document["extra"])
                    val ide = servers.getValue("jetaprog").jsonObject
                    assertEquals(JsonPrimitive("http"), ide["type"])
                    assertEquals(JsonPrimitive(endpoint), ide["url"])
                    val auth = ide.getValue("headers").jsonObject["Authorization"]
                    assertEquals(JsonPrimitive("Bearer \${JETA_TOKEN}"), auth)
                    file.writeText(document.toString())
                    assertNull(projectMcpSuggestion(root.path, endpoint) { fail() })
                    assertNotNull(projectMcpSuggestion(root.path, "http://127.0.0.1:42/mcp") { fail() })
                }
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun packagedBridgeSurvivesPortChangesAndOffersHttpAsAnAlternative() =
        runTest {
            val root = Files.createTempDirectory("mcp-bridge").toFile()
            val file = root.resolve(".mcp.json")
            val launcher = "/Applications/JetaProg.app/Contents/MacOS/JetaProg"
            val endpoint = "http://127.0.0.1:1234/mcp"
            try {
                file.writeText("""{"mcpServers":{"jetaprog":{"tools":["read_file"],"url":"old"}}}""")
                var change: McpProjectChange? = null
                val notice = assertNotNull(projectMcpSuggestion(root.path, endpoint, launcher) { change = it })
                notice.actions.first().onClick()
                val stdio = assertNotNull(change)
                assertTrue(stdio.stdio)
                assertFalse(endpoint in stdio.after)
                assertFalse("Authorization" in stdio.after)
                assertTrue(launcher in stdio.after)
                assertTrue("--mcp-stdio" in stdio.after)
                assertTrue("read_file" in stdio.after)
                file.writeText(stdio.after)
                assertNull(projectMcpSuggestion(root.path, "http://127.0.0.1:42/mcp", launcher) { fail() })
                notice.actions.single { it.label == "Use HTTP" }.onClick()
                val http = assertNotNull(change)
                assertFalse(http.stdio)
                assertTrue(endpoint in http.after)
                assertFalse(launcher in http.after)
                file.writeText(http.after)
                assertNull(projectMcpSuggestion(root.path, endpoint, launcher) { fail() })
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun invalidOrAmbiguousFilesAreNeverOfferedForReplacement() =
        runTest {
            val root = Files.createTempDirectory("mcp-invalid").toFile()
            val file = root.resolve(".mcp.json")
            val endpoint = "http://127.0.0.1:1234/mcp"
            try {
                val invalid =
                    listOf(
                        "{",
                        "[]",
                        """{"mcpServers":null}""",
                        """{"mcpServers":{},"mcpServers":{}}""",
                        """{"mcpServers":{"other":{"enabled":invalid}}}""",
                        " ".repeat(256 * 1024) + "{}",
                    )
                for (text in invalid) {
                    file.writeText(text)
                    val notice = assertNotNull(projectMcpSuggestion(root.path, endpoint) { fail() })
                    assertEquals(NotificationSeverity.WARNING, notice.severity)
                    assertTrue(notice.actions.isEmpty())
                    assertEquals(text, file.readText())
                }
                if ("posix" in file.toPath().fileSystem.supportedFileAttributeViews()) {
                    file.delete()
                    val target = root.resolve("other.json").apply { writeText("{}") }
                    Files.createSymbolicLink(file.toPath(), target.toPath())
                    val warning = assertNotNull(projectMcpSuggestion(root.path, endpoint) { fail() })
                    assertTrue(warning.actions.isEmpty())
                }
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun projectOpenOffersCreationAndRechecksAfterRestart() =
        runBlocking {
            val root = Files.createTempDirectory("mcp-create").toRealPath().toFile()
            val file = root.resolve(".mcp.json")
            val app = JetaProgApplication(mcpPort = 0)
            val notices = app.notificationCenter.notifications
            try {
                app.openProject(root.path)
                val create = notices.value.single { it.title == "Create .mcp.json for JetaProg?" }
                assertFalse(file.exists())
                create.actions.first().onClick()
                app.notificationCenter.dismiss(create.id)
                withTimeout(5_000) { notices.first { all -> all.any { it.title == "Saved .mcp.json" } } }
                val content = file.readText()
                val original = assertNotNull(app.mcpServer.endpoint)
                assertTrue(original in content)
                assertFalse(assertNotNull(app.mcpServer.authToken) in content)
                assertTrue("\${JETA_TOKEN}" in content)
                val settings = app.settingsViewModel
                settings.perform(SettingsIntent.Show)
                settings.perform(SettingsIntent.RestartMcp)
                val current = assertNotNull(app.mcpServer.endpoint)
                if (current != original) {
                    val update = notices.value.single { it.actions.firstOrNull()?.label == "Update" }
                    assertTrue(current in update.message.orEmpty())
                    app.closeProject()
                    assertFalse(notices.value.any { it.id == update.id })
                    update.actions.first().onClick()
                    app.closeProject()
                    assertEquals(content, file.readText())
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun pendingSuggestionCannotOverwriteLaterDiskOrEditorChanges() =
        runBlocking {
            val root = Files.createTempDirectory("mcp-conflict").toRealPath().toFile()
            val file = root.resolve(".mcp.json")
            val app = JetaProgApplication(mcpPort = 0)
            val notices = app.notificationCenter.notifications
            try {
                for (conflict in listOf("created", "modified", "unsaved")) {
                    app.openProject(root.path)
                    val notice = notices.value.single { it.actions.firstOrNull()?.label in listOf("Create", "Add") }
                    if (conflict == "unsaved") {
                        val editor = assertNotNull(app.session.value).editorViewModel
                        editor.perform(EditorIntent.OpenFile(file.path))
                        editor.perform(EditorIntent.UpdateContent("""{"unsaved":true}"""))
                    } else {
                        file.writeText("""{"change":"$conflict"}""")
                    }
                    val original = file.readText()
                    notice.actions.first().onClick()
                    val result =
                        withTimeout(5_000) {
                            notices.first { all -> all.any { it.title == "Could not save .mcp.json" } }
                        }
                    app.notificationCenter.dismiss(result.first { it.title == "Could not save .mcp.json" }.id)
                    assertEquals(original, file.readText())
                    if (conflict != "unsaved") app.closeProject()
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
