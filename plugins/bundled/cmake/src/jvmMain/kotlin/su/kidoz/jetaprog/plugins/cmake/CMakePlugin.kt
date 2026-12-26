package su.kidoz.jetaprog.plugins.cmake

import io.github.oshai.kotlinlogging.KotlinLogging
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.CommandResolver
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import java.io.File

private val logger = KotlinLogging.logger {}

/**
 * Optional CMake script language support backed by `neocmakelsp` (or `cmake-language-server`).
 * Activates only when CMake files are opened and skips server startup when no server binary is installed.
 */
public class CMakePlugin(
    private val languageServerPath: () -> String = { "" },
    private val findExecutable: (String) -> String? = { CommandResolver.find(it) },
) : BasePlugin(manifest = descriptor()) {
    private var client: LanguageClient? = null

    override suspend fun onActivate() {
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.CMAKE,
                    extensions = listOf(".cmake"),
                    filenames = listOf("CMakeLists.txt"),
                    aliases = listOf("CMake"),
                ),
            ).also { context.subscriptions.add(it) }

        val command = serverCommand()
        if (command == null) {
            logger.debug { "No neocmakelsp or cmake-language-server found; CMake LSP not started" }
            return
        }
        val root = context.workspace.rootPath ?: return
        client =
            runCatching {
                context.languages.startLanguageServer(
                    LanguageServerConfig(
                        name = SERVER_NAME,
                        command = listOf(command.first()),
                        args = command.drop(1),
                        documentSelector = DocumentSelector(languages = listOf(LanguageId.CMAKE)),
                        workingDirectory = root,
                    ),
                )
            }.onFailure { error ->
                logger.warn { "Failed to start CMake language server: ${error.message}" }
            }.getOrNull()
    }

    override suspend fun onDeactivate() {
        client?.stop()
        client = null
    }

    internal fun serverCommand(): List<String>? {
        val configured = languageServerPath().trim()
        if (configured.isNotBlank()) {
            val executable = findExecutable(configured) ?: configured
            return listOf(executable) + protocolArgsFor(executable)
        }
        findExecutable("neocmakelsp")?.let { return listOf(it, "stdio") }
        findExecutable("cmake-language-server")?.let { return listOf(it, "--stdio") }
        return null
    }

    private fun protocolArgsFor(executable: String): List<String> =
        if (File(executable).nameWithoutExtension.contains("neocmakelsp", ignoreCase = true)) {
            listOf("stdio")
        } else {
            listOf("--stdio")
        }

    public companion object {
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.cmake"
        public const val SERVER_NAME: String = "cmake-lsp"

        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "CMake Script Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Optional CMake language server integration using neocmakelsp when installed",
                activationEvents = listOf("onLanguage:cmake"),
                contributes =
                    Contributions(
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "cmake",
                                    extensions = listOf(".cmake"),
                                    filenames = listOf("CMakeLists.txt"),
                                    aliases = listOf("CMake"),
                                ),
                            ),
                    ),
            )
    }
}
