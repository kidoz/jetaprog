package su.kidoz.jetaprog.app

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.gradle.GradleSyncState
import su.kidoz.jetaprog.app.gradle.ProjectGradle
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.viewmodel.debuggerFeature
import su.kidoz.jetaprog.build.gradle.GradleOutput
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.GradleTask
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionEvent
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionService
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.build.gradle.state.GradleIntent
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DebugSession
import su.kidoz.jetaprog.dap.service.DebugState
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class BuildDebugLifecycleTest {
    private val files = mockk<FileSystem>(relaxed = true)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun successfulImportAndShutdownNeverCreateThePanel() =
        runTest {
            val backend = mockk<GradleExecutionService>(relaxUnitFun = true)
            val gradle = ProjectGradle(backgroundScope, "/project", files, { true }) { backend }
            val model = GradleImportModel("sample")
            coEvery { backend.importModel("/project") } returns Result.success(model)
            val tools = assertNotNull(gradle.tools.activate())
            try {
                assertFalse(tools.syncInitialized)
                assertFalse(tools.panelInitialized)
                assertEquals(model, tools.sync.importModel().getOrThrow())
                assertEquals(GradleSyncState.Synchronized(0), gradle.syncState.value)
                gradle.hidePanel()
                assertFalse(tools.panelInitialized)
            } finally {
                gradle.tools.dispose()
            }
            assertFalse(tools.panelInitialized)
            assertNull(gradle.tools.activate())
            verify(exactly = 1) { backend.cancel() }
        }

    @Test
    fun directExecutionUsesOnlyTheBackendAndReviewedBuildsCreateOnlyThePanel() =
        runTest {
            val backend = mockk<GradleExecutionService>(relaxUnitFun = true)
            val gradle = ProjectGradle(backgroundScope, "/project", files, { true }) { backend }
            val project = GradleProject("/project")
            val finished = GradleExecutionEvent.Output(GradleOutput.BuildFinished(true, 0))
            every { backend.runTask(project, "verify", any(), any()) } returns flow { emit(finished) }
            try {
                gradle.state.value = gradle.state.value.copy(project = project)
                assertEquals(finished, gradle.runTask(project, "verify").single())
                val tools = assertNotNull(gradle.tools.current.value)
                assertFalse(tools.panelInitialized)
                assertFalse(tools.syncInitialized)
                val runId = assertNotNull(tools.panel.startReviewedTask("verify"))
                runCurrent()
                assertEquals(runId, gradle.state.value.runId)
                assertTrue(assertNotNull(gradle.state.value.lastBuildResult).success)
                assertTrue(tools.panelInitialized)
                assertFalse(tools.syncInitialized)
                coVerify(exactly = 0) { backend.discoverTasks(any()) }
            } finally {
                gradle.tools.dispose()
            }
        }

    @Test
    fun gradleKeepsTrustAndHistoryButReleasesBackendAfterReportCollection() =
        runTest {
            var approvals = 0
            val finishReports = CompletableDeferred<Unit>()
            val first = mockk<GradleExecutionService>(relaxUnitFun = true)
            val second = mockk<GradleExecutionService>(relaxUnitFun = true)
            val backends = listOf(first, second).iterator()
            val gradle =
                ProjectGradle(backgroundScope, "/project", files, {
                    approvals++
                    true
                }) { backends.next() }
            val project = GradleProject("/project")
            every { first.runTask(any(), any(), any(), any()) } returns
                flow {
                    emit(GradleExecutionEvent.Output(GradleOutput.BuildFinished(true, 0)))
                    finishReports.await()
                }
            coEvery { first.discoverTasks(project) } returns Result.success(project)
            coEvery { second.discoverTasks(project) } returns Result.success(project)
            try {
                gradle.cancel()
                gradle.showPanel()
                assertNull(gradle.tools.current.value)
                gradle.state.value = gradle.state.value.copy(project = project)
                gradle.showPanel()
                val tools = assertNotNull(gradle.tools.current.value)
                assertTrue(gradle.state.value.isVisible)
                assertTrue(tools.panelInitialized)
                assertFalse(tools.syncInitialized)
                val firstPanel = tools.panel
                firstPanel.dispatch(GradleIntent.AddFavorite("verify"))
                firstPanel.dispatch(GradleIntent.RunTask("verify"))
                gradle.hidePanel()
                assertFalse(gradle.state.value.isVisible)
                advanceTimeBy(6.minutes)
                assertFalse(gradle.state.value.isRunning)
                assertSame(tools, gradle.tools.current.value)
                assertEquals("Gradle (running)", gradle.tools.description("Gradle"))
                finishReports.complete(Unit)
                runCurrent()
                advanceTimeBy(4.minutes)
                gradle.tools.setIdleDelay(0.minutes)
                advanceTimeBy(6.minutes)
                assertSame(tools, gradle.tools.current.value)
                assertEquals("Gradle (idle, kept loaded)", gradle.tools.description("Gradle"))
                gradle.tools.setIdleDelay(2.minutes)
                advanceTimeBy(1.minutes)
                assertSame(tools, gradle.tools.current.value)
                advanceTimeBy(1.minutes)
                runCurrent()
                assertNull(gradle.tools.current.value)
                verify(exactly = 1) { first.cancel() }
                gradle.hidePanel()
                assertNull(gradle.tools.current.value)
                gradle.showPanel()
                val reopened = assertNotNull(gradle.tools.current.value)
                assertNotSame(firstPanel, reopened.panel)
                firstPanel.dispatch(GradleIntent.RemoveFavorite("verify"))
                runCurrent()
                assertFalse(tools.syncInitialized)
                assertFalse(reopened.syncInitialized)
                assertTrue("verify" in reopened.panel.state.value.favoriteTasks)
                assertTrue(assertNotNull(reopened.panel.state.value.lastBuildResult).success)
                assertTrue(reopened.panel.state.value.tasksDiscovered)
                coVerify(exactly = 1) { first.discoverTasks(project) }
                coVerify(exactly = 0) { second.discoverTasks(any()) }
                reopened.panel.dispatch(GradleIntent.RefreshTasks)
                coVerify(exactly = 1) { second.discoverTasks(project) }
                assertEquals(1, approvals)
                advanceTimeBy(6.minutes)
                assertSame(reopened, gradle.tools.current.value)
            } finally {
                gradle.tools.dispose()
            }
        }

    @Test
    fun modelImportLeavesTasksColdUntilPanelOpensAndReopensShareDiscovery() =
        runTest {
            val backend = mockk<GradleExecutionService>(relaxUnitFun = true)
            val gradle = ProjectGradle(backgroundScope, "/project", files, { true }) { backend }
            val project = GradleProject("/project")
            val discovered = project.copy(tasks = listOf(GradleTask(":verify", "verify")))
            val release = CompletableDeferred<Unit>()
            coEvery { backend.importModel(any()) } returns Result.failure(IllegalStateException("Import failed"))
            coEvery { backend.discoverTasks(project) } coAnswers {
                release.await()
                Result.success(discovered)
            }
            try {
                gradle.state.value = gradle.state.value.copy(project = project)
                val tools = assertNotNull(gradle.tools.activate())
                assertTrue(tools.sync.importModel().isFailure)
                assertFalse(tools.panelInitialized)
                coVerify(exactly = 0) { backend.discoverTasks(any()) }

                gradle.showPanel()
                gradle.hidePanel()
                advanceTimeBy(6.minutes)
                assertSame(tools, gradle.tools.current.value)
                gradle.showPanel()
                tools.panel.dispatch(GradleIntent.RefreshTasks)
                release.complete(Unit)
                runCurrent()
                assertEquals(discovered, gradle.state.value.project)
                assertTrue(gradle.state.value.tasksDiscovered)
                gradle.hidePanel()
                gradle.showPanel()
                coVerify(exactly = 1) { backend.discoverTasks(any()) }
            } finally {
                gradle.tools.dispose()
            }
        }

    @Test
    fun concurrentDiscoveryAndImportSurviveWaitingForApprovalAndRetainFailure() =
        runTest {
            val approval = CompletableDeferred<Boolean>()
            val discovery = CompletableDeferred<Unit>()
            val backend = mockk<GradleExecutionService>(relaxUnitFun = true)
            val gradle = ProjectGradle(backgroundScope, "/project", files, { approval.await() }) { backend }
            val project = GradleProject("/project")
            coEvery { backend.discoverTasks(project) } coAnswers {
                discovery.await()
                Result.success(project)
            }
            coEvery { backend.importModel(any()) } returns Result.failure(IllegalStateException("Import failed"))
            try {
                val tools = assertNotNull(gradle.tools.activate())
                val sync = tools.sync
                val imported = async { sync.importModel() }
                val discovered = async { gradle.discoverTasks(project) }
                advanceTimeBy(6.minutes)
                assertSame(
                    sync,
                    gradle.tools.current.value
                        ?.sync,
                )
                approval.complete(true)
                assertTrue(imported.await().isFailure)
                advanceTimeBy(6.minutes)
                assertSame(
                    sync,
                    gradle.tools.current.value
                        ?.sync,
                )
                discovery.complete(Unit)
                assertTrue(discovered.await().isSuccess)
                advanceTimeBy(5.minutes)
                runCurrent()
                assertNull(gradle.tools.current.value)
                assertEquals(GradleSyncState.Failed("Import failed"), gradle.syncState.value)
                assertFalse(tools.panelInitialized)
                assertFailsWith<IllegalStateException> { tools.panel }
                assertFalse(tools.panelInitialized)
                val reopened = assertNotNull(gradle.tools.activate())
                assertNotSame(sync, reopened.sync)
                assertFalse(reopened.panelInitialized)
            } finally {
                gradle.tools.dispose()
            }
        }

    @Test
    fun debuggerKeepsGutterAndWatchPreferencesWhenRecreated() =
        runTest {
            val feature =
                debuggerFeature(backgroundScope, "/project", files) {
                    DebugService(mockk(relaxed = true), backgroundScope)
                }
            try {
                val model = assertNotNull(feature.activate(showPanel = true))
                model.perform(DebugIntent.ToggleBreakpoint("App.cs", 3))
                model.perform(DebugIntent.AddWatch("answer"))
                model.perform(DebugIntent.SetWatchEnabled("answer", false))
                model.perform(DebugIntent.SetBreakpointsMuted(true))
                model.perform(DebugIntent.ToggleInlineValues)
                feature.hidePanel()
                advanceTimeBy(299_999)
                assertSame(model, feature.activate(showPanel = true))
                advanceTimeBy(6.minutes)
                assertSame(model, feature.current.value)
                feature.hidePanel()
                advanceTimeBy(5.minutes)
                runCurrent()
                assertNull(feature.current.value)
                val saved = assertNotNull(feature.snapshot())
                assertEquals(3, saved.breakpoints.single().line)
                assertEquals("answer", saved.watches.single().expr)
                assertFalse(saved.watches.single().enabled)
                assertTrue(saved.breakpointsMuted)
                assertFalse(saved.showInlineValues)
                assertFalse(saved.hasSession)
                val next = assertNotNull(feature.activate())
                assertNotSame(model.debugService, next.debugService)
                assertEquals(saved, next.state.value)
                assertTrue(next.perform(DebugIntent.ToggleBreakpoint("App.cs", 3)).breakpoints.isEmpty())
            } finally {
                feature.dispose()
            }
            assertNull(feature.snapshot())
        }

    @Test
    fun debuggerSurvivesAttachmentAndPausedSessionUntilNaturalTermination() =
        runTest {
            val service = mockk<DebugService>(relaxUnitFun = true)
            val session = mockk<DebugSession>(relaxed = true)
            val sessions = MutableStateFlow(emptyMap<String, DebugSession>())
            val status = MutableStateFlow(DebugState.RUNNING)
            every { service.sessions } returns sessions
            every { session.output } returns MutableStateFlow(emptyList())
            every { session.state } returns status
            every { session.stackFrames } returns MutableStateFlow(emptyList())
            every { session.selectedFrame } returns MutableStateFlow(null)
            every { session.threads } returns MutableStateFlow(emptyList())
            every { session.currentThread } returns MutableStateFlow(null)
            every { session.variables } returns MutableStateFlow(emptyList())
            every { session.breakpointManager.breakpoints } returns MutableStateFlow(emptyMap())
            val feature = debuggerFeature(backgroundScope, "/project", files) { service }
            try {
                feature.withFeature {
                    advanceTimeBy(6.minutes)
                    assertSame(it, feature.current.value)
                    sessions.value = mapOf("debug" to session)
                }
                advanceTimeBy(6.minutes)
                status.value = DebugState.PAUSED
                advanceTimeBy(6.minutes)
                assertEquals("Debugger (running)", feature.description("Debugger"))
                verify(exactly = 0) { service.dispose() }
                status.value = DebugState.STOPPED
                runCurrent()
                advanceTimeBy(5.minutes)
                runCurrent()
                assertNull(feature.current.value)
                verify(exactly = 1) { service.dispose() }
                assertEquals(0, sessions.subscriptionCount.value)
            } finally {
                feature.dispose()
            }
        }
}
