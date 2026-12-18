package su.kidoz.jetaprog.plugins.runtime.manager

import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.runtime.activation.ActivationEventServiceImpl
import su.kidoz.jetaprog.plugins.runtime.activation.ContributionRegistryImpl
import su.kidoz.jetaprog.plugins.runtime.activation.LazyPluginActivator
import su.kidoz.jetaprog.plugins.runtime.activation.PluginActivator
import su.kidoz.jetaprog.plugins.runtime.services.CommandServiceImpl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginLifecycleTest {
    @Test
    fun disablingStillRemovesCommandsWhenDeactivationFails() =
        runTest {
            val events = ActivationEventServiceImpl(mockk())
            val commands = CommandServiceImpl(events)
            val lazy = LazyPluginActivator(events, ContributionRegistryImpl(commands), mockk(), backgroundScope)
            val manager = JvmPluginManager(mockk(relaxed = true), lazy)
            val info = PluginManifest("broken", "Broken", "1")
            manager.registerBundledPlugin(
                object : BasePlugin(info) {
                    override suspend fun onActivate() {
                        context.subscriptions.add(commands.registerCommand("show") { true })
                    }

                    override suspend fun onDeactivate(): Unit = error("failed shutdown")
                },
            )
            manager.activatePlugin(info.id).getOrThrow()
            assertTrue(commands.hasCommand("show"))
            assertTrue(manager.uninstallPlugin(info.id).isFailure)
            assertFalse(commands.hasCommand("show"))
            assertTrue(manager.manifests.isEmpty())
        }

    @Test
    fun failedActivationRollsBackAndCommandsSurviveReactivation() =
        runTest {
            val events = ActivationEventServiceImpl(mockk())
            val commands = CommandServiceImpl(events)
            lateinit var manager: JvmPluginManager
            val lazy =
                LazyPluginActivator(
                    events,
                    ContributionRegistryImpl(commands),
                    PluginActivator {
                        manager.activatePlugin(it)
                    },
                    backgroundScope,
                )
            manager = JvmPluginManager(mockk(relaxed = true), lazy)
            val info =
                PluginManifest(
                    "test",
                    "Test",
                    "1",
                    activationEvents = listOf("onFileName:special.toml"),
                    contributes = Contributions(commands = listOf(CommandContribution("show", "Show"))),
                )
            var count = 0
            var cleanups = 0
            manager.registerFactory(
                BundledPlugin(info) {
                    object : BasePlugin(info) {
                        override suspend fun onActivate() {
                            count++
                            context.subscriptions.add { cleanups++ }
                            context.subscriptions.add(commands.registerCommand("show") { count })
                            check(count > 1)
                        }
                    }
                },
            )
            assertEquals(0, count)
            assertTrue(manager.activatePlugin("test").isFailure)
            val failed = manager.installedPlugins.value.single()
            assertTrue(failed.activationFailed)
            assertEquals(1, cleanups)
            assertTrue(lazy.isPending("test"))
            assertEquals(2, commands.executeCommand("show"))
            val active = manager.activePlugins.value.single()
            assertFalse(active.activationFailed)
            assertTrue(active.activationMillis != null)
            manager.deactivatePlugin("test").getOrThrow()
            assertEquals(3, commands.executeCommand("show"))
            manager.uninstallPlugin("test").getOrThrow()
            assertEquals(3, cleanups)
            assertFalse(commands.hasCommand("show"))
        }

    @Test
    fun concurrentActivationSharesOneInstanceAndShutdownStopsDependentsFirst() =
        runTest {
            val activator = LazyPluginActivator(mockk(), mockk(relaxed = true), mockk(), backgroundScope)
            val manager = JvmPluginManager(mockk(relaxed = true), activator)
            val log = mutableListOf<String>()
            val started = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()

            fun bundle(
                id: String,
                vararg requires: String,
            ): BundledPlugin {
                val info = PluginManifest(id, id, "1", dependencies = requires.associateWith { "*" })
                return BundledPlugin(info) {
                    object : BasePlugin(info) {
                        override suspend fun onActivate() {
                            log.add("+$id")
                            if (id == "base") {
                                started.complete(Unit)
                                resume.await()
                            }
                        }

                        override suspend fun onDeactivate() {
                            log.add("-$id")
                        }
                    }
                }
            }
            manager.registerFactory(bundle("child", "base"))
            assertTrue(manager.activatePlugin("child").isFailure)
            manager.registerFactory(bundle("base"))
            manager.registerFactory(bundle("cycle", "cycle"))
            assertTrue(manager.activatePlugin("cycle").isFailure)
            val first = async { manager.activatePlugin("child") }
            started.await()
            val second = async { manager.activatePlugin("child") }
            resume.complete(Unit)
            first.await().getOrThrow()
            second.await().getOrThrow()
            assertTrue(manager.deactivatePlugin("base").isFailure)
            manager.shutdown()
            assertEquals(listOf("+base", "+child", "-child", "-base"), log)
        }
}
