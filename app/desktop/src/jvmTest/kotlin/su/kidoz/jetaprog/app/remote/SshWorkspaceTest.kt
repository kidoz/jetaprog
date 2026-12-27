package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.locations
import su.kidoz.jetaprog.app.terminal.PtyTerminalBackend
import su.kidoz.jetaprog.app.terminal.TerminalBackendOutput
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal fun testConfig(): String? {
    val config = System.getenv("JETAPROG_SSH_TEST_CONFIG")
    val python =
        config != null || runCatching { ProcessBuilder("python3", "-V").start().waitFor() == 0 }.getOrDefault(false)
    assumeTrue(File.separatorChar == '/' && python, "The SSH fixture needs a POSIX host with Python 3")
    return config
}

internal class TestHost(
    private val configFile: String?,
    private val real: ProcessExecutor = JvmProcessExecutor(),
) : ProcessExecutor by real {
    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
        val args = config.command
        check(args.first() == "ssh" && "fixture" in args)
        check("StrictHostKeyChecking=yes" in args && "BatchMode=yes" in args)
        val command =
            if (configFile == null) {
                val commandText = args.last()
                check(commandText.startsWith("python3 -c '") && commandText.endsWith("'"))
                val script = commandText.removePrefix("python3 -c '").dropLast(1).replace("'\\''", "'")
                listOf("python3", "-c", script)
            } else {
                listOf("ssh", "-F", configFile) + args.drop(1)
            }
        return real.executeRaw(config.copy(command = command))
    }
}

class SshWorkspaceTest {
    @Test
    fun rejectsInvalidAddressesAndUntrustedPaths() {
        for (host in listOf("-V", "user@-host", "name\n-o", "alice:password@host", "host;echo")) {
            assertFailsWith<IllegalArgumentException> { SshEndpoint(host, "/code").terminal() }
        }
        assertFailsWith<IllegalArgumentException> { SshEndpoint("host", "/code", "0").transferCommand() }
        assertFailsWith<IllegalArgumentException> { SshEndpoint("host", "/../etc").terminal() }
        for (name in listOf("../escape", "a/.git/config", "/absolute", "a\\b", "id_ed25519", "key.pem")) {
            assertFailsWith<IllegalStateException> {
                RemoteSnapshot("/root", listOf(RemoteText(name, "text"))).validated()
            }
        }
        assertFailsWith<IllegalStateException> {
            RemoteSnapshot("/root", listOf(RemoteText("File", "one"), RemoteText("file", "two"))).validated()
        }
        val command = SshEndpoint("dev@host", "/a b", "2222").terminal().arguments.lines()
        assertTrue("2222" in command && "dev@host" in command && "-tt" in command)
        assertTrue(command.last().startsWith("cd '/a b' &&"))
    }

    @Test
    fun rejectsOversizedSnapshotsAndLinkedLocalDestinations() =
        runBlocking {
            val config = testConfig()
            val large = "x".repeat(MAX_FILE_BYTES + 1)
            assertFailsWith<IllegalStateException> {
                RemoteSnapshot("/root", listOf(RemoteText("large.txt", large))).validated()
            }
            val root = createTempDirectory("ssh-links").toFile().canonicalFile
            try {
                val remote = root.resolve("shop").apply { mkdir() }
                remote.resolve("doc.txt").writeText("incoming")
                remote.resolve("too-large.txt").writeText(large)
                val target = SshEndpoint("fixture", remote.path)
                val copies = RemoteCopies(SshTransport(TestHost(config)), root.resolve("storage"))
                val plan = copies.compare(target)
                assertEquals("doc.txt", plan.downloads.single().path)
                assertEquals(1, plan.snapshot.skipped)
                plan.directory.parentFile.mkdirs()
                val elsewhere = root.resolve("other").apply { mkdir() }
                Files.createSymbolicLink(plan.directory.toPath(), elsewhere.toPath())
                assertFailsWith<IllegalStateException> { copies.download(plan) { false } }
                assertFalse(elsewhere.resolve("doc.txt").exists())
            } finally {
                root.deleteRecursively()
            }
            Unit
        }

    private suspend fun verifyTerminal(
        target: SshEndpoint,
        config: String,
        local: File,
    ) {
        val profile = target.terminal()
        val fixture = profile.copy(arguments = "-F\n$config\n" + profile.arguments)
        val backend = PtyTerminalBackend.start(local.path, profile = fixture).getOrThrow()
        try {
            backend.write("pwd\rexit\r".encodeToByteArray())
            val output = withTimeout(15000) { backend.output.toList() }
            val text = output.filterIsInstance<TerminalBackendOutput.Text>().joinToString("") { it.value }
            assertTrue(text.contains(target.folder), text)
            assertEquals(TerminalBackendOutput.Exited(0), output.last())
        } finally {
            backend.dispose()
        }
    }

    @Test
    fun onlyLocalTerminalsAreRestored() {
        val remote = TerminalTab(1, "SSH", "/server", remote = true)
        val local = TerminalTab(2, "Terminal", "/local")
        val saved = TerminalState(listOf(remote, local), 1).locations()
        assertEquals("/local", saved.tabs.single().directory)
        assertEquals(0, saved.active)
        assertTrue(TerminalState(listOf(remote), 0).locations().tabs.isEmpty())
    }

    @Test
    fun roundTripProtectsLocalAndRemoteEditsAndNeverPropagatesDeletes() =
        runBlocking {
            val config = testConfig()
            val root = createTempDirectory("ssh-sync").toFile().canonicalFile
            try {
                val remote = root.resolve("O'Brien sample").apply { mkdir() }
                val source = remote.resolve("a.kt").apply { writeText("hello π\r\n") }
                remote.resolve(".env").writeText("excluded")
                remote.resolve("out.bin").writeBytes(byteArrayOf(0, 1))
                Files.createSymbolicLink(remote.resolve("link").toPath(), source.toPath())
                val host = TestHost(config)
                val target = SshEndpoint("fixture", remote.path)
                val copies = RemoteCopies(SshTransport(host), root.resolve("storage"))
                val preview = copies.compare(target)
                assertEquals(listOf("a.kt"), preview.changes.map { it.path })
                assertFalse(preview.directory.exists())
                val file = copies.download(preview) { false }.single()
                assertEquals("hello π\r\n", file.readText())
                assertEquals(listOf(target), copies.saved())
                assertTrue(copies.compare(target).changes.isEmpty())
                file.writeText("one")
                val edited = copies.compare(target)
                val change = edited.changes.single()
                assertEquals(SyncDirection.PUSH, change.direction)
                assertFailsWith<IllegalStateException> { copies.upload(edited, change) { true } }
                copies.upload(edited, change) { false }
                assertEquals("one", source.readText())
                source.writeText("two")
                val pull = copies.compare(target)
                assertFailsWith<IllegalStateException> { copies.download(pull) { true } }
                file.writeText("local race")
                assertFailsWith<IllegalStateException> { copies.download(pull) { false } }
                assertEquals(
                    SyncDirection.CONFLICT,
                    copies
                        .compare(target)
                        .changes
                        .single()
                        .direction,
                )
                file.writeText("one")
                copies.download(pull) { false }
                assertEquals("two", file.readText())
                file.writeText("three")
                val again = copies.compare(target)
                source.writeText("remote race")
                assertFailsWith<IllegalStateException> { copies.upload(again, again.changes.single()) { false } }
                assertEquals("remote race", source.readText())
                source.delete()
                assertEquals(
                    SyncDirection.MISSING,
                    copies
                        .compare(target)
                        .changes
                        .single()
                        .direction,
                )
                assertTrue(file.exists())
                val fresh = file.parentFile.resolve("new.txt").apply { writeText("local") }
                val added = copies.compare(target)
                copies.upload(added, added.changes.single { it.path == fresh.name }) { false }
                assertEquals("local", remote.resolve("new.txt").readText())
                if (config != null) {
                    val args = listOf("ssh") + target.terminal().arguments.lines()
                    val result =
                        host
                            .executeRaw(ProcessConfig(args, timeoutMillis = 15000, standardInput = "pwd\nexit\n"))
                            .getOrThrow()
                    assertTrue(result.isSuccess && result.stdout.contains(remote.path), result.stderr)
                    verifyTerminal(target, config, root)
                }
            } finally {
                root.deleteRecursively()
            }
            Unit
        }
}
