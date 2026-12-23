package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.project.CMesonTemplate
import su.kidoz.jetaprog.app.project.CppCMakeTemplate
import su.kidoz.jetaprog.app.project.ProjectConfig
import su.kidoz.jetaprog.app.project.ProjectCreator
import su.kidoz.jetaprog.configuration.BeforeLaunchTask
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.discovery.NativeTargetCatalog
import su.kidoz.jetaprog.configuration.execution.ExecutionOrchestrator
import su.kidoz.jetaprog.configuration.execution.ExecutionResult
import su.kidoz.jetaprog.configuration.execution.TaskExecutor
import su.kidoz.jetaprog.configuration.execution.TaskResult
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.CommandResolver
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Opt-in end-to-end checks for native target discovery, build, run, and native debugging. */
class NativeToolchainLiveTest {
    @Test
    fun cmakeTargetIsDiscoveredBuiltExecutedAndDebuggedWithLldbDap() =
        runBlocking {
            if (CommandResolver.find("cmake") == null || CommandResolver.find("ninja") == null) return@runBlocking
            val base = Files.createTempDirectory("native-toolchain-cmake").toFile()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val created =
                    ProjectCreator(JvmFileSystem(), JvmProcessExecutor()).createProject(
                        ProjectConfig(
                            name = "native_app",
                            location = base.absolutePath,
                            template = CppCMakeTemplate,
                            packageName = "",
                            initGit = false,
                            createReadme = false,
                            sdkVersion = "C++20",
                        ),
                    )
                assertTrue(created.isSuccess, created.exceptionOrNull()?.message)
                val projectDir = File(base, "native_app")
                val executor = JvmProcessExecutor()
                val buildTask =
                    BeforeLaunchTask.NativeBuild(
                        buildSystem = "cmake",
                        sourceDirectory = projectDir.path,
                        buildDirectory = "build",
                        configuration = "Debug",
                        target = "native_app",
                    )

                val earlyConfigs = NativeTargetCatalog(executor).discover(projectDir.path, emptySet())
                assertTrue(
                    earlyConfigs.any {
                        val s = it.settings as? ConfigurationSettings.Application
                        s?.nativeTarget == "native_app"
                    },
                    "Expected target run config before build",
                )
                assertIs<TaskResult.Success>(TaskExecutor(executor).execute(buildTask, projectDir.path))

                val catalog = NativeTargetCatalog(executor)
                val discovered = catalog.discover(projectDir.path, emptySet())
                val targetRun =
                    assertNotNull(
                        discovered.firstOrNull { cfg ->
                            val s = cfg.settings as? ConfigurationSettings.Application
                            s?.nativeTarget == "native_app"
                        },
                    )
                assertTrue(
                    discovered.any { it.name.startsWith("Test:") },
                    "Expected CTest configs: ${discovered.map { it.name }}",
                )

                val prepared = catalog.prepare(targetRun, projectDir.path, debug = false)
                val executable = (prepared.settings as ConfigurationSettings.Application).executablePath
                assertTrue(File(executable).isFile, "Expected built executable at $executable")

                val runResult = executor.execute(listOf(executable), projectDir.path, emptyMap(), 30_000).getOrThrow()
                assertEquals(0, runResult.exitCode, runResult.stderr)
                assertTrue("Hello, native_app!" in runResult.stdout, runResult.stdout)

                if (CommandResolver.find("lldb-dap") != null || CommandResolver.find("lldb-vscode") != null) {
                    val debugService = DebugService(processExecutor = executor, scope = scope)
                    try {
                        val session =
                            withTimeout(90_000) {
                                debugService.startDebugSession(
                                    prepared.copy(beforeLaunch = emptyList()),
                                    projectDir.path,
                                )
                            }.getOrThrow()
                        assertTrue(session.id.isNotBlank())
                        withTimeout(30_000) { debugService.stopSession(session.id) }
                    } finally {
                        debugService.stopAllSessions()
                    }
                }
            } finally {
                base.deleteRecursively()
            }
        }

    @Test
    fun mesonTargetAndTestsAreDiscoveredBuiltAndRun() =
        runBlocking {
            if (CommandResolver.find("meson") == null || CommandResolver.find("ninja") == null) return@runBlocking
            val base = Files.createTempDirectory("native-toolchain-meson").toFile()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val created =
                    ProjectCreator(JvmFileSystem(), JvmProcessExecutor()).createProject(
                        ProjectConfig(
                            name = "meson_app",
                            location = base.absolutePath,
                            template = CMesonTemplate,
                            packageName = "",
                            initGit = false,
                            createReadme = false,
                            sdkVersion = "C17",
                        ),
                    )
                assertTrue(created.isSuccess, created.exceptionOrNull()?.message)
                val projectDir = File(base, "meson_app")
                val executor = JvmProcessExecutor()

                val buildOrchestrator = ExecutionOrchestrator(processExecutor = executor, scope = scope)
                try {
                    val buildSession =
                        buildOrchestrator.execute(
                            RunConfiguration(
                                ConfigurationId.generate(),
                                "meson-build",
                                ConfigurationType.MESON_BUILD,
                                settings = ConfigurationSettings.MesonBuild(target = "meson_app"),
                            ),
                            projectDir.path,
                        )
                    assertIs<ExecutionResult.Success>(
                        withTimeout(120_000) { buildSession.result.filterNotNull().first() },
                    )
                } finally {
                    buildOrchestrator.dispose()
                }

                val configs = NativeTargetCatalog(executor).discover(projectDir.path, emptySet())
                val runConfig =
                    configs.firstOrNull { it.settings is ConfigurationSettings.MesonRun }
                assertNotNull(runConfig, "Expected MesonRun config: ${configs.map { it.settings }}")

                val orchestrator = ExecutionOrchestrator(processExecutor = executor, scope = scope)
                try {
                    val runSession = orchestrator.execute(runConfig.copy(beforeLaunch = emptyList()), projectDir.path)
                    assertIs<ExecutionResult.Success>(withTimeout(60_000) { runSession.result.filterNotNull().first() })
                } finally {
                    orchestrator.dispose()
                }
            } finally {
                base.deleteRecursively()
            }
        }
}
