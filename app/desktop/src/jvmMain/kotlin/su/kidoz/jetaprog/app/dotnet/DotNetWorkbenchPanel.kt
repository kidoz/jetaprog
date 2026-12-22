package su.kidoz.jetaprog.app.dotnet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.io.File
import java.util.Locale

@Composable
internal fun DotNetWorkbenchPanel(
    workbench: DotNetWorkbenchModel,
    modifier: Modifier = Modifier,
) {
    val state by workbench.state.collectAsState()
    DotNetWorkbenchContent(
        state = state,
        onIntent = workbench::dispatch,
        onOpenFile = { path, line -> workbench.dispatch(DotNetWorkbenchIntent.OpenFile(path, line)) },
        modifier = modifier,
    )
}

@Composable
internal fun DotNetWorkbenchContent(
    state: DotNetWorkbenchState,
    onIntent: (DotNetWorkbenchIntent) -> Unit,
    onOpenFile: (String, Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    Column(modifier.fillMaxSize().background(colors.toolWindowBackground)) {
        ToolWindowHeader(".NET Workbench") {}
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            for (tab in DotNetWorkbenchTab.entries) {
                IntelliJButton(
                    text = tab.title,
                    onClick = { onIntent(DotNetWorkbenchIntent.SelectTab(tab)) },
                    style =
                        if (state.tab ==
                            tab
                        ) {
                            su.kidoz.jetaprog.app.ui.components.ButtonStyle.PRIMARY
                        } else {
                            su.kidoz.jetaprog.app.ui.components.ButtonStyle.SECONDARY
                        },
                )
            }
        }
        val feedback = state.error ?: state.message
        if (state.busy != null || feedback != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.busy ?: feedback.orEmpty(),
                    color =
                        if (state.error !=
                            null
                        ) {
                            colors.error
                        } else if (state.busy != null) {
                            colors.textSecondary
                        } else {
                            colors.success
                        },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            when (state.tab) {
                DotNetWorkbenchTab.Packages -> PackagesSection(state, onIntent)
                DotNetWorkbenchTab.EfCore -> EfSection(state, onIntent)
                DotNetWorkbenchTab.Coverage -> CoverageSection(state, onIntent, onOpenFile)
                DotNetWorkbenchTab.Watch -> WatchSection(state, onIntent)
                DotNetWorkbenchTab.Endpoints -> EndpointsSection(state, onIntent)
                DotNetWorkbenchTab.Http -> HttpSection(state, onIntent)
            }
        }
    }
}

@Composable
private fun PackagesSection(
    state: DotNetWorkbenchState,
    onIntent: (DotNetWorkbenchIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    SectionTitle("NuGet Audit, Sources and CLI Tools")
    ButtonRow {
        IntelliJButton(
            "Refresh tools & sources",
            { onIntent(DotNetWorkbenchIntent.RefreshToolsInfo) },
            enabled =
                state.busy == null,
        )
        IntelliJButton("Scan outdated", { onIntent(DotNetWorkbenchIntent.ScanOutdated) }, enabled = state.busy == null)
        IntelliJButton(
            "Scan vulnerable",
            { onIntent(DotNetWorkbenchIntent.ScanVulnerable) },
            enabled =
                state.busy == null,
        )
        IntelliJButton(
            "Restore local tools",
            { onIntent(DotNetWorkbenchIntent.RestoreLocalTools) },
            enabled =
                state.busy == null,
        )
        IntelliJButton(
            "Transitive graph",
            { onIntent(DotNetWorkbenchIntent.LoadTransitive) },
            enabled =
                state.busy == null,
        )
    }
    if (state.transitiveCount >
        0
    ) {
        BodyText("Loaded ${state.transitiveCount} transitive package nodes from project.assets.json")
    }
    if (state.localManifestPath != null) BodyText("Local tool manifest: ${state.localManifestPath}")

    SectionSubtitle("Outdated packages (${state.outdated.size})")
    for (pkg in state.outdated.take(40)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            BodyText(
                "${pkg.id}  ${pkg.resolvedVersion ?: pkg.requestedVersion ?: "?"} → ${pkg.latestVersion ?: "?"}${if (pkg.transitive) " (transitive)" else ""}",
                modifier = Modifier.weight(1f),
            )
            val latest = pkg.latestVersion
            if (latest != null && !pkg.transitive) {
                IntelliJButton(
                    "Upgrade",
                    { onIntent(DotNetWorkbenchIntent.UpgradePackage(pkg.id, latest)) },
                    enabled =
                        state.busy == null,
                )
            }
        }
    }

    SectionSubtitle("Vulnerable packages (${state.vulnerable.size})")
    for (pkg in state.vulnerable.take(40)) {
        val worst = pkg.vulnerabilities.maxByOrNull { severityRank(it.severity) }?.severity ?: "Unknown"
        Text(
            "${pkg.id} ${pkg.resolvedVersion ?: ""} — $worst (${pkg.vulnerabilities.size} advisories)",
            color = colors.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }

    SectionSubtitle("NuGet sources (${state.sources.size})")
    for (source in state.sources) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                BodyText(source.name, fontWeight = FontWeight.Medium)
                SecondaryText(source.value)
            }
            IntelliJButton(
                if (source.enabled) "Disable" else "Enable",
                { onIntent(DotNetWorkbenchIntent.ToggleSource(source)) },
            )
            Spacer(Modifier.width(Spacing.sm.dp))
            IntelliJButton("Remove", { onIntent(DotNetWorkbenchIntent.RemoveSource(source)) })
        }
    }
    IntelliJTextField(
        value = state.sourceName,
        onValueChange = { onIntent(DotNetWorkbenchIntent.SourceNameChange(it)) },
        label = "Source name",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJTextField(
        value = state.sourceValue,
        onValueChange = { onIntent(DotNetWorkbenchIntent.SourceValueChange(it)) },
        label = "Source URL",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJButton(
        "Add / update source",
        { onIntent(DotNetWorkbenchIntent.UpsertSource) },
        enabled = state.busy == null,
    )

    SectionSubtitle("Global dotnet tools (${state.globalTools.size})")
    IntelliJTextField(
        value = state.toolPackageId,
        onValueChange = { onIntent(DotNetWorkbenchIntent.ToolPackageIdChange(it)) },
        label = "Tool package ID",
        placeholder = "ilspycmd",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJTextField(
        value = state.toolVersion,
        onValueChange = { onIntent(DotNetWorkbenchIntent.ToolVersionChange(it)) },
        label = "Tool version (optional)",
        modifier = Modifier.fillMaxWidth(),
    )
    ButtonRow {
        IntelliJButton(
            "Install global tool",
            { onIntent(DotNetWorkbenchIntent.InstallGlobalTool(false)) },
            enabled =
                state.busy == null,
        )
        IntelliJButton(
            "Update global tool",
            { onIntent(DotNetWorkbenchIntent.InstallGlobalTool(true)) },
            enabled =
                state.busy == null,
        )
    }
    for (tool in state.globalTools) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            BodyText(
                "${tool.packageId}  ${tool.version}  (${tool.commands.joinToString(", ")})",
                modifier = Modifier.weight(1f),
            )
            IntelliJButton(
                "Uninstall",
                { onIntent(DotNetWorkbenchIntent.UninstallTool(tool.packageId, global = true)) },
                enabled =
                    state.busy == null,
            )
        }
    }
    if (state.localTools.isNotEmpty()) {
        SectionSubtitle("Local manifest tools (${state.localTools.size})")
        for (tool in state.localTools) {
            BodyText("${tool.packageId}  ${tool.version}  (${tool.commands.joinToString(", ")})")
        }
    }
}

@Composable
private fun EfSection(
    state: DotNetWorkbenchState,
    onIntent: (DotNetWorkbenchIntent) -> Unit,
) {
    SectionTitle("Entity Framework Core")
    ProjectPicker(state, state.efProjectPath, onIntent)
    ButtonRow {
        IntelliJButton("Refresh EF info", { onIntent(DotNetWorkbenchIntent.RefreshEf) }, enabled = state.busy == null)
        IntelliJButton(
            "Update database",
            { onIntent(DotNetWorkbenchIntent.UpdateDatabase) },
            enabled =
                state.busy == null,
        )
        IntelliJButton(
            "Remove migration",
            { onIntent(DotNetWorkbenchIntent.RemoveMigration) },
            enabled =
                state.busy == null,
        )
        IntelliJButton(
            "Migration script SQL",
            { onIntent(DotNetWorkbenchIntent.GenerateMigrationScript) },
            enabled =
                state.busy == null,
        )
    }
    BodyText("DbContexts / status:")
    MonoBlock(state.contextsOutput.ifBlank { "—" })
    IntelliJTextField(
        value = state.migrationName,
        onValueChange = { onIntent(DotNetWorkbenchIntent.MigrationNameChange(it)) },
        label = "New migration name",
        placeholder = "InitialCreate",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJButton("Add migration", { onIntent(DotNetWorkbenchIntent.AddMigration) }, enabled = state.busy == null)
    SectionSubtitle("Migrations (${state.migrations.size})")
    for (migration in state.migrations.take(50)) {
        BodyText(migration.name + if (migration.applied) "  (applied)" else "  (pending)")
    }
    if (state.sqlScript.isNotBlank()) {
        SectionSubtitle("SQL Migration Script")
        MonoBlock(state.sqlScript.take(12_000))
    }
    SectionSubtitle("Reverse-engineer database (dotnet ef dbcontext scaffold)")
    IntelliJTextField(
        value = state.scaffoldConnection,
        onValueChange = { onIntent(DotNetWorkbenchIntent.ScaffoldConnectionChange(it)) },
        label = "Connection string",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJTextField(
        value = state.scaffoldProvider,
        onValueChange = { onIntent(DotNetWorkbenchIntent.ScaffoldProviderChange(it)) },
        label = "Provider package",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJButton(
        "Scaffold DbContext into Models/",
        { onIntent(DotNetWorkbenchIntent.ScaffoldFromDatabase) },
        enabled =
            state.busy == null,
    )
    if (state.efLog.isNotBlank()) {
        SectionSubtitle("EF Log")
        MonoBlock(state.efLog.takeLast(8_000))
    }
}

@Composable
private fun CoverageSection(
    state: DotNetWorkbenchState,
    onIntent: (DotNetWorkbenchIntent) -> Unit,
    onOpenFile: (String, Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    SectionTitle("Test Coverage (Coverlet / Cobertura)")
    IntelliJTextField(
        value = state.coverageFilter,
        onValueChange = { onIntent(DotNetWorkbenchIntent.CoverageFilterChange(it)) },
        label = "Test filter (optional)",
        placeholder = "FullyQualifiedName~Calculator",
        modifier = Modifier.fillMaxWidth(),
    )
    ButtonRow {
        IntelliJButton("Run coverage", { onIntent(DotNetWorkbenchIntent.RunCoverage) }, enabled = state.busy == null)
        IntelliJButton("Next uncovered", { onIntent(DotNetWorkbenchIntent.OpenCoverageNextUncovered) })
    }
    val report = state.coverageReport
    if (report != null) {
        val pct = String.format(Locale.ROOT, "%.1f", report.lineRate * 100)
        Text(
            "Line coverage: $pct%  (${report.coveredLines} / ${report.totalLines} lines)",
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        for (file in report.files) {
            val fpct = String.format(Locale.ROOT, "%.1f", file.lineRate * 100)
            val uncovered =
                file.lineHits
                    .filterValues { it == 0 }
                    .keys
                    .sorted()
            val firstUncovered = uncovered.firstOrNull() ?: 1
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenFile(file.path, (firstUncovered - 1).coerceAtLeast(0)) }
                        .padding(vertical = Spacing.xs.dp),
            ) {
                BodyText(
                    "$fpct%  ${file.coveredLines}/${file.totalLines}  —  ${file.path}",
                    fontWeight = FontWeight.Medium,
                )
                if (uncovered.isNotEmpty()) SecondaryText("Uncovered lines: ${summarizeNumbers(uncovered.take(20))}")
            }
        }
    }
    if (state.coverageLog.isNotBlank()) {
        SectionSubtitle("Coverage log")
        MonoBlock(state.coverageLog)
    }
}

@Composable
private fun WatchSection(
    state: DotNetWorkbenchState,
    onIntent: (DotNetWorkbenchIntent) -> Unit,
) {
    SectionTitle("dotnet watch (run / test with live reload)")
    BodyText("Watch target: ${state.projects.firstOrNull() ?: "No C# project found"}")
    ButtonRow {
        IntelliJButton(
            "Start watch run",
            { onIntent(DotNetWorkbenchIntent.StartWatch(false)) },
            enabled =
                !state.watchRunning && state.projects.isNotEmpty(),
        )
        IntelliJButton(
            "Start watch test",
            { onIntent(DotNetWorkbenchIntent.StartWatch(true)) },
            enabled =
                !state.watchRunning && state.testProjects.isNotEmpty(),
        )
        IntelliJButton("Stop watch", { onIntent(DotNetWorkbenchIntent.StopWatch) }, enabled = state.watchRunning)
    }
    val watchLabel =
        if (state.watchRunning) {
            "Watch is running (${if (state.watchTestMode) "test" else "run"} mode)"
        } else {
            "Watch is stopped"
        }
    BodyText(watchLabel)
    MonoBlock(state.watchLines.joinToString("\n").ifBlank { "No output yet" })
}

@Composable
private fun EndpointsSection(
    state: DotNetWorkbenchState,
    onIntent: (DotNetWorkbenchIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    SectionTitle("ASP.NET Core Endpoints (${state.endpoints.size})")
    IntelliJTextField(
        value = state.httpBaseUrl,
        onValueChange = { onIntent(DotNetWorkbenchIntent.BaseUrlChange(it)) },
        label = "Base URL (from launchSettings or port)",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJButton("Scan endpoints", { onIntent(DotNetWorkbenchIntent.ScanEndpoints) }, enabled = state.busy == null)
    for (endpoint in state.endpoints.take(150)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${endpoint.method}  ${endpoint.route}",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                SecondaryText("${endpoint.source} — ${File(endpoint.filePath).name}:${endpoint.line}")
            }
            IntelliJButton("Source", { onIntent(DotNetWorkbenchIntent.OpenFile(endpoint.filePath, endpoint.line - 1)) })
            Spacer(Modifier.width(Spacing.xs.dp))
            IntelliJButton("Open in HTTP", { onIntent(DotNetWorkbenchIntent.OpenInHttp(endpoint)) })
            Spacer(Modifier.width(Spacing.xs.dp))
            IntelliJButton(
                "Send",
                { onIntent(DotNetWorkbenchIntent.SendEndpoint(endpoint)) },
                enabled =
                    state.busy == null,
            )
        }
        HorizontalDivider(color = colors.divider)
    }
}

@Composable
private fun HttpSection(
    state: DotNetWorkbenchState,
    onIntent: (DotNetWorkbenchIntent) -> Unit,
) {
    SectionTitle("HTTP Client (.http, auth, bodies)")
    IntelliJTextField(
        value = state.httpFilePath,
        onValueChange = { onIntent(DotNetWorkbenchIntent.HttpFilePathChange(it)) },
        label = ".http file path",
        modifier = Modifier.fillMaxWidth(),
    )
    ButtonRow {
        IntelliJButton("Load .http request", { onIntent(DotNetWorkbenchIntent.LoadHttpFile) })
        IntelliJButton("Send HTTP request", { onIntent(DotNetWorkbenchIntent.SendHttp) }, enabled = state.busy == null)
    }
    IntelliJTextField(
        value = state.httpMethod,
        onValueChange = { onIntent(DotNetWorkbenchIntent.HttpMethodChange(it)) },
        label = "HTTP method",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJTextField(
        value = state.httpUrl,
        onValueChange = { onIntent(DotNetWorkbenchIntent.HttpUrlChange(it)) },
        label = "Request URL",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJTextField(
        value = state.httpToken,
        onValueChange = { onIntent(DotNetWorkbenchIntent.HttpTokenChange(it)) },
        label = "Bearer token (optional)",
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJTextField(
        value = state.httpHeaders,
        onValueChange = { onIntent(DotNetWorkbenchIntent.HttpHeadersChange(it)) },
        label = "Headers (Name: Value per line)",
        singleLine = false,
        modifier = Modifier.fillMaxWidth(),
    )
    IntelliJTextField(
        value = state.httpBody,
        onValueChange = { onIntent(DotNetWorkbenchIntent.HttpBodyChange(it)) },
        label = "Request body",
        singleLine = false,
        modifier = Modifier.fillMaxWidth(),
    )
    if (state.httpStatus != null) {
        SectionSubtitle("Response ${state.httpStatus}")
        MonoBlock(state.httpResponseBody.ifBlank { "(empty body)" })
        if (state.httpResponseHeaders.isNotBlank()) MonoBlock(state.httpResponseHeaders)
    }
}

@Composable
private fun ProjectPicker(
    state: DotNetWorkbenchState,
    selected: String?,
    onIntent: (DotNetWorkbenchIntent) -> Unit,
) {
    SectionSubtitle("Projects")
    ButtonRow {
        for (project in state.projects.take(8)) {
            IntelliJButton(
                text = File(project).nameWithoutExtension,
                onClick = { onIntent(DotNetWorkbenchIntent.SelectEfProject(project)) },
                style =
                    if (project ==
                        selected
                    ) {
                        su.kidoz.jetaprog.app.ui.components.ButtonStyle.PRIMARY
                    } else {
                        su.kidoz.jetaprog.app.ui.components.ButtonStyle.SECONDARY
                    },
            )
        }
    }
}

@Composable
private fun ButtonRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = LocalIntelliJColors.current.textPrimary,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun SectionSubtitle(text: String) {
    Text(
        text,
        color = LocalIntelliJColors.current.textPrimary,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = Spacing.xs.dp),
    )
}

@Composable
private fun BodyText(
    text: String,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
) {
    Text(
        text,
        color = LocalIntelliJColors.current.textPrimary,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = fontWeight,
        modifier = modifier,
    )
}

@Composable
private fun SecondaryText(text: String) {
    Text(
        text,
        color = LocalIntelliJColors.current.textSecondary,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun MonoBlock(text: String) {
    Text(
        text,
        color = LocalIntelliJColors.current.textPrimary,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
    )
}

private fun severityRank(severity: String): Int =
    when (severity.lowercase()) {
        "critical" -> 4
        "high" -> 3
        "moderate", "medium" -> 2
        "low" -> 1
        else -> 0
    }

private fun summarizeNumbers(numbers: List<Int>): String = numbers.joinToString(", ")
