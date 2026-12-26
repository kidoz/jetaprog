package su.kidoz.jetaprog.plugins.just

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.ReferencesProvider
import su.kidoz.jetaprog.plugins.support.formatters.ExternalStdioFormatter
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import su.kidoz.jetaprog.plugins.support.formatters.formatters

private val logger = KotlinLogging.logger {}

/**
 * Justfile editing and recipe commands. Editing works without the just executable except for formatting.
 *
 * @property fileSystem The file system justfiles are read from.
 * @property justCommand The executable used for formatting and recipe commands.
 * @property platform The system used to evaluate conditional attributes.
 * @property onFirstDocument Desktop host callback that defers providers until a Just document is open.
 */
public class JustPlugin(
    private val fileSystem: FileSystem,
    private val justCommand: String = DEFAULT_JUST_COMMAND,
    private val platform: JustPlatform = currentPlatform(),
    private val onFirstDocument: ((() -> Unit) -> Job)? = null,
) : BasePlugin(
        manifest = descriptor(),
    ) {
    private var waitingForDocument: Job? = null

    override suspend fun onActivate() {
        logger.info { "Activating just plugin" }
        val root = context.workspace.rootPath
        val loader = JustProjectLoader(fileSystem, root)
        JustCommands(context, fileSystem, justCommand, loader).register().forEach(::keep)

        fun registerEditing() {
            val selector = DocumentSelector(languages = listOf(LanguageId.JUST))
            keep(context.languages.registerLanguage(languageConfiguration()))
            registerFeatures(selector, loader)
            registerFormatter(selector, root)
            keep(context.lint.registerProvider(JustLintProvider(loader, platform)))
        }

        if (onFirstDocument == null) {
            registerEditing()
        } else {
            waitingForDocument = onFirstDocument.invoke(::registerEditing)
        }
    }

    override suspend fun onDeactivate() {
        waitingForDocument?.cancelAndJoin()
        waitingForDocument = null
        logger.info { "Deactivating just plugin" }
    }

    /** Completion, hover, and navigation, which read the project of the document asked about. */
    private fun registerFeatures(
        selector: DocumentSelector,
        loader: JustProjectLoader,
    ) {
        val features = JustFeatures(loader)
        keep(
            context.languages.registerCompletionProvider(
                selector,
                CompletionProvider { document, position, _ ->
                    val items =
                        features.completion(
                            pathOf(document.uri.value),
                            document.getText(),
                            document.offsetAt(position),
                        )
                    items.takeIf { it.isNotEmpty() }?.let { CompletionList(it) }
                },
                triggerCharacters = listOf(':', '[', '{'),
            ),
        )
        keep(
            context.languages.registerHoverProvider(
                selector,
                HoverProvider { document, position ->
                    val hover =
                        features.hover(
                            pathOf(document.uri.value),
                            document.getText(),
                            document.offsetAt(position),
                        )
                    hover?.let {
                        Hover(
                            contents =
                                listOfNotNull(
                                    MarkedString.Code(LanguageId.JUST.value, it.code),
                                    it.documentation?.let(MarkedString::Markdown),
                                ),
                        )
                    }
                },
            ),
        )
        keep(
            context.languages.registerDefinitionProvider(
                selector,
                DefinitionProvider { document, position ->
                    features
                        .definitions(pathOf(document.uri.value), document.getText(), document.offsetAt(position))
                        .mapNotNull(JustLocation::asEditorLocation)
                },
            ),
        )
        keep(
            context.languages.registerReferencesProvider(
                selector,
                ReferencesProvider { document, position, includeDeclaration ->
                    features
                        .references(
                            pathOf(document.uri.value),
                            document.getText(),
                            document.offsetAt(position),
                            includeDeclaration,
                        ).mapNotNull(JustLocation::asEditorLocation)
                },
            ),
        )
    }

    /**
     * Formats with `just --fmt`, which writes the formatted justfile to standard output when it
     * reads the justfile from there.
     */
    private fun registerFormatter(
        selector: DocumentSelector,
        workspacePath: String?,
    ) {
        val formatter =
            ExternalStdioFormatter(
                languageId = LanguageId.JUST,
                command = listOf(justCommand, "--justfile", "-", "--fmt", "--unstable"),
                displayName = "just --fmt",
                workingDirectory = workspacePath,
            )
        keep(context.formatters.register(formatter))
        keep(
            context.languages.registerDocumentFormattingProvider(selector) { document, options ->
                when (val result = formatter.format(document.getText(), options)) {
                    is FormattingResult.Success -> result.edits

                    // A justfile `just` cannot parse is left as it is; the lint rules say why.
                    is FormattingResult.Failure -> emptyList()
                }
            },
        )
    }

    private fun languageConfiguration(): LanguageConfiguration =
        LanguageConfiguration(
            id = LanguageId.JUST,
            extensions = JUST_EXTENSIONS,
            filenames = JUST_FILENAMES,
            aliases = listOf("Just", "Justfile"),
        )

    private fun keep(disposable: Disposable) {
        context.subscriptions.add(disposable)
    }

    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "just",
                version = "1.0.0",
                license = "Apache-2.0",
                description = PLUGIN_DESCRIPTION,
                activationEvents = listOf("onLanguage:just") + COMMANDS.map { (id, _) -> "onCommand:$id" },
                contributes =
                    Contributions(
                        languages = listOf(languageContribution()),
                        commands =
                            COMMANDS.map { (id, title) ->
                                CommandContribution(
                                    command = id,
                                    title = title.removePrefix("just: "),
                                    category = "just",
                                )
                            },
                    ),
            )

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.just"

        /** Description shared with the bundled plugin catalog. */
        public const val PLUGIN_DESCRIPTION: String =
            "just support: completion, navigation, checks before a run, formatting, and recipe commands"

        /** File extensions handled by the plugin. */
        public val JUST_EXTENSIONS: List<String> = listOf(".just")

        /** Names of the root justfile, which `just` also finds capitalized as `Justfile`. */
        public val JUST_FILENAMES: List<String> = listOf("justfile", ".justfile")

        /** Runs a recipe of the project of the open document. */
        public const val COMMAND_RUN: String = "just.run"

        /** Lists the recipes of that project in a terminal. */
        public const val COMMAND_LIST: String = "just.list"

        /** Prints one line per recipe of that project. */
        public const val COMMAND_SUMMARY: String = "just.summary"

        /** Prints the value of a variable of that project. */
        public const val COMMAND_EVALUATE: String = "just.evaluate"

        /** Creates a justfile at the root of the workspace. */
        public const val COMMAND_INIT: String = "just.init"

        /** Command ids with their titles, in catalog order. */
        public val COMMANDS: List<Pair<String, String>> =
            listOf(
                COMMAND_RUN to "just: Run Recipe",
                COMMAND_LIST to "just: List Recipes",
                COMMAND_SUMMARY to "just: Show Summary",
                COMMAND_EVALUATE to "just: Evaluate Variable",
                COMMAND_INIT to "just: Create Justfile",
            )

        private const val DEFAULT_JUST_COMMAND = "just"
    }
}

private fun languageContribution(): LanguageContribution =
    LanguageContribution(
        id = LanguageId.JUST.value,
        extensions = JustPlugin.JUST_EXTENSIONS,
        filenames = JustPlugin.JUST_FILENAMES,
        aliases = listOf("Just", "Justfile"),
    )

/** A definition or a use as the editor addresses it; null for a buffer that is not saved. */
private fun JustLocation.asEditorLocation(): Location? =
    path?.let {
        Location(fileUri(it), TextRange(TextPosition(start.line, start.column), TextPosition(end.line, end.column)))
    }
