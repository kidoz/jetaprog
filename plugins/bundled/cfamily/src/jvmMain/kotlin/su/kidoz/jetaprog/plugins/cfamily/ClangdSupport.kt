package su.kidoz.jetaprog.plugins.cfamily

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.api.services.LanguageService
import java.io.File

private val logger = KotlinLogging.logger {}

/**
 * Builds the clangd invocation for a workspace.
 *
 * @property executable Path or name of the clangd binary.
 * @property compileCommandsDir Directory holding `compile_commands.json`, if one exists.
 * @property backgroundIndex Whether clangd should index the project in the background.
 * @property clangTidy Whether clang-tidy diagnostics are enabled.
 * @property sysroot SDK root applied to sources outside the compilation database.
 */
public data class ClangdOptions(
    val executable: String = DEFAULT_EXECUTABLE,
    val compileCommandsDir: String? = null,
    val backgroundIndex: Boolean = true,
    val clangTidy: Boolean = true,
    val sysroot: String? = null,
    val queryDriver: String? = null,
    val argumentPlaceholders: Boolean = true,
    val headerInsertion: String = "iwyu",
    val modulesSupport: Boolean = false,
    val fileStatus: Boolean = true,
    val extraArguments: List<String> = emptyList(),
) {
    /**
     * The full command line, starting with the executable.
     */
    public fun command(): List<String> =
        buildList {
            add(executable)
            if (backgroundIndex) add("--background-index")
            if (clangTidy) add("--clang-tidy")
            add("--completion-style=detailed")
            // The bare flag is rejected by Apple's clangd, which wants an explicit value.
            add("--function-arg-placeholders=$argumentPlaceholders")
            add("--header-insertion=$headerInsertion")
            add("--all-scopes-completion")
            add("--pch-storage=memory")
            add("--enable-config")
            if (modulesSupport) add("--experimental-modules-support")
            if (!queryDriver.isNullOrBlank()) add("--query-driver=$queryDriver")
            compileCommandsDir?.let { add("--compile-commands-dir=$it") }
            addAll(extraArguments)
        }

    /**
     * Initialization options for the server.
     *
     * `fallbackFlags` applies to both C and C++, so it carries only language-neutral
     * flags such as the macOS SDK root; `-std` belongs in the build or user `.clangd`.
     */
    public fun initializationOptions(): Map<String, Any?> =
        buildMap {
            if (sysroot != null) put("fallbackFlags", listOf("-isysroot", sysroot))
            if (fileStatus) put("clangdFileStatus", true)
        }

    public companion object {
        /** The clangd binary name looked up on PATH. */
        public const val DEFAULT_EXECUTABLE: String = "clangd"

        /** How long to wait for `xcrun` before giving up on SDK detection. */
        private const val SYSROOT_TIMEOUT_MILLIS = 5000L

        /**
         * The macOS SDK path reported by `xcrun`, or null off macOS or when the
         * command tools are unavailable.
         */
        public fun detectMacosSysroot(): String? {
            if (!System.getProperty("os.name").orEmpty().startsWith("Mac")) return null
            val config = ProcessConfig(listOf("xcrun", "--show-sdk-path"), timeoutMillis = SYSROOT_TIMEOUT_MILLIS)
            val result = runBlocking { JvmProcessExecutor().executeRaw(config) }.getOrNull() ?: return null
            return runCatching {
                result.stdout
                    .trim()
                    .takeIf { result.exitCode == 0 && it.isNotEmpty() }
                    ?.let { File(it).canonicalPath }
            }.getOrNull()
        }
    }
}

/**
 * Starts at most one clangd per project session, including windows on the same folder.
 *
 * The C and C++ plugins are separate so either can be enabled on its own, but clangd
 * handles both languages in a single process and indexing a project twice would be
 * wasteful. The first plugin to activate starts the server for both languages; the
 * second attaches to it. The server is stopped once both plugins have deactivated.
 */
internal object ClangdCoordinator {
    private val mutex = Mutex()

    private class Session(
        val client: LanguageClient,
        val users: MutableSet<String>,
    )

    private val sessions = mutableMapOf<LanguageService, Session>()

    /** The LSP server name; also the key [su.kidoz.jetaprog.plugins.support.LanguageServerManager] dedupes on. */
    const val SERVER_NAME: String = "clangd"

    /** Languages served by the single clangd instance. */
    val LANGUAGES: List<LanguageId> = listOf(LanguageId.C, LanguageId.CPP)

    /**
     * Ensures clangd is running for [workspacePath], registering [pluginId] as a user.
     *
     * @return true when clangd is running, false when it could not be started.
     */
    suspend fun acquire(
        context: PluginContext,
        workspacePath: String,
        pluginId: String,
        options: ClangdOptions,
    ): Boolean =
        mutex.withLock {
            val languages = context.languages
            val session = sessions[languages]
            if (session != null) {
                session.users.add(pluginId)
                logger.debug { "clangd already running for $workspacePath; attached $pluginId" }
                return@withLock true
            }

            val config =
                LanguageServerConfig(
                    name = SERVER_NAME,
                    command = options.command(),
                    documentSelector = DocumentSelector(languages = LANGUAGES),
                    initializationOptions = options.initializationOptions(),
                    workingDirectory = workspacePath,
                    clangdExtensions = true,
                )

            try {
                val client = languages.startLanguageServer(config)
                sessions[languages] = Session(client, mutableSetOf(pluginId))
                logger.info { "clangd started for $workspacePath" }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                logger.warn { "Failed to start clangd: ${e.message}" }
                false
            }
        }

    /**
     * Releases [pluginId]'s claim on clangd in the session owning [languages].
     */
    suspend fun release(
        languages: LanguageService,
        pluginId: String,
    ) {
        mutex.withLock {
            val session = sessions[languages] ?: return@withLock
            session.users.remove(pluginId)
            if (session.users.isEmpty()) {
                sessions.remove(languages)
                session.client.stop()
            }
        }
    }
}

/**
 * Renders a non-destructive `.clangd` template. `CompileFlags.Add` appends to every
 * command, including compilation-database entries, so standard flags are only shown
 * as commented guidance and never forced onto existing targets.
 */
internal fun renderClangdConfig(
    cStandard: CStandard,
    cppStandard: CppStandard,
): String =
    """
    # Generated by JetaProg. Build standards come from compile_commands.json or your build system.
    # If you must override unconfigured sources, uncomment only the block you need:
    # CompileFlags:
    #   Add: [-std=${cStandard.flag}]        # C files; use -std=${cppStandard.flag} for C++ sources
    Documentation:
      CommentFormat: Doxygen
    """.trimIndent() + "\n"

/**
 * Writes [renderClangdConfig] to `<workspacePath>/.clangd`, refusing to overwrite a
 * config the user already maintains.
 */
internal fun writeClangdConfig(
    workspacePath: String,
    cStandard: CStandard,
    cppStandard: CppStandard,
): String {
    val target = File(workspacePath, ".clangd")
    if (target.exists()) {
        return "${target.absolutePath} already exists; leaving it untouched."
    }
    return try {
        target.writeText(renderClangdConfig(cStandard, cppStandard))
        "Wrote ${target.absolutePath} (Doxygen hover config; build standards left to the build system)."
    } catch (e: Exception) {
        "Failed to write ${target.absolutePath}: ${e.message}"
    }
}
