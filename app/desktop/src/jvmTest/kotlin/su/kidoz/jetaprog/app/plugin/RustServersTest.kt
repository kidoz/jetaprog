package su.kidoz.jetaprog.app.plugin

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.plugins.runtime.activation.ActivationEventServiceImpl
import su.kidoz.jetaprog.plugins.runtime.activation.ContributionRegistryImpl
import su.kidoz.jetaprog.plugins.runtime.activation.LazyPluginActivator
import su.kidoz.jetaprog.plugins.runtime.activation.PluginActivator
import su.kidoz.jetaprog.plugins.runtime.context.ServiceContainer
import su.kidoz.jetaprog.plugins.runtime.manager.BundledPlugin
import su.kidoz.jetaprog.plugins.runtime.manager.JvmPluginManager
import su.kidoz.jetaprog.plugins.runtime.services.CommandServiceImpl
import su.kidoz.jetaprog.plugins.rust.RustPlugin
import su.kidoz.jetaprog.plugins.rust.RustProjects
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RustServersTest {
    @Test
    fun metadataLeavesCommandsAvailableThroughIdleRelease() =
        runTest {
            val root = Files.createTempDirectory("rust commands").toFile()
            val services = mockk<ServiceContainer>(relaxed = true)
            every { services.workspace.rootPath } returns root.path
            every { services.editor.activeEditor } returns null
            val languages = services.languages
            val events = ActivationEventServiceImpl(services.workspace)
            val commands = CommandServiceImpl(events)
            every { services.commands } returns commands
            lateinit var manager: JvmPluginManager
            val activator =
                LazyPluginActivator(
                    events,
                    ContributionRegistryImpl(commands),
                    PluginActivator { manager.activatePlugin(it) },
                    backgroundScope,
                )
            manager = JvmPluginManager(services, activator)
            val manifest = RustPlugin.descriptor()
            var constructed = 0
            val bundle =
                BundledPlugin(manifest) {
                    constructed++
                    RustPlugin()
                }
            val host = ProjectPlugins(manager, listOf(bundle), idleMillis = 100)
            val documents =
                MutableStateFlow(
                    mapOf(
                        "file:///demo/Cargo.toml" to "toml",
                        "file:///demo/Cargo.lock" to "toml",
                    ),
                )
            val disabled = MutableStateFlow(emptySet<String>())
            try {
                host.start(backgroundScope, documents, disabled, commands.runningCommands, emptySet())
                runCurrent()
                assertEquals(0, constructed)
                val ids = listOf("build", "run", "test", "check", "clippy", "fmt", "doc", "clean").map { "cargo.$it" }
                repeat(2) {
                    assertTrue(commands.getCommands().containsAll(ids))
                    for (id in ids) assertEquals("No Cargo project found", commands.executeCommand(id))
                    assertTrue(manager.isPluginActive(manifest.id))
                    advanceTimeBy(150)
                    assertFalse(manager.isPluginActive(manifest.id))
                }
                assertEquals(2, constructed)
                coVerify(exactly = 0) { languages.startLanguageServer(any()) }
                disabled.value = setOf(manifest.id)
                runCurrent()
                assertTrue(commands.getCommands().none { it in ids })
            } finally {
                host.stop()
                manager.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun workspaceLookupStaysInsideTheProjectAndFallsBackToTheCrate() =
        runTest {
            val parent = Files.createTempDirectory("cargo owners").toFile()
            try {
                val root = parent.resolve("project").apply { mkdir() }
                val executor = mockk<ProcessExecutor>()
                val outside = parent.resolve("Cargo.toml").apply { createNewFile() }
                val crate = root.resolve("member").apply { mkdir() }
                val source = crate.resolve("src/lib.rs").path
                assertNull(RustProjects.packageRoot(root.path, source))
                assertEquals(RustRoot(root.path), rustServerRoot(root.path, source, executor))
                val workspace = root.resolve("Cargo.toml").apply { createNewFile() }
                assertEquals(RustRoot(root.path), rustServerRoot(root.path, source, executor))
                coVerify(exactly = 0) { executor.executeRaw(any()) }
                crate.resolve("Cargo.toml").createNewFile()
                assertEquals(crate.path, RustProjects.packageRoot(root.path, source))
                coEvery {
                    executor.executeRaw(match { it.workingDirectory == crate.path && "--offline" in it.command })
                } returnsMany
                    listOf(
                        Result.success(ProcessResult(0, workspace.path + "\n", "")),
                        Result.success(ProcessResult(0, outside.path, "")),
                        Result.failure(IllegalStateException("Cargo unavailable")),
                    )
                val member = rustServerRoot(root.path, source, executor)
                assertEquals(RustRoot(crate.path, root.path), member)
                val sibling = crate.resolve("src/other.rs").path
                assertEquals(member, rustServerRoot(root.path, sibling, executor, mapOf(crate.path to member)))
                coVerify(exactly = 1) { executor.executeRaw(any()) }
                assertEquals(RustRoot(crate.path), rustServerRoot(root.path, source, executor))
                assertEquals(RustRoot(crate.path), rustServerRoot(root.path, source, executor))
            } finally {
                parent.deleteRecursively()
            }
        }
}
