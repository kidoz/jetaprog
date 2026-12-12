package su.kidoz.jetaprog.app

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.agent.projectUserData
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class McpProjectConfigTest {
    @Test
    fun onlyUpdatesThePrivateClientConfig() =
        runTest {
            val root = Files.createTempDirectory("mcp-config").toFile()
            try {
                val checkout = root.resolve(".mcp.json")
                val original = """{"mcpServers":{"other":{}}}"""
                checkout.writeText(original)
                val endpoint = "http://127.0.0.1:9/mcp"
                val config = writeProjectMcpConfig(root.path, endpoint, "first")
                assertEquals(original, checkout.readText())
                assertFalse(config.toPath().startsWith(root.toPath()))
                assertTrue(config.readText().contains("Bearer first"))
                checkout.writeText("{")
                writeProjectMcpConfig(root.path, endpoint, "second")
                assertEquals("{", checkout.readText())
                assertTrue(config.readText().contains("Bearer second"))
                assertFalse(config.readText().contains("first"))
                assertFalse(root.resolve(".git").exists())
                if ("posix" in config.toPath().fileSystem.supportedFileAttributeViews()) {
                    assertEquals(
                        PosixFilePermissions.fromString("rw-------"),
                        Files.getPosixFilePermissions(config.toPath()),
                    )
                }
            } finally {
                projectUserData(root.path).deleteRecursively()
                root.deleteRecursively()
            }
        }

    @Test
    fun eachProjectServerHasANewCredential() {
        val first = newProjectMcpServer()
        val second = newProjectMcpServer()
        assertFalse(first.authToken.isNullOrBlank())
        assertNotEquals(first.authToken, second.authToken)
    }
}
