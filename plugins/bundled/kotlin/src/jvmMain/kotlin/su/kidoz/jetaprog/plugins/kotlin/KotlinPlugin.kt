package su.kidoz.jetaprog.plugins.kotlin

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinPsiAnalyzer
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzerProvider
import su.kidoz.jetaprog.plugins.kotlin.analysis.LazyKotlinSemanticAnalyzer
import su.kidoz.jetaprog.plugins.kotlin.lint.KotlinSemanticLintProvider
import su.kidoz.jetaprog.plugins.kotlin.lint.KotlinStyleProvider
import su.kidoz.jetaprog.plugins.kotlin.lint.KotlinSyntaxLintProvider
import su.kidoz.jetaprog.plugins.kotlin.providers.KotlinCompletionProvider
import su.kidoz.jetaprog.plugins.kotlin.providers.KotlinPsiCompletionProvider
import su.kidoz.jetaprog.plugins.kotlin.providers.KotlinSemanticCompletionProvider
import su.kidoz.jetaprog.plugins.kotlin.providers.KotlinSemanticDefinitionProvider
import su.kidoz.jetaprog.plugins.support.formatters.formatters
import java.io.File

private val logger = KotlinLogging.logger {}

/**
 * Kotlin language support plugin for JetaProg.
 *
 * Provides:
 * - Code completion
 * - Hover information
 * - Go to definition
 * - Find references
 * - Code formatting
 * - Lint rules (style checks)
 */
public class KotlinPlugin(
    private val classpathProvider: () -> List<String> = { emptyList() },
    private val sharedSemanticAnalyzer: KotlinSemanticAnalyzerProvider? = null,
    private val sharedSymbolIndex: KotlinSymbolIndex? = null,
    private val startProjectServers: (() -> Job)? = null,
) : BasePlugin(
        manifest = descriptor(),
    ) {
    private var projectServers: Job? = null
    private var kotlinLanguageService: KotlinLanguageService? = null
    private var kotlinFormatter: KotlinFormatter? = null
    private var kotlinLanguageClient: LanguageClient? = null
    private var psiAnalyzer: KotlinPsiAnalyzer? = null
    private var ownedSemantics: LazyKotlinSemanticAnalyzer? = null

    override suspend fun onActivate() {
        logger.info { "Activating Kotlin plugin" }

        val workspacePath = context.workspace.rootPath ?: return

        // Register language configuration
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.KOTLIN,
                    extensions = listOf(".kt", ".kts"),
                    aliases = listOf("Kotlin", "kt"),
                ),
            ).also { context.subscriptions.add(it) }

        // Initialize the Kotlin language service over the host's symbol index when
        // one is provided, so completion and hover see the same live index as navigation.
        val service = KotlinLanguageService(sharedSymbolIndex)
        service.initialize(workspacePath)
        kotlinLanguageService = service

        // PSI-backed analyzer (parser-level completion + syntax diagnostics)
        val analyzer = KotlinPsiAnalyzer()
        psiAnalyzer = analyzer

        // Classpath-aware semantic analyzer (diagnostics + member completion).
        // A host-provided analyzer is shared with the embedded LSP server so the
        // expensive compiler environment exists only once per session.
        val semantics =
            sharedSemanticAnalyzer ?: LazyKotlinSemanticAnalyzer { classpathProvider() }.also { ownedSemantics = it }

        // Register completion providers: project symbols from the index, and in-file
        // declarations plus keywords from PSI. The registry folds items sharing a label,
        // and applies the user's native/LSP preference, so no wrapper is needed here.
        val selector = DocumentSelector(languages = listOf(LanguageId.KOTLIN))

        projectServers = startProjectServers?.invoke()
        if (projectServers == null) startKotlinLanguageServerIfAvailable(workspacePath, selector)

        listOf(KotlinCompletionProvider(service), KotlinPsiCompletionProvider(analyzer)).forEach { provider ->
            context.languages
                .registerCompletionProvider(
                    selector = selector,
                    provider = provider,
                    triggerCharacters = listOf('.', ':', '@'),
                ).also { context.subscriptions.add(it) }
        }

        // Register classpath-aware member completion (after '.')
        context.languages
            .registerCompletionProvider(
                selector = selector,
                provider = KotlinSemanticCompletionProvider(semantics),
                triggerCharacters = listOf('.'),
            ).also { context.subscriptions.add(it) }

        // Register resolution-based go-to-definition (same-file precise)
        context.languages
            .registerDefinitionProvider(
                selector = selector,
                provider = KotlinSemanticDefinitionProvider(semantics),
            ).also { context.subscriptions.add(it) }

        // Register hover provider
        context.languages
            .registerHoverProvider(
                selector = selector,
                provider = { document, position ->
                    service.getHover(document.uri.value.filePath(), position)
                },
            ).also { context.subscriptions.add(it) }

        // Register definition provider
        context.languages
            .registerDefinitionProvider(
                selector = selector,
                provider = { document, position ->
                    val location =
                        service.goToDefinition(
                            document.uri.value.filePath(),
                            position,
                            document.getText(),
                        )
                    location?.let {
                        listOf(
                            su.kidoz.jetaprog.plugins.api.language.Location(
                                uri = fileUri(it.filePath),
                                range = it.range,
                            ),
                        )
                    } ?: emptyList()
                },
            ).also { context.subscriptions.add(it) }

        // Register formatting provider
        val formatter = KotlinFormatter()
        kotlinFormatter = formatter
        context.subscriptions.add(context.formatters.register(formatter))

        context.languages
            .registerDocumentFormattingProvider(
                selector = selector,
                provider = { document, options ->
                    val result = formatter.format(document.getText(), options)
                    when (result) {
                        is su.kidoz.jetaprog.plugins.support.formatters.FormattingResult.Success -> result.edits
                        is su.kidoz.jetaprog.plugins.support.formatters.FormattingResult.Failure -> emptyList()
                    }
                },
            ).also { context.subscriptions.add(it) }

        // Register Kotlin style lint provider
        val lintProvider = KotlinStyleProvider()
        context.lint.registerProvider(lintProvider).also { context.subscriptions.add(it) }

        // Register Kotlin syntax diagnostics (parser-backed)
        context.lint.registerProvider(KotlinSyntaxLintProvider(analyzer)).also { context.subscriptions.add(it) }

        // Register Kotlin semantic diagnostics (classpath-aware, with index-nominated project sources)
        context.lint
            .registerProvider(KotlinSemanticLintProvider(semantics, KotlinContextNominator(service.index)))
            .also { context.subscriptions.add(it) }

        logger.info { "Kotlin plugin activated" }
    }

    override suspend fun onDeactivate() {
        projectServers?.cancelAndJoin()
        projectServers = null
        logger.info { "Deactivating Kotlin plugin" }

        kotlinLanguageService?.dispose()
        kotlinLanguageClient?.stop()
        psiAnalyzer?.dispose()
        // A shared analyzer is owned (and disposed) by the host application.
        ownedSemantics?.dispose()
        kotlinLanguageService = null
        kotlinFormatter = null
        kotlinLanguageClient = null
        psiAnalyzer = null
        ownedSemantics = null

        logger.info { "Kotlin plugin deactivated" }
    }

    private suspend fun startKotlinLanguageServerIfAvailable(
        workspacePath: String,
        selector: DocumentSelector,
    ) {
        val command = languageServerCommand() ?: return

        runCatching {
            context.languages.startLanguageServer(
                LanguageServerConfig(
                    name = DEFAULT_KOTLIN_LSP_COMMAND,
                    command = listOf(command),
                    documentSelector = selector,
                    workingDirectory = workspacePath,
                ),
            )
        }.onSuccess { client ->
            kotlinLanguageClient = client
            logger.info { "Kotlin LSP started with command '$command'" }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            logger.warn(error) { "Failed to start Kotlin LSP with command '$command'" }
        }
    }

    public companion object {
        /** Resolve the configured server only when Kotlin editing is requested. */
        public fun languageServerCommand(): String? {
            val configured = System.getenv(KOTLIN_LSP_ENV)?.takeIf { it.isNotBlank() }
            return (configured ?: DEFAULT_KOTLIN_LSP_COMMAND).takeIf(::isCommandAvailable)
        }

        private fun isCommandAvailable(command: String): Boolean {
            val file = File(command)
            if (file.isAbsolute || command.contains(File.separatorChar)) {
                return file.canExecute()
            }

            val path = System.getenv("PATH").orEmpty()
            if (path.isBlank()) return false

            val executableNames =
                if (System.getProperty("os.name").contains("Windows", ignoreCase = true)) {
                    val extensions = System.getenv("PATHEXT")?.split(File.pathSeparator).orEmpty()
                    listOf(command) + extensions.map { extension -> "$command$extension" }
                } else {
                    listOf(command)
                }

            return path
                .split(File.pathSeparator)
                .filter { it.isNotBlank() }
                .any { directory ->
                    executableNames.any { executableName ->
                        File(directory, executableName).canExecute()
                    }
                }
        }

        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "Kotlin Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Kotlin language support including code completion, navigation, and formatting",
                activationEvents = listOf("onLanguage:kotlin"),
                contributes =
                    Contributions(
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "kotlin",
                                    extensions = listOf(".kt", ".kts"),
                                    aliases = listOf("Kotlin", "kt"),
                                ),
                            ),
                    ),
            )

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.kotlin"

        /** Name of the optional external Kotlin server. */
        public const val DEFAULT_KOTLIN_LSP_COMMAND: String = "kotlin-language-server"
        private const val KOTLIN_LSP_ENV = "JETAPROG_KOTLIN_LSP"
    }
}
