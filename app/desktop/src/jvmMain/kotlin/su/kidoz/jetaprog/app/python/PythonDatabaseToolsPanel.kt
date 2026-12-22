package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.io.File

@Composable
internal fun PythonDatabaseToolsPanel(
    model: PythonDatabaseToolsModel,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    PythonDatabaseToolsContent(state, model::dispatch, modifier)
}

@Composable
internal fun PythonDatabaseToolsContent(
    state: PythonDbToolsState,
    dispatch: (PythonDbToolsIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            "SQLAlchemy DATABASE_URL → Database tool",
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        IntelliJTextField(
            value = state.databaseUrl,
            onValueChange = { dispatch(PythonDbToolsIntent.UrlChange(it)) },
            placeholder = "postgresql+psycopg://user:pass@localhost:5432/appdb",
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJButton("Load from .env", { dispatch(PythonDbToolsIntent.LoadFromDotEnv) })
            IntelliJButton(
                "Open in Database tool",
                { dispatch(PythonDbToolsIntent.OpenDatabaseTool) },
                style = ButtonStyle.PRIMARY,
            )
        }

        HorizontalDivider(color = colors.border)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Alembic migrations", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            Text(
                "${state.totalRevisions} revisions · ${state.headIds.size} head(s)",
                color = if (state.multipleHeads) colors.error else colors.success,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        IntelliJTextField(
            value = state.alembicWorkingDir,
            onValueChange = { dispatch(PythonDbToolsIntent.AlembicDirChange(it)) },
            label = "Alembic directory (with alembic.ini)",
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.multipleHeads) {
            Text(
                "Multiple Alembic heads detected — merge with `alembic merge heads -m ...`.",
                color = colors.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
            IntelliJButton("Refresh", { dispatch(PythonDbToolsIntent.RefreshAlembic) })
            IntelliJButton("alembic heads", {
                dispatch(PythonDbToolsIntent.CaptureAlembic("heads", listOf("heads", "-v")))
            }, enabled = !state.busy)
            IntelliJButton("alembic current", {
                dispatch(PythonDbToolsIntent.CaptureAlembic("current", listOf("current", "-v")))
            }, enabled = !state.busy)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton("upgrade head", { dispatch(PythonDbToolsIntent.UpgradeHead) }, style = ButtonStyle.PRIMARY)
            IntelliJButton("downgrade -1", { dispatch(PythonDbToolsIntent.DowngradeOne) })
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                value = state.revisionMessage,
                onValueChange = { dispatch(PythonDbToolsIntent.RevisionMessageChange(it)) },
                placeholder = "migration message",
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Autogenerate", {
                dispatch(PythonDbToolsIntent.AutogenerateRevision)
            }, enabled = state.revisionMessage.isNotBlank())
        }

        if (state.headIds.isNotEmpty()) {
            Text(
                "Head revisions (click to open):",
                color = colors.textSecondary,
                style = MaterialTheme.typography.labelSmall,
            )
            state.headIds.forEach { id ->
                val info = state.headFiles[id]
                Text(
                    "$id  (${info?.let { File(it.path).name } ?: ""})",
                    color = colors.textLink,
                    style = MaterialTheme.typography.bodySmall,
                    modifier =
                        Modifier
                            .clickable {
                                dispatch(
                                    PythonDbToolsIntent.OpenRevisionFile(id),
                                )
                            }.padding(vertical = Spacing.xxs.dp),
                )
            }
        }

        state.message?.let {
            Text(it, color = colors.accent, style = MaterialTheme.typography.bodySmall)
        }
        if (state.output.isNotBlank()) {
            HorizontalDivider(color = colors.border)
            Text("Alembic output", color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
            SelectionContainer {
                Text(
                    state.output.takeLast(12_000),
                    color = colors.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().background(colors.surface).padding(Spacing.sm.dp),
                )
            }
        }
    }
}
