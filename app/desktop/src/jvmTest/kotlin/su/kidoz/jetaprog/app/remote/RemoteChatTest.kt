package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class ChatFixture(
    private val scope: CoroutineScope,
) : AutoCloseable {
    private val config = testConfig()
    private val root = createTempDirectory("ssh-agent").toFile().canonicalFile
    val remote = root.resolve("shop O'Brien").apply { mkdir() }
    val host = SshEndpoint("fixture", remote.path)
    val adapter =
        remote.resolve("agent's adapter").apply {
            writeText(checkNotNull(ChatFixture::class.java.getResource("/ssh/agent.py")).readText())
            check(setExecutable(true))
        }
    val reference = File(root, "private/ssh-agent.json")
    private val pid = root.resolve("child.pid")

    fun interruptTransport() {
        val child = ProcessHandle.of(pid.readText().trim().toLong()).orElseThrow()
        check(child.parent().orElseThrow().pid() == ProcessHandle.current().pid())
        check(child.destroy())
    }

    val events: List<String> get() =
        remote
            .resolve("events")
            .takeIf { it.exists() }
            ?.readLines()
            .orEmpty()

    fun model(
        trusted: Boolean = true,
        delays: List<Long> = listOf(100L, 150L),
    ): RemoteChat =
        RemoteChat(
            host,
            scope,
            reference,
            trust = { trusted },
            command = {
                val args = host.agentCommand(it)
                check("-T" in args && "-tt" !in args && "ServerAliveInterval=15" in args)
                check("StrictHostKeyChecking=yes" in args && "BatchMode=yes" in args)
                val child =
                    if (config == null) {
                        listOf("/bin/sh", "-c", args.last())
                    } else {
                        listOf("ssh", "-F", config) + args.drop(1)
                    }
                val record = "echo \$\$ > \"\$1\"; shift; exec \"\$@\""
                listOf("/bin/sh", "-c", record, "fixture", pid.path) + child
            },
            backoff = delays,
        )

    override fun close() {
        root.deleteRecursively()
    }
}

private suspend fun RemoteChat.await(predicate: (RemoteChatState) -> Boolean): RemoteChatState =
    withTimeoutOrNull(15000) { state.first(predicate) } ?: error("Unexpected chat state " + state.value)

private suspend fun RemoteChat.open(fixture: ChatFixture) {
    await { it.status == ChatStatus.OFFLINE }
    dispatch(ChatIntent.Adapter(fixture.adapter.path))
    dispatch(ChatIntent.Connect)
    await { it.status == ChatStatus.READY }
}

private fun RemoteChat.send(text: String) {
    dispatch(ChatIntent.Draft(text))
    dispatch(ChatIntent.Send)
}

class RemoteChatTest {
    @Test
    fun idleTransportLossReattachesInBackgroundAndKeepsUnsentDraft() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val model = fixture.model(delays = listOf(400L, 400L))
                try {
                    model.open(fixture)
                    model.dispatch(ChatIntent.Show(false))
                    model.dispatch(ChatIntent.Draft("not sent"))
                    fixture.interruptTransport()
                    model.await { it.status == ChatStatus.RECONNECTING }
                    val state = model.await { it.status == ChatStatus.READY }
                    assertEquals("not sent", state.draft)
                    assertFalse(state.remote)
                    assertEquals(listOf("initialize", "session/new", "initialize", "session/load"), fixture.events)
                    fixture.remote.resolve("reject").writeText("")
                    fixture.interruptTransport()
                    model.await { it.status == ChatStatus.OFFLINE && it.notice?.contains("unavailable") == true }
                    assertEquals(1, fixture.events.count { it == "session/new" })
                } finally {
                    model.shutdown()
                }
            }
            Unit
        }

    @Test
    fun reloadsAfterDropWithoutResubmittingAndDoesNotConnectOnProjectOpen() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val model = fixture.model()
                try {
                    model.open(fixture)
                    model.send("first")
                    model.await { it.status == ChatStatus.READY && it.lines.lastOrNull()?.text == "Reply first" }
                    model.dispatch(ChatIntent.Show(false))
                    model.send("drop")
                    val restored =
                        model.await { it.status == ChatStatus.READY && it.notice?.contains("interrupted") == true }
                    assertEquals(listOf("first", "Reply first"), restored.lines.map { it.text })
                    assertEquals(1, fixture.events.count { it == "prompt drop" })
                    assertEquals(1, fixture.events.count { it == "session/new" })
                    assertEquals(1, fixture.events.count { it == "session/load" })
                    assertFalse(fixture.reference.readText().contains("first"))
                } finally {
                    model.shutdown()
                }
                val reopened = fixture.model()
                try {
                    reopened.await { it.status == ChatStatus.OFFLINE && it.canResume }
                    assertEquals(2, fixture.events.count { it == "initialize" })
                    reopened.dispatch(ChatIntent.Connect)
                    val connected = reopened.await { it.status == ChatStatus.READY }
                    assertEquals("Reply first", connected.lines.last().text)
                    reopened.send("again")
                    reopened.await { it.lines.lastOrNull()?.text == "Reply again" }
                    assertEquals(2, fixture.events.count { it == "session/load" })
                } finally {
                    reopened.shutdown()
                }
            }
            Unit
        }

    @Test
    fun approvalIsExplicitAndCancellationKeepsTheSameConnection() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val model = fixture.model()
                try {
                    model.open(fixture)
                    for (allow in listOf(false, true)) {
                        model.send("permission")
                        val request = checkNotNull(model.await { it.approval != null }.approval)
                        assertEquals("Run tests", request.title)
                        assertEquals("once", request.allow)
                        model.dispatch(ChatIntent.Decide(request, allow))
                        val expected = if (allow) "Reply once" else "Reply denied"
                        model.await { it.status == ChatStatus.READY && it.lines.lastOrNull()?.text == expected }
                    }
                    model.send("permission")
                    val stopped = checkNotNull(model.await { it.approval != null }.approval)
                    model.dispatch(ChatIntent.Stop)
                    model.dispatch(ChatIntent.Decide(stopped, true))
                    val settled = model.await { it.status == ChatStatus.READY && it.approval == null }
                    assertEquals(1, settled.lines.count { it.text == "Reply once" })
                    model.send("wait")
                    model.await { it.lines.lastOrNull()?.text == "Waiting" }
                    model.dispatch(ChatIntent.Stop)
                    model.await { it.status == ChatStatus.READY && it.notice?.contains("cancelled") == true }
                    assertEquals(1, fixture.events.count { it == "initialize" })
                    assertEquals("cancel", fixture.events.last())
                } finally {
                    model.shutdown()
                }
            }
            Unit
        }

    @Test
    fun stopsRetryingWhenAdapterCannotRestoreOrWorkspaceIsRestricted() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val restricted = fixture.model(trusted = false)
                restricted.await { it.status == ChatStatus.OFFLINE }
                restricted.dispatch(ChatIntent.Connect)
                restricted.await { it.notice?.contains("Trust") == true }
                assertTrue(fixture.events.isEmpty())
                restricted.shutdown()
                fixture.remote.resolve("no-load").writeText("")
                val model = fixture.model()
                try {
                    model.open(fixture)
                    model.send("drop")
                    val last = model.await { it.status == ChatStatus.OFFLINE }
                    assertFalse(last.canResume)
                    assertEquals(1, fixture.events.count { it == "initialize" })
                } finally {
                    model.shutdown()
                }
            }
            Unit
        }

    @Test
    fun retriesAreBoundedAndDeliberateDisconnectCancelsBackoff() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val model = fixture.model()
                try {
                    model.open(fixture)
                    fixture.remote.resolve("unavailable").writeText("")
                    model.send("drop")
                    model.await { it.status == ChatStatus.OFFLINE }
                    assertEquals(3, fixture.events.count { it == "initialize" })
                    fixture.remote.resolve("unavailable").delete()
                    model.dispatch(ChatIntent.Connect)
                    model.await { it.status == ChatStatus.READY }
                    model.send("drop")
                    model.await { it.status == ChatStatus.RECONNECTING }
                    model.dispatch(ChatIntent.Disconnect)
                    model.await { it.status == ChatStatus.OFFLINE }
                    delay(400L)
                    assertEquals(4, fixture.events.count { it == "initialize" })
                } finally {
                    model.shutdown()
                }
            }
            Unit
        }
}
