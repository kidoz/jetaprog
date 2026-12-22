package su.kidoz.jetaprog.app.dotnet

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.AspNetEndpoints
import su.kidoz.jetaprog.build.dotnet.DotNetCliTool
import su.kidoz.jetaprog.build.dotnet.DotNetCoverageReport
import su.kidoz.jetaprog.build.dotnet.DotNetEndpoint
import su.kidoz.jetaprog.build.dotnet.DotNetFileCoverage
import su.kidoz.jetaprog.build.dotnet.DotNetWatchSession
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.EfMigrationEntry
import su.kidoz.jetaprog.build.dotnet.NuGetAuditPackage
import su.kidoz.jetaprog.build.dotnet.NuGetSource
import su.kidoz.jetaprog.build.dotnet.parseTransitiveDependencies
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import java.io.File
import java.util.Locale

/** Sub-tabs inside the .NET bottom workbench. */
internal enum class DotNetWorkbenchTab(
    val title: String,
) {
    Packages("NuGet & Tools"),
    EfCore("EF Core"),
    Coverage("Coverage"),
    Watch("Watch"),
    Endpoints("Endpoints"),
    Http("HTTP Client"),
}

@Immutable
internal data class DotNetWorkbenchState(
    val tab: DotNetWorkbenchTab = DotNetWorkbenchTab.Packages,
    val busy: String? = null,
    val message: String? = null,
    val error: String? = null,
    val projects: List<String> = emptyList(),
    val testProjects: List<String> = emptyList(),
    val entryPath: String? = null,
    val outdated: List<NuGetAuditPackage> = emptyList(),
    val vulnerable: List<NuGetAuditPackage> = emptyList(),
    val sources: List<NuGetSource> = emptyList(),
    val globalTools: List<DotNetCliTool> = emptyList(),
    val localTools: List<DotNetCliTool> = emptyList(),
    val localManifestPath: String? = null,
    val transitiveCount: Int = 0,
    val sourceName: String = "",
    val sourceValue: String = "",
    val toolPackageId: String = "",
    val toolVersion: String = "",
    val efProjectPath: String? = null,
    val contextsOutput: String = "",
    val migrations: List<EfMigrationEntry> = emptyList(),
    val migrationName: String = "",
    val sqlScript: String = "",
    val efLog: String = "",
    val scaffoldConnection: String = "",
    val scaffoldProvider: String = "Microsoft.EntityFrameworkCore.SqlServer",
    val coverageReport: DotNetCoverageReport? = null,
    val coverageFilter: String = "",
    val coverageLog: String = "",
    val watchRunning: Boolean = false,
    val watchTestMode: Boolean = false,
    val watchLines: List<String> = emptyList(),
    val endpoints: List<DotNetEndpoint> = emptyList(),
    val httpBaseUrl: String = "http://localhost:5000",
    val httpMethod: String = "GET",
    val httpUrl: String = "http://localhost:5000/",
    val httpHeaders: String = "",
    val httpBody: String = "",
    val httpToken: String = "",
    val httpFilePath: String = "",
    val httpStatus: Int? = null,
    val httpResponseHeaders: String = "",
    val httpResponseBody: String = "",
) : State

internal sealed interface DotNetWorkbenchIntent : Intent {
    data class SelectTab(
        val tab: DotNetWorkbenchTab,
    ) : DotNetWorkbenchIntent

    data object RefreshToolsInfo : DotNetWorkbenchIntent

    data object ScanOutdated : DotNetWorkbenchIntent

    data object ScanVulnerable : DotNetWorkbenchIntent

    data object RestoreLocalTools : DotNetWorkbenchIntent

    data object LoadTransitive : DotNetWorkbenchIntent

    data class UpgradePackage(
        val packageId: String,
        val version: String,
    ) : DotNetWorkbenchIntent

    data class SourceNameChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class SourceValueChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data object UpsertSource : DotNetWorkbenchIntent

    data class RemoveSource(
        val source: NuGetSource,
    ) : DotNetWorkbenchIntent

    data class ToggleSource(
        val source: NuGetSource,
    ) : DotNetWorkbenchIntent

    data class ToolPackageIdChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class ToolVersionChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class InstallGlobalTool(
        val update: Boolean,
    ) : DotNetWorkbenchIntent

    data class UninstallTool(
        val packageId: String,
        val global: Boolean,
    ) : DotNetWorkbenchIntent

    data class SelectEfProject(
        val path: String,
    ) : DotNetWorkbenchIntent

    data object RefreshEf : DotNetWorkbenchIntent

    data object AddMigration : DotNetWorkbenchIntent

    data object RemoveMigration : DotNetWorkbenchIntent

    data object UpdateDatabase : DotNetWorkbenchIntent

    data object GenerateMigrationScript : DotNetWorkbenchIntent

    data object ScaffoldFromDatabase : DotNetWorkbenchIntent

    data class MigrationNameChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class ScaffoldConnectionChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class ScaffoldProviderChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class CoverageFilterChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data object RunCoverage : DotNetWorkbenchIntent

    data object OpenCoverageNextUncovered : DotNetWorkbenchIntent

    data class StartWatch(
        val testMode: Boolean,
    ) : DotNetWorkbenchIntent

    data object StopWatch : DotNetWorkbenchIntent

    data object ScanEndpoints : DotNetWorkbenchIntent

    data class BaseUrlChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class SendEndpoint(
        val endpoint: DotNetEndpoint,
    ) : DotNetWorkbenchIntent

    data class OpenInHttp(
        val endpoint: DotNetEndpoint,
    ) : DotNetWorkbenchIntent

    data class HttpMethodChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class HttpUrlChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class HttpHeadersChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class HttpBodyChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class HttpTokenChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data class HttpFilePathChange(
        val value: String,
    ) : DotNetWorkbenchIntent

    data object LoadHttpFile : DotNetWorkbenchIntent

    data object SendHttp : DotNetWorkbenchIntent

    data class OpenFile(
        val path: String,
        val line: Int,
    ) : DotNetWorkbenchIntent
}

internal interface DotNetWorkbenchEffect : Effect

/** Unified MVI model backing the .NET bottom workbench. */
internal class DotNetWorkbenchModel(
    private val root: String,
    private val workspaceProvider: () -> DotNetWorkspace,
    private val clients: DotNetWorkbenchTools,
    private val openFileAt: (String, Int) -> Unit = { _, _ -> },
    private val httpEngine: DotNetHttpEngine = DotNetHttpEngine(),
) : MviViewModel<DotNetWorkbenchIntent, DotNetWorkbenchState, DotNetWorkbenchEffect>(DotNetWorkbenchState()) {
    private var watchSession: DotNetWatchSession? = null

    init {
        refreshProjectLists()
        updateState { copy(httpFilePath = File(root, "api.http").path) }
    }

    fun close() {
        stopWatch()
        dispose()
    }

    private fun refreshProjectLists() {
        val workspace = workspaceProvider()
        val csProjects =
            workspace.targets
                .filter { it.path.endsWith(".csproj", ignoreCase = true) }
                .map { it.path }
                .ifEmpty {
                    workspace.targets
                        .filter { it.path.endsWith(".vbproj", true) || it.path.endsWith(".fsproj", true) }
                        .map { it.path }
                }
        val testProjects = workspace.targets.filter { it.test }.map { it.path }
        val defaultEf =
            csProjects.firstOrNull { path ->
                workspace.targets.any { target ->
                    target.path == path &&
                        target.packages.any { pkg -> pkg.id.startsWith("Microsoft.EntityFrameworkCore") }
                }
            } ?: workspace.startup?.path ?: csProjects.firstOrNull()
        updateState {
            copy(
                projects = csProjects,
                testProjects = testProjects,
                entryPath = workspace.entry ?: workspace.targets.firstOrNull()?.path,
                efProjectPath = if (efProjectPath in csProjects) efProjectPath else defaultEf,
            )
        }
    }

    override suspend fun handleIntent(intent: DotNetWorkbenchIntent) {
        when (intent) {
            is DotNetWorkbenchIntent.SelectTab -> {
                updateState { copy(tab = intent.tab) }
            }

            is DotNetWorkbenchIntent.SourceNameChange -> {
                updateState { copy(sourceName = intent.value) }
            }

            is DotNetWorkbenchIntent.SourceValueChange -> {
                updateState { copy(sourceValue = intent.value) }
            }

            is DotNetWorkbenchIntent.ToolPackageIdChange -> {
                updateState { copy(toolPackageId = intent.value) }
            }

            is DotNetWorkbenchIntent.ToolVersionChange -> {
                updateState { copy(toolVersion = intent.value) }
            }

            is DotNetWorkbenchIntent.MigrationNameChange -> {
                updateState { copy(migrationName = intent.value) }
            }

            is DotNetWorkbenchIntent.ScaffoldConnectionChange -> {
                updateState { copy(scaffoldConnection = intent.value) }
            }

            is DotNetWorkbenchIntent.ScaffoldProviderChange -> {
                updateState { copy(scaffoldProvider = intent.value) }
            }

            is DotNetWorkbenchIntent.CoverageFilterChange -> {
                updateState { copy(coverageFilter = intent.value) }
            }

            is DotNetWorkbenchIntent.BaseUrlChange -> {
                updateState { copy(httpBaseUrl = intent.value) }
            }

            is DotNetWorkbenchIntent.HttpMethodChange -> {
                updateState { copy(httpMethod = intent.value) }
            }

            is DotNetWorkbenchIntent.HttpUrlChange -> {
                updateState { copy(httpUrl = intent.value) }
            }

            is DotNetWorkbenchIntent.HttpHeadersChange -> {
                updateState { copy(httpHeaders = intent.value) }
            }

            is DotNetWorkbenchIntent.HttpBodyChange -> {
                updateState { copy(httpBody = intent.value) }
            }

            is DotNetWorkbenchIntent.HttpTokenChange -> {
                updateState { copy(httpToken = intent.value) }
            }

            is DotNetWorkbenchIntent.HttpFilePathChange -> {
                updateState { copy(httpFilePath = intent.value) }
            }

            is DotNetWorkbenchIntent.SelectEfProject -> {
                updateState {
                    copy(
                        efProjectPath = intent.path,
                        migrations = emptyList(),
                        contextsOutput = "",
                        sqlScript = "",
                    )
                }
                launchTask("Querying Entity Framework Core") { refreshEf() }
            }

            is DotNetWorkbenchIntent.OpenFile -> {
                openFileAt(intent.path, intent.line)
            }

            is DotNetWorkbenchIntent.OpenInHttp -> {
                openEndpointInHttp(intent.endpoint)
            }

            is DotNetWorkbenchIntent.SendEndpoint -> {
                openEndpointInHttp(intent.endpoint)
                runHttpSend()
            }

            is DotNetWorkbenchIntent.LoadHttpFile -> {
                loadHttpFile()
            }

            is DotNetWorkbenchIntent.SendHttp -> {
                runHttpSend()
            }

            is DotNetWorkbenchIntent.RefreshToolsInfo -> {
                launchTask("Loading NuGet sources and tools") { refreshToolsInfo() }
            }

            is DotNetWorkbenchIntent.ScanOutdated -> {
                launchTask("Scanning outdated packages") { scanOutdated() }
            }

            is DotNetWorkbenchIntent.ScanVulnerable -> {
                launchTask("Scanning vulnerable packages") { scanVulnerable() }
            }

            is DotNetWorkbenchIntent.LoadTransitive -> {
                launchTask("Reading transitive dependencies") { loadTransitive() }
            }

            is DotNetWorkbenchIntent.RestoreLocalTools -> {
                launchTask("Restoring local dotnet tools") { restoreLocalTools() }
            }

            is DotNetWorkbenchIntent.UpsertSource -> {
                launchTask("Updating NuGet source") {
                    val name = currentState.sourceName
                    val value = currentState.sourceValue
                    clients.nuGetTools().upsertSource(root, name, value)
                    refreshToolsInfo()
                    "Saved source $name"
                }
            }

            is DotNetWorkbenchIntent.RemoveSource -> {
                launchTask("Removing NuGet source") {
                    clients.nuGetTools().removeSource(intent.source)
                    refreshToolsInfo()
                    "Removed source ${intent.source.name}"
                }
            }

            is DotNetWorkbenchIntent.ToggleSource -> {
                launchTask("Toggling NuGet source") {
                    clients.nuGetTools().setSourceEnabled(intent.source, !intent.source.enabled)
                    refreshToolsInfo()
                    val verb = if (intent.source.enabled) "Disabled" else "Enabled"
                    "$verb source ${intent.source.name}"
                }
            }

            is DotNetWorkbenchIntent.UpgradePackage -> {
                launchTask("Updating package ${intent.packageId}") {
                    val targetProject = currentState.efProjectPath ?: currentState.entryPath ?: root
                    clients.nuGetClient().setPackageVersion(targetProject, intent.packageId, intent.version)
                    scanOutdated()
                    "Updated ${intent.packageId} to ${intent.version}"
                }
            }

            is DotNetWorkbenchIntent.InstallGlobalTool -> {
                launchTask("Installing dotnet tool") {
                    val id = currentState.toolPackageId.trim()
                    val version = currentState.toolVersion.trim().ifBlank { null }
                    clients.nuGetTools().installTool(root, id, version, global = true, update = intent.update)
                    refreshToolsInfo()
                    "Installed tool $id"
                }
            }

            is DotNetWorkbenchIntent.UninstallTool -> {
                launchTask("Uninstalling dotnet tool") {
                    clients.nuGetTools().uninstallTool(root, intent.packageId, intent.global)
                    refreshToolsInfo()
                    "Uninstalled tool ${intent.packageId}"
                }
            }

            is DotNetWorkbenchIntent.RefreshEf -> {
                launchTask("Querying Entity Framework Core") { refreshEf() }
            }

            is DotNetWorkbenchIntent.AddMigration -> {
                launchTask("Adding migration") {
                    val project = currentState.efProjectPath ?: root
                    val result = clients.efRunner().addMigration(project, currentState.migrationName, efFramework())
                    afterEf("Add migration", result.output, result.isSuccess)
                    refreshEf()
                    "Migration command finished"
                }
            }

            is DotNetWorkbenchIntent.RemoveMigration -> {
                launchTask("Removing migration") {
                    val project = currentState.efProjectPath ?: root
                    val result = clients.efRunner().removeMigration(project, efFramework())
                    afterEf("Remove migration", result.output, result.isSuccess)
                    refreshEf()
                    "Remove migration command finished"
                }
            }

            is DotNetWorkbenchIntent.UpdateDatabase -> {
                launchTask("Updating database via EF Core") {
                    val project = currentState.efProjectPath ?: root
                    val result = clients.efRunner().updateDatabase(project, null, efFramework())
                    afterEf("Database update", result.output, result.isSuccess)
                    "Database update finished"
                }
            }

            is DotNetWorkbenchIntent.GenerateMigrationScript -> {
                launchTask("Generating SQL migration script") {
                    val project = currentState.efProjectPath ?: root
                    val result =
                        clients.efRunner().migrationScript(
                            project,
                            idempotent = true,
                            framework = efFramework(),
                        )
                    if (result.isSuccess) {
                        updateState { copy(sqlScript = result.output, efLog = "SQL script generated") }
                        "SQL script generated"
                    } else {
                        afterEf("Migration script failed", result.output, false)
                        "Migration script failed"
                    }
                }
            }

            is DotNetWorkbenchIntent.ScaffoldFromDatabase -> {
                launchTask("Scaffolding DbContext from database") {
                    val project = currentState.efProjectPath ?: root
                    val result =
                        clients
                            .efRunner()
                            .scaffold(project, currentState.scaffoldConnection, currentState.scaffoldProvider)
                    afterEf("Scaffold", result.output, result.isSuccess)
                    "Scaffold finished"
                }
            }

            is DotNetWorkbenchIntent.RunCoverage -> {
                launchTask("Running tests with coverage") { runCoverage() }
            }

            is DotNetWorkbenchIntent.OpenCoverageNextUncovered -> {
                val report = currentState.coverageReport
                val nextFile = report?.files?.firstOrNull { f -> f.lineHits.values.any { it == 0 } }
                if (nextFile != null) {
                    openFileAt(nextFile.path, (firstUncoveredLine(nextFile) - 1).coerceAtLeast(0))
                } else {
                    updateState { copy(message = "No uncovered lines found (run coverage first if empty)") }
                }
            }

            is DotNetWorkbenchIntent.StartWatch -> {
                startWatch(intent.testMode)
            }

            is DotNetWorkbenchIntent.StopWatch -> {
                stopWatch()
            }

            is DotNetWorkbenchIntent.ScanEndpoints -> {
                launchTask("Scanning ASP.NET Core endpoints") { scanEndpoints() }
            }
        }
    }

    private fun openEndpointInHttp(endpoint: DotNetEndpoint) {
        val base = currentState.httpBaseUrl.trimEnd('/')
        val route = if (endpoint.route.startsWith('/')) endpoint.route else "/" + endpoint.route
        val body = if (endpoint.method in BODY_METHODS) "{\n  \n}" else ""
        updateState {
            copy(
                tab = DotNetWorkbenchTab.Http,
                httpMethod = endpoint.method,
                httpUrl = base + route,
                httpBody = body,
                httpHeaders =
                    if (body.isNotEmpty()) {
                        "Content-Type: application/json"
                    } else {
                        httpHeaders
                    },
            )
        }
    }

    private fun launchTask(
        label: String,
        block: suspend () -> String,
    ) {
        if (currentState.busy != null) return
        updateState { copy(busy = label, message = null, error = null) }
        viewModelScope.launch {
            try {
                val note = block()
                updateState { copy(busy = null, message = note) }
            } catch (cancelled: CancellationException) {
                updateState { copy(busy = null) }
                throw cancelled
            } catch (failure: Exception) {
                updateState { copy(busy = null, error = failure.message ?: label) }
            }
        }
    }

    private suspend fun refreshToolsInfo(): String =
        withContext(Dispatchers.IO) {
            val nuGetTools = clients.nuGetTools()
            val sources = nuGetTools.sources(root)
            val globalTools = nuGetTools.listTools(root, global = true)
            val manifest = nuGetTools.findToolManifest(root)
            val projectDir = currentState.entryPath?.let { File(it).parentFile?.absolutePath } ?: root
            val localTools =
                if (manifest != null && File(projectDir).isDirectory) {
                    nuGetTools.listTools(projectDir, global = false)
                } else {
                    emptyList()
                }
            updateState {
                copy(
                    sources = sources,
                    globalTools = globalTools,
                    localTools = localTools,
                    localManifestPath = manifest?.absolutePath,
                )
            }
            "Loaded ${sources.size} sources, ${globalTools.size} global tools, ${localTools.size} local tools"
        }

    private suspend fun scanOutdated(): String {
        val entry = currentState.entryPath ?: return "Open or select a .NET solution first"
        val items = clients.nuGetClient().outdated(entry, null, includeTransitive = true)
        updateState { copy(outdated = items) }
        return "Found ${items.size} outdated package entries"
    }

    private suspend fun scanVulnerable(): String {
        val entry = currentState.entryPath ?: return "Open or select a .NET solution first"
        val items = clients.nuGetClient().vulnerable(entry, null)
        updateState { copy(vulnerable = items) }
        return "Found ${items.size} vulnerable package entries"
    }

    private suspend fun loadTransitive(): String =
        withContext(Dispatchers.IO) {
            val project = currentState.efProjectPath ?: currentState.projects.firstOrNull()
            val projectDir = project?.let { File(it).parentFile } ?: File(root)
            val assets = File(projectDir, "obj/project.assets.json")
            if (!assets.isFile) {
                "project.assets.json not found. Run Restore first."
            } else {
                val graph = parseTransitiveDependencies(assets.readText())
                updateState { copy(transitiveCount = graph.size) }
                "Loaded ${graph.size} package nodes from project.assets.json"
            }
        }

    private suspend fun restoreLocalTools(): String {
        val dir = currentState.efProjectPath?.let { File(it).parentFile?.absolutePath } ?: root
        return clients
            .nuGetTools()
            .restoreTools(dir)
            .lines()
            .filter { it.isNotBlank() }
            .takeLast(3)
            .joinToString(" ")
    }

    private fun efFramework(): String? {
        val path = currentState.efProjectPath ?: return null
        return workspaceProvider().targets.firstOrNull { it.path == path }?.framework
    }

    private suspend fun refreshEf(): String {
        val project = currentState.efProjectPath ?: return "Select a C# project for EF Core commands"
        val runner = clients.efRunner()
        val framework = efFramework()
        val contexts = runner.contexts(project, framework)
        val (migResult, migrations) = runner.migrations(project, framework)
        updateState {
            copy(
                contextsOutput = contexts.output,
                migrations = migrations,
                efLog =
                    if (contexts.isSuccess && migResult.isSuccess) {
                        "Found ${migrations.size} migrations"
                    } else {
                        (migResult.output.ifBlank { contexts.output }).takeLast(2000)
                    },
            )
        }
        return "EF Core: ${migrations.size} migrations"
    }

    private fun afterEf(
        title: String,
        output: String,
        success: Boolean,
    ) {
        if (success) {
            updateState { copy(efLog = "$title completed", message = output.lines().lastOrNull { it.isNotBlank() }) }
        } else {
            updateState { copy(efLog = output, error = "$title failed (see log below)") }
        }
    }

    private suspend fun runCoverage(): String {
        val entry = currentState.entryPath ?: return "No solution or project selected"
        val targetPath = currentState.testProjects.firstOrNull() ?: currentState.projects.firstOrNull()
        val workspace = workspaceProvider()
        val target =
            workspace.targets.firstOrNull { it.path == targetPath }
                ?: workspace.targets.firstOrNull { it.test }
                ?: return "No test project found in the solution"
        val report =
            clients
                .coverageRunner()
                .run(entry, target, currentState.coverageFilter.ifBlank { null })
                .getOrElse { error ->
                    updateState { copy(coverageLog = error.message ?: "Coverage failed") }
                    return "Coverage failed (see log below)"
                }
        updateState { copy(coverageReport = report, coverageLog = "Coverage run completed") }
        val pct = String.format(Locale.ROOT, "%.1f", report.lineRate * 100)
        return "Line coverage: $pct% (${report.coveredLines}/${report.totalLines})"
    }

    private fun firstUncoveredLine(file: DotNetFileCoverage): Int =
        file.lineHits
            .filterValues { it == 0 }
            .keys
            .minOrNull() ?: file.lineHits.keys.minOrNull() ?: 1

    private suspend fun startWatch(testMode: Boolean) {
        stopWatch()
        val entry = currentState.entryPath ?: root
        val project = currentState.projects.firstOrNull() ?: return
        updateState {
            copy(
                watchTestMode = testMode,
                watchLines = listOf("$ dotnet watch ${if (testMode) "test" else "run"} --project $project"),
                watchRunning = true,
            )
        }
        val started =
            clients.startWatch(entry, project, testMode) { line ->
                updateState {
                    val lines = watchLines + line
                    val trimmed = if (lines.size > MAX_WATCH_LINES) lines.takeLast(MAX_WATCH_LINES) else lines
                    copy(watchLines = trimmed)
                }
            }
        started
            .onSuccess { session ->
                watchSession = session
            }.onFailure { failure ->
                updateState { copy(watchRunning = false, error = failure.message ?: "Failed to start dotnet watch") }
            }
    }

    private fun stopWatch() {
        watchSession?.let { clients.closeWatch(it) }
        watchSession = null
        if (currentState.watchRunning || currentState.watchLines.isNotEmpty()) {
            updateState { copy(watchRunning = false, watchLines = watchLines + "[watch stopped]") }
        }
    }

    private suspend fun scanEndpoints(): String =
        withContext(Dispatchers.IO) {
            val rootDir = File(root)
            if (!rootDir.isDirectory) {
                return@withContext "Workspace root is not a directory"
            }
            val endpoints = mutableListOf<DotNetEndpoint>()
            val files =
                rootDir
                    .walkTopDown()
                    .onEnter { dir -> dir.name !in SKIP_DIRS && !dir.name.startsWith('.') }
                    .filter { it.isFile && it.extension.equals("cs", ignoreCase = true) }
                    .take(MAX_SCANNED_FILES)
                    .toList()
            for (file in files) {
                val text = runCatching { file.readText() }.getOrDefault("")
                val looksLikeAspNet =
                    text.contains("MapGet") ||
                        text.contains("MapPost") ||
                        text.contains("MapPut") ||
                        text.contains("MapDelete") ||
                        text.contains("MapPatch") ||
                        text.contains("[Http")
                if (looksLikeAspNet) endpoints += AspNetEndpoints.parse(text, file.absolutePath)
            }
            updateState { copy(endpoints = endpoints) }
            "Found ${endpoints.size} endpoints in ${files.size} C# files"
        }

    private suspend fun loadHttpFile() {
        val path = currentState.httpFilePath
        val content =
            withContext(Dispatchers.IO) {
                val file = File(path)
                if (file.isFile) file.readText() else null
            }
        if (content == null) {
            updateState { copy(error = "HTTP file not found: $path") }
            return
        }
        val spec = parseDotNetHttpFile(content)
        if (spec == null) {
            updateState { copy(error = "No valid HTTP request found in $path") }
            return
        }
        updateState {
            copy(
                httpMethod = spec.method,
                httpUrl = spec.url,
                httpHeaders = formatHttpHeaders(spec.headers),
                httpBody = spec.body,
                error = null,
                message = "Loaded request from ${File(path).name}",
            )
        }
    }

    private suspend fun runHttpSend() {
        if (currentState.busy == "Sending HTTP request") return
        val spec =
            DotNetHttpSpec(
                method = currentState.httpMethod,
                url = currentState.httpUrl,
                headers = parseHttpHeaderLines(currentState.httpHeaders),
                body = currentState.httpBody,
                bearerToken = currentState.httpToken,
            )
        updateState { copy(busy = "Sending HTTP request", error = null) }
        val result = httpEngine.send(spec)
        updateState {
            result.fold(
                onSuccess = { response ->
                    copy(
                        busy = null,
                        httpStatus = response.status,
                        httpResponseHeaders = response.headersText,
                        httpResponseBody = response.body,
                    )
                },
                onFailure = { failure ->
                    copy(busy = null, error = failure.message ?: "HTTP request failed")
                },
            )
        }
    }

    private companion object {
        val BODY_METHODS = setOf("POST", "PUT", "PATCH")
        val SKIP_DIRS = setOf("bin", "obj", ".git", "node_modules", ".idea", ".vs", "build")
        const val MAX_SCANNED_FILES = 1500
        const val MAX_WATCH_LINES = 1200
    }
}
