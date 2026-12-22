package su.kidoz.jetaprog.plugins.support

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.completion.mergeDuplicateLabels
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.language.CompletionItem
import su.kidoz.jetaprog.plugins.api.language.CompletionList
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.language.SignatureHelp
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CodeActionProvider
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.api.services.FormattingProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.ReferencesProvider
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpContext
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.CompletionProviderPreference
import su.kidoz.jetaprog.settings.model.LanguageConfig
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Provider source indicating where a feature is provided from.
 */
public enum class ProviderSource {
    /** In-process provider (fast path). */
    InProcess,

    /** External LSP server. */
    Lsp,
}

/**
 * Provider priority for routing decisions.
 */
public enum class ProviderPriority {
    /** Use in-process first, fallback to LSP. */
    InProcessFirst,

    /** Use LSP first, fallback to in-process. */
    LspFirst,

    /** Only use in-process. */
    InProcessOnly,

    /** Only use LSP. */
    LspOnly,
}

/**
 * Configuration for a hybrid language provider.
 */
public data class HybridProviderConfig(
    val languageId: String,
    val priority: ProviderPriority = ProviderPriority.InProcessFirst,
    val features: Set<LanguageFeature> = LanguageFeature.entries.toSet(),
)

/**
 * Supported language features.
 */
public enum class LanguageFeature {
    Completion,
    Hover,
    SignatureHelp,
    Definition,
    References,
    DocumentSymbol,
    CodeAction,
    Formatting,
    Diagnostics,
}

/**
 * Registered provider with metadata.
 */
public data class RegisteredProvider<T>(
    val provider: T,
    val source: ProviderSource,
    val priority: Int = 0,
    /**
     * Optional selector restricting the provider to matching documents (e.g. a glob such
     * as `**&#47;application*.yml`). Null means the provider applies to every document of
     * the language.
     */
    val selector: DocumentSelector? = null,
    /** Typed characters that should invoke this provider, on top of the editor defaults. */
    val triggerCharacters: Set<Char> = emptySet(),
    /** Restrict external providers to the documents owned by their server. */
    val accepts: ((String) -> Boolean)? = null,
)

/**
 * Hybrid language provider that routes requests to in-process or LSP providers.
 *
 * This class manages multiple providers for a single language and routes
 * requests based on priority, availability, and configuration.
 */
private val logger = KotlinLogging.logger {}

public class HybridLanguageProvider(
    private val config: HybridProviderConfig,
    private val settingsService: SettingsService,
) {
    private val completionProviders = CopyOnWriteArrayList<RegisteredProvider<CompletionProvider>>()
    private val hoverProviders = CopyOnWriteArrayList<RegisteredProvider<HoverProvider>>()
    private val signatureHelpProviders = CopyOnWriteArrayList<RegisteredProvider<SignatureHelpProvider>>()
    private val definitionProviders = CopyOnWriteArrayList<RegisteredProvider<DefinitionProvider>>()
    private val referencesProviders = CopyOnWriteArrayList<RegisteredProvider<ReferencesProvider>>()
    private val formattingProviders = CopyOnWriteArrayList<RegisteredProvider<FormattingProvider>>()
    private val codeActionProviders = CopyOnWriteArrayList<RegisteredProvider<CodeActionProvider>>()

    /**
     * Register an in-process completion provider.
     */
    public fun registerCompletionProvider(
        provider: CompletionProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
        triggerCharacters: Set<Char> = emptySet(),
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.InProcess, priority, selector, triggerCharacters)
        completionProviders.add(registered)
        completionProviders.sortByDescending { it.priority }
        return Disposable { completionProviders.remove(registered) }
    }

    /**
     * Register an in-process hover provider.
     */
    public fun registerHoverProvider(
        provider: HoverProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.InProcess, priority, selector)
        hoverProviders.add(registered)
        hoverProviders.sortByDescending { it.priority }
        return Disposable { hoverProviders.remove(registered) }
    }

    /**
     * Register an in-process signature help provider.
     */
    public fun registerSignatureHelpProvider(
        provider: SignatureHelpProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
        triggerCharacters: Set<Char> = emptySet(),
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.InProcess, priority, selector, triggerCharacters)
        signatureHelpProviders.add(registered)
        signatureHelpProviders.sortByDescending { it.priority }
        return Disposable { signatureHelpProviders.remove(registered) }
    }

    /** Characters the in-process completion providers asked to be invoked on. */
    public fun completionTriggerCharacters(): Set<Char> =
        completionProviders.flatMapTo(mutableSetOf()) {
            it.triggerCharacters
        }

    /** Characters the in-process signature help providers asked to be invoked on. */
    public fun signatureHelpTriggerCharacters(): Set<Char> =
        signatureHelpProviders.flatMapTo(mutableSetOf()) { it.triggerCharacters }

    /**
     * Register an in-process definition provider.
     */
    public fun registerDefinitionProvider(
        provider: DefinitionProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.InProcess, priority, selector)
        definitionProviders.add(registered)
        definitionProviders.sortByDescending { it.priority }
        return Disposable { definitionProviders.remove(registered) }
    }

    /**
     * Register an in-process references provider.
     */
    public fun registerReferencesProvider(
        provider: ReferencesProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.InProcess, priority, selector)
        referencesProviders.add(registered)
        referencesProviders.sortByDescending { it.priority }
        return Disposable { referencesProviders.remove(registered) }
    }

    /**
     * Register an in-process formatting provider.
     */
    public fun registerFormattingProvider(
        provider: FormattingProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.InProcess, priority, selector)
        formattingProviders.add(registered)
        formattingProviders.sortByDescending { it.priority }
        return Disposable { formattingProviders.remove(registered) }
    }

    /**
     * Register an in-process code action provider.
     */
    public fun registerCodeActionProvider(
        provider: CodeActionProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.InProcess, priority, selector)
        codeActionProviders.add(registered)
        codeActionProviders.sortByDescending { it.priority }
        return Disposable { codeActionProviders.remove(registered) }
    }

    /**
     * Register an LSP-backed completion provider.
     */
    public fun registerLspCompletionProvider(
        provider: CompletionProvider,
        priority: Int = -1,
        accepts: ((String) -> Boolean)? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.Lsp, priority, accepts = accepts)
        completionProviders.add(registered)
        completionProviders.sortByDescending { it.priority }
        return Disposable { completionProviders.remove(registered) }
    }

    /**
     * Register an LSP-backed hover provider.
     */
    public fun registerLspHoverProvider(
        provider: HoverProvider,
        priority: Int = -1,
        accepts: ((String) -> Boolean)? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.Lsp, priority, accepts = accepts)
        hoverProviders.add(registered)
        hoverProviders.sortByDescending { it.priority }
        return Disposable { hoverProviders.remove(registered) }
    }

    /**
     * Register an LSP-backed signature help provider.
     */
    public fun registerLspSignatureHelpProvider(
        provider: SignatureHelpProvider,
        priority: Int = -1,
        accepts: ((String) -> Boolean)? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.Lsp, priority, accepts = accepts)
        signatureHelpProviders.add(registered)
        signatureHelpProviders.sortByDescending { it.priority }
        return Disposable { signatureHelpProviders.remove(registered) }
    }

    /**
     * Register an LSP-backed definition provider.
     */
    public fun registerLspDefinitionProvider(
        provider: DefinitionProvider,
        priority: Int = -1,
        accepts: ((String) -> Boolean)? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.Lsp, priority, accepts = accepts)
        definitionProviders.add(registered)
        definitionProviders.sortByDescending { it.priority }
        return Disposable { definitionProviders.remove(registered) }
    }

    /**
     * Register an LSP-backed references provider.
     */
    public fun registerLspReferencesProvider(
        provider: ReferencesProvider,
        priority: Int = -1,
        accepts: ((String) -> Boolean)? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.Lsp, priority, accepts = accepts)
        referencesProviders.add(registered)
        referencesProviders.sortByDescending { it.priority }
        return Disposable { referencesProviders.remove(registered) }
    }

    /**
     * Register an LSP-backed formatting provider.
     */
    public fun registerLspFormattingProvider(
        provider: FormattingProvider,
        priority: Int = -1,
        accepts: ((String) -> Boolean)? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.Lsp, priority, accepts = accepts)
        formattingProviders.add(registered)
        formattingProviders.sortByDescending { it.priority }
        return Disposable { formattingProviders.remove(registered) }
    }

    /**
     * Register an LSP-backed code action provider.
     */
    public fun registerLspCodeActionProvider(
        provider: CodeActionProvider,
        priority: Int = -1,
        accepts: ((String) -> Boolean)? = null,
    ): Disposable {
        val registered = RegisteredProvider(provider, ProviderSource.Lsp, priority, accepts = accepts)
        codeActionProviders.add(registered)
        codeActionProviders.sortByDescending { it.priority }
        return Disposable { codeActionProviders.remove(registered) }
    }

    // ========================================================================
    // Provider Invocation
    // ========================================================================

    /**
     * Get completions from the appropriate provider based on settings.
     *
     * @param accept Optional document-specific filter applied before duplicate labels are merged.
     */
    public suspend fun provideCompletions(
        document: TextDocument,
        position: TextPosition,
        context: CompletionContext,
        accept: ((CompletionItem) -> Boolean)? = null,
    ): CompletionList {
        val languageConfig = languageConfig()
        val preference =
            languageConfig.featurePreferences[LanguageFeature.Completion.name]
                ?: languageConfig.completionPreference

        val applicableProviders = forDocument(completionProviders, document)
        val nativeProviders = applicableProviders.filter { it.source == ProviderSource.InProcess }
        val lspProviders = applicableProviders.filter { it.source == ProviderSource.Lsp }

        val allItems = mutableListOf<CompletionItem>()
        var allIncomplete = false

        val providersToRun: List<RegisteredProvider<CompletionProvider>> =
            when (preference) {
                CompletionProviderPreference.Native -> nativeProviders
                CompletionProviderPreference.Lsp -> lspProviders
                CompletionProviderPreference.Hybrid -> applicableProviders // Both
            }

        for (registered in providersToRun.sortedByDescending { it.priority }) {
            try {
                val result = registered.provider.provideCompletionItems(document, position, context)
                if (result != null) {
                    if (accept == null) {
                        allItems.addAll(result.items)
                    } else {
                        result.items.filterTo(allItems, accept)
                    }
                    if (result.isIncomplete) {
                        allIncomplete = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Language provider failed: ${e.message}" }
                // Continue to next provider
            }
        }

        // Providers overlap (index, PSI and a language server can all offer the same
        // symbol). Items sharing a label are folded into one that keeps the server's
        // rank and edits alongside the native provider's documentation.
        return CompletionList(allItems.mergeDuplicateLabels(), allIncomplete)
    }

    /**
     * Get hover information from the appropriate provider.
     */
    public suspend fun provideHover(
        document: TextDocument,
        position: TextPosition,
    ): Hover? {
        val providers = getOrderedProviders(LanguageFeature.Hover, forDocument(hoverProviders, document))

        for (registered in providers) {
            try {
                val result = registered.provider.provideHover(document, position)
                if (result != null) {
                    return result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Language provider failed: ${e.message}" }
                // Continue to next provider
            }
        }

        return null
    }

    /**
     * Get signature help from the appropriate provider.
     */
    public suspend fun provideSignatureHelp(
        document: TextDocument,
        position: TextPosition,
        context: SignatureHelpContext,
    ): SignatureHelp? {
        val providers =
            getOrderedProviders(LanguageFeature.SignatureHelp, forDocument(signatureHelpProviders, document))

        for (registered in providers) {
            try {
                val result = registered.provider.provideSignatureHelp(document, position, context)
                if (result != null) {
                    return result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Language provider failed: ${e.message}" }
                // Continue to next provider
            }
        }

        return null
    }

    /**
     * Get definition locations from the appropriate provider.
     */
    public suspend fun provideDefinition(
        document: TextDocument,
        position: TextPosition,
    ): List<Location> {
        val providers = getOrderedProviders(LanguageFeature.Definition, forDocument(definitionProviders, document))

        for (registered in providers) {
            try {
                val result = registered.provider.provideDefinition(document, position)
                if (result.isNotEmpty()) {
                    return result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Language provider failed: ${e.message}" }
                // Continue to next provider
            }
        }

        return emptyList()
    }

    /**
     * Get reference locations from the appropriate provider.
     */
    public suspend fun provideReferences(
        document: TextDocument,
        position: TextPosition,
        includeDeclaration: Boolean,
    ): List<Location> {
        val providers = getOrderedProviders(LanguageFeature.References, forDocument(referencesProviders, document))

        for (registered in providers) {
            try {
                val result = registered.provider.provideReferences(document, position, includeDeclaration)
                if (result.isNotEmpty()) {
                    return result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Language provider failed: ${e.message}" }
                // Continue to next provider
            }
        }

        return emptyList()
    }

    /**
     * Get formatting edits from the appropriate provider.
     */
    public suspend fun provideFormatting(
        document: TextDocument,
        options: FormattingOptions,
    ): List<TextEdit> {
        val providers = getOrderedProviders(LanguageFeature.Formatting, forDocument(formattingProviders, document))

        for (registered in providers) {
            try {
                val result = registered.provider.provideDocumentFormattingEdits(document, options)
                if (result.isNotEmpty()) {
                    return result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Language provider failed: ${e.message}" }
                // Continue to next provider
            }
        }

        return emptyList()
    }

    /**
     * Get code actions from the appropriate provider.
     */
    public suspend fun provideCodeActions(
        document: TextDocument,
        range: TextRange,
        context: CodeActionContext,
    ): List<CodeAction> {
        val providers = getOrderedProviders(LanguageFeature.CodeAction, forDocument(codeActionProviders, document))
        val byTitle = LinkedHashMap<String, CodeAction>()

        for (registered in providers) {
            try {
                val result = registered.provider.provideCodeActions(document, range, context)
                for (action in result) {
                    byTitle.putIfAbsent(action.title, action)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Language provider failed: ${e.message}" }
                // Continue to next provider
            }
        }

        return byTitle.values.toList()
    }

    /**
     * Keeps only providers whose selector matches the document (providers without a
     * selector always apply).
     */
    private fun <T> forDocument(
        providers: List<RegisteredProvider<T>>,
        document: TextDocument,
    ): List<RegisteredProvider<T>> =
        providers.filter { registered ->
            registered.accepts?.invoke(document.uri.value) != false &&
                registered.selector?.matches(document.languageId, document.uri.value) != false
        }

    private fun languageConfig(): LanguageConfig =
        settingsService.getCurrentSettings().languages.languages[config.languageId] ?: LanguageConfig()

    /**
     * Resolves the effective routing for a feature: an explicit per-feature user preference
     * wins; otherwise the provider-level configuration applies.
     */
    private fun effectivePriority(feature: LanguageFeature): ProviderPriority =
        when (languageConfig().featurePreferences[feature.name]) {
            CompletionProviderPreference.Native -> ProviderPriority.InProcessOnly
            CompletionProviderPreference.Lsp -> ProviderPriority.LspOnly
            CompletionProviderPreference.Hybrid -> config.priority
            null -> config.priority
        }

    private fun <T> getOrderedProviders(
        feature: LanguageFeature,
        providers: List<RegisteredProvider<T>>,
    ): List<RegisteredProvider<T>> =
        when (effectivePriority(feature)) {
            ProviderPriority.InProcessFirst -> {
                providers.sortedWith(
                    compareByDescending<RegisteredProvider<T>> { it.source == ProviderSource.InProcess }
                        .thenByDescending { it.priority },
                )
            }

            ProviderPriority.LspFirst -> {
                providers.sortedWith(
                    compareByDescending<RegisteredProvider<T>> { it.source == ProviderSource.Lsp }
                        .thenByDescending { it.priority },
                )
            }

            ProviderPriority.InProcessOnly -> {
                providers.filter { it.source == ProviderSource.InProcess }
            }

            ProviderPriority.LspOnly -> {
                providers.filter { it.source == ProviderSource.Lsp }
            }
        }
}
