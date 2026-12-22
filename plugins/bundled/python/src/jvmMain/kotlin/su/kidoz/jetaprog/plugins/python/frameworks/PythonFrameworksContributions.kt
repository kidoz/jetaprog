package su.kidoz.jetaprog.plugins.python.frameworks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionProvider
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private class PythonFrameworkLintProvider :
    AbstractLintProvider(
        id = "python-frameworks",
        name = "Python Frameworks",
        languages = listOf("python"),
    ) {
    init {
        registerRules(
            StructguruFormatRule(),
            FastApiRouteParamsRule(),
            MiddlewareKwargsRule(),
        )
    }
}

/**
 * Registers FastAPI, Pydantic and structguru editor contributions on the Python
 * plugin's context so their lifetime and enable switch match Python itself.
 */
internal fun PluginContext.registerPythonFrameworks() {
    val pythonSelector = DocumentSelector(languages = listOf(LanguageId.PYTHON))
    val dotEnvSelector = DocumentSelector(languages = listOf(LanguageId.DOTENV))
    val envCache = WorkspaceEnvCache { workspace.rootPath }

    subscriptions.add(
        languages.registerCompletionProvider(
            pythonSelector,
            CompletionProvider { document, position, _ -> structguruCompletionAt(document, position) },
            triggerCharacters = listOf('"', '\'', '=', ',', '('),
        ),
    )
    subscriptions.add(
        languages.registerCompletionProvider(
            pythonSelector,
            CompletionProvider { document, position, _ -> FastApiSupport.middlewareCompletion(document, position) },
            triggerCharacters = listOf('(', ',', ' '),
        ),
    )
    subscriptions.add(
        languages.registerCompletionProvider(
            pythonSelector,
            CompletionProvider { document, position, _ ->
                val envVars = envCache.envVars(document.uri.value.filePath())
                DotEnvCompletion.completePythonEnvLookup(document, position, envVars)
            },
            triggerCharacters = listOf('"', '\'', '[', '('),
        ),
    )
    subscriptions.add(
        languages.registerCompletionProvider(
            dotEnvSelector,
            CompletionProvider { document, position, _ ->
                val envVars = envCache.envVars(document.uri.value.filePath())
                DotEnvCompletion.completeDotEnv(document, position, envVars)
            },
            triggerCharacters = listOf('='),
        ),
    )
    subscriptions.add(
        languages.registerHoverProvider(
            pythonSelector,
            HoverProvider { document, position ->
                structguruHoverAt(document, position) ?: FastApiSupport.middlewareHover(document, position)
            },
        ),
    )
    subscriptions.add(
        languages.registerCodeActionProvider(
            pythonSelector,
            CodeActionProvider { document, range, _ ->
                val index = PythonSourceIndex(document.getText())
                val startOffset = document.offsetAt(range.start)
                val endOffset = document.offsetAt(range.end)
                val actions = mutableListOf<CodeAction>()
                actions.addAll(FastApiSupport.routeParamCodeActions(document, startOffset, endOffset, index))
                actions.addAll(FastApiSupport.dependsCodeActions(document, startOffset, endOffset, index))
                PydanticSupport.v1ConfigCodeAction(document, startOffset, endOffset, index)?.let { actions.add(it) }
                actions
            },
        ),
    )
    subscriptions.add(lint.registerProvider(PythonFrameworkLintProvider()))
}

private class WorkspaceEnvCache(
    private val workspaceRoot: () -> String?,
) {
    private data class Cached(
        val timeMillis: Long,
        val vars: List<PydanticEnvVar>,
    )

    private val cache = ConcurrentHashMap<String, Cached>()

    suspend fun envVars(path: String): List<PydanticEnvVar> =
        withContext(Dispatchers.IO) {
            val root = projectRootFor(path)
            val now = System.currentTimeMillis()
            val hit = cache[root]
            if (hit != null && now - hit.timeMillis < CACHE_TTL_MILLIS) return@withContext hit.vars
            val found = mutableListOf<PydanticEnvVar>()
            val rootDir = File(root)
            val envFile = File(rootDir, ".env")
            if (envFile.isFile) {
                for (line in envFile.readLines().take(2000)) {
                    val t = line.trim()
                    if (t.startsWith('#') || '=' !in t) continue
                    val key = t.substringBefore('=').removePrefix("export").trim()
                    if (ENV_KEY.matches(key)) found.add(PydanticEnvVar(key, key, null, "From .env"))
                }
            }
            val files =
                rootDir
                    .walkTopDown()
                    .maxDepth(12)
                    .filter { file ->
                        if (file.isDirectory) {
                            file.name !in IGNORED_DIRS
                        } else {
                            file.extension == "py" && file.length() < 300_000L
                        }
                    }.take(600)
                    .toList()
            for (file in files) {
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                found.addAll(PydanticSupport.settingsEnvVars(text))
            }
            val distinct = found.distinctBy { it.name }
            cache[root] = Cached(now, distinct)
            distinct
        }

    private fun projectRootFor(path: String): String {
        val workspace = workspaceRoot()
        var dir = File(path).parentFile
        var nearestPyproject: String? = null
        var steps = 0
        while (dir != null && steps < 16) {
            if (nearestPyproject == null && File(dir, "pyproject.toml").isFile) nearestPyproject = dir.path
            if (File(dir, "pyproject.toml").isFile || File(dir, ".git").exists()) return dir.path
            if (workspace != null && dir.path == workspace) break
            dir = dir.parentFile
            steps++
        }
        return nearestPyproject ?: workspace ?: File(path).parent ?: "."
    }

    private companion object {
        const val CACHE_TTL_MILLIS: Long = 5_000L

        val IGNORED_DIRS =
            setOf(
                ".git",
                ".venv",
                "venv",
                "node_modules",
                "__pycache__",
                ".mypy_cache",
                ".pytest_cache",
                ".ruff_cache",
                "build",
                "dist",
                ".tox",
                ".idea",
            )
        val ENV_KEY = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
    }
}
