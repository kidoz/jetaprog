package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun PythonRunToolsPanel(
    model: PythonRunToolsModel,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    PythonRunToolsContent(state, model::dispatch, modifier)
}

@Composable
internal fun PythonRunToolsContent(
    state: PythonRunToolsState,
    dispatch: (PythonRunToolsIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        Text(
            "Import VS Code launch configurations",
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJButton(
                "Import .vscode/launch.json",
                { dispatch(PythonRunToolsIntent.ImportLaunchJson) },
                enabled = state.launchJsonAvailable && !state.busy,
                style = ButtonStyle.PRIMARY,
            )
            IntelliJButton("Refresh status", { dispatch(PythonRunToolsIntent.Refresh) })
            Text(
                if (state.launchJsonAvailable) ".vscode/launch.json found" else ".vscode/launch.json not found",
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        HorizontalDivider(color = colors.border)
        Text("Django manage.py commands", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
        IntelliJTextField(
            value = state.djangoManagePath,
            onValueChange = { dispatch(PythonRunToolsIntent.DjangoManageChange(it)) },
            label = "manage.py path",
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJTextField(
                value = state.djangoSettingsModule,
                onValueChange = { dispatch(PythonRunToolsIntent.DjangoSettingsChange(it)) },
                label = "DJANGO_SETTINGS_MODULE",
                modifier = Modifier.weight(1f),
            )
            IntelliJTextField(
                value = state.djangoCommand,
                onValueChange = { dispatch(PythonRunToolsIntent.DjangoCommandChange(it)) },
                label = "Command",
                modifier = Modifier.weight(1f),
            )
            IntelliJTextField(
                value = state.djangoCommandArgs,
                onValueChange = { dispatch(PythonRunToolsIntent.DjangoArgsChange(it)) },
                label = "Arguments",
                modifier = Modifier.weight(1f),
            )
        }
        IntelliJCheckbox(
            checked = state.djangoNoReload,
            onCheckedChange = { dispatch(PythonRunToolsIntent.DjangoNoReloadChange(it)) },
            label = "Pass --noreload to runserver (recommended for debugger)",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton(
                "Run command",
                { dispatch(PythonRunToolsIntent.RunDjango(debug = false)) },
                style = ButtonStyle.PRIMARY,
            )
            IntelliJButton("Debug command", { dispatch(PythonRunToolsIntent.RunDjango(debug = true)) })
            IntelliJButton("runserver", { dispatch(PythonRunToolsIntent.RunDjango(commandOverride = "runserver")) })
            IntelliJButton("migrate", { dispatch(PythonRunToolsIntent.RunDjango(commandOverride = "migrate")) })
            IntelliJButton(
                "makemigrations",
                { dispatch(PythonRunToolsIntent.RunDjango(commandOverride = "makemigrations")) },
            )
            IntelliJButton("check", { dispatch(PythonRunToolsIntent.RunDjango(commandOverride = "check")) })
        }

        HorizontalDivider(color = colors.border)
        Text("Celery worker & beat", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                value = state.celeryAppTarget,
                onValueChange = { dispatch(PythonRunToolsIntent.CeleryAppChange(it)) },
                placeholder = "myapp.tasks:app",
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Run worker", {
                dispatch(PythonRunToolsIntent.RunCelery("worker"))
            }, enabled = state.celeryAppTarget.isNotBlank())
            IntelliJButton("Run beat", {
                dispatch(PythonRunToolsIntent.RunCelery("beat"))
            }, enabled = state.celeryAppTarget.isNotBlank())
        }

        HorizontalDivider(color = colors.border)
        Text("Flask development server", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                value = state.flaskAppModule,
                onValueChange = { dispatch(PythonRunToolsIntent.FlaskAppChange(it)) },
                placeholder = "FLASK_APP (e.g. app:app)",
                modifier = Modifier.weight(1f),
            )
            IntelliJTextField(
                value = state.flaskHost,
                onValueChange = { dispatch(PythonRunToolsIntent.FlaskHostChange(it)) },
                modifier = Modifier.width(Spacing.xxl.dp * 6),
            )
            IntelliJTextField(
                value = state.flaskPortText,
                onValueChange = { dispatch(PythonRunToolsIntent.FlaskPortChange(it)) },
                modifier = Modifier.width(Spacing.xxl.dp * 4),
            )
            IntelliJButton("Run Flask", { dispatch(PythonRunToolsIntent.RunFlask(false)) }, style = ButtonStyle.PRIMARY)
            IntelliJButton("Debug Flask", { dispatch(PythonRunToolsIntent.RunFlask(true)) })
        }

        HorizontalDivider(color = colors.border)
        Text(
            "Attach to running Python (debugpy)",
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            "Start your program with debugpy.listen((\"HOST\", PORT)) and debugpy.wait_for_client() before attaching.",
            color = colors.textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                value = state.host,
                onValueChange = { dispatch(PythonRunToolsIntent.HostChange(it)) },
                label = "Host",
                modifier = Modifier.width(Spacing.xxl.dp * 7),
            )
            IntelliJTextField(
                value = state.portText,
                onValueChange = { dispatch(PythonRunToolsIntent.PortChange(it)) },
                label = "Port",
                modifier = Modifier.width(Spacing.xxl.dp * 5),
            )
            IntelliJButton(
                "Attach",
                { dispatch(PythonRunToolsIntent.AttachRemote) },
                style = ButtonStyle.PRIMARY,
                modifier = Modifier.padding(top = Spacing.md.dp),
            )
        }
        state.message?.let {
            Text(it, color = colors.accent, style = MaterialTheme.typography.bodySmall)
        }
    }
}
