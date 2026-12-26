package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Stop one upload at the transport boundary so cancellation and lost replies are deterministic. */
internal class QueueHost(
    private val host: TestHost,
) : ProcessExecutor by host {
    var pause: String? = null
    var lostReply: String? = null
    val started = CompletableDeferred<Unit>()
    val proceed = CompletableDeferred<Unit>()
    val sent = CopyOnWriteArrayList<String>()

    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
        val request = Json.parseToJsonElement(checkNotNull(config.standardInput)).jsonObject
        val upload = request["upload"] as? JsonObject ?: return host.executeRaw(config)
        val path = upload.getValue("path").jsonPrimitive.content
        if (path == pause) {
            started.complete(Unit)
            proceed.await()
        }
        sent.add(path)
        val result = host.executeRaw(config)
        if (path != lostReply) return result
        check(result.getOrThrow().isSuccess)
        return Result.failure(IOException("lost acknowledgement"))
    }
}

internal class QueueFixture(
    root: File,
    config: String?,
) {
    val host = QueueHost(TestHost(config))
    val copies = RemoteCopies(SshTransport(host), root.resolve("storage"))
    val remote = root.resolve("shop").apply { mkdir() }
    val target = SshEndpoint("fixture", remote.path)
    val local = copies.directory(target)
    val dirty = mutableSetOf<String>()
    val reloaded = mutableListOf<String>()

    suspend fun prepare() {
        for (name in listOf("a.kt", "b.kt", "c.kt", "conflict.kt", "missing.kt")) remote.resolve(name).writeText("base")
        copies.download(copies.compare(target)) { false }
        for (name in listOf("a.kt", "b.kt", "c.kt", "conflict.kt")) local.resolve(name).writeText("local $name")
        remote.resolve("conflict.kt").writeText("remote")
        remote.resolve("missing.kt").delete()
        remote.resolve("d.kt").writeText("incoming")
    }

    fun model(scope: CoroutineScope) =
        RemoteModel(copies, scope, { it.name in dirty }, { _, files -> reloaded.addAll(files.map { it.name }) }) {
            _,
            _,
            ->
            error("The queue should not open a project")
        }.also { it.dispatch(RemoteIntent.Edit(target)) }

    suspend fun start(scope: CoroutineScope): RemoteModel {
        val model = model(scope)
        model.dispatch(RemoteIntent.Compare)
        model.state.first { it.busy == null }
        model.dispatch(QueueIntent.Open)
        model.dispatch(QueueIntent.Group(SyncDirection.PUSH, true))
        return model
    }
}

internal fun withQueue(block: suspend QueueFixture.(CoroutineScope) -> Unit) {
    val config = testConfig()
    val root = createTempDirectory("queue-ssh").toFile().canonicalFile
    try {
        runBlocking {
            withTimeout(45000) {
                val fixture = QueueFixture(root, config)
                fixture.prepare()
                fixture.block(this)
            }
        }
    } finally {
        root.deleteRecursively()
    }
}

class RemoteQueueTest {
    private suspend fun RemoteModel.finished(): QueueState =
        checkNotNull(state.first { it.queue?.phase == QueuePhase.FINISHED }.queue)

    @Test
    fun freezesReviewedSelectionAndOnlyTransfersEligibleFiles() =
        withQueue { scope ->
            val model = start(scope)
            model.dispatch(QueueIntent.Pick("b.kt", false))
            model.dispatch(QueueIntent.Pick("conflict.kt", true))
            model.dispatch(QueueIntent.Pick("missing.kt", true))
            model.dispatch(QueueIntent.Group(SyncDirection.PULL, true))
            model.dispatch(QueueIntent.Start)
            assertTrue(host.sent.isEmpty())
            model.dispatch(QueueIntent.Review)
            model.dispatch(QueueIntent.Pick("b.kt", true))
            assertEquals(
                setOf("a.kt", "c.kt", "d.kt"),
                model.state.value.queue
                    ?.selected,
            )
            model.dispatch(QueueIntent.Start)
            val final = model.finished()
            assertTrue(final.entries.all { it.status == TransferStatus.DONE })
            assertEquals(listOf("a.kt", "c.kt"), host.sent.toList())
            assertEquals("base", remote.resolve("b.kt").readText())
            assertEquals("remote", remote.resolve("conflict.kt").readText())
            assertFalse(remote.resolve("missing.kt").exists())
            assertEquals("incoming", local.resolve("d.kt").readText())
            assertEquals(listOf("d.kt"), reloaded)
            assertTrue(copies.pending(target).isEmpty())
            model.dispatch(QueueIntent.Back)
            val reviewed = model.state.first { it.busy == null }.plan
            assertEquals(listOf("b.kt", "conflict.kt", "missing.kt"), reviewed?.changes?.map { it.path })
        }

    @Test
    fun cancellingInterruptsOnlyActiveFileAndResumeSkipsIt() =
        withQueue { scope ->
            host.pause = "b.kt"
            val model = start(scope)
            model.dispatch(QueueIntent.Review)
            model.dispatch(QueueIntent.Start)
            host.started.await()
            model.dispatch(QueueIntent.Start)
            model.dispatch(RemoteIntent.Compare)
            model.dispatch(QueueIntent.Cancel)
            val stopped = model.finished()
            assertEquals(
                listOf(TransferStatus.DONE, TransferStatus.INTERRUPTED, TransferStatus.CANCELLED),
                stopped.entries.map { it.status },
            )
            assertEquals("b.kt", copies.pending(target).single().path)
            assertEquals(listOf("a.kt"), host.sent.toList())
            model.dispatch(QueueIntent.Resume)
            assertEquals(TransferStatus.INTERRUPTED, model.finished().entries[1].status)
            assertEquals(listOf("a.kt", "c.kt"), host.sent.toList())
            host.proceed.complete(Unit)
            model.dispatch(QueueIntent.Retry("b.kt"))
            assertTrue(model.finished().entries.all { it.status == TransferStatus.DONE })
            assertEquals(listOf("a.kt", "c.kt", "b.kt"), host.sent.toList())
            assertTrue(copies.pending(target).isEmpty())
        }

    @Test
    fun lostReplyIsReconciledWithoutRepeatingSuccessfulUploads() =
        withQueue { scope ->
            host.lostReply = "b.kt"
            val model = start(scope)
            model.dispatch(QueueIntent.Review)
            model.dispatch(QueueIntent.Start)
            val final = model.finished()
            assertEquals(
                listOf(TransferStatus.DONE, TransferStatus.FAILED, TransferStatus.DONE),
                final.entries.map { it.status },
            )
            assertEquals("local b.kt", remote.resolve("b.kt").readText())
            model.dispatch(QueueIntent.Retry("a.kt"))
            model.dispatch(QueueIntent.Retry("b.kt"))
            assertTrue(model.finished().entries.all { it.status == TransferStatus.DONE })
            assertEquals(listOf("a.kt", "b.kt", "c.kt"), host.sent.toList())
            assertTrue(copies.pending(target).isEmpty())
        }

    @Test
    fun incomingAndOutgoingDriftAndDirtyEditorsFailIndependently() =
        withQueue { scope ->
            val model = start(scope)
            model.dispatch(QueueIntent.Group(SyncDirection.PULL, true))
            model.dispatch(QueueIntent.Review)
            local.resolve("a.kt").writeText("edited after review")
            remote.resolve("b.kt").writeText("server change")
            dirty.add("c.kt")
            remote.resolve("d.kt").writeText("incoming changed")
            model.dispatch(QueueIntent.Start)
            assertTrue(model.finished().entries.all { it.status == TransferStatus.FAILED && it.error != null })
            dirty.clear()
            for (name in listOf("a.kt", "b.kt", "c.kt", "d.kt")) {
                model.dispatch(QueueIntent.Retry(name))
                val result = model.finished().entries.single { it.change.path == name }
                assertEquals(if (name == "c.kt") TransferStatus.DONE else TransferStatus.FAILED, result.status)
            }
            assertEquals("base", remote.resolve("a.kt").readText())
            assertEquals("server change", remote.resolve("b.kt").readText())
            assertEquals("local c.kt", remote.resolve("c.kt").readText())
            assertFalse(local.resolve("d.kt").exists())
        }

    @Test
    fun rejectsConflictsAndGrowthPastWorkspaceLimit() =
        withQueue { scope ->
            val model = model(scope)
            val plan = copies.compare(target)
            val conflict = plan.changes.first { it.needsResolution }
            assertFailsWith<IllegalArgumentException> { copies.transfer(plan, conflict, false) { false } }
            model.state.value = RemoteState(target, plan = plan.copy(remoteSizes = mapOf("large" to MAX_TOTAL_BYTES)))
            model.dispatch(QueueIntent.Open)
            model.dispatch(QueueIntent.Group(SyncDirection.PUSH, true))
            model.dispatch(QueueIntent.Review)
            assertNotNull(
                model.state.value.queue
                    ?.problem,
            )
            model.dispatch(QueueIntent.Start)
            assertTrue(host.sent.isEmpty())
        }
}
