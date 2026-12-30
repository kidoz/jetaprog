package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.build.DotNetInspection
import su.kidoz.jetaprog.app.build.DotNetTools
import su.kidoz.jetaprog.app.build.validPaths
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.dotnet.DotNetToolBootstrap
import su.kidoz.jetaprog.build.dotnet.DotNetToolInstallResult
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.settings.model.DotNetToolSettings
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
internal fun DotNetSettingsPanel(
    saved: DotNetToolSettings,
    settings: DotNetToolSettings,
    onIntent: (SettingsIntent) -> Unit,
    inspect: suspend (DotNetToolSettings) -> DotNetInspection = { DotNetTools().inspect(it, JvmProcessExecutor()) },
    installRoslyn: suspend (DotNetToolSettings) -> Result<DotNetToolInstallResult> = { current ->
        val resolved = DotNetTools().resolve(current)
        DotNetToolBootstrap(JvmProcessExecutor()).installRoslyn(resolved.cli, resolved.environment)
    },
    installDebugger: suspend (DotNetToolSettings) -> Result<DotNetToolInstallResult> = {
        DotNetToolBootstrap(JvmProcessExecutor()).downloadNetCoreDbg()
    },
) {
    var request by remember(saved) { mutableStateOf(saved to 0) }
    var result by remember(request) { mutableStateOf<DotNetInspection?>(null) }
    val scope = rememberCoroutineScope()
    var installing by remember { mutableStateOf<String?>(null) }
    var installFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    // Never execute a path as the user types it. Only probe saved paths or an explicit check.
    LaunchedEffect(request) { result = inspect(request.first) }
    val current = result.takeIf { request.first == settings }
    val colors = LocalIntelliJColors.current

    fun update(next: DotNetToolSettings) = onIntent(SettingsIntent.SetDotNetTools(next))
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(".NET toolchain", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text(
                    "Leave paths blank for automatic detection. Use Check tools to run dotnet --list-sdks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            IntelliJButton(
                text = if (result == null && settings == request.first) "Checking…" else "Check tools",
                onClick = { request = settings to request.second + 1 },
                enabled = settings.validPaths() && (result != null || settings != request.first),
            )
        }
        ToolField(
            label = ".NET CLI",
            path = settings.cli,
            detected = current?.tools?.cli,
            help = "Build, run and test projects. The CLI respects global.json when selecting an SDK.",
            link = "Download SDK",
            url = "https://dotnet.microsoft.com/en-us/download/dotnet",
            warning = current?.problem,
            optional = false,
        ) { update(settings.copy(cli = it)) }
        if (current != null && current.sdks.isNotEmpty()) {
            Text(
                "Installed SDKs  ·  ${current.sdks.joinToString("  ·  ")}",
                color = colors.textPrimary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        ToolField(
            label = "Roslyn language server",
            path = settings.roslyn,
            detected = current?.tools?.roslyn,
            help = "Provides C#, Razor and VB completion, navigation and diagnostics. Requires .NET 10+ runtime.",
            link = "NuGet package",
            url = "https://www.nuget.org/packages/roslyn-language-server",
            warning =
                if (current?.hasRoslyn == false) {
                    "Roslyn not found. Click Install Roslyn to download it into JetaProg's managed tools folder."
                } else {
                    null
                },
        ) { update(settings.copy(roslyn = it)) }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJButton(
                text = if (installing == "roslyn") "Installing Roslyn…" else "Install Roslyn",
                enabled = installing == null,
                onClick = {
                    installing = "roslyn"
                    installFeedback = null
                    scope.launch {
                        installRoslyn(settings)
                            .onSuccess { installed ->
                                installFeedback = true to installed.message
                                val next = settings.copy(roslyn = installed.executablePath)
                                update(next)
                                request = next to (request.second + 1)
                            }.onFailure { failure ->
                                installFeedback = false to (failure.message ?: "Roslyn installation failed")
                            }
                        installing = null
                    }
                },
            )
            Text(
                "Verifies Roslyn ${DotNetToolBootstrap.ROSLYN_VERSION} from NuGet.org and installs locally.",
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        ToolField(
            label = ".NET debugger",
            path = settings.debugger,
            detected = current?.tools?.debugger,
            help = "Used for debugging unless a run configuration specifies another adapter.",
            link = "Get netcoredbg",
            url = "https://github.com/Samsung/netcoredbg/releases",
            warning =
                if (current?.hasDebugger == false) {
                    "Extract netcoredbg and choose its executable, or click Download netcoredbg."
                } else {
                    null
                },
        ) { update(settings.copy(debugger = it)) }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJButton(
                text = if (installing == "debugger") "Downloading netcoredbg…" else "Download netcoredbg",
                enabled = installing == null,
                onClick = {
                    installing = "debugger"
                    installFeedback = null
                    scope.launch {
                        installDebugger(settings)
                            .onSuccess { installed ->
                                installFeedback = true to installed.message
                                val next = settings.copy(debugger = installed.executablePath)
                                update(next)
                                request = next to (request.second + 1)
                            }.onFailure { failure ->
                                installFeedback = false to (failure.message ?: "netcoredbg download failed")
                            }
                        installing = null
                    }
                },
            )
        }
        installFeedback?.let { (ok, message) ->
            Text(
                message,
                color = if (ok) colors.success else colors.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
            Text("Roslyn log level", color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge)
            IntelliJTextField(
                value = settings.roslynLogLevel,
                onValueChange = { update(settings.copy(roslynLogLevel = it)) },
                placeholder = "Warning",
                inputModifier = Modifier.semantics { contentDescription = "Roslyn log level" },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = settings.inlayHintsEnabled,
                onCheckedChange = { update(settings.copy(inlayHintsEnabled = it)) },
                colors =
                    CheckboxDefaults.colors(
                        checkedColor = colors.accent,
                    ),
            )
            Text("Show inline type and parameter hints in C#, Razor and VB", color = colors.textPrimary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = settings.formatOnSave,
                onCheckedChange = { update(settings.copy(formatOnSave = it)) },
                colors =
                    CheckboxDefaults.colors(
                        checkedColor = colors.accent,
                    ),
            )
            Text("Format C# on save (CSharpier, fallback to Roslyn)", color = colors.textPrimary)
        }
        ToolField(
            label = "DotProlog language server",
            path = settings.dotPrologServer,
            detected = current?.tools?.dotPrologServer,
            help = "Choose dotprolog-lsp or dotprolog-lsp.dll for live analysis, the REPL and source debugging.",
            link = "Setup guide",
            url = "https://github.com/kidoz/dotprolog/blob/main/docs/how-to/install-language-server.md",
            warning =
                if (current != null &&
                    current.tools.dotPrologServer == null
                ) {
                    "DotProlog server not found."
                } else {
                    null
                },
        ) { update(settings.copy(dotPrologServer = it)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = settings.dotPrologStrictIso,
                onCheckedChange = { update(settings.copy(dotPrologStrictIso = it)) },
                colors = CheckboxDefaults.colors(checkedColor = colors.accent),
            )
            Text("Use strict ISO mode for loose Prolog files", color = colors.textPrimary)
        }
        ToolField(
            label = "CSharpier formatter",
            path = settings.csharpier,
            detected = current?.tools?.csharpier?.takeIf { File(it).isAbsolute },
            help = "Formats C# documents via CSharpier CLI. Falls back to Roslyn formatting when unavailable.",
            link = "CSharpier",
            url = "https://csharpier.com/",
            warning = null,
        ) { update(settings.copy(csharpier = it)) }
        ToolField(
            label = "ILSpy decompiler (ilspycmd)",
            path = settings.ilspy,
            detected = current?.tools?.ilspy?.takeIf { File(it).isAbsolute },
            help = "Decompiles BCL and NuGet types to read-only C# when source is unavailable.",
            link = "ilspycmd",
            url = "https://www.nuget.org/packages/ilspycmd",
            warning = null,
        ) { update(settings.copy(ilspy = it)) }
    }
}

@Composable
private fun ToolField(
    label: String,
    path: String,
    detected: String?,
    help: String,
    link: String,
    url: String,
    warning: String?,
    optional: Boolean = true,
    onChange: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val uriHandler = LocalUriHandler.current
    var linkFailed by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge)
            Text(
                link,
                modifier =
                    Modifier.clickable(role = Role.Button) {
                        linkFailed = runCatching { uriHandler.openUri(url) }.isFailure
                    },
                color = colors.accent,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(if (linkFailed) url else help, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                value = path,
                onValueChange = onChange,
                placeholder = detected?.takeIf { File(it).isAbsolute } ?: "Automatic",
                inputModifier = Modifier.semantics { contentDescription = label },
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Browse…", onClick = { chooseFile(label, path)?.let(onChange) })
        }
        val error = if (path.isNotBlank() && !File(path.trim()).isAbsolute) "Enter an absolute path." else warning
        if (error != null) {
            Text(
                error,
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (optional &&
                        path.isBlank()
                    ) {
                        colors.warning
                    } else {
                        colors.error
                    },
            )
        } else if (detected != null && optional) {
            Text("Executable found", style = MaterialTheme.typography.bodySmall, color = colors.success)
        }
    }
}

internal fun chooseFile(
    label: String,
    path: String,
): String? {
    val dialog = FileDialog(null as Frame?, "Select $label", FileDialog.LOAD)
    return try {
        if (path.isNotBlank()) dialog.directory = File(path).parent
        dialog.isVisible = true
        dialog.files.firstOrNull()?.absolutePath
    } finally {
        dialog.dispose()
    }
}
