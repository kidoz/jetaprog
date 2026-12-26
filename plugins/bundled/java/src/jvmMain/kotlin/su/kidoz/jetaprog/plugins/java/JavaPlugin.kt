package su.kidoz.jetaprog.plugins.java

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
import su.kidoz.jetaprog.plugins.support.formatters.ExternalStdioFormatter
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import su.kidoz.jetaprog.plugins.support.formatters.formatters

private val logger = KotlinLogging.logger {}

/**
 * Java language support backed by Eclipse JDT Language Server and
 * google-java-format when those tools are installed.
 *
 * @property languageServerCommand Eclipse JDT LS launcher command.
 * @property startProjectServers Desktop lifecycle for independently owned Java projects.
 * @property formatterCommand google-java-format command.
 */
public class JavaPlugin(
    private val languageServerCommand: String = DEFAULT_LANGUAGE_SERVER_COMMAND,
    private val formatterCommand: String = DEFAULT_FORMATTER_COMMAND,
    private val startProjectServers: (() -> Job)? = null,
) : BasePlugin(
        manifest = descriptor(),
    ) {
    private var projectServers: Job? = null
    private var languageClient: LanguageClient? = null

    override suspend fun onActivate() {
        val workspacePath = context.workspace.rootPath ?: return
        logger.info { "Activating Java plugin" }

        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.JAVA,
                    extensions = JAVA_EXTENSIONS,
                    aliases = listOf("Java"),
                ),
            ).also { context.subscriptions.add(it) }

        val selector = DocumentSelector(languages = listOf(LanguageId.JAVA))
        context.subscriptions.add(
            context.languages.registerCompletionProvider(selector, JavaLevelCompletions(context.build)),
        )
        // The native level can differ from the server (per-module overrides and passive build hints).
        context.subscriptions.add(context.lint.registerProvider(JavaLevelLintProvider(context.build)))
        val formatter =
            ExternalStdioFormatter(
                languageId = LanguageId.JAVA,
                command = listOf(formatterCommand, "-"),
                displayName = "google-java-format",
                workingDirectory = workspacePath,
            )
        context.subscriptions.add(context.formatters.register(formatter))
        context.languages
            .registerDocumentFormattingProvider(selector) { document, options ->
                when (val result = formatter.format(document.getText(), options)) {
                    is FormattingResult.Success -> result.edits
                    is FormattingResult.Failure -> emptyList()
                }
            }.also { context.subscriptions.add(it) }

        projectServers = startProjectServers?.invoke()
        if (projectServers != null) return

        try {
            languageClient =
                context.languages.startLanguageServer(
                    LanguageServerConfig(
                        name = LANGUAGE_SERVER_NAME,
                        command = listOf(languageServerCommand),
                        args = listOf("-data", "$workspacePath/.jetaprog/jdtls-workspace"),
                        documentSelector = selector,
                        workingDirectory = workspacePath,
                    ),
                )
            logger.info { "Eclipse JDT Language Server started" }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logger.warn { "Eclipse JDT Language Server is unavailable: ${error.message}" }
        }
    }

    override suspend fun onDeactivate() {
        projectServers?.cancelAndJoin()
        projectServers = null
        languageClient?.stop()
        languageClient = null
        logger.info { "Deactivating Java plugin" }
    }

    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "Java Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Java support with Eclipse JDT LS, navigation, diagnostics, and formatting",
                activationEvents = listOf("onLanguage:java"),
                contributes =
                    Contributions(
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = LanguageId.JAVA.value,
                                    extensions = JAVA_EXTENSIONS,
                                    aliases = listOf("Java"),
                                ),
                            ),
                    ),
            )

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.java"

        /** File extensions handled by the Java plugin. */
        public val JAVA_EXTENSIONS: List<String> = listOf(".java")

        /** Server name used in project diagnostics. */
        public const val LANGUAGE_SERVER_NAME: String = "eclipse-jdt-language-server"

        /** Default Eclipse JDT LS executable. */
        public const val DEFAULT_LANGUAGE_SERVER_COMMAND: String = "jdtls"
        private const val DEFAULT_FORMATTER_COMMAND = "google-java-format"
    }
}
