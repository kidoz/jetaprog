package su.kidoz.jetaprog.plugins.runtime.services

import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.DisposableCollection
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.language.LanguageDefinition
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.CodeActionProvider
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.DiagnosticCollection
import su.kidoz.jetaprog.plugins.api.services.FormattingProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.InlayHintProvider
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.api.services.LanguageService
import su.kidoz.jetaprog.plugins.api.services.ReferencesProvider
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpProvider
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import su.kidoz.jetaprog.plugins.support.formatters.FormatterHost
import su.kidoz.jetaprog.plugins.support.formatters.FormatterRegistry
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Implementation of LanguageService that delegates to LanguageRegistry.
 *
 * This bridges the plugin API with the underlying language support infrastructure.
 */
public class LanguageServiceImpl(
    private val languageRegistry: LanguageRegistry,
    private val workspacePath: String,
) : LanguageService,
    FormatterHost {
    override val formatters: FormatterRegistry get() = languageRegistry.formatters
    private val diagnosticCollections = mutableListOf<DiagnosticCollectionImpl>()

    override fun registerLanguage(config: LanguageConfiguration): Disposable =
        LanguageDefinitionRegistry.register(
            LanguageDefinition(
                id = config.id,
                extensions = config.extensions,
                filenames = config.filenames,
                aliases = config.aliases,
                firstLine = config.firstLine,
            ),
        )

    override fun registerCompletionProvider(
        selector: DocumentSelector,
        provider: CompletionProvider,
        triggerCharacters: List<Char>,
    ): Disposable {
        val disposables = DisposableCollection()

        for (languageId in selector.getLanguageIds()) {
            disposables.add(
                languageRegistry.registerCompletionProvider(
                    languageId = languageId,
                    provider = provider,
                    selector = selector,
                    triggerCharacters = triggerCharacters.toSet(),
                ),
            )
        }

        return disposables
    }

    override fun registerInlayHintProvider(
        selector: DocumentSelector,
        provider: InlayHintProvider,
    ): Disposable {
        val disposables = DisposableCollection()
        for (languageId in selector.getLanguageIds()) {
            disposables.add(languageRegistry.registerInlayHintProvider(languageId, provider))
        }
        return disposables
    }

    override fun registerHoverProvider(
        selector: DocumentSelector,
        provider: HoverProvider,
    ): Disposable {
        val disposables = DisposableCollection()

        for (languageId in selector.getLanguageIds()) {
            disposables.add(
                languageRegistry.registerHoverProvider(
                    languageId = languageId,
                    provider = provider,
                    selector = selector,
                ),
            )
        }

        return disposables
    }

    override fun registerSignatureHelpProvider(
        selector: DocumentSelector,
        provider: SignatureHelpProvider,
        triggerCharacters: List<Char>,
        retriggerCharacters: List<Char>,
    ): Disposable {
        val disposables = DisposableCollection()

        for (languageId in selector.getLanguageIds()) {
            disposables.add(
                languageRegistry.registerSignatureHelpProvider(
                    languageId = languageId,
                    provider = provider,
                    selector = selector,
                    triggerCharacters = (triggerCharacters + retriggerCharacters).toSet(),
                ),
            )
        }

        return disposables
    }

    override fun registerDefinitionProvider(
        selector: DocumentSelector,
        provider: DefinitionProvider,
    ): Disposable {
        val disposables = DisposableCollection()

        for (languageId in selector.getLanguageIds()) {
            disposables.add(
                languageRegistry.registerDefinitionProvider(
                    languageId = languageId,
                    provider = provider,
                    selector = selector,
                ),
            )
        }

        return disposables
    }

    override fun registerReferencesProvider(
        selector: DocumentSelector,
        provider: ReferencesProvider,
    ): Disposable {
        val disposables = DisposableCollection()

        for (languageId in selector.getLanguageIds()) {
            disposables.add(
                languageRegistry.registerReferencesProvider(
                    languageId = languageId,
                    provider = provider,
                    selector = selector,
                ),
            )
        }

        return disposables
    }

    override fun registerDocumentFormattingProvider(
        selector: DocumentSelector,
        provider: FormattingProvider,
    ): Disposable {
        val disposables = DisposableCollection()

        for (languageId in selector.getLanguageIds()) {
            disposables.add(
                languageRegistry.registerFormattingProvider(
                    languageId = languageId,
                    provider = provider,
                    selector = selector,
                ),
            )
        }

        return disposables
    }

    override fun registerCodeActionProvider(
        selector: DocumentSelector,
        provider: CodeActionProvider,
    ): Disposable {
        val disposables = DisposableCollection()

        for (languageId in selector.getLanguageIds()) {
            disposables.add(
                languageRegistry.registerCodeActionProvider(
                    languageId = languageId,
                    provider = provider,
                    selector = selector,
                ),
            )
        }

        return disposables
    }

    override fun createDiagnosticCollection(name: String): DiagnosticCollection {
        val collection = DiagnosticCollectionImpl(name)
        diagnosticCollections.add(collection)
        return collection
    }

    override suspend fun switchSourceHeader(uri: String): String? = languageRegistry.switchSourceHeader(uri)

    override suspend fun startLanguageServer(config: LanguageServerConfig): LanguageClient {
        val languageIds = config.documentSelector.getLanguageIds().ifEmpty { listOf("unknown") }
        val lspConfig =
            LspServerConfig(
                name = config.name,
                languageId = languageIds.first(),
                command = config.command + config.args,
                workingDirectory = config.workingDirectory,
                environment = config.environment,
                pullDiagnostics = config.pullDiagnostics,
                initializationOptions = config.initializationOptions,
                settings = config.settings.takeIf { it.isNotEmpty() },
                languageIds = languageIds,
                documentScope = config.documentScope,
                languageIdOverrides = config.languageIdOverrides,
                clangdExtensions = config.clangdExtensions,
            )

        val rootUri = fileUri(workspacePath)
        val workspaceFolders = listOf(workspacePath)

        val registration = languageRegistry.registerLspServer(lspConfig, rootUri, workspaceFolders)

        return LanguageClientImpl(config.name, languageRegistry, registration)
    }

    /**
     * Gets the language IDs from a DocumentSelector.
     */
    private fun DocumentSelector.getLanguageIds(): List<String> =
        languages.map { it.value }.ifEmpty {
            // If no specific languages, try to infer from the glob pattern's file part
            listOfNotNull(
                pattern?.let { LanguageDefinitionRegistry.detect(it)?.value },
            )
        }
}

/**
 * Wrapper for LanguageClient that delegates to the registry.
 */
private class LanguageClientImpl(
    private val serverName: String,
    private val registry: LanguageRegistry,
    private val registration: Disposable,
) : LanguageClient {
    private val running = AtomicBoolean(true)

    override val isRunning: Boolean get() = running.get()

    override suspend fun <T> sendRequest(
        method: String,
        params: Any?,
    ): T {
        // Direct LSP requests are not fully supported in this implementation.
        // Language features should be accessed via providers registered with LanguageService.
        @Suppress("UNCHECKED_CAST")
        return null as T
    }

    override suspend fun sendNotification(
        method: String,
        params: Any?,
    ) {
        require(params is JsonObject) { "Expected a JSON notification object" }
        registry.notifyExtension(serverName, method, params)
    }

    override suspend fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            registration.dispose()
        } finally {
            registry.stopLspServer(serverName)
        }
    }
}
