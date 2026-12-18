package su.kidoz.jetaprog.app.python

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.plugins.python.PythonPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig

private val logger = KotlinLogging.logger {}

/** One Python editor process per owning environment. uv members use their workspace's interpreter. */
internal class PythonServers(
    private val registry: LanguageRegistry,
    private val environments: PythonEnvironments,
    private val idleMillis: StateFlow<Long>,
) {
    private class Instance(
        val interpreter: String?,
        val server: Job,
    ) {
        var expiry: Job? = null
    }

    private val revision = MutableStateFlow(0)

    @Volatile
    private var documents = emptyMap<String, PythonEnvironment>()

    fun refresh() = revision.update { it + 1 }

    fun ruffFor(path: String): String? = documents[fileUri(path)]?.ruffFor(path)

    private fun pythonFiles(open: Map<String, String>): Set<String> = open.filterValues { it == "python" }.keys

    /** The plugin cancels and joins this job before removing its providers. */
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            val files = registry.openDocuments.map(::pythonFiles).distinctUntilChanged()
            var lastRevision = revision.value
            try {
                coroutineScope {
                    val pool = Pool(this)
                    combine(files, revision, idleMillis, ::Triple).collect { (uris, version, timeout) ->
                        val resolved = resolve(uris, version != lastRevision)
                        // A file may have closed while Poetry was locating its environment.
                        if (uris != pythonFiles(registry.openDocuments.value) ||
                            version != revision.value
                        ) {
                            return@collect
                        }
                        lastRevision = version
                        documents = resolved
                        registry.routeDocuments("python", resolved.mapValues { it.value.manifest.workspaceRoot })
                        pool.reconcile(resolved.values.associateBy { it.manifest.workspaceRoot }, timeout)
                    }
                }
            } finally {
                documents = emptyMap()
                withContext(NonCancellable) { registry.routeDocuments("python", emptyMap()) }
            }
        }

    private inner class Pool(
        private val scope: CoroutineScope,
    ) {
        private val instances = mutableMapOf<String, Instance>()
        private val lock = Mutex()
        private var lastDelay = idleMillis.value

        suspend fun reconcile(
            active: Map<String, PythonEnvironment>,
            timeout: Long,
        ) = lock.withLock {
            for ((root, instance) in instances) {
                if (root in active || lastDelay != timeout) {
                    instance.expiry?.cancel()
                    instance.expiry = null
                }
                if (root !in active && instance.expiry == null && timeout > 0) {
                    instance.expiry = expire(root, instance, timeout)
                }
            }
            lastDelay = timeout
            for ((root, env) in active) {
                val current = instances[root]
                if (current?.server?.isActive == true && current.interpreter == env.executable) continue
                current?.server?.cancelAndJoin()
                instances[root] = Instance(env.executable, scope.launch { serve(root, env.executable) })
            }
        }

        private fun expire(
            root: String,
            instance: Instance,
            timeout: Long,
        ): Job =
            scope.launch {
                delay(timeout)
                lock.withLock {
                    if (idleMillis.value == timeout && instances.remove(root, instance)) {
                        instance.server.cancelAndJoin()
                    }
                }
            }
    }

    private suspend fun resolve(
        uris: Set<String>,
        refresh: Boolean,
    ): Map<String, PythonEnvironment> {
        val result = if (refresh) mutableMapOf() else documents.filterKeys { it in uris }.toMutableMap()
        val byRoot = result.values.associateBy { it.manifest.workspaceRoot }.toMutableMap()
        for (uri in uris - result.keys) {
            try {
                val manifest = environments.locate(uri.filePath())
                val owner = byRoot.getOrPut(manifest.workspaceRoot) { environments.resolve(manifest) }
                result[uri] = owner.copy(manifest = manifest)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logger.warn(error) { "Cannot resolve the Python environment for $uri" }
            }
        }
        return result
    }

    private suspend fun serve(
        root: String,
        interpreter: String?,
    ) {
        for ((kind, command) in PythonPlugin.serverCommands) {
            val name = "$kind · $root"
            val config =
                LspServerConfig(
                    name = name,
                    languageId = "python",
                    command = command,
                    workingDirectory = root,
                    documentScope = root,
                    settings = interpreterSettings(kind, interpreter),
                )
            val registration =
                try {
                    registry.registerLspServer(config, fileUri(root), listOf(root))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    logger.warn { "Cannot start $name: ${error.message}" }
                    continue
                }
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    registration.dispose()
                    registry.stopLspServer(name)
                }
            }
        }
    }

    private fun interpreterSettings(
        kind: String,
        interpreter: String?,
    ): Map<String, Any?> {
        if (kind == "pyright") {
            val python = interpreter?.let { mapOf("pythonPath" to it) }.orEmpty()
            return mapOf("python" to python)
        }
        val jedi = interpreter?.let { mapOf("environment" to it) }.orEmpty()
        return mapOf("pylsp" to mapOf("plugins" to mapOf("jedi" to jedi)))
    }
}
