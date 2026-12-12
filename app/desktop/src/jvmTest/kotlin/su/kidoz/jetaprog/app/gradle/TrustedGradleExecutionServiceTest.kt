package su.kidoz.jetaprog.app.gradle

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TrustedGradleExecutionServiceTest {
    private val backend = mockk<GradleExecutionService>()
    private val project = GradleProject(rootPath = "/project")

    @Test
    fun denialBlocksDiscoverySyncRefreshAndTaskExecution() =
        runTest {
            var requests = 0
            val service =
                TrustedGradleExecutionService(backend, project.rootPath) {
                    requests++
                    false
                }
            assertTrue(service.discoverTasks(project).isFailure)
            assertTrue(service.importModel(project.rootPath).isFailure)
            assertTrue(service.discoverTasks(project).isFailure)
            assertFailsWith<IllegalStateException> { service.runTask(project, "build").toList() }
            assertEquals(1, requests)
            coVerify(exactly = 0) { backend.discoverTasks(any()) }
            coVerify(exactly = 0) { backend.importModel(any()) }
        }

    @Test
    fun simultaneousStartupCallsShareOneDecisionOnlyForThisRoot() =
        runTest {
            val asked = CompletableDeferred<Unit>()
            val approval = CompletableDeferred<Boolean>()
            val service =
                TrustedGradleExecutionService(backend, project.rootPath) {
                    assertTrue(asked.complete(Unit))
                    approval.await()
                }
            coEvery { backend.discoverTasks(project) } returns Result.success(project)
            coEvery { backend.importModel(project.rootPath) } returns Result.success(mockk())
            val discovery = async { service.discoverTasks(project) }
            val sync = async { service.importModel(project.rootPath) }
            asked.await()
            coVerify(exactly = 0) { backend.discoverTasks(any()) }
            coVerify(exactly = 0) { backend.importModel(any()) }
            approval.complete(true)
            assertTrue(discovery.await().isSuccess)
            assertTrue(sync.await().isSuccess)
            assertTrue(service.importModel("/another").isFailure)
            coVerify(exactly = 1) { backend.discoverTasks(project) }
            coVerify(exactly = 1) { backend.importModel(project.rootPath) }
        }
}
