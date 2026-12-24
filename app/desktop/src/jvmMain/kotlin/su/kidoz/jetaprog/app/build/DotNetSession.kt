package su.kidoz.jetaprog.app.build

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetDiscovery
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetTest
import su.kidoz.jetaprog.build.dotnet.DotNetTestClient
import su.kidoz.jetaprog.build.dotnet.DotNetTestDebugger
import su.kidoz.jetaprog.build.dotnet.DotNetTestRequest
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.MsBuildDiagnostic
import su.kidoz.jetaprog.build.dotnet.MsBuildEvaluator
import su.kidoz.jetaprog.build.dotnet.NuGetChange
import su.kidoz.jetaprog.build.dotnet.NuGetClient
import su.kidoz.jetaprog.build.dotnet.isDotNetEntry
import su.kidoz.jetaprog.build.dotnet.nuGetChange
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File
import java.util.UUID
import java.util.prefs.Preferences

internal sealed interface DotNetIntent {
    data class Open(
        val entry: String,
    ) : DotNetIntent

    data class Startup(
        val target: DotNetTarget,
    ) : DotNetIntent

    data object Sync : DotNetIntent

    data object Refresh : DotNetIntent
}

/** Selections survive reopening. Consent to evaluate repository code is session-local. */
internal class DotNetSession(
    private val root: String,
    files: FileSystem,
    private val processes: ProcessExecutor,
    private val scope: CoroutineScope,
    private val approve: suspend () -> Boolean,
    private val tools: () -> DotNetToolchain = { DotNetToolchain() },
    private val testDebugger: DotNetTestDebugger? = null,
    private val saveBeforeTests: suspend () -> Boolean = { true },
    private val changed: suspend (DotNetWorkspace) -> Unit,
) : NuGetSession,
    TestExplorerSession {
    private val discovery = DotNetDiscovery(files)
    private val evaluator get() = MsBuildEvaluator(processes, tools())
    private val preferences by lazy {
        Preferences.userRoot().node("su/kidoz/jetaprog/dotnet/${UUID.nameUUIDFromBytes(root.toByteArray())}")
    }
    private val mutable = MutableStateFlow(DotNetWorkspace())
    override val state = mutable.asStateFlow()
    private val lock = Mutex()
    private var trusted = false
    private var refresh: Job? = null
    private var pendingFiles: Job? = null

    /** Opening a folder may auto-select a build entry. Only explicit opens narrow the plugin scope. */
    @Volatile var explicitSelection: Boolean = false
        private set

    suspend fun initialize(file: String?) {
        explicitSelection = file != null
        val selected = file ?: withContext(Dispatchers.IO) { preferences.get("entry", null) }
        val workspace = withContext(Dispatchers.Default) { discovery.scan(root, selected) }
        mutable.value = restored(workspace)
        if (file != null) preferences.put("entry", file)
    }

    private fun restored(workspace: DotNetWorkspace): DotNetWorkspace =
        workspace.select(preferences.get("startup", null), preferences.get("framework", null))

    @Synchronized
    override fun dispatch(intent: DotNetIntent) {
        if (intent == DotNetIntent.Refresh) {
            pendingFiles?.cancel()
            val active = refresh
            pendingFiles =
                scope.launch {
                    delay(REFRESH_DELAY)
                    active?.join()
                    scheduleRefresh(active)
                }
        } else {
            pendingFiles?.cancel()
            start(intent)
        }
    }

    @Synchronized
    private fun scheduleRefresh(active: Job?) {
        if (active == refresh) start(DotNetIntent.Refresh)
    }

    private fun start(intent: DotNetIntent) {
        refresh?.cancel()
        refresh =
            scope.launch {
                lock.withLock {
                    if (intent == DotNetIntent.Sync && !trusted) trusted = approve()
                    val old = state.value
                    val next =
                        when (intent) {
                            is DotNetIntent.Startup -> {
                                val target = intent.target
                                if (target !in old.targets || !target.runnable) return@launch
                                preferences.put("startup", target.path)
                                preferences.put("framework", target.framework.orEmpty())
                                old.copy(startup = target, loading = false)
                            }

                            else -> {
                                reload((intent as? DotNetIntent.Open)?.entry ?: old.entry, old)
                            }
                        }
                    currentCoroutineContext().ensureActive()
                    next.entry?.let { preferences.put("entry", it) }
                    if (intent is DotNetIntent.Open) explicitSelection = true
                    mutable.value = next
                    changed(next)
                }
            }
    }

    private suspend fun reload(
        entry: String?,
        old: DotNetWorkspace,
    ): DotNetWorkspace {
        mutable.value = old.copy(loading = true)
        val passive = restored(discovery.scan(root, entry))
        if (!trusted || passive.entry == null) return passive
        val diagnostics = mutableSetOf<MsBuildDiagnostic>()
        return try {
            val result = MsBuildEvaluator(processes, tools()) { diagnostics.add(it) }.evaluate(passive)
            restored(result).copy(loading = false, diagnostics = diagnostics.toList())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val fallback = if (old.evaluated && old.entry == passive.entry) old else passive
            fallback.copy(
                loading = false,
                problem = failure.message ?: "MSBuild evaluation failed",
                diagnostics = diagnostics.toList(),
            )
        }
    }

    fun buildFinished(diagnostics: List<MsBuildDiagnostic>) {
        scope.launch {
            lock.withLock {
                val next = state.value.copy(diagnostics = diagnostics)
                mutable.value = next
                changed(next)
            }
        }
    }

    fun fileChanged(
        path: String,
        contentOnly: Boolean,
    ) {
        val file = File(path)
        if (file.extension.equals("cs", true) && contentOnly) return
        if (file.name != "project.assets.json" && file.toPath().any { it.toString() in setOf("bin", "obj") }) return
        if (file.name.isDotNetEntry() || file.name == "global.json" ||
            (
                state.value.entries.isNotEmpty() &&
                    (file.extension.lowercase() in INPUTS || file.name == "project.assets.json")
            )
        ) {
            dispatch(DotNetIntent.Refresh)
        }
    }

    override suspend fun executeTests(
        entry: String,
        key: TestTarget,
        request: DotNetTestRequest,
    ): List<DotNetTest> {
        if (request != DotNetTestRequest.Discover) check(saveBeforeTests()) { "Test run cancelled" }
        val target =
            lock.withLock {
                val current = state.value
                check(
                    trusted && current.evaluated && !current.loading && current.problem == null &&
                        current.entry == entry,
                ) {
                    "Sync .NET before running tests."
                }
                checkNotNull(
                    current.targets.singleOrNull { it.test && it.path == key.path && it.framework == key.framework },
                ) {
                    "The test target changed. Sync .NET again."
                }
            }
        return DotNetTestClient(processes, tools(), testDebugger).execute(entry, target, request)
    }

    override suspend fun searchPackages(
        term: String,
        prerelease: Boolean,
        exact: Boolean,
    ) = withContext(Dispatchers.IO) {
        val current = state.value
        check(current.evaluated && current.problem == null && !current.loading) { "Sync .NET before searching." }
        NuGetClient(processes, tools()).search(requireNotNull(current.entry), term, prerelease, exact)
    }

    /** Serialize writes with solution refreshes and recheck ownership before running the SDK. */
    override suspend fun applyPackage(
        change: NuGetChange,
        dirty: (String) -> Boolean,
    ) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                val current = state.value
                check(
                    trusted && current.evaluated && !current.loading && current.problem == null &&
                        current.entry == change.entry && current.targets.any { it.path == change.project },
                ) { "Sync .NET and review the change again." }
                val host = tools()
                val fresh = MsBuildEvaluator(processes, host).evaluate(current)
                check(fresh.nuGetChange(change.project, change.id, change.version) == change) {
                    "Package settings changed. Sync .NET and review the change again."
                }
                val unsaved = change.files.firstOrNull(dirty)
                check(unsaved == null) { "Save $unsaved before changing packages." }
                try {
                    NuGetClient(processes, host).apply(change)
                } finally {
                    // A partial restore can leave edits even when the SDK returns an error.
                    dispatch(DotNetIntent.Refresh)
                }
            }
        }
    }

    suspend fun prepare(config: RunConfiguration): RunConfiguration {
        val settings = config.settings
        return when (settings) {
            is ConfigurationSettings.DotNetRun -> {
                val target = resolve(settings.projectPath, settings.targetFramework, settings.configuration.value)
                config.copy(settings = settings.copy(projectPath = target.path, targetFramework = target.framework))
            }

            is ConfigurationSettings.DotNetDebug -> {
                if (settings.dotPrologSource) {
                    check(tools().dotPrologCommand != null) { "Configure dotprolog-lsp in .NET settings." }
                    return config
                }
                val attachPid = settings.attachProcessId
                if (attachPid != null) {
                    check(attachPid > 0) { "Attach process ID must be positive" }
                    return config
                }
                val launchProfile =
                    settings.launchProfile?.takeIf { it.isNotBlank() }?.let { profileName ->
                        val targetProject =
                            settings.projectPath?.let {
                                File(root, it).takeIf { p -> p.isAbsolute }
                                    ?: File(root, it).normalize()
                            }
                        readLaunchProfile(targetProject, profileName)
                            ?: error("Launch profile '$profileName' not found in launchSettings.json")
                    }
                val profileEnv =
                    su.kidoz.jetaprog.build.dotnet.DotNetLaunchSettings
                        .environmentFor(launchProfile)
                val mergedEnv = profileEnv + settings.environment
                val mergedArgs =
                    su.kidoz.jetaprog.build.dotnet.DotNetLaunchSettings.argumentsFor(
                        launchProfile,
                        settings.programArguments,
                    )
                val enriched = settings.copy(environment = mergedEnv, programArguments = mergedArgs)
                enriched.programPath?.takeIf { it.isNotBlank() }?.let { path ->
                    val program = File(settings.workingDirectory ?: root).resolve(path)
                    check(withContext(Dispatchers.IO) { program.isFile }) { "Missing debug program $program" }
                    return config.copy(settings = enriched.copy(programPath = program.absolutePath))
                }
                val target = resolve(settings.projectPath, settings.targetFramework, settings.configuration.value)
                val program = requireNotNull(target.output) { "MSBuild did not supply TargetPath" }
                val outputExists = withContext(Dispatchers.IO) { File(program).isFile }
                if (config.isTemporary || (settings.buildBeforeDebug && !outputExists)) {
                    buildForEditorDebug(target, enriched)
                }
                check(
                    withContext(Dispatchers.IO) {
                        File(program).isFile
                    },
                ) { "Build ${target.assembly} before debugging. Missing $program" }
                config.copy(
                    settings = enriched.copy(programPath = program, targetFramework = target.framework),
                )
            }

            else -> {
                config
            }
        }
    }

    private suspend fun readLaunchProfile(
        projectFile: File?,
        name: String,
    ): su.kidoz.jetaprog.build.dotnet.DotNetLaunchProfile? {
        val dir = projectFile?.parentFile ?: File(root)
        val file = File(dir, "Properties/launchSettings.json")
        return withContext(Dispatchers.IO) {
            if (!file.isFile) {
                null
            } else {
                su.kidoz.jetaprog.build.dotnet.DotNetLaunchSettings
                    .parse(file.readText())[name]
            }
        }
    }

    private suspend fun buildForEditorDebug(
        target: DotNetTarget,
        settings: ConfigurationSettings.DotNetDebug,
    ) {
        val host = tools()
        val command =
            buildList {
                addAll(listOf(host.cli, "build", target.path, "--configuration", settings.configuration.value))
                target.framework?.let { addAll(listOf("--framework", it)) }
            }
        val directory = state.value.entry?.let { File(it).parent } ?: root
        val result = processes.execute(command, directory, host.environment, timeoutMillis = 900_000L).getOrThrow()
        check(result.isSuccess) { (result.stdout + "\n" + result.stderr).trim().takeLast(4000) }
    }

    private suspend fun resolve(
        path: String?,
        framework: String?,
        configuration: String,
    ): DotNetTarget {
        val snapshot = state.value
        val project = path?.let { File(root).resolve(it).normalize().path } ?: snapshot.startup?.path
        requireNotNull(project) { "Select a .NET startup project in Run Configurations" }
        val entry = snapshot.entry?.takeIf { snapshot.targets.any { item -> item.path == project } } ?: project
        val context =
            if (snapshot.evaluated && entry == snapshot.entry && configuration == "Debug" &&
                snapshot.problem == null && !snapshot.loading
            ) {
                snapshot
            } else {
                evaluator.evaluate(DotNetWorkspace(entry = entry), configuration)
            }
        val candidates = context.targets.filter { it.path == project && it.runnable }
        val requested = framework ?: snapshot.startup?.takeIf { it.path == project }?.framework
        return requireNotNull(candidates.singleOrNull { requested == null || it.framework == requested }) {
            "Select a runnable project and target framework in Run Configurations for $project"
        }
    }

    private companion object {
        const val REFRESH_DELAY = 400L
        val INPUTS = setOf("props", "targets", "cs")
    }
}
