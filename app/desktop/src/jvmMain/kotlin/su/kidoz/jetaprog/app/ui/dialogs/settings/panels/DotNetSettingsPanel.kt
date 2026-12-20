package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.build.DotNetInspection
import su.kidoz.jetaprog.app.build.DotNetTools
import su.kidoz.jetaprog.app.build.validPaths
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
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
) {
    var request by remember(saved) { mutableStateOf(saved to 0) }
    var result by remember(request) { mutableStateOf<DotNetInspection?>(null) }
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
            help = "Provides C# completion, navigation and diagnostics.",
            link = "Install Roslyn",
            url = "https://www.nuget.org/packages/roslyn-language-server",
            warning =
                if (current?.hasRoslyn == false) {
                    "Install roslyn-language-server or choose its executable."
                } else {
                    null
                },
        ) { update(settings.copy(roslyn = it)) }
        ToolField(
            label = ".NET debugger",
            path = settings.debugger,
            detected = current?.tools?.debugger,
            help = "Used for debugging unless a run configuration specifies another adapter.",
            link = "Get netcoredbg",
            url = "https://github.com/Samsung/netcoredbg/releases",
            warning =
                if (current?.hasDebugger == false) {
                    "Extract netcoredbg and choose its executable."
                } else {
                    null
                },
        ) { update(settings.copy(debugger = it)) }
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
