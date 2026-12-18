package su.kidoz.jetaprog.plugins.runtime.manager

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.plugins.api.Plugin
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.runtime.activation.ActivationEvent
import su.kidoz.jetaprog.plugins.runtime.activation.LazyPluginActivator
import su.kidoz.jetaprog.plugins.runtime.context.PluginContextImpl
import su.kidoz.jetaprog.plugins.runtime.context.ServiceContainer
import su.kidoz.jetaprog.plugins.runtime.lifecycle.PluginInfo
import su.kidoz.jetaprog.plugins.runtime.lifecycle.PluginState
import su.kidoz.jetaprog.plugins.runtime.services.WorkspaceServiceImpl

private val logger = KotlinLogging.logger {}

/** A session-local constructor and the manifest available without invoking it. */
public class BundledPlugin(
    public val manifest: PluginManifest,
    internal val create: () -> Plugin,
)

private class PluginEntry(
    val bundle: BundledPlugin,
    @Volatile var state: PluginState,
) {
    val manifest = bundle.manifest
    val lock = Mutex()

    @Volatile var activationMillis: Long? = null

    @Volatile var activationFailed = false

    @Volatile var plugin: Plugin? = null

    @Volatile var context: PluginContextImpl? = null

    fun instance(): Plugin =
        plugin ?: bundle.create().also {
            check(it.manifest.id == manifest.id)
            plugin = it
        }
}

/** Manages bundled plugin instances, keeping only their factories while idle. */
public class JvmPluginManager(
    private val services: ServiceContainer,
    private val lazyActivator: LazyPluginActivator,
    private val basePath: String = System.getProperty("user.home") + "/.jetaprog",
) : PluginManager {
    private val registration = Mutex()

    @Volatile private var plugins = emptyMap<String, PluginEntry>()

    @Volatile private var closing = false

    private val installed = MutableStateFlow<List<PluginInfo>>(emptyList())
    override val installedPlugins: StateFlow<List<PluginInfo>> = installed.asStateFlow()
    private val active = MutableStateFlow<List<PluginInfo>>(emptyList())
    override val activePlugins: StateFlow<List<PluginInfo>> = active.asStateFlow()

    /** All enabled manifests, including pending commands, in registration order. */
    public val manifests: List<PluginManifest> get() = plugins.values.map { it.manifest }

    /** Register existing instances with one shared workspace scan. */
    public suspend fun registerBundledPlugins(
        bundled: List<Plugin>,
        disabled: Set<String>,
    ) {
        val enabled = bundled.filter { it.manifest.id !in disabled }
        val patterns =
            enabled
                .flatMap { ActivationEvent.parseAll(it.manifest.activationEvents) }
                .filterIsInstance<ActivationEvent.WorkspaceContains>()
                .map { it.glob }
                .toSet()
        val matches = (services.workspace as? WorkspaceServiceImpl)?.matchingFilePatterns(patterns)
        enabled.forEach { registerFactory(BundledPlugin(it.manifest) { it }, matches) }
    }

    /** Register an existing instance. Returns true for immediate activation. */
    public suspend fun registerBundledPlugin(plugin: Plugin): Boolean =
        registerFactory(BundledPlugin(plugin.manifest) { plugin })

    /** Supply precomputed [matches] to share the project's workspace scan. */
    public suspend fun registerFactory(
        bundle: BundledPlugin,
        matches: Set<String>? = null,
    ): Boolean =
        registration.withLock {
            val manifest = bundle.manifest
            if (closing || manifest.id in plugins) return@withLock false
            val eager = lazyActivator.registerForLazyActivation(manifest, matches)
            val state = if (eager) PluginState.Loaded else PluginState.Pending
            plugins = plugins + (manifest.id to PluginEntry(bundle, state))
            publish()
            eager
        }

    override suspend fun discoverPlugins(directories: List<String>): List<PluginManifest> = emptyList()

    override suspend fun loadPlugin(manifest: PluginManifest): Result<Plugin> =
        attempt {
            val entry = plugins.getValue(manifest.id)
            entry.lock.withLock {
                check(!closing && plugins[manifest.id] === entry)
                entry.instance()
            }
        }

    /** Resolve the complete graph before starting any services. */
    private fun dependencies(id: String): List<PluginEntry> {
        val snapshot = plugins
        val order = linkedSetOf<PluginEntry>()
        val visiting = mutableSetOf<String>()

        fun visit(key: String) {
            val entry = checkNotNull(snapshot[key]) { "Missing or disabled plugin: $key" }
            if (entry in order) return
            check(visiting.add(key)) { "Plugin dependency cycle at $key" }
            entry.manifest.dependencies.keys
                .forEach(::visit)
            visiting.remove(key)
            order.add(entry)
        }
        visit(id)
        return order.toList()
    }

    override suspend fun activatePlugin(pluginId: String): Result<Unit> =
        attempt {
            val order = dependencies(pluginId)
            // Stable lock order for overlapping graphs. Unrelated servers can initialize concurrently.
            val locks = order.sortedBy { it.manifest.id }
            var acquired = 0
            try {
                for (entry in locks) {
                    entry.lock.lock()
                    acquired++
                }
                check(!closing && order.all { plugins[it.manifest.id] === it })
                order.forEach { activate(it) }
            } finally {
                while (acquired > 0) locks[--acquired].lock.unlock()
            }
        }

    private suspend fun activate(entry: PluginEntry) {
        if (entry.state == PluginState.Active) return
        entry.activationFailed = false
        entry.state = PluginState.Activating
        publish()
        try {
            val started = System.nanoTime()
            val plugin = entry.instance()
            val context = PluginContextImpl(entry.manifest, services, basePath)
            entry.context = context
            plugin.activate(context)
            lazyActivator.activated(entry.manifest.id)
            entry.activationMillis = (System.nanoTime() - started) / 1_000_000
            entry.state = PluginState.Active
            publish()
        } catch (cancelled: CancellationException) {
            release(entry, reset = true)
            throw cancelled
        } catch (failure: Exception) {
            entry.activationFailed = true
            release(entry, reset = true)
            throw failure
        }
    }

    override suspend fun deactivatePlugin(pluginId: String): Result<Unit> = stop(pluginId, remove = false)

    override suspend fun uninstallPlugin(pluginId: String): Result<Unit> = stop(pluginId, remove = true)

    private suspend fun stop(
        id: String,
        remove: Boolean,
    ): Result<Unit> =
        attempt {
            val entry = plugins.getValue(id)
            entry.lock.withLock {
                check(plugins[id] === entry)
                check(plugins.values.none { id in it.manifest.dependencies && it.context != null }) {
                    "Another active plugin requires $id"
                }
                try {
                    if (entry.plugin != null) release(entry, reset = !remove)
                } finally {
                    if (remove) unregister(id)
                }
            }
        }

    private suspend fun unregister(id: String) {
        withContext(NonCancellable) {
            registration.withLock {
                lazyActivator.unregister(id)
                plugins = plugins - id
                publish()
            }
        }
    }

    private suspend fun release(
        entry: PluginEntry,
        reset: Boolean,
    ) {
        withContext(NonCancellable) {
            entry.state = PluginState.Deactivating
            publish()
            try {
                if (entry.context != null) entry.plugin?.deactivate()
            } finally {
                try {
                    entry.context?.dispose()
                } finally {
                    entry.plugin = null
                    entry.context = null
                    entry.activationMillis = null
                    entry.state = PluginState.Pending
                    if (reset && !closing) lazyActivator.reset(entry.manifest)
                    publish()
                }
            }
        }
    }

    override fun getPlugin(pluginId: String): Plugin? = plugins[pluginId]?.plugin

    override fun isPluginActive(pluginId: String): Boolean = plugins[pluginId]?.state == PluginState.Active

    /** Whether the plugin can be activated by its next trigger. */
    public fun isPluginPending(pluginId: String): Boolean = plugins[pluginId]?.state == PluginState.Pending

    /** IDs awaiting activation. */
    public fun getPendingPlugins(): List<String> = plugins.keys.filter(::isPluginPending)

    override suspend fun shutdown() {
        registration.withLock { closing = true }
        lazyActivator.stop()
        // Visit dependents first even if registration order differed from dependency order.
        val seen = mutableSetOf<String>()

        suspend fun close(entry: PluginEntry) {
            if (!seen.add(entry.manifest.id)) return
            plugins.values.filter { entry.manifest.id in it.manifest.dependencies }.forEach { close(it) }
            entry.lock.withLock {
                if (entry.plugin != null) attempt { release(entry, reset = false) }
                lazyActivator.unregister(entry.manifest.id)
            }
        }
        plugins.values.forEach { close(it) }
        plugins = emptyMap()
        publish()
    }

    private inline fun <T> attempt(action: () -> T): Result<T> =
        try {
            Result.success(action())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.warn(failure) { "Plugin lifecycle operation failed: ${failure.message}" }
            Result.failure(failure)
        }

    @Synchronized
    private fun publish() {
        installed.value =
            plugins.values.map { entry ->
                val manifest = entry.manifest
                PluginInfo(
                    manifest.id,
                    manifest.name,
                    manifest.version,
                    entry.state,
                    "bundled:${manifest.id}",
                    entry.activationMillis,
                    entry.activationFailed,
                )
            }
        active.value = installed.value.filter { it.state == PluginState.Active }
    }
}
