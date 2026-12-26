package su.kidoz.jetaprog.plugins.python

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.python.frameworks.registerPythonFrameworks
import su.kidoz.jetaprog.plugins.python.lint.MypyLintOptions
import su.kidoz.jetaprog.plugins.python.lint.MypyLintProvider
import su.kidoz.jetaprog.plugins.python.lint.RuffLintProvider
import su.kidoz.jetaprog.plugins.support.formatters.formatters

private val logger = KotlinLogging.logger {}

/**
 * Python language support plugin for JetaProg.
 *
 * Provides:
 * - Language server integration (Pyright or Pylsp)
 * - Ruff linting and code formatting, plus optional mypy alongside Pyright
 * - FastAPI, Pydantic, pydantic-settings and structguru assistance
 */
public class PythonPlugin(
    private val executor: ProcessExecutor = JvmProcessExecutor(),
    private val startProjectServers: (() -> Job)? = null,
    private val ruffForDocument: (String) -> String? = { null },
    private val pythonForDocument: (suspend (String) -> String?)? = null,
    private val mypyOptionsFor: (String) -> MypyLintOptions = { MypyLintOptions() },
    private val projectRootForDocument: suspend (String) -> String? = { null },
) : BasePlugin(
        manifest = descriptor(),
    ) {
    private var projectServers: Job? = null
    private var client: LanguageClient? = null

    override suspend fun onActivate() {
        logger.info { "Activating Python plugin" }

        val workspacePath = context.workspace.rootPath ?: return

        // Register language configuration
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.PYTHON,
                    extensions = listOf(".py", ".pyi", ".pyw"),
                    aliases = listOf("Python", "py"),
                ),
            ).also { context.subscriptions.add(it) }

        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.PLAIN_TEXT,
                    extensions = listOf(".txt"),
                    filenames = listOf("requirements.txt"),
                ),
            ).also { context.subscriptions.add(it) }

        // Register formatting provider using PythonFormatter
        val selector = DocumentSelector(languages = listOf(LanguageId.PYTHON))
        val formatter = PythonFormatter(executor = executor, ruffForDocument = ruffForDocument)
        context.subscriptions.add(context.formatters.register(formatter))

        context.languages
            .registerDocumentFormattingProvider(
                selector = selector,
                provider = { document, options ->
                    val result =
                        formatter.formatDocument(
                            document.getText(),
                            options.copy(documentUri = document.uri.value),
                        )
                    when (result) {
                        is su.kidoz.jetaprog.plugins.support.formatters.FormattingResult.Success -> result.edits
                        is su.kidoz.jetaprog.plugins.support.formatters.FormattingResult.Failure -> emptyList()
                    }
                },
            ).also { context.subscriptions.add(it) }

        // Register Ruff lint provider
        val ruffProvider = RuffLintProvider(processExecutor = executor, ruffForDocument = ruffForDocument)
        context.lint.registerProvider(ruffProvider).also { context.subscriptions.add(it) }
        if (pythonForDocument != null) {
            val mypyProvider =
                MypyLintProvider(
                    executor = executor,
                    pythonForDocument = pythonForDocument,
                    optionsFor = mypyOptionsFor,
                    projectRootFor = projectRootForDocument,
                )
            context.lint.registerProvider(mypyProvider).also { context.subscriptions.add(it) }
        }

        // FastAPI, Pydantic and structguru providers share the Python switch and lifetime.
        context.registerPythonFrameworks(ruffForDocument, executor)

        projectServers = startProjectServers?.invoke()
        if (projectServers == null) {
            // Hosts without project routing use a single server for the workspace.
            for ((name, command) in serverCommands) {
                try {
                    client =
                        context.languages.startLanguageServer(
                            LanguageServerConfig(
                                name = name,
                                command = command.take(1),
                                args = command.drop(1),
                                documentSelector = selector,
                                workingDirectory = workspacePath,
                                settings =
                                    if (name == "pyright") {
                                        mapOf("python" to mapOf("analysis" to mapOf("autoImportCompletions" to true)))
                                    } else {
                                        emptyMap()
                                    },
                            ),
                        )
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    logger.warn { "Cannot start $name: ${error.message}" }
                }
            }
        }
        logger.info { "Python plugin activated" }
    }

    override suspend fun onDeactivate() {
        projectServers?.cancelAndJoin()
        projectServers = null
        client?.stop()
        client = null
        logger.info { "Deactivating Python plugin" }
    }

    public companion object {
        /** Plugin identifier shared with dependent Python support plugins. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.python"

        /** Server commands in preference order, with the same fallback for each project. */
        public val serverCommands: Map<String, List<String>> =
            mapOf("pyright" to listOf("pyright-langserver", "--stdio"), "pylsp" to listOf("pylsp"))

        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = "su.kidoz.jetaprog.python",
                name = "Python Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Python language support with LSP, Ruff, and FastAPI/Pydantic/structguru tools",
                activationEvents = listOf("onLanguage:python", "onLanguage:dotenv", "onFileName:requirements.txt"),
                contributes =
                    Contributions(
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "python",
                                    extensions = listOf(".py", ".pyi", ".pyw"),
                                    aliases = listOf("Python", "py"),
                                ),
                            ),
                    ),
            )
    }
}
