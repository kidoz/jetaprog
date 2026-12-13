package su.kidoz.jetaprog.plugins.runtime.manager

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.Plugin
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.runtime.activation.ActivationEventServiceImpl
import su.kidoz.jetaprog.plugins.runtime.activation.LazyPluginActivator
import su.kidoz.jetaprog.plugins.runtime.context.ServiceContainer
import su.kidoz.jetaprog.plugins.runtime.lifecycle.PluginState
import su.kidoz.jetaprog.plugins.runtime.services.WorkspaceServiceImpl
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class BundledPluginRegistrationTest {
    private fun plugin(
        id: String,
        vararg events: String,
    ): Plugin = object : BasePlugin(PluginManifest(id, id, "1.0", activationEvents = events.toList())) {}

    @Test
    fun oneFreshScanPerBatchPreservesPluginOrderAndActivationRules() =
        runTest {
            val root = Files.createTempDirectory("plugin-startup").toFile()
            try {
                val src = root.resolve("src").apply { mkdirs() }
                src.resolve("App.kt").writeText("")
                root
                    .resolve("build")
                    .apply { mkdirs() }
                    .resolve("Cargo.toml")
                    .writeText("")
                val visited = mutableListOf<String>()
                val disk = JvmFileSystem()
                val files =
                    object : FileSystem by disk {
                        override suspend fun listDirectory(path: String): Result<List<FileEntry>> {
                            visited.add(path)
                            return disk.listDirectory(path)
                        }
                    }
                val workspace = WorkspaceServiceImpl(files, root.path, mockk())
                val services = mockk<ServiceContainer>()
                every { services.workspace } returns workspace
                val plugins =
                    listOf(
                        plugin("always", "*"),
                        plugin("project", "workspaceContains:go.mod", "workspaceContains:*.kt"),
                        plugin("shared", "workspaceContains:*.kt"),
                        plugin("disabled", "workspaceContains:*.kt"),
                        plugin("rust", "workspaceContains:Cargo.toml"),
                        plugin("lazy", "onLanguage:xml"),
                    )

                suspend fun register(): Map<String, PluginState> {
                    val activator =
                        LazyPluginActivator(
                            ActivationEventServiceImpl(workspace),
                            mockk(relaxed = true),
                            mockk(),
                            backgroundScope,
                        )
                    val manager = JvmPluginManager(services, activator)
                    manager.registerBundledPlugins(plugins, setOf("disabled"))
                    return manager.installedPlugins.value.associate { it.id to it.state }
                }
                val initial = register()
                assertEquals(listOf(root.path, src.path), visited)
                assertEquals(listOf("always", "project", "shared", "rust", "lazy"), initial.keys.toList())
                assertEquals(
                    listOf(
                        PluginState.Loaded,
                        PluginState.Loaded,
                        PluginState.Loaded,
                        PluginState.Pending,
                        PluginState.Pending,
                    ),
                    initial.values.toList(),
                )
                src.resolve("Cargo.toml").writeText("")
                visited.clear()
                assertEquals(PluginState.Loaded, register()["rust"])
                assertEquals(listOf(root.path, src.path), visited)
            } finally {
                root.deleteRecursively()
            }
        }
}
