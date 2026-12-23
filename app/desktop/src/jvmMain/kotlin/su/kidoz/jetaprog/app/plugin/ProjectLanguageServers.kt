package su.kidoz.jetaprog.app.plugin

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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig

private val logger = KotlinLogging.logger {}

/** Keep one server per open project with independent startup, fallback and idle release. */
internal class ProjectLanguageServers<T : Any>(
    private val registry: LanguageRegistry,
    private val idleMillis: StateFlow<Long>,
    private val languages: List<String>,
    private val rootOf: (T) -> String,
    private val resolveDocument: suspend (path: String, knownRoots: Map<String, T>) -> T,
    private val configurations: (T) -> List<LspServerConfig>,
    // Several packages can share a server but require separate ownership lookups.
    private val lookupKey: (T) -> String = rootOf,
    private val enabledLanguages: StateFlow<Set<String>> = MutableStateFlow(languages.toSet()),
) {
    private class Instance(
        val configurations: List<LspServerConfig>,
        val server: Job,
    ) {
        var expiry: Job? = null
    }

    private val revision = MutableStateFlow(0)

    @Volatile
    private var documents = emptyMap<String, T>()

    fun refresh() = revision.update { it + 1 }

    fun owner(path: String): T? = documents[fileUri(path)]

    private fun relevant(
        open: Map<String, String>,
        enabled: Set<String>,
    ): Map<String, String> = open.filterValues { it in enabled }

    /** The plugin cancels and joins this job before removing its providers. */
    fun start(
        scope: CoroutineScope,
        beforeResolve: suspend () -> Unit = {},
    ): Job =
        scope.launch {
            val files = registry.openDocuments.combine(enabledLanguages, ::relevant).distinctUntilChanged()
            var lastRevision = revision.value
            try {
                coroutineScope {
                    val pool = Pool(this)
                    combine(files, revision, idleMillis, ::Triple).collect { (open, version, timeout) ->
                        if (open.isNotEmpty()) beforeResolve()
                        val resolved = resolve(open.keys, version != lastRevision)
                        // A file may have closed during project discovery.
                        if (open != relevant(registry.openDocuments.value, enabledLanguages.value) ||
                            version != revision.value
                        ) {
                            return@collect
                        }
                        lastRevision = version
                        // A disabled language can still have open tabs. Release its unshared
                        // processes even when automatic idle unloading is turned off.
                        val disabledRoots =
                            documents
                                .filterKeys { it !in open && it in registry.openDocuments.value }
                                .values
                                .mapTo(mutableSetOf(), rootOf)
                        documents = resolved
                        for (language in languages) {
                            val owned = resolved.filterKeys { open[it] == language }
                            registry.routeDocuments(language, owned.mapValues { rootOf(it.value) })
                        }
                        pool.reconcile(resolved.values.associateBy(rootOf), timeout, disabledRoots)
                    }
                }
            } finally {
                documents = emptyMap()
                withContext(NonCancellable) {
                    for (language in languages) registry.routeDocuments(language, emptyMap())
                }
            }
        }

    private inner class Pool(
        private val scope: CoroutineScope,
    ) {
        private val instances = mutableMapOf<String, Instance>()
        private val lock = Mutex()
        private var lastDelay = idleMillis.value

        suspend fun reconcile(
            active: Map<String, T>,
            timeout: Long,
            disabledRoots: Set<String>,
        ) = lock.withLock {
            for (root in disabledRoots - active.keys) {
                val removed = instances.remove(root) ?: continue
                removed.expiry?.cancel()
                removed.server.cancelAndJoin()
            }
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
            for ((root, project) in active) {
                val candidates = configurations(project)
                val current = instances[root]
                if (current?.server?.isActive == true && current.configurations == candidates) continue
                current?.server?.cancelAndJoin()
                instances[root] = Instance(candidates, scope.launch { serve(root, candidates) })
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
    ): Map<String, T> {
        val result = if (refresh) mutableMapOf() else documents.filterKeys { it in uris }.toMutableMap()
        val known = result.values.associateBy(lookupKey).toMutableMap()
        for (uri in uris - result.keys) {
            try {
                val project = resolveDocument(uri.filePath(), known)
                known[lookupKey(project)] = project
                result[uri] = project
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logger.warn(error) { "Cannot resolve the project for $uri" }
            }
        }
        return result
    }

    private suspend fun serve(
        root: String,
        candidates: List<LspServerConfig>,
    ) {
        for (candidate in candidates) {
            val name = "${candidate.name} · $root"
            val config =
                candidate.copy(
                    name = name,
                    languageIds = languages,
                    workingDirectory = root,
                    documentScope = root,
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
}
