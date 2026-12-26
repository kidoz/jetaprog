package su.kidoz.jetaprog.build.gradle

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.platform.process.RunningProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmGradleTaskRunnerTest {
    @Test
    fun wrapperCommandsDefaultToSingleUseDaemonsAndRespectExplicitChoice() =
        runBlocking {
            val executor = FakeProcessExecutor(stdout = "")
            val runner = JvmGradleTaskRunner(executor)
            val project = GradleProject(rootPath = "/tmp/fake-project")
            assertEquals(project.rootPath, runner.discoverTasks(project).getOrThrow().rootPath)
            assertTrue("--no-daemon" in executor.command)
            runner.runTask(project, "build").getOrThrow().collect()
            assertTrue("--no-daemon" in executor.command)
            runner.runTask(project, "build", listOf("--daemon")).getOrThrow().collect()
            assertTrue("--no-daemon" !in executor.command)
            assertTrue("--daemon" in executor.command)
        }

    @Test
    fun `task discovery skips section underlines and prose lines`() {
        val tasksOutput =
            """
            Type-safe project accessors is an incubating feature.

            ------------------------------------------------------------
            Tasks runnable from root project 'jetaprog'
            ------------------------------------------------------------

            noise
            Build tasks
            -----------
            assemble - Assembles the outputs of this project.
            build - Assembles and tests this project.
            :app:desktop:run - Runs this project as a JVM application

            Verification tasks
            ------------------
            detekt - Runs detekt analysis.

            Other tasks
            -----------
            lib:probe
            checkCustom
            --offline

            unrelated
            """.trimIndent()

        val runner = JvmGradleTaskRunner(FakeProcessExecutor(stdout = tasksOutput))
        val project = GradleProject(rootPath = "/tmp/fake-project")

        val discovered = runBlocking { runner.discoverTasks(project) }.getOrThrow()

        assertEquals(
            listOf("assemble", "build", ":app:desktop:run", "detekt", "lib:probe", "checkCustom"),
            discovered.tasks.map { it.path },
        )
        assertEquals("Build", discovered.tasks.first().group)
        assertEquals(null, discovered.tasks.last().description)
        assertTrue("lib" in discovered.subprojects)
    }

    @Test
    fun `option shaped task paths are not executed`() {
        val executor = FakeProcessExecutor(stdout = "")
        val runner = JvmGradleTaskRunner(executor)

        val result =
            runBlocking {
                runner.runTask(GradleProject(rootPath = "/tmp/fake-project"), "--init-script=evil.gradle")
            }

        assertTrue(result.isFailure)
        assertEquals(0, executor.startCount)
    }

    private class FakeProcessExecutor(
        private val stdout: String,
    ) : ProcessExecutor {
        var startCount: Int = 0
        var command: List<String> = emptyList()

        override suspend fun execute(
            command: List<String>,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> = Result.success(ProcessResult(exitCode = 0, stdout = stdout, stderr = ""))

        override suspend fun executeShell(
            command: String,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> = Result.success(ProcessResult(exitCode = 0, stdout = stdout, stderr = ""))

        override suspend fun start(config: ProcessConfig): Result<RunningProcess> {
            command = config.command
            assertTrue(!config.killDescendants, "Shared Gradle daemons must survive cancellation")
            startCount += 1
            return Result.success(
                object : RunningProcess {
                    override suspend fun writeStdin(text: String) = Unit

                    override suspend fun closeStdin() = Unit

                    override fun kill() = Unit

                    override suspend fun waitFor(): Int = 0

                    override val isAlive: Boolean = false

                    override val output: Flow<ProcessOutput> =
                        flow {
                            stdout.lineSequence().forEach { line -> emit(ProcessOutput.Stdout(line)) }
                            emit(ProcessOutput.Exited(0))
                        }
                },
            )
        }
    }
}
