package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.isDotNetEntry
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.dotnet.ef.EntityFrameworkPlugin
import su.kidoz.jetaprog.plugins.java.spring.SpringPlugin
import su.kidoz.jetaprog.plugins.kotlin.mpp.KotlinMultiplatformPlugin
import su.kidoz.jetaprog.plugins.runtime.activation.ActivationEvent
import su.kidoz.jetaprog.plugins.runtime.manager.BundledPlugin
import su.kidoz.jetaprog.plugins.runtime.manager.JvmPluginManager
import su.kidoz.jetaprog.plugins.runtime.services.WorkspaceServiceImpl
import java.io.File

internal const val PYTHON_ID = "su.kidoz.jetaprog.python"
internal const val METADATA_ID = "su.kidoz.jetaprog.pyproject"

internal val pythonInputs = setOf("pyproject.toml", "uv.lock", "poetry.lock", ".python-version", "uv.toml", "setup.py")
private val pythonRoots =
    setOf(
        "pyproject.toml",
        "uv.lock",
        "poetry.lock",
        "setup.py",
        "main.py",
        "app.py",
        "__main__.py",
        "src/main.py",
        "src/__main__.py",
    )
private val jvmBuilds = setOf("build.gradle", "build.gradle.kts", "pom.xml")
private val sourcePatterns = setOf("*.java", "*.kt", "*.kts", "*.c", "*.cpp", "*.cc", "*.cxx", "*.vala", "*.vapi")

internal data class ProjectFeatures(
    val plugins: Set<String> = emptySet(),
    val python: Boolean = false,
    val kotlin: Boolean = false,
    val java: Boolean = false,
)

/** Select workspace features once, keeping the editor and explicit commands independent of detection. */
internal class ProjectPluginScan(
    private val workspace: WorkspaceServiceImpl,
    private val build: BuildModelService,
    manifests: List<PluginManifest>,
) {
    private val markers =
        manifests.associate { manifest ->
            manifest.id to
                ActivationEvent
                    .parseAll(manifest.activationEvents)
                    .filterIsInstance<ActivationEvent.WorkspaceContains>()
                    .map { it.glob }
        }
    private val patterns = markers.values.flatten().toSet() + sourcePatterns
    private val extensions = patterns.filter { it.startsWith("*.") }.map { it.removePrefix("*.") }.toSet()

    fun relevant(
        file: File,
        contentOnly: Boolean,
    ): Boolean {
        if (file.name in pythonInputs || file.name in jvmBuilds || file.extension == "csproj") return true
        return !contentOnly && (file.name in patterns || file.extension in extensions || file.name in pythonRoots)
    }

    suspend fun detect(
        selection: DotNetWorkspace?,
        onDotNetEntry: suspend () -> Unit = {},
    ): ProjectFeatures {
        var hasDotNet = false
        var multiplatform = false
        val matches =
            if (selection?.entry != null) {
                // The folder may contain several unrelated solutions. Trust the selected
                // model for automatic activation and let open files supply missing evidence.
                val files =
                    buildSet {
                        add(selection.entry.orEmpty())
                        for (target in selection.targets) {
                            add(target.path)
                            addAll(target.sources)
                        }
                    }
                files.mapTo(mutableSetOf()) { path ->
                    val file = File(path)
                    if (file.name in patterns) file.name else "*.${file.extension.lowercase()}"
                }
            } else {
                workspace.matchingFilePatterns(patterns, pythonRoots) { entry ->
                    if (!hasDotNet && entry.name.isDotNetEntry()) hasDotNet = true
                    if (!multiplatform && entry.name in jvmBuilds && entry.name != "pom.xml") {
                        val script = File(entry.path)
                        multiplatform = script.parentFile.resolve("src/commonMain").isDirectory ||
                            (
                                entry.size <= 1_000_000 &&
                                    KotlinMultiplatformPlugin.appliesTo(
                                        runCatching { script.readText() }.getOrDefault(""),
                                    )
                            )
                    }
                }
            }
        // Resolve the passive solution model before framework checks need its references.
        if (hasDotNet) onDotNetEntry()
        val wanted = markers.filterValues { globs -> globs.any { it in matches } }.keys.toMutableSet()

        suspend fun requireEvidence(
            id: String,
            evidence: suspend () -> Boolean,
        ) {
            if (id in wanted && !evidence()) wanted.remove(id)
        }
        requireEvidence(SpringPlugin.PLUGIN_ID) { build.hasDependency("org.springframework.boot") }
        requireEvidence(EntityFrameworkPlugin.PLUGIN_ID) { build.hasDependency("Microsoft.EntityFrameworkCore") }
        requireEvidence(KotlinMultiplatformPlugin.PLUGIN_ID) {
            multiplatform || build.hasDependency("org.jetbrains.kotlin.multiplatform")
        }
        requireEvidence("su.kidoz.jetaprog.c") { "*.c" in matches }
        requireEvidence("su.kidoz.jetaprog.cpp") { matches.any { it in setOf("*.cpp", "*.cc", "*.cxx") } }
        requireEvidence("su.kidoz.jetaprog.vala") { "*.vala" in matches || "*.vapi" in matches }
        return ProjectFeatures(
            plugins = wanted,
            python = selection?.entry == null && pythonRoots.any { it in matches },
            kotlin = "*.kt" in matches || "*.kts" in matches,
            java = "*.java" in matches || matches.any { it in jvmBuilds },
        )
    }
}

private data class Demand(
    val workspace: Set<String>,
    val documents: Map<String, String>,
    val disabled: Set<String>,
    val commands: Int,
    val idleMillis: Long,
)

/** Reconcile the current inputs, including documents restored before collection starts. */
internal class ProjectPlugins(
    private val manager: JvmPluginManager,
    private val bundles: List<BundledPlugin>,
    idleMillis: Long = 30_000L,
) {
    val idleMillis = MutableStateFlow(idleMillis)
    private var scheduledDelay: Long? = null
    val features = MutableStateFlow(ProjectFeatures())
    private val events = bundles.associate { it.manifest.id to ActivationEvent.parseAll(it.manifest.activationEvents) }
    private val reasons = MutableStateFlow<Map<String, String>>(emptyMap())
    val diagnostics =
        combine(manager.installedPlugins, reasons) { plugins, demand ->
            pluginStatuses(bundles, plugins, demand)
        }
    private val lock = Mutex()
    private val release = mutableMapOf<String, Job>()
    private var observer: Job? = null

    suspend fun start(
        scope: CoroutineScope,
        documents: StateFlow<Map<String, String>>,
        disabled: Flow<Set<String>>,
        commands: StateFlow<Int>,
        initialDisabled: Set<String>,
    ) {
        reconcile(
            scope,
            Demand(features.value.plugins, documents.value, initialDisabled, commands.value, idleMillis.value),
        )
        observer =
            scope.launch {
                combine(features.map { it.plugins }, documents, disabled, commands, idleMillis, ::Demand)
                    .distinctUntilChanged()
                    // Command stubs can activate a plugin even without a document. Observe
                    // completed activations too, including commands that returned immediately.
                    .combine(manager.activePlugins) { demand, _ -> demand }
                    .collect { reconcile(this, it) }
            }
    }

    suspend fun stop() {
        observer?.cancelAndJoin()
        release.values.toList().forEach { it.cancelAndJoin() }
        release.clear()
    }

    private suspend fun reconcile(
        scope: CoroutineScope,
        demand: Demand,
    ) = lock.withLock {
        if (scheduledDelay != demand.idleMillis) {
            release.values.forEach { it.cancel() }
            release.clear()
            scheduledDelay = demand.idleMillis
        }
        val disabled = demand.disabled.toMutableSet()
        if (PYTHON_ID in disabled) disabled.add(METADATA_ID)
        // The catalog orders prerequisites before their dependents.
        val names = demand.documents.keys.mapTo(mutableSetOf()) { File(it.filePath()).name }
        val wanted = mutableMapOf<String, String>()
        val blocked = mutableMapOf<String, String>()
        for (bundle in bundles) {
            val manifest = bundle.manifest
            val id = manifest.id
            if (manifest.dependencies.keys.any { it in disabled }) disabled.add(id)
            if (id in disabled) {
                blocked[id] = if (id in demand.disabled) "Disabled in settings" else "Required plugin disabled"
                continue
            }
            manager.registerFactory(bundle, emptySet())
            val reason = activationReason(id, demand, names)
            if (reason != null) wanted[id] = reason
        }
        for (bundle in bundles.asReversed()) {
            val manifest = bundle.manifest
            if (manifest.id in wanted) {
                manifest.dependencies.keys.forEach { wanted.putIfAbsent(it, "Required by ${manifest.name}") }
            }
        }
        val waiting =
            when {
                demand.commands > 0 -> "Waiting for commands"
                demand.idleMillis == 0L -> "Idle · Kept loaded"
                else -> "Idle until release"
            }
        reasons.value = bundles.associate { it.manifest.id to waiting } + wanted + blocked
        for (bundle in bundles.asReversed()) {
            val id = bundle.manifest.id
            if (id in wanted || demand.commands > 0) {
                release.remove(id)?.cancel()
            } else if (id in disabled) {
                release.remove(id)?.cancel()
                if (manager.manifests.any { it.id == id }) manager.uninstallPlugin(id)
            } else if (demand.idleMillis > 0 && manager.isPluginActive(id) && id !in release) {
                release[id] =
                    scope.launch {
                        delay(demand.idleMillis)
                        lock.withLock {
                            if (idleMillis.value != demand.idleMillis) return@launch
                            release.remove(id)
                            // A dependent may have been scheduled at the same instant.
                            // Its removal will trigger another reconciliation.
                            if (manager.manifests.none { id in it.dependencies && manager.isPluginActive(it.id) }) {
                                manager.deactivatePlugin(id)
                            }
                        }
                    }
            }
        }
        for (id in wanted.keys) {
            if (!manager.isPluginActive(id)) manager.activatePlugin(id)
        }
    }

    private fun activationReason(
        id: String,
        demand: Demand,
        names: Set<String>,
    ): String? {
        val triggers = events.getValue(id)
        if (triggers.isEmpty()) return "Project startup"
        for (event in triggers) {
            when {
                event is ActivationEvent.OnLanguage && event.languageId in demand.documents.values -> {
                    return "Open ${LanguageId(event.languageId).displayName} document"
                }

                event is ActivationEvent.OnFileName && event.name in names -> {
                    return "Open ${event.name}"
                }

                event == ActivationEvent.Always || event == ActivationEvent.OnStartupFinished -> {
                    return "Project startup"
                }
            }
        }
        if (id !in demand.workspace) return null
        return when (id) {
            EntityFrameworkPlugin.PLUGIN_ID, SpringPlugin.PLUGIN_ID -> "Dependency detected"
            KotlinMultiplatformPlugin.PLUGIN_ID -> "Multiplatform build detected"
            DotNetPlugin.PLUGIN_ID -> ".NET project or solution detected"
            else -> "Matching workspace files"
        }
    }
}
