package su.kidoz.jetaprog.plugins.python.frameworks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.CodeActionProvider
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.InlayHintProvider
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit
import su.kidoz.jetaprog.plugins.python.PyPiMetadataClient
import su.kidoz.jetaprog.plugins.python.RuffBatchMode
import su.kidoz.jetaprog.plugins.python.RuffBatchRunner
import su.kidoz.jetaprog.plugins.python.minimalRuffEdit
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
internal fun PluginContext.registerPythonFrameworks(
    ruffForDocument: (String) -> String? = { null },
    executor: ProcessExecutor = JvmProcessExecutor(),
) {
    val pythonSelector = DocumentSelector(languages = listOf(LanguageId.PYTHON))
    val ruffBatch = RuffBatchRunner(executor = executor, ruffForDocument = ruffForDocument)
    subscriptions.add(
        commands.registerTextEditorCommand("python.ruff.organizeImports") { editor, _, _ ->
            val doc = editor.document
            val path = doc.uri.value.filePath()
            val result = ruffBatch.apply(doc.getText(), path, RuffBatchMode.OrganizeImports)
            if (result.ok) {
                val full = TextRange(TextPosition(0, 0), doc.positionAt(doc.getText().length))
                editor.edit { replace(full, result.source) }
            }
        },
    )
    subscriptions.add(
        commands.registerTextEditorCommand("python.ruff.fixAll") { editor, _, _ ->
            val doc = editor.document
            val path = doc.uri.value.filePath()
            val result = ruffBatch.apply(doc.getText(), path, RuffBatchMode.FixAllSafe)
            if (result.ok) {
                val full = TextRange(TextPosition(0, 0), doc.positionAt(doc.getText().length))
                editor.edit { replace(full, result.source) }
            }
        },
    )
    subscriptions.add(
        commands.registerCommand("python.ruff.runOnSource") { args ->
            val source = args.getOrNull(0) as? String ?: return@registerCommand null
            val path = args.getOrNull(1) as? String ?: return@registerCommand null
            val modeName = args.getOrNull(2) as? String ?: RuffBatchMode.FixAllSafe.name
            val mode = RuffBatchMode.entries.firstOrNull { it.name == modeName } ?: RuffBatchMode.FixAllSafe
            ruffBatch.apply(source, path, mode)
        },
    )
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
    val classMethodsCache = WorkspaceClassMethodsCache { workspace.rootPath }
    val djangoRouteCache = WorkspaceDjangoRouteCache { workspace.rootPath }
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
                val workspaceMethods = classMethodsCache.methods(document.uri.value.filePath())
                val mergedMethods =
                    (workspaceMethods.keys + index.classes.map { it.name }).associateWith { name ->
                        val local =
                            index.classes
                                .firstOrNull { it.name == name }
                                ?.let { cls ->
                                    index.functions
                                        .filter { it.start >= cls.bodyStart && it.start <= cls.bodyEnd }
                                        .map { it.name }
                                }.orEmpty()
                        (local + workspaceMethods[name].orEmpty()).distinct()
                    }
                actions.addAll(
                    PythonCodegenSupport.codeActions(
                        text = document.getText(),
                        uri = document.uri.value,
                        selStart = startOffset,
                        selEnd = endOffset,
                        workspaceClassMethods = mergedMethods,
                    ),
                )
                actions.add(
                    CodeAction(
                        title = "Ruff: Organize imports",
                        kind = CodeActionKind.SourceOrganizeImports,
                        resolveEdit = {
                            val text = document.getText()
                            val result =
                                ruffBatch.apply(
                                    text,
                                    document.uri.value.filePath(),
                                    RuffBatchMode.OrganizeImports,
                                )
                            val edit = if (result.ok) minimalRuffEdit(text, result.source) else null
                            if (edit != null) WorkspaceEdit(mapOf(document.uri.value to listOf(edit))) else null
                        },
                    ),
                )
                actions.add(
                    CodeAction(
                        title = "Ruff: Fix all safe lint issues",
                        kind = CodeActionKind.SourceFixAll,
                        resolveEdit = {
                            val text = document.getText()
                            val result = ruffBatch.apply(text, document.uri.value.filePath(), RuffBatchMode.FixAllSafe)
                            val edit = if (result.ok) minimalRuffEdit(text, result.source) else null
                            if (edit != null) WorkspaceEdit(mapOf(document.uri.value to listOf(edit))) else null
                        },
                    ),
                )
                actions
            },
        ),
    )
    val signatureCache = WorkspaceSignatureCache { workspace.rootPath }
    subscriptions.add(
        languages.registerInlayHintProvider(
            pythonSelector,
            InlayHintProvider { document, range ->
                val text = document.getText()
                val signatures = signatureCache.signatures(document.uri.value.filePath())
                val start = document.offsetAt(range.start)
                val end = document.offsetAt(range.end)
                PythonInlayHints.compute(document, signatures, start, end)
            },
        ),
    )
    val fixtureCache = WorkspacePytestFixtureCache { workspace.rootPath }
    subscriptions.add(
        languages.registerCompletionProvider(
            pythonSelector,
            CompletionProvider { document, position, _ ->
                PytestSupport.completeFixtures(document, position, fixtureCache.fixtures(document.uri.value.filePath()))
                    ?: PytestSupport.completeMarkers(document, position)
                    ?: PytestSupport.completeParametrizeNames(document, position)
            },
            triggerCharacters = listOf('(', ',', '"', '\'', '.'),
        ),
    )
    subscriptions.add(
        languages.registerDefinitionProvider(
            pythonSelector,
            DefinitionProvider { document, position ->
                val fixtureDefs =
                    PytestSupport.fixtureDefinition(
                        document,
                        position,
                        fixtureCache.fixtures(document.uri.value.filePath()),
                    )
                fixtureDefs.ifEmpty {
                    DjangoSupport.reverseDefinition(
                        document,
                        position,
                        djangoRouteCache.routes(document.uri.value.filePath()),
                    )
                }
            },
        ),
    )
    subscriptions.add(
        languages.registerCompletionProvider(
            pythonSelector,
            CompletionProvider { document, position, _ -> Pep723Support.complete(document, position) },
            triggerCharacters = listOf('=', '"', '\'', ','),
        ),
    )
    subscriptions.add(lint.registerProvider(PythonFrameworkLintProvider()))

    val pypiClient = PyPiMetadataClient()
    val requirementsSelector =
        DocumentSelector(languages = listOf(LanguageId.PLAIN_TEXT), pattern = "*requirements*.txt")
    subscriptions.add(
        languages.registerCompletionProvider(
            requirementsSelector,
            CompletionProvider { document, position, _ -> RequirementsSupport.completeNames(document, position) },
            triggerCharacters = emptyList(),
        ),
    )
    subscriptions.add(
        languages.registerCompletionProvider(
            requirementsSelector,
            CompletionProvider { document, position, _ ->
                val pkg = RequirementsSupport.packageBeforeEq(document, position) ?: return@CompletionProvider null
                val info = pypiClient.info(pkg) ?: return@CompletionProvider null
                RequirementsSupport.completeVersions(document, position, info.versions)
            },
            triggerCharacters = listOf('=', '.'),
        ),
    )
    subscriptions.add(
        languages.registerHoverProvider(
            requirementsSelector,
            HoverProvider { document, position ->
                val pkg = RequirementsSupport.hoverPackageName(document, position) ?: return@HoverProvider null
                val info = pypiClient.info(pkg) ?: return@HoverProvider null
                Hover(
                    contents =
                        listOf(
                            MarkedString.Markdown(
                                RequirementsSupport.hoverMarkdown(info.name, info.latestVersion, info.summary),
                            ),
                        ),
                )
            },
        ),
    )
    subscriptions.add(
        languages.registerCompletionProvider(
            pythonSelector,
            CompletionProvider { document, position, _ ->
                DjangoSupport.completeReverseUrls(
                    document,
                    position,
                    djangoRouteCache.routes(document.uri.value.filePath()),
                )
                    ?: DjangoSupport.completeOrmKwargs(document, position)
                    ?: SqlAlchemySupport.completeModelAttributes(document, position)
            },
            triggerCharacters = listOf('(', ',', '"', '\''),
        ),
    )
    val htmlSelector = DocumentSelector(languages = listOf(LanguageId.HTML), pattern = "*.html")
    subscriptions.add(
        languages.registerCompletionProvider(
            htmlSelector,
            CompletionProvider { document, position, _ -> DjangoSupport.completeTemplates(document, position) },
            triggerCharacters = listOf('{', '|', ' '),
        ),
    )
    val requirementsLintProvider =
        object : AbstractLintProvider("python-requirements", "requirements.txt", listOf("plaintext")) {
            init {
                registerRule(RequirementsLintRule())
            }
        }
    subscriptions.add(lint.registerProvider(requirementsLintProvider))
}

private class WorkspaceDjangoRouteCache(
    private val workspaceRoot: () -> String?,
) {
    private data class Cached(
        val timeMillis: Long,
        val routes: List<DjangoRoute>,
    )

    private val cache = ConcurrentHashMap<String, Cached>()

    suspend fun routes(path: String): List<DjangoRoute> =
        withContext(Dispatchers.IO) {
            val workspace = workspaceRoot()
            var dir = File(path).parentFile
            var root = File(workspace ?: File(path).parent ?: ".")
            var steps = 0
            while (dir != null && steps < 16) {
                if (File(dir, "pyproject.toml").isFile || File(dir, ".git").exists()) {
                    root = dir
                    break
                }
                if (workspace != null && dir.path == workspace) break
                dir = dir.parentFile
                steps++
            }
            val key = root.path
            val now = System.currentTimeMillis()
            cache[key]?.takeIf { now - it.timeMillis < 5_000L }?.let { return@withContext it.routes }
            val files =
                root
                    .walkTopDown()
                    .maxDepth(10)
                    .filter { file ->
                        if (file.isDirectory) {
                            file.name !in setOf(".git", ".venv", "venv", "node_modules", "__pycache__")
                        } else {
                            file.extension == "py" && file.length() < 250_000L
                        }
                    }.take(500)
                    .toList()
            val found = mutableListOf<DjangoRoute>()
            for (file in files) {
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                if ("path(" !in text.replace(" ", "")) continue
                found.addAll(DjangoSupport.routes(text, file.absolutePath))
            }
            cache[key] = Cached(now, found)
            found
        }
}

private class WorkspaceClassMethodsCache(
    private val workspaceRoot: () -> String?,
) {
    private data class Cached(
        val timeMillis: Long,
        val methods: Map<String, List<String>>,
    )

    private val cache = ConcurrentHashMap<String, Cached>()

    suspend fun methods(path: String): Map<String, List<String>> =
        withContext(Dispatchers.IO) {
            val workspace = workspaceRoot()
            var dir = File(path).parentFile
            var root = File(workspace ?: File(path).parent ?: ".")
            var steps = 0
            while (dir != null && steps < 16) {
                if (File(dir, "pyproject.toml").isFile || File(dir, ".git").exists()) {
                    root = dir
                    break
                }
                if (workspace != null && dir.path == workspace) break
                dir = dir.parentFile
                steps++
            }
            val key = root.path
            val now = System.currentTimeMillis()
            cache[key]?.takeIf { now - it.timeMillis < 5_000L }?.let { return@withContext it.methods }
            val files =
                root
                    .walkTopDown()
                    .maxDepth(10)
                    .filter { file ->
                        if (file.isDirectory) {
                            file.name !in setOf(".git", ".venv", "venv", "node_modules", "__pycache__")
                        } else {
                            file.extension == "py" && file.length() < 250_000L
                        }
                    }.take(400)
                    .toList()
            val result = mutableMapOf<String, MutableList<String>>()
            for (file in files) {
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                if ("class " !in text) continue
                val index = PythonSourceIndex(text)
                for (cls in index.classes) {
                    val names = result.getOrPut(cls.name) { mutableListOf() }
                    for (fn in index.functions) {
                        if (fn.start >= cls.bodyStart && fn.start <= cls.bodyEnd && fn.indent == cls.indent + "    ") {
                            if (fn.name !in names) names.add(fn.name)
                        }
                    }
                }
            }
            val immutable = result.mapValues { it.value.toList() }
            cache[key] = Cached(now, immutable)
            immutable
        }
}

private class WorkspacePytestFixtureCache(
    private val workspaceRoot: () -> String?,
) {
    private data class Cached(
        val timeMillis: Long,
        val fixtures: List<PytestFixture>,
    )

    private val cache = ConcurrentHashMap<String, Cached>()

    suspend fun fixtures(path: String): List<PytestFixture> =
        withContext(Dispatchers.IO) {
            val workspace = workspaceRoot()
            val rootDir = projectRoot(path, workspace)
            val key = rootDir.path
            val now = System.currentTimeMillis()
            cache[key]?.takeIf { now - it.timeMillis < TTL_MILLIS }?.let { return@withContext it.fixtures }
            val files =
                rootDir
                    .walkTopDown()
                    .maxDepth(12)
                    .filter { file ->
                        if (file.isDirectory) {
                            file.name !in IGNORED_FIXTURE_DIRS
                        } else {
                            file.extension == "py" && file.length() < 300_000L
                        }
                    }.take(600)
                    .toList()
            val found = mutableListOf<PytestFixture>()
            for (file in files) {
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                if ("fixture" !in text) continue
                found.addAll(PytestSupport.fixtures(text, file.absolutePath))
            }
            cache[key] = Cached(now, found)
            found
        }

    private companion object {
        const val TTL_MILLIS: Long = 5_000L
        val IGNORED_FIXTURE_DIRS =
            setOf(".git", ".venv", "venv", "node_modules", "__pycache__", ".mypy_cache", ".pytest_cache", ".ruff_cache")

        fun projectRoot(
            path: String,
            workspace: String?,
        ): File {
            var dir = File(path).parentFile
            var steps = 0
            while (dir != null && steps < 16) {
                if (File(dir, "pyproject.toml").isFile || File(dir, ".git").exists()) return dir
                if (workspace != null && dir.path == workspace) break
                dir = dir.parentFile
                steps++
            }
            return File(workspace ?: File(path).parent ?: ".")
        }
    }
}

private class WorkspaceSignatureCache(
    private val workspaceRoot: () -> String?,
) {
    private data class Cached(
        val timeMillis: Long,
        val signatures: Map<String, PythonHintSignature>,
    )

    private val cache = ConcurrentHashMap<String, Cached>()

    suspend fun signatures(path: String): Map<String, PythonHintSignature> =
        withContext(Dispatchers.IO) {
            val rootDir = projectRootFor(path)
            val root = rootDir.path
            val now = System.currentTimeMillis()
            cache[root]?.takeIf { now - it.timeMillis < SIGNATURE_TTL_MILLIS }?.let { return@withContext it.signatures }

            val files =
                rootDir
                    .walkTopDown()
                    .maxDepth(12)
                    .filter { file ->
                        if (file.isDirectory) {
                            file.name !in IGNORED_SIGNATURE_DIRS
                        } else {
                            file.extension == "py" && file.length() < 300_000L
                        }
                    }.take(600)
                    .toList()
            val result = mutableMapOf<String, PythonHintSignature>()
            for (file in files) {
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                val index = PythonSourceIndex(text)
                for (fn in index.functions) {
                    if (fn.name == "__init__") {
                        val owner = index.classes.firstOrNull { fn.start >= it.bodyStart && fn.start < it.bodyEnd }
                        val sig = positionalSignature(fn, index.mask)
                        if (owner != null && sig != null) result.putIfAbsent(owner.name, sig)
                    }
                    if (fn.indent.isNotEmpty()) continue
                    val sig = positionalSignature(fn, index.mask) ?: continue
                    result.putIfAbsent(fn.name, sig)
                }
            }
            cache[root] = Cached(now, result)
            result
        }

    private fun positionalSignature(
        fn: PythonFunction,
        mask: String,
    ): PythonHintSignature? {
        val names = mutableListOf<String>()
        var keywordOnly = false
        for (param in fn.parameters) {
            val raw = mask.substring(param.start, param.end).trim()
            if (raw == "*") {
                keywordOnly = true
                continue
            }
            if (raw.startsWith('*')) {
                keywordOnly = true
                continue
            }
            if (raw == "/" || keywordOnly) continue
            val name = param.parameterName ?: continue
            if (name in setOf("self", "cls") && names.isEmpty()) continue
            names.add(name)
        }
        if (fn.name == "__init__" && names.isEmpty()) return null
        return PythonHintSignature(names, fn.returnType?.trim()?.takeIf { it.isNotEmpty() })
    }

    private fun projectRootFor(path: String): File {
        val workspace = workspaceRoot()
        var dir = File(path).parentFile
        var nearestPyproject: String? = null
        var steps = 0
        while (dir != null && steps < 16) {
            if (nearestPyproject == null && File(dir, "pyproject.toml").isFile) nearestPyproject = dir.path
            if (File(dir, "pyproject.toml").isFile || File(dir, ".git").exists()) return dir
            if (workspace != null && dir.path == workspace) break
            dir = dir.parentFile
            steps++
        }
        return File(nearestPyproject ?: workspace ?: File(path).parent ?: ".")
    }

    private companion object {
        const val SIGNATURE_TTL_MILLIS: Long = 5_000L
        val IGNORED_SIGNATURE_DIRS =
            setOf(".git", ".venv", "venv", "node_modules", "__pycache__", ".mypy_cache", ".pytest_cache", ".ruff_cache")
    }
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
