package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteMonitorTest {
    private suspend fun RemoteModel.idle(): ExplorerState =
        checkNotNull(state.first { it.explorer?.busy == null && it.explorer?.monitor?.checking != true }.explorer)

    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return idle()
    }

    private suspend fun RemoteModel.openFile(): ExplorerState {
        step(ExplorerIntent.Open)
        return step(ExplorerIntent.Preview("file"))
    }

    @Test
    fun pageChangesAreMetadataOnlyAndRefreshPreservesSelection() =
        withExplorer { scope ->
            val file = remote.resolve("file").apply { writeText("one") }
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ExplorerIntent.Pick("file", true))
            assertFalse(model.step(MonitorIntent.Tick).monitor.folderChanged)
            file.writeText("two")
            assertTrue(model.step(MonitorIntent.Tick).monitor.folderChanged)
            val added = remote.resolve("extra").apply { writeText("new") }
            val notice = model.step(MonitorIntent.Tick)
            assertEquals(1, notice.page?.total)
            assertTrue(notice.monitor.folderChanged)
            val refreshed = model.step(ExplorerIntent.Refresh)
            assertEquals(2, refreshed.page?.total)
            assertEquals(mapOf("file" to 3), refreshed.selected)
            assertFalse(refreshed.monitor.folderChanged)
            assertTrue(added.delete())
            assertTrue(model.step(MonitorIntent.Tick).monitor.folderChanged)
            assertTrue(host.reads().isEmpty())
            assertFalse(storage.exists())
        }

    @Test
    fun externalEditDuringTypingDoesNotReplaceNewerDraftOrReadTextOnTick() =
        withExplorer { scope ->
            val file = remote.resolve("file").apply { writeText("one") }
            val model = model(scope)
            model.openFile()
            model.step(RemoteEditIntent.Start)
            model.step(RemoteEditIntent.Type("partial"))
            val count = host.requests.size
            host.pauseStatus = true
            model.dispatch(MonitorIntent.Tick)
            host.waiting.await()
            model.dispatch(MonitorIntent.Tick)
            model.dispatch(MonitorIntent.Check)
            model.dispatch(RemoteEditIntent.Type("whole draft"))
            file.writeText("two")
            host.release.complete(Unit)
            val stale = model.idle()
            assertTrue(stale.fileChanged)
            assertEquals("whole draft", stale.edit?.text)
            assertEquals("one", stale.preview?.text)
            assertEquals(count + 1, host.requests.size)
            assertEquals(listOf("file"), host.reads())
            val comparison = model.step(MonitorIntent.Compare)
            assertEquals("two", comparison.comparison?.text)
            assertEquals("whole draft", comparison.edit?.text)
            assertEquals("one", model.step(ExplorerIntent.Back).preview?.text)
            model.step(MonitorIntent.Compare)
            val updated = model.step(MonitorIntent.Load)
            assertEquals("two", updated.preview?.text)
            assertEquals("whole draft", updated.edit?.text)
            assertFalse(updated.fileChanged)
            assertEquals(0, host.uploads)
            assertFalse(storage.exists())
        }

    @Test
    fun reviewThatChangedAgainCannotSaveOrAcceptAnOutdatedBase() =
        withExplorer { scope ->
            val file = remote.resolve("file").apply { writeText("one") }
            val model = model(scope)
            model.openFile()
            model.step(RemoteEditIntent.Start)
            model.step(RemoteEditIntent.Type("draft"))
            model.step(RemoteEditIntent.Review)
            file.writeText("two")
            assertTrue(model.step(MonitorIntent.Tick).fileChanged)
            model.step(RemoteEditIntent.Save)
            model.step(RemoteEditIntent.AcceptLatest)
            assertEquals(0, host.uploads)
            model.step(MonitorIntent.Compare)
            val edit = model.step(MonitorIntent.Load)
            assertNull(edit.edit?.latest)
            assertEquals("two", edit.preview?.text)
            assertEquals("draft", edit.edit?.text)
            model.step(RemoteEditIntent.Review)
            host.allowUpload = true
            val saved = model.step(RemoteEditIntent.Save)
            assertEquals("draft", saved.preview?.text)
            assertFalse(model.step(MonitorIntent.Tick).fileChanged)
            assertEquals(1, host.uploads)
        }

    @Test
    fun cancellationOnNavigationAndDisableCannotPublishOldStatus() =
        withExplorer { scope ->
            remote.resolve("file").writeText("one")
            remote.resolve("other").writeText("two")
            val model = model(scope)
            model.openFile()
            host.pauseStatus = true
            model.dispatch(MonitorIntent.Tick)
            host.waiting.await()
            model.step(MonitorIntent.Enable(false))
            val count = host.requests.size
            model.step(MonitorIntent.Tick)
            assertEquals(count, host.requests.size)
            model.step(MonitorIntent.Enable(true))
            model.dispatch(MonitorIntent.Check)
            model.step(ExplorerIntent.Back)
            val next = model.step(ExplorerIntent.Preview("other"))
            host.release.complete(Unit)
            assertEquals("other", next.preview?.path)
            assertFalse(next.monitor.checking)
            assertNull(next.monitor.status)
            assertFalse(model.step(MonitorIntent.Tick).fileChanged)
        }

    @Test
    fun missingOrLinkedFileLeavesDraftAvailableAndRecoveryIsExplicit() =
        withExplorer { scope ->
            val file = remote.resolve("file").apply { writeText("one") }
            val model = model(scope)
            model.openFile()
            model.step(RemoteEditIntent.Start)
            model.step(RemoteEditIntent.Type("draft"))
            assertTrue(file.delete())
            val missing = model.step(MonitorIntent.Tick)
            assertTrue(missing.fileChanged)
            assertNull(missing.monitor.status?.version)
            assertNull(model.step(MonitorIntent.Compare).comparison)
            val outside = root.resolve("outside").apply { writeText("private") }
            Files.createSymbolicLink(file.toPath(), outside.toPath())
            val linked = model.step(MonitorIntent.Check)
            assertNull(linked.monitor.status?.version)
            assertEquals("draft", linked.edit?.text)
            assertEquals(listOf("file"), host.reads())
            model.step(RemoteEditIntent.Keep)
            assertEquals("draft", copies.editHistory(target, remote.path, "file").single().text)
            assertEquals("private", outside.readText())
            assertEquals(0, host.uploads)
        }

    @Test
    fun networkFailurePausesPollingAndRetryPreservesTheWarningAndDraft() =
        withExplorer { scope ->
            val file = remote.resolve("file").apply { writeText("one") }
            val model = model(scope)
            model.openFile()
            model.step(RemoteEditIntent.Start)
            model.step(RemoteEditIntent.Type("draft"))
            file.writeText("two")
            model.step(MonitorIntent.Tick)
            host.failStatus = true
            val failed = model.step(MonitorIntent.Tick)
            assertTrue(failed.monitor.failed)
            assertTrue(failed.fileChanged)
            val count = host.requests.size
            model.step(MonitorIntent.Tick)
            assertEquals(count, host.requests.size)
            host.failStatus = false
            val checked = model.step(MonitorIntent.Check)
            assertFalse(checked.monitor.failed)
            assertNotNull(checked.monitor.checkedAt)
            assertTrue(checked.fileChanged)
            assertEquals("draft", checked.edit?.text)
        }

    @Test
    fun searchAndHistoryStayIdleAndDisabledWatchSurvivesNavigation() =
        withExplorer { scope ->
            remote.resolve("file").writeText("hello")
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(MonitorIntent.Enable(false))
            model.step(ExplorerIntent.Preview("file"))
            assertFalse(model.step(MonitorIntent.Tick).monitor.enabled)
            assertEquals(2, host.requests.size)
            model.step(MonitorIntent.Enable(true))
            model.step(RemoteEditIntent.History)
            model.step(MonitorIntent.Tick)
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Back)
            model.step(SearchIntent.Open)
            model.step(MonitorIntent.Tick)
            model.step(MonitorIntent.Check)
            assertEquals(2, host.requests.size)
            assertFalse(storage.exists())
        }

    @Test
    fun replacingAReviewedFileWithIdenticalTextStillBlocksSavingWithMonitoringOff() =
        withExplorer { scope ->
            val file = remote.resolve("file").apply { writeText("one") }
            val model = model(scope)
            model.openFile()
            model.step(MonitorIntent.Enable(false))
            model.step(RemoteEditIntent.Start)
            model.step(RemoteEditIntent.Type("draft"))
            model.step(RemoteEditIntent.Review)
            assertTrue(file.renameTo(remote.resolve("previous")))
            file.writeText("one")
            host.allowUpload = true
            val result = model.step(RemoteEditIntent.Save)
            assertTrue(assertNotNull(result.error).contains("changed"))
            assertEquals("draft", result.edit?.text)
            assertEquals("one", file.readText())
            assertEquals(1, host.uploads)
        }

    @Test
    fun checkPathRequiresAnAllowedRelativePathAndPinnedRoot() =
        withExplorer {
            val transport = SshTransport(host)
            for (path in listOf("../other", "/file", ".git/config", "private.pem")) {
                assertFailsWith<IllegalArgumentException> {
                    transport.exchange(target, resolved = remote.path, checkPath = path)
                }
            }
            assertFailsWith<IllegalArgumentException> { transport.exchange(target, checkPath = "file") }
            assertTrue(host.requests.isEmpty())
            assertFailsWith<IllegalStateException> {
                transport.exchange(target, resolved = root.path, checkPath = "file")
            }
        }
}
