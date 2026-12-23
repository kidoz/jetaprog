package su.kidoz.jetaprog.configuration.execution

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.configuration.BeforeLaunchTask
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NativeBuildHelpersAndTaskTest {
    @Test
    fun diagnosticParserHandlesClangMsvcAndRelativePaths() {
        val clang = CompilerDiagnosticParser.parse("src/a.cpp:12:5: warning: unused variable", "/tmp/work")
        assertEquals("warning", clang?.severity)
        assertEquals(12, clang?.line)
        assertEquals(5, clang?.column)

        val msvc = CompilerDiagnosticParser.parse("D:/proj/src/b.cpp(20,3): error C2143: syntax error", "D:/proj")
        assertEquals("error", msvc?.severity)
        assertEquals(20, msvc?.line)
        assertEquals("syntax error", msvc?.message)
        assertTrue(msvc?.filePath?.endsWith("b.cpp") == true)
        assertEquals(null, CompilerDiagnosticParser.parse("ninja: error: manifest broken", "/tmp"))
    }

    @Test
    fun nativeBuildTaskConfiguresCleanCmakeBeforeBuilding() =
        runTest {
            val dir = Files.createTempDirectory("native-task").toFile()
            try {
                val executor = RecordingExecutor()
                val result =
                    TaskExecutor(executor).execute(
                        BeforeLaunchTask.NativeBuild(
                            buildSystem = "cmake",
                            sourceDirectory = dir.path,
                            buildDirectory = "out/custom",
                            configuration = "Release",
                            target = "app",
                        ),
                        dir.path,
                    )
                assertIs<TaskResult.Success>(result)
                assertEquals(2, executor.commands.size)
                assertEquals(listOf("-S", dir.path, "-B"), executor.commands[0].subList(1, 4))
                assertTrue("-DCMAKE_EXPORT_COMPILE_COMMANDS=ON" in executor.commands[0])
                assertEquals(listOf("cmake", "--build"), executor.commands[1].take(2))
                assertTrue("--target" in executor.commands[1] && "app" in executor.commands[1])
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun nativeBuildTaskRunsMesonSetupOnlyWhenUnconfigured() =
        runTest {
            val dir = Files.createTempDirectory("meson-task").toFile()
            try {
                val executor = RecordingExecutor()
                val task =
                    BeforeLaunchTask.NativeBuild(
                        buildSystem = "meson",
                        buildDirectory = "builddir",
                        configuration = "debug",
                    )
                assertIs<TaskResult.Success>(TaskExecutor(executor).execute(task, dir.path))
                assertEquals(2, executor.commands.size)
                assertEquals("setup", executor.commands[0][1])

                executor.commands.clear()
                File(dir, "builddir/meson-private").mkdirs()
                File(dir, "builddir/meson-private/coredata.dat").writeText("cache")
                assertIs<TaskResult.Success>(TaskExecutor(executor).execute(task, dir.path))
                assertEquals(1, executor.commands.size)
                assertEquals("compile", executor.commands[0][1])
            } finally {
                dir.deleteRecursively()
            }
        }

    private class RecordingExecutor : ProcessExecutor {
        val commands = mutableListOf<List<String>>()

        override suspend fun execute(
            command: List<String>,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> {
            commands += command
            return Result.success(ProcessResult(0, "", ""))
        }

        override suspend fun executeShell(
            command: String,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> = Result.success(ProcessResult(0, "", ""))

        override suspend fun start(config: ProcessConfig): Result<RunningProcess> =
            Result.failure(UnsupportedOperationException())
    }
}
