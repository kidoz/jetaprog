package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteEnvironmentTest {
    private val host = SshEndpoint("fixture", "/project")
    private val sample = HostResources(4, 1.0, 100, 25, null, null, false)

    @Test
    fun validatesPortsAndDoesNotIncludeLocalTerminals() {
        val args = host.copy(port = "2222").forwardCommand(3000)
        assertEquals("127.0.0.1:3000", args[args.indexOf("-W") + 1])
        assertTrue("StrictHostKeyChecking=yes" in args && "ClearAllForwardings=yes" in args && "2222" in args)
        assertFailsWith<IllegalArgumentException> { host.forwardCommand(65536) }
        assertFalse(EnvironmentState(local = "1023", remote = "80").validPorts)
        assertFalse(EnvironmentState(local = "5000", remote = "0").validPorts)
        assertTrue(EnvironmentState(local = "1024", remote = "65535").validPorts)
        assertFailsWith<IllegalStateException> { sample.copy(diskFree = 101).validated() }
        val local = TerminalTab(1, "Local", "/")
        val remote = TerminalTab(2, "API", "/", remote = true, exitCode = 3)
        val service = TerminalState(listOf(local, remote)).services().single()
        assertEquals(remote.navigationId, service.navigationId)
        assertFalse(service.running)
        assertEquals(3, service.exitCode)
    }

    @Test
    fun samplesHostWithoutReadingWorkspaceFiles() =
        runBlocking {
            val transport = SshTransport(TestHost(testConfig()))
            val root = createTempDirectory("environment").toFile().canonicalFile
            try {
                val target = host.copy(folder = root.path)
                root.resolve("file.txt").writeText("private")
                val result = transport.exchange(target, resources = true)
                assertTrue(result.files.isEmpty())
                val stats = RemoteCopies(transport, root.resolve("storage")).resources(target)
                assertTrue(stats.diskTotal > 0)
                assertTrue(checkNotNull(stats.cores) > 0)
                if (System.getProperty("os.name").startsWith("Mac")) {
                    assertTrue(stats.freeOnly && checkNotNull(stats.memoryTotal) > 0)
                }
            } finally {
                root.deleteRecursively()
            }
            Unit
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun monitoringIsExplicitAndStopsOnFailureOrUserRequest() =
        runTest {
            val ports = PortForwards(this) { false }
            var reads = 0
            val model =
                EnvironmentModel(host, this, ports) {
                    reads++
                    if (reads == 3) error("offline")
                    sample
                }
            assertEquals(0, reads)
            model.dispatch(EnvironmentIntent.ToggleMonitor)
            model.dispatch(EnvironmentIntent.Refresh)
            runCurrent()
            assertEquals(1, reads)
            advanceTimeBy(15001)
            assertEquals(2, reads)
            model.dispatch(EnvironmentIntent.ToggleMonitor)
            advanceTimeBy(16000)
            assertEquals(2, reads)
            model.dispatch(EnvironmentIntent.ToggleMonitor)
            runCurrent()
            assertFalse(model.state.value.monitoring)
            assertTrue(model.state.value.error != null)
            assertEquals(sample, model.state.value.resources)
            model.dispatch(EnvironmentIntent.Refresh)
            runCurrent()
            assertNull(model.state.value.error)
            ports.shutdown()
        }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    @Test
    fun rejectsRestrictedProjectsAndOccupiedPorts() =
        runBlocking {
            var trusted = false
            val forwards = PortForwards(this) { trusted }
            try {
                val local = freePort()
                forwards.start(host, local, 80)
                withTimeout(5000) { forwards.state.first { it[local]?.error?.contains("Trust") == true } }
                trusted = true
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { occupied ->
                    forwards.start(host, occupied.localPort, 80)
                    withTimeout(5000) {
                        forwards.state.first { it[occupied.localPort]?.error?.contains("Cannot listen") == true }
                    }
                }
            } finally {
                forwards.shutdown()
            }
            assertTrue(forwards.state.value.isEmpty())
        }

    @Test
    fun retriesWhenServiceBecomesAvailableAndStopsWhileConnected() =
        runBlocking {
            val config = testConfig()
            assumeTrue(config != null, "Needs the loopback SSH forwarding fixture")
            val forwards =
                PortForwards(this, command = { endpoint, port ->
                    listOf("ssh", "-F", checkNotNull(config)) + endpoint.forwardCommand(port).drop(1)
                }) { true }
            val local = freePort()
            try {
                val remote =
                    Socket().use { reserved ->
                        reserved.bind(InetSocketAddress("127.0.0.1", 0))
                        forwards.start(host, local, reserved.localPort)
                        withTimeout(5000) { forwards.state.first { it[local]?.listening == true } }
                        Socket("127.0.0.1", local).use {
                            it.soTimeout = 10000
                            assertEquals(-1, it.getInputStream().read())
                        }
                        withTimeout(5000) { forwards.state.first { it[local]?.error != null } }
                        reserved.localPort
                    }
                ServerSocket(remote, 1, InetAddress.getByName("127.0.0.1")).use { service ->
                    service.soTimeout = 10000
                    Socket("127.0.0.1", local).use { client ->
                        client.soTimeout = 5000
                        service.accept().use { connection ->
                            connection.getOutputStream().write(65)
                            assertEquals(65, client.getInputStream().read())
                            assertNull(forwards.state.value[local]?.error)
                            forwards.stop(local)
                            withTimeout(5000) { forwards.state.first { it.isEmpty() } }
                            assertEquals(-1, client.getInputStream().read())
                        }
                    }
                }
            } finally {
                forwards.shutdown()
            }
            Unit
        }

    @Test
    fun servesTwoClientsOverSshAndReleasesPortsWhenProjectCloses() =
        runBlocking {
            val config = testConfig()
            val root = createTempDirectory("ssh-service").toFile().canonicalFile
            val terminal = TerminalViewModel(defaultWorkingDirectory = root.path)
            val target = host.copy(folder = root.path)
            val forwards =
                PortForwards(this, command = { endpoint, port ->
                    if (config == null) {
                        listOf("cat")
                    } else {
                        listOf("ssh", "-F", config) + endpoint.forwardCommand(port).drop(1)
                    }
                }) { true }
            try {
                val local = freePort()
                val remote =
                    if (config == null) {
                        3000
                    } else {
                        root.resolve("echo.py").writeText(ECHO)
                        val job = RemoteCommand("Echo", root.path, listOf("python3", "-u", "echo.py"))
                        val profile = target.terminal(job)
                        val fixture = profile.copy(arguments = "-F\n$config\n" + profile.arguments)
                        terminal.dispatch(TerminalIntent.CreateTerminal(name = profile.name, profile = fixture))
                        val tab =
                            withTimeout(15000) {
                                terminal.state.first {
                                    it.tabs.any { tab -> tab.lines.any { line -> "Listening" in line } }
                                }
                            }.services().single()
                        assertTrue(tab.running)
                        root
                            .resolve("port")
                            .readText()
                            .trim()
                            .toInt()
                    }
                forwards.start(target, local, remote)
                withTimeout(5000) { forwards.state.first { it[local]?.listening == true } }
                forwards.start(target, local, 1)
                assertEquals(remote, forwards.state.value[local]?.remote)
                Socket("127.0.0.1", local).use { first ->
                    Socket("127.0.0.1", local).use { second ->
                        for (socket in listOf(first, second, first)) {
                            socket.soTimeout = 10000
                            val payload = ByteArray(17000) { it.toByte() }
                            socket.getOutputStream().write(payload)
                            assertContentEquals(payload, socket.getInputStream().readNBytes(payload.size))
                        }
                        assertEquals(2, forwards.state.value[local]?.clients)
                        withTimeout(5000) { forwards.shutdown() }
                        assertEquals(-1, first.getInputStream().read())
                    }
                }
                assertTrue(forwards.state.value.isEmpty())
                if (config != null) {
                    val service =
                        terminal.state.value
                            .services()
                            .single()
                    terminal.dispatch(TerminalIntent.CloseTerminal(service.tab))
                    withTimeout(10000) {
                        terminal.state.first { it.tabs.isEmpty() }
                        while (!root.resolve("closed").exists()) delay(50)
                    }
                }
            } finally {
                forwards.shutdown()
                terminal.dispose()
                root.deleteRecursively()
            }
            Unit
        }

    private companion object {
        const val ECHO = """
import signal, socketserver, sys
def stop(*args):
    open('closed', 'w').close()
    sys.exit(0)
signal.signal(signal.SIGHUP, stop)
class Echo(socketserver.BaseRequestHandler):
    def handle(self):
        while True:
            data = self.request.recv(4096)
            if not data:
                return
            self.request.sendall(data)
with socketserver.ThreadingTCPServer(('127.0.0.1', 0), Echo) as server:
    with open('port', 'w') as f:
        f.write(str(server.server_address[1]))
    print('Listening')
    server.serve_forever()
"""
    }
}
