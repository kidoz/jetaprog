package su.kidoz.jetaprog.app.gradle

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionService
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals

class GradleImportCoordinatorTest {
    private val executionService = mockk<GradleExecutionService>()
    private val coordinator = GradleImportCoordinator("/project", mockk<FileSystem>(), executionService)

    @Test
    fun syncFailureIncludesTheRootCause() =
        runTest {
            coEvery { executionService.importModel("/project") } returns
                Result.failure(
                    IllegalStateException(
                        "Could not fetch model",
                        IllegalStateException("daemon has a different context"),
                    ),
                )

            coordinator.importModel()

            val state = coordinator.state.value as GradleSyncState.Failed
            assertEquals("Could not fetch model\nCaused by: daemon has a different context", state.message)
        }

    @Test
    fun syncFailureKeepsAMessageThatAlreadyContainsItsCause() =
        runTest {
            coEvery { executionService.importModel("/project") } returns
                Result.failure(IllegalStateException("No Gradle wrapper", IllegalStateException("No Gradle wrapper")))

            coordinator.importModel()

            val state = coordinator.state.value as GradleSyncState.Failed
            assertEquals("No Gradle wrapper", state.message)
        }

    @Test
    fun syncFailureFallsBackWhenTheErrorHasNoMessage() =
        runTest {
            coEvery { executionService.importModel("/project") } returns Result.failure(IllegalStateException())

            coordinator.importModel()

            val state = coordinator.state.value as GradleSyncState.Failed
            assertEquals("Gradle model import failed", state.message)
        }
}
