package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteDashboardTest {
    @Test
    fun leavingCancelsActiveAndQueuedChecksForOlderWorkspaces() =
        runBlocking {
            val root = createTempDirectory("dashboard-cancel").toFile().canonicalFile
            val started = AtomicInteger()
            val finished = AtomicInteger()
            val threeRunning = CompletableDeferred<Unit>()
            val executor =
                object : ProcessExecutor by JvmProcessExecutor() {
                    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
                        if (started.incrementAndGet() == 3) threeRunning.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            finished.incrementAndGet()
                        }
                    }
                }
            val dialog = Job(coroutineContext[Job])
            try {
                val copies = RemoteCopies(SshTransport(executor), root)
                repeat(6) { index ->
                    val target = SshEndpoint("fixture", "/project$index")
                    val directory = copies.directory(target)
                    directory.mkdirs()
                    val metadata = directory.parentFile.resolve("connection.json")
                    metadata.writeText(
                        """{"endpoint":{"host":"fixture","folder":"${target.folder}"},"resolved":"${target.folder}"}""",
                    )
                }
                val model =
                    DashboardModel(copies, CoroutineScope(coroutineContext + dialog)) { error("Unexpected open") }
                model.load(null)
                assertEquals(6, model.state.value.workspaces.size)
                assertTrue(
                    model.state.value.workspaces
                        .all { it.summary == null },
                )
                assertEquals(0, started.get())
                model.dispatch(DashboardIntent.CheckAll)
                model.dispatch(DashboardIntent.CheckAll)
                withTimeout(5000) { threeRunning.await() }
                assertEquals(6, model.state.value.checks.size)
                dialog.cancelAndJoin()
                assertEquals(3, started.get())
                assertEquals(3, finished.get())
            } finally {
                dialog.cancelAndJoin()
                root.deleteRecursively()
            }
        }

    @Test
    fun reviewSurvivesReopeningAndProbeDoesNotReadFilesOrUpdateCounts() =
        runBlocking {
            val transport = SshTransport(TestHost(testConfig()))
            val root = createTempDirectory("dashboard-review").toFile().canonicalFile
            try {
                val remote = root.resolve("remote").apply { mkdir() }
                val storage = root.resolve("storage")
                val copies = RemoteCopies(transport, storage)
                val target = SshEndpoint("fixture", remote.path)
                remote.resolve("both").writeText("original")
                remote.resolve("removed").writeText("original")
                copies.download(copies.compare(target)) { false }
                val local = copies.directory(target)
                local.resolve("both").writeText("local")
                local.resolve("added").writeText("added locally")
                remote.resolve("both").writeText("remote")
                remote.resolve("removed").delete()
                remote.resolve("incoming").writeText("new")
                val plan = copies.compare(target)
                val summary = checkNotNull(RemoteCopies(transport, storage).overview().single().summary)
                assertEquals(SyncSummary(summary.checkedAt, 1, 1, 1, 1, 0), summary)
                val probe = transport.exchange(target, probe = true)
                assertTrue(probe.files.isEmpty())
                assertEquals(remote.path, probe.resolved)
                assertEquals(summary, copies.overview().single().summary)
                copies.download(plan) { false }
                val after = checkNotNull(copies.overview().single().summary)
                assertEquals(summary.copy(checkedAt = after.checkedAt, incoming = 0), after)
                copies.upload(plan, plan.changes.single { it.direction == SyncDirection.PUSH }) { false }
                assertNull(copies.overview().single().summary)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun checksOnlyMatchingFoldersAndRejectsChangedRoots() =
        runBlocking {
            val transport = SshTransport(TestHost(testConfig()))
            val root = createTempDirectory("dashboard-checks").toFile().canonicalFile
            try {
                val copies = RemoteCopies(transport, root.resolve("storage"))
                val targets =
                    listOf("alpha", "beta").map {
                        val remote = root.resolve(it).apply { mkdir() }
                        val target = SshEndpoint("fixture", remote.path)
                        copies.download(copies.compare(target)) { false }
                        target
                    }
                val beta = targets.last()
                val path = copies.localPath(beta)
                val model = DashboardModel(copies, this) { error("Unexpected open") }
                model.load(path)
                assertEquals(
                    beta,
                    model.state.value.workspaces
                        .first()
                        .target,
                )
                assertTrue(
                    model.state.value.checks
                        .isEmpty(),
                )
                model.dispatch(DashboardIntent.Search("BETA"))
                model.dispatch(DashboardIntent.CheckAll)
                val result = withTimeout(15000) { model.state.first { !it.checking } }
                assertEquals(setOf(beta), result.checks.keys)
                assertNull(result.checks.getValue(beta).failure)
                root.resolve("beta").delete()
                Files.createSymbolicLink(root.resolve("beta").toPath(), root.resolve("alpha").toPath())
                assertFailsWith<IllegalStateException> { copies.checkConnection(beta) }
                val directory = copies.directory(beta)
                assertTrue(directory.delete())
                assertFalse(copies.overview().first { it.target == beta }.available)
                Files.createSymbolicLink(directory.toPath(), root.resolve("alpha").toPath())
                assertFailsWith<IllegalStateException> { copies.localPath(beta) }
                assertEquals(listOf(targets.first()), copies.saved())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun resumeRequiresMatchingAdapterAndNeverCreatesAnotherSession() =
        runBlocking {
            ChatFixture(this).use { fixture ->
                val chat = fixture.model()
                try {
                    withTimeout(15000) {
                        chat.state.first { it.status == ChatStatus.OFFLINE }
                        chat.dispatch(ChatIntent.Adapter(fixture.adapter.path))
                        chat.dispatch(ChatIntent.Connect)
                        chat.state.first { it.status == ChatStatus.READY }
                        chat.dispatch(ChatIntent.Disconnect)
                        chat.state.first { it.status == ChatStatus.OFFLINE && it.canResume }
                        chat.dispatch(ChatIntent.Adapter("other"))
                        chat.state.first { !it.canResume }
                        chat.dispatch(ChatIntent.Resume)
                        chat.dispatch(ChatIntent.Adapter(fixture.adapter.path))
                        chat.state.first { it.canResume }
                        chat.dispatch(ChatIntent.Resume)
                        chat.state.first { it.status == ChatStatus.READY }
                        assertEquals(listOf("initialize", "session/new", "initialize", "session/load"), fixture.events)
                    }
                } finally {
                    chat.shutdown()
                }
            }
            Unit
        }
}
