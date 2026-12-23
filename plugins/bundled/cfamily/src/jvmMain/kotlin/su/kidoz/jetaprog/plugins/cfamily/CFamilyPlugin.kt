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
    private val toolOptions: () -> CFamilyToolOptions = { CFamilyToolOptions() },
    private val onBuildDiagnostic: (String, CFamilyBuildDiagnostic) -> Unit = { _, _ -> },
    private val onBuildStarted: () -> Unit = {},
) : BasePlugin(manifest) {
    private var standaloneRunning = false

    public var buildSupport: CFamilyBuildSupport? = null
        private set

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
                    options = clangdOptions(buildSupport?.compileCommandsDirectory()),
                )
        }
    }

    private fun clangdOptions(database: String?): ClangdOptions {
        val opts = toolOptions()
        return ClangdOptions(
            executable = opts.clangdExecutable.ifBlank { clangdExecutable },
            compileCommandsDir = database,
            clangTidy = opts.clangTidy,
            sysroot = ClangdOptions.detectMacosSysroot(),
            queryDriver = opts.queryDriver.ifBlank { null },
            argumentPlaceholders = opts.argumentPlaceholders,
            headerInsertion = opts.headerInsertion,
            modulesSupport = opts.modulesSupport,
            fileStatus = opts.fileStatus,
            extraArguments = opts.clangdArguments,
        )
    }

    private suspend fun detect(root: String): CFamilyBuildSupport =
        CFamilyBuildSupport.detect(
            workspace = context.workspace,
            workspacePath = root,
            processExecutor = processExecutor,
            options = toolOptions(),
            onDiagnostic = { diagnostic -> onBuildDiagnostic(root, diagnostic) },
        )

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
        return withContext(Dispatchers.IO) {
            CFamilyProject.resolve(base, file.path, toolOptions()).root
        }
    }

    private fun isProjectFile(file: File): Boolean {
        val extension = ".${file.extension.lowercase()}"
        return file.name in CFamilyProject.markers ||
            extension in CFamilyFiles.C_EXTENSIONS || extension in CFamilyFiles.C_HEADER_EXTENSIONS ||
            extension in CFamilyFiles.CPP_EXTENSIONS || extension in CFamilyFiles.CPP_HEADER_EXTENSIONS
    }

    private fun registerCommands() {
        register("$commandPrefix.configure") { support, args -> support.configure(presetArg(args)) }
        register("$commandPrefix.build") { support, args ->
            support.build(positionalArgs(args), presetArg(args), parallelArg(args))
        }
        register("$commandPrefix.test") { support, args ->
            support.test(positionalArgs(args).firstOrNull(), presetArg(args))
        }
        register("$commandPrefix.clean") { support, _ -> support.clean() }
        register("$commandPrefix.install") { support, args ->
            val prefix = args.filterIsInstance<String>().firstOrNull { it.startsWith("--prefix=") }?.substringAfter("=")
            support.install(prefix)
        }
        register("$commandPrefix.conanInstall") { support, args ->
            val buildType =
                args
                    .filterIsInstance<String>()
                    .firstOrNull { it.startsWith("--build-type=") }
                    ?.substringAfter("=") ?: "Debug"
            support.conanInstall(buildType = buildType)
        }
        register("$commandPrefix.captureMake") { support, args ->
            support.captureMakeCompilationDatabase(positionalArgs(args))
        }

        context.commands
            .registerCommand("$commandPrefix.switchHeader") {
                val uri =
                    context.editor.activeEditor
                        ?.document
                        ?.uri
                        ?.value ?: return@registerCommand NO_ACTIVE_DOCUMENT
                val target = context.languages.switchSourceHeader(uri)
                if (target.isNullOrBlank()) {
                    NO_HEADER_MATCH
                } else {
                    context.editor.openFile(target.filePath())
                    "Opened $target"
                }
            }.also { context.subscriptions.add(it) }

        context.commands
            .registerCommand("$commandPrefix.writeClangdConfig") {
                val root = commandRoot() ?: return@registerCommand OUTSIDE_PROJECT
                withContext(Dispatchers.IO) { writeClangdConfig(root, cStandard, cppStandard) }
            }.also { context.subscriptions.add(it) }
    }

    private fun presetArg(args: List<Any?>): String? =
        args
            .filterIsInstance<String>()
            .firstOrNull { it.startsWith("--preset=") }
            ?.substringAfter("=")
            ?: run {
                val strings = args.filterIsInstance<String>()
                val index = strings.indexOf("--preset")
                if (index >= 0) strings.getOrNull(index + 1) else null
            }

    private fun parallelArg(args: List<Any?>): Int? {
        val strings = args.filterIsInstance<String>()
        for (i in strings.indices) {
            val value = strings[i]
            if (value.startsWith("--parallel=")) return value.substringAfter("=").toIntOrNull()
            if (value.startsWith("-j") && value.length > 2) return value.drop(2).toIntOrNull()
            if (value == "-j" || value == "--parallel") strings.getOrNull(i + 1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun positionalArgs(args: List<Any?>): List<String> {
        val strings = args.filterIsInstance<String>()
        val result = mutableListOf<String>()
        var index = 0
        while (index < strings.size) {
            val value = strings[index]
            when {
                value in setOf("--preset", "--parallel", "-j") -> index++
                value.startsWith("--preset=") || value.startsWith("--parallel=") -> Unit
                value.startsWith("-j") && value.length > 2 -> Unit
                value.startsWith("-") -> Unit
                else -> result.add(value)
            }
            index++
        }
        return result
    }

    private fun register(
        id: String,
        handler: suspend (CFamilyBuildSupport, List<Any?>) -> String,
    ) {
        context.commands
            .registerCommand(id) { args ->
                val root = commandRoot() ?: return@registerCommand OUTSIDE_PROJECT
                onBuildStarted()
                val support = detect(root)
                buildSupport = support
                val result = handler(support, args)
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
        const val NO_ACTIVE_DOCUMENT = "Open a C or C++ file first."
        const val NO_HEADER_MATCH = "No matching source or header found."
    }
}
