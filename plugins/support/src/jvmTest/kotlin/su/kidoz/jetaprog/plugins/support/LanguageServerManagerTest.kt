package su.kidoz.jetaprog.plugins.support

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.lsp.client.LspClientConfig
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LanguageServerManagerTest {
    @Test
    fun pendingStartsAreSharedAndCanBeStoppedIndependently() {
        if (File.separatorChar != '/') return
        runBlocking {
            supervisorScope {
                val root = Files.createTempDirectory("lsp-manager").toFile()
                val manager = LanguageServerManager()
                val client = LspClientConfig("test", root.toURI().toString(), requestTimeoutMillis = 5000)
                val script = "echo \$\$ >> \"\$1\"; exec sleep 10"

                fun start(name: String) =
                    async {
                        val command = listOf("sh", "-c", script, "sh", root.resolve(name).path)
                        manager.startServer(LspServerConfig(name, "test", command), client)
                    }

                suspend fun waitForProcess(name: String) =
                    withTimeout(2000) {
                        while (root.resolve(name).length() == 0L) delay(10)
                    }
                try {
                    val one = start("slow")
                    waitForProcess("slow")
                    val duplicate = start("slow")
                    val other = start("other")
                    waitForProcess("other")
                    withTimeout(2000) { manager.stopAll() }
                    listOf(one, duplicate, other).forEach { it.join() }
                    for (name in listOf("slow", "other")) {
                        val ids = root.resolve(name).readLines()
                        assertEquals(1, ids.size)
                        withTimeout(2000) {
                            while (ProcessHandle.of(ids.single().toLong()).map { it.isAlive }.orElse(false)) delay(10)
                        }
                    }
                    assertTrue(manager.runningProcesses().isEmpty())
                } finally {
                    root.deleteRecursively()
                }
            }
        }
    }
}
