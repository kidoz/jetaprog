package su.kidoz.jetaprog.plugins.runtime.activation

import io.github.oshai.kotlinlogging.KotlinLogging
import su.kidoz.jetaprog.common.DisposableCollection
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.services.CommandService
import java.util.concurrent.ConcurrentHashMap

private val logger = KotlinLogging.logger {}

/**
 * Tracks contributions registered by a plugin.
 */
private data class PluginContributions(
    val manifest: PluginManifest,
    val disposables: DisposableCollection = DisposableCollection(),
    @Volatile var activated: Boolean = false,
)

/**
 * JVM implementation of [ContributionRegistry].
 *
 * This implementation pre-registers command stubs that trigger plugin
 * activation on first invocation. After the plugin activates, its real
 * command handlers replace the stubs.
 */
public class ContributionRegistryImpl(
    private val commandService: CommandService,
) : ContributionRegistry {
    private val contributions = ConcurrentHashMap<String, PluginContributions>()

    override fun registerContributions(
        manifest: PluginManifest,
        onCommandActivation: suspend (commandId: String) -> Unit,
    ) {
        val pluginId = manifest.id

        if (contributions.containsKey(pluginId)) {
            logger.warn { "Contributions already registered for plugin: $pluginId" }
            return
        }

        val pluginContributions = PluginContributions(manifest)

        // Register stub commands that trigger activation
        for (command in manifest.contributes.commands) {
            val commandId = command.command
            logger.debug { "Registering stub command '$commandId' for plugin '$pluginId'" }

            val disposable =
                commandService.registerCommand(commandId) { args ->
                    // When the stub is invoked, trigger plugin activation
                    logger.info { "Stub command '$commandId' invoked, activating plugin '$pluginId'" }
                    onCommandActivation(commandId)

                    if (pluginContributions.activated && commandService.hasCommand(commandId)) {
                        @Suppress("SpreadOperator")
                        commandService.executeCommand(commandId, *args.toTypedArray())
                    } else {
                        logger.warn { "Plugin '$pluginId' activation did not complete for command '$commandId'" }
                        null
                    }
                }

            pluginContributions.disposables.add(disposable)
        }

        contributions[pluginId] = pluginContributions
        logger.info {
            "Registered contributions for plugin '$pluginId': ${manifest.contributes.commands.size} commands"
        }
    }

    override fun activateContributions(pluginId: String) {
        val pluginContributions = contributions[pluginId]
        if (pluginContributions == null) {
            logger.debug { "No contributions to activate for plugin: $pluginId" }
            return
        }

        // A missing handler must not recursively dispatch the stub. Registrations remove
        // only their own handler, so disposing a replaced stub leaves the real one intact.
        pluginContributions.disposables.dispose()
        pluginContributions.activated = true
    }

    override fun unregisterContributions(pluginId: String) {
        val pluginContributions = contributions.remove(pluginId)
        if (pluginContributions == null) {
            logger.debug { "No contributions to unregister for plugin: $pluginId" }
            return
        }

        pluginContributions.disposables.dispose()
        logger.info { "Unregistered contributions for plugin: $pluginId" }
    }

    override fun hasContributions(pluginId: String): Boolean = contributions.containsKey(pluginId)
}
