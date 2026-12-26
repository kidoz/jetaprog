package su.kidoz.jetaprog.plugins.vala

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig

private val logger = KotlinLogging.logger {}

/** Vala and VAPI editing support. Desktop sessions supply a server pool scoped to open files. */
public class ValaPlugin(
    private val startProjectServers: (() -> Job)? = null,
) : BasePlugin(manifest = descriptor()) {
    private var projectServers: Job? = null
    private var client: LanguageClient? = null

    override suspend fun onActivate() {
        logger.info { "Activating Vala plugin" }

        val workspacePath = context.workspace.rootPath ?: return

        // Register language configuration for Vala
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.VALA,
                    extensions = listOf(".vala"),
                    aliases = listOf("Vala"),
                ),
            ).also { context.subscriptions.add(it) }

        // Register language configuration for VAPI (Vala API bindings)
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.VAPI,
                    extensions = listOf(".vapi"),
                    aliases = listOf("Vala API", "VAPI"),
                ),
            ).also { context.subscriptions.add(it) }

        projectServers = startProjectServers?.invoke()
        if (projectServers != null) return

        val selector = DocumentSelector(languages = listOf(LanguageId.VALA, LanguageId.VAPI))
        for (command in listOf(DEFAULT_COMMAND, ALTERNATIVE_COMMAND)) {
            val config =
                LanguageServerConfig(
                    name = command,
                    command = listOf(command),
                    documentSelector = selector,
                    workingDirectory = workspacePath,
                )
            try {
                client = context.languages.startLanguageServer(config)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logger.warn { "Cannot start $command: ${error.message}" }
            }
        }
    }

    override suspend fun onDeactivate() {
        projectServers?.cancelAndJoin()
        projectServers = null
        client?.stop()
        client = null
    }

    public companion object {
        /** Stable ID for the Vala language switch. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.vala"

        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "Vala Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Vala language support with Language Server integration",
                activationEvents = listOf("onLanguage:vala", "onLanguage:vapi"),
                contributes =
                    Contributions(
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "vala",
                                    extensions = listOf(".vala", ".vapi"),
                                    aliases = listOf("Vala", "vala"),
                                ),
                            ),
                    ),
            )

        /** Default command to start the Vala Language Server. */
        public const val DEFAULT_COMMAND: String = "vala-language-server"

        /** Alternative command name used by some distributions. */
        public const val ALTERNATIVE_COMMAND: String = "vls"
    }
}
