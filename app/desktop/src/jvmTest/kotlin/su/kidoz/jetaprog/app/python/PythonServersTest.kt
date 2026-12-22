package su.kidoz.jetaprog.app.python

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.python.PythonManifest
import su.kidoz.jetaprog.build.python.PythonProject
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PythonServersTest {
    @Test
    fun uvMembersShareAnOwnerButAnIndependentVirtualEnvironmentHasItsOwnRoot() =
        runBlocking {
            val root = Files.createTempDirectory("python owners").toRealPath().toFile()
            try {
                root.resolve("pyproject.toml").writeText("[tool.uv.workspace]\nmembers = ['packages/*']\n")
                val member = root.resolve("packages/one").apply { mkdirs() }
                member.resolve("pyproject.toml").writeText("[project]\nname = 'one'\n")
                val other = root.resolve("other")
                other.resolve(".venv").mkdirs()
                other.resolve(".venv/pyvenv.cfg").writeText("version = 3.12")
                val environments = PythonEnvironments(root.path, JvmFileSystem(), JvmProcessExecutor())
                val owned = environments.locate(member.resolve("a.py").path)
                assertEquals(root.path, owned.workspaceRoot)
                assertEquals(member.path, owned.project.rootPath)
                assertEquals(other.path, environments.locate(other.resolve("b.py").path).workspaceRoot)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun interpreterChangesIdleTimersAndFallbackAreIndependentPerRoot() =
        runTest {
            val registry = mockk<LanguageRegistry>(relaxUnitFun = true)
            val open = MutableStateFlow(emptyMap<String, String>())
            every { registry.openDocuments } returns open
            val started = mutableListOf<LspServerConfig>()
            val stopped = mutableListOf<String>()
            coEvery { registry.registerLspServer(any(), any(), any()) } coAnswers {
                val config = firstArg<LspServerConfig>()
                if (config.name == "pyright · /b") error("Pyright unavailable")
                started += config
                Disposable { stopped += config.name }
            }
            val resolver = mockk<PythonEnvironments>()
            val first = PythonManifest(PythonProject("/a"))
            val second = PythonManifest(PythonProject("/b"))
            var interpreter = "/a/bin/python"
            coEvery { resolver.locate(any()) } coAnswers {
                if (firstArg<String>().endsWith("b.py")) second else first
            }
            coEvery { resolver.resolve(any()) } coAnswers {
                val manifest = firstArg<PythonManifest>()
                val executable = if (manifest == first) interpreter else "/b/bin/python"
                PythonEnvironment(manifest, executable, "Selected", null, null, null, null)
            }
            val idle = MutableStateFlow(100L)
            val servers = PythonServers(registry, resolver, idle)
            val job = servers.start(backgroundScope)
            runCurrent()
            coVerify(exactly = 0) { resolver.locate(any()) }
            val a = mapOf(fileUri("/a/a.py") to "python", fileUri("/a/utils.py") to "python")
            val b = mapOf(fileUri("/b/b.py") to "python")
            open.value = a + b
            runCurrent()
            assertEquals(listOf("pyright · /a", "pylsp · /b"), started.map { it.name })
            coVerify(exactly = 1) { resolver.resolve(first) }
            interpreter = "/new/bin/python"
            servers.refresh()
            runCurrent()
            assertEquals(listOf("pyright · /a"), stopped)
            assertEquals(3, started.size)
            assertTrue(
                started
                    .last()
                    .settings
                    .toString()
                    .contains(interpreter),
            )
            open.value = b
            advanceTimeBy(50)
            open.value = a + b
            advanceTimeBy(120)
            assertEquals(1, stopped.size)
            open.value = b
            advanceTimeBy(50)
            idle.value = 0
            advanceTimeBy(200)
            assertEquals(1, stopped.size)
            idle.value = 100
            advanceTimeBy(110)
            assertEquals(listOf("pyright · /a", "pyright · /a"), stopped)
            job.cancelAndJoin()
            assertEquals("pylsp · /b", stopped.last())
            coVerify(exactly = 1) { registry.stopLspServer("pylsp · /b") }
        }

    @Test
    fun pyrightUsesVirtualEnvironmentServerExecutableAndEnvironment() =
        runTest {
            val root = Files.createTempDirectory("py-venv-bin").toRealPath().toFile()
            try {
                val bin = root.resolve(".venv/bin").apply { mkdirs() }
                val python =
                    bin.resolve("python").apply {
                        writeText("")
                        setExecutable(true)
                    }
                root.resolve(".venv/pyvenv.cfg").writeText("version = 3.12")
                val langServer =
                    bin.resolve("pyright-langserver").apply {
                        writeText("")
                        setExecutable(true)
                    }
                val registry = mockk<LanguageRegistry>(relaxUnitFun = true)
                val open = MutableStateFlow(emptyMap<String, String>())
                every { registry.openDocuments } returns open
                val started = mutableListOf<LspServerConfig>()
                coEvery { registry.registerLspServer(any(), any(), any()) } coAnswers {
                    started += firstArg<LspServerConfig>()
                    Disposable {}
                }
                val resolver = mockk<PythonEnvironments>()
                val manifest = PythonManifest(PythonProject(root.path))
                coEvery { resolver.locate(any()) } returns manifest
                coEvery { resolver.resolve(any()) } returns
                    PythonEnvironment(manifest, python.absolutePath, ".venv", "3.12", null, null, null)
                val servers = PythonServers(registry, resolver, MutableStateFlow(0L))
                val job = servers.start(backgroundScope)
                runCurrent()
                open.value = mapOf(fileUri(root.resolve("main.py").path) to "python")
                runCurrent()
                val pyright =
                    started.firstOrNull { it.name.startsWith("pyright") }
                        ?: error("Started configs: ${started.map { it.name }}")
                assertEquals(langServer.absolutePath, pyright.command.first())
                assertEquals(root.resolve(".venv").absolutePath, pyright.environment["VIRTUAL_ENV"])
                assertTrue(pyright.environment["PATH"].orEmpty().startsWith(bin.absolutePath))
                assertEquals(python.absolutePath, (pyright.settings?.get("python") as Map<*, *>)["pythonPath"])
                job.cancelAndJoin()
            } finally {
                root.deleteRecursively()
            }
        }
}
