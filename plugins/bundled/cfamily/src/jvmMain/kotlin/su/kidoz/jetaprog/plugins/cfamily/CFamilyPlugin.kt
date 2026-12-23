package su.kidoz.jetaprog.plugins.cfamily

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.support.formatters.formatters
import java.io.File

private val logger = KotlinLogging.logger {}

/**
 * Shared activation logic for the C and C++ plugins.
 *
 * Both languages share one clangd process per project and a build integration, so
 * everything except the language identity lives here. [CPlugin] and [CppPlugin] stay
 * separate so a project can enable either on its own.
 *
 * @property languageId The language this plugin owns.
 * @property commandPrefix Namespace for the commands this plugin registers, e.g. `cpp`.
 * @property extensions File extensions mapped to [languageId].
 * @property aliases Display aliases for [languageId].
 * @property cStandard C standard applied to CMake configuration and generated clangd config.
 * @property cppStandard C++ standard applied to CMake configuration and generated clangd config.
 * @property clangdExecutable Path or name of the clangd binary.
 * @property processExecutor Launcher shared with workspace build tools.
 * @property clangdHost Optional session manager for separate project servers.
 * @property clangFormatExecutable Path or name of the clang-format binary.
 */
public abstract class CFamilyPlugin(
    manifest: PluginManifest,
    protected val languageId: LanguageId,
    protected val commandPrefix: String,
    protected val extensions: List<String>,
    protected val aliases: List<String>,
    protected val cStandard: CStandard = CStandard.LATEST,
    protected val cppStandard: CppStandard = CppStandard.LATEST,
    protected val clangdExecutable: String = ClangdOptions.DEFAULT_EXECUTABLE,
    protected val clangFormatExecutable: String = "clang-format",
    private val processExecutor: ProcessExecutor = JvmProcessExecutor(),
    private val clangdHost: ClangdHost? = null,
) : BasePlugin(manifest) {
    private var standaloneRunning = false

    /**
     * Build system integration for this workspace, available after activation.
     */
    public var buildSupport: CFamilyBuildSupport? = null
        private set

    /**
     * Whether clangd is running for this workspace.
     */
    public val isLanguageServerRunning: Boolean
        get() = clangdHost?.isRunning(languageId) ?: standaloneRunning

    override suspend fun onActivate() {
        logger.info { "Activating ${manifest.name}" }

        val root = context.workspace.rootPath ?: return

        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = languageId,
                    extensions = extensions,
                    aliases = aliases,
                ),
            ).also { context.subscriptions.add(it) }

        buildSupport = detect(root)
        context.subscriptions.add(
            context.formatters.register(
                ClangFormatFormatter(
                    languageId = languageId,
                    workspacePath = root,
                    executor = processExecutor,
                    clangFormatPath = clangFormatExecutable,
                ),
            ),
        )

        registerCommands()
        if (clangdHost != null) {
            clangdHost.attach(languageId)
        } else if (context.editor.activeEditor
                ?.document
                ?.languageId == languageId
        ) {
            standaloneRunning =
                ClangdCoordinator.acquire(
                    context = context,
                    workspacePath = root,
                    pluginId = manifest.id,
                    options =
                        ClangdOptions(
                            executable = clangdExecutable,
                            compileCommandsDir = buildSupport?.compileCommandsDirectory(),
                            sysroot = ClangdOptions.detectMacosSysroot(),
                        ),
                )
        }
    }

    private suspend fun detect(root: String): CFamilyBuildSupport =
        CFamilyBuildSupport.detect(context.workspace, root, processExecutor, cStandard, cppStandard)

    private suspend fun commandRoot(): String? {
        val base = context.workspace.rootPath ?: return null
        val uri =
            context.editor.activeEditor
                ?.document
                ?.uri ?: return base
        val file = File(uri.value.filePath())
        if (!isProjectFile(file)) return base
        val folder = File(base).absoluteFile.normalize()
        if (!file.absoluteFile
                .normalize()
                .toPath()
                .startsWith(folder.toPath())
        ) {
            return null
        }
        return withContext(Dispatchers.IO) { CFamilyProject.resolve(base, file.path).root }
    }

    private fun isProjectFile(file: File): Boolean {
        val extension = ".${file.extension.lowercase()}"
        return file.name in CFamilyProject.markers ||
            extension in CFamilyFiles.C_EXTENSIONS || extension in CFamilyFiles.C_HEADER_EXTENSIONS ||
            extension in CFamilyFiles.CPP_EXTENSIONS || extension in CFamilyFiles.CPP_HEADER_EXTENSIONS
    }

    private fun registerCommands() {
        register("$commandPrefix.configure") { support, _ -> support.configure() }
        register("$commandPrefix.build") { support, args ->
            support.build(args.filterIsInstance<String>().filter { !it.startsWith("-") })
        }
        register("$commandPrefix.test") { support, args ->
            support.test(args.filterIsInstance<String>().firstOrNull { !it.startsWith("-") })
        }
        register("$commandPrefix.clean") { support, _ -> support.clean() }
        register("$commandPrefix.install") { support, args ->
            val prefix = args.filterIsInstance<String>().firstOrNull { it.startsWith("--prefix=") }?.substringAfter("=")
            support.install(prefix)
        }
        context.commands
            .registerCommand("$commandPrefix.writeClangdConfig") {
                val root = commandRoot() ?: return@registerCommand OUTSIDE_PROJECT
                withContext(Dispatchers.IO) { writeClangdConfig(root, cStandard, cppStandard) }
            }.also { context.subscriptions.add(it) }
    }

    private fun register(
        id: String,
        handler: suspend (CFamilyBuildSupport, List<Any?>) -> String,
    ) {
        context.commands
            .registerCommand(id) { args ->
                val root = commandRoot() ?: return@registerCommand OUTSIDE_PROJECT
                val support = detect(root)
                buildSupport = support
                val result = handler(support, args)
                // Generated build directories are excluded from the workspace watcher.
                clangdHost?.refresh()
                result
            }.also { context.subscriptions.add(it) }
    }

    override suspend fun onDeactivate() {
        logger.info { "Deactivating ${manifest.name}" }
        buildSupport?.cancel()
        buildSupport = null
        clangdHost?.detach(languageId)
        if (standaloneRunning) ClangdCoordinator.release(context.languages, manifest.id)
        standaloneRunning = false
    }

    private companion object {
        const val OUTSIDE_PROJECT = "Select a C or C++ file in the open project."
    }
}
