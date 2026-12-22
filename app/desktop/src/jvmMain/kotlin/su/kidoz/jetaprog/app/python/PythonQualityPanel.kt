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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.io.File

@Composable
internal fun PythonQualityPanel(
    model: PythonQualityModel,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    PythonQualityContent(state, model::dispatch, modifier)
}

@Composable
internal fun PythonQualityContent(
    state: PythonQualityState,
    dispatch: (PythonQualityIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        // Coverage card
        Text("Coverage (coverage.py + pytest)", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                value = state.coverageSource,
                onValueChange = { dispatch(PythonQualityIntent.CoverageSourceChange(it)) },
                placeholder = "--source (default .)",
                modifier = Modifier.weight(1f),
            )
            IntelliJTextField(
                value = state.coverageArgs,
                onValueChange = { dispatch(PythonQualityIntent.CoverageArgsChange(it)) },
                placeholder = "pytest args (optional)",
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Run coverage", {
                dispatch(PythonQualityIntent.RunCoverage)
            }, enabled = !state.coverageBusy, style = ButtonStyle.PRIMARY)
        }
        state.coverage?.let { cov ->
            Text(
                "Total coverage: ${"%.1f".format(
                    cov.percent,
                )}% (${cov.coveredLines}/${cov.numStatements} lines) · pytest exit ${state.coverageTestExit}",
                color = if ((state.coverageTestExit ?: 0) == 0) colors.success else colors.warning,
                style = MaterialTheme.typography.bodyMedium,
            )
            cov.files.take(25).forEach { entry ->
                val selected = entry.path == state.selectedCoveragePath
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (selected) colors.treeSelectionBackground else colors.background)
                        .clickable { dispatch(PythonQualityIntent.SelectCoverageFile(entry.path)) }
                        .padding(vertical = Spacing.xxs.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        entry.path.substringAfterLast('/'),
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${"%.1f".format(entry.percent)}% (${entry.missingLines.size} missing)",
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            val selectedFile = cov.files.firstOrNull { it.path == state.selectedCoveragePath }
            if (selectedFile != null && selectedFile.missingLines.isNotEmpty()) {
                Text(
                    "Uncovered lines in ${File(selectedFile.path).name} (click to open):",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelSmall,
                )
                val missingChunk = selectedFile.missingLines.take(30).joinToString(", ")
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(missingChunk, color = colors.textLink, style = MaterialTheme.typography.bodySmall)
                    selectedFile.missingLines.firstOrNull()?.let { firstLine ->
                        IntelliJButton(
                            "Open first uncovered line",
                            { dispatch(PythonQualityIntent.OpenFile(selectedFile.path, firstLine)) },
                        )
                    }
                }
            }
        }
        if (state.coverageOutput.isNotBlank()) {
            SelectionContainer {
                Text(
                    state.coverageOutput.takeLast(4_000),
                    color = colors.textMuted,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        HorizontalDivider(color = colors.border)
        // Profiling card
        Text("Performance profile (cProfile)", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                value = state.profileScript,
                onValueChange = { dispatch(PythonQualityIntent.ProfileScriptChange(it)) },
                placeholder = "Python script path",
                modifier = Modifier.weight(2f),
            )
            IntelliJTextField(
                value = state.profileArgs,
                onValueChange = { dispatch(PythonQualityIntent.ProfileArgsChange(it)) },
                placeholder = "script args",
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Profile script", {
                dispatch(PythonQualityIntent.RunProfile)
            }, enabled = !state.profileBusy, style = ButtonStyle.PRIMARY)
        }
        if (state.profileRows.isNotEmpty()) {
            Text(
                "func  ·  calls  ·  total ms  ·  cum ms",
                color = colors.textMuted,
                style = MaterialTheme.typography.labelSmall,
            )
            state.profileRows.take(20).forEach { row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (File(
                                    row.file,
                                ).isFile
                            ) {
                                dispatch(PythonQualityIntent.OpenFile(row.file, row.line))
                            }
                        }.padding(vertical = Spacing.xxs.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "${row.functionName.take(45)}  (${File(row.file).name}:${row.line})",
                        color = colors.textLink,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${row.calls}x · ${"%.2f".format(row.totalMs)} / ${"%.2f".format(row.cumulativeMs)}",
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        HorizontalDivider(color = colors.border)
        // Security audit card
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Dependency vulnerability audit",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
            )
            IntelliJButton("Run pip-audit", { dispatch(PythonQualityIntent.RunAudit) }, enabled = !state.auditBusy)
            state.auditMessage?.let {
                Text(
                    it,
                    color = if (state.vulnerablePackages.isNotEmpty()) colors.error else colors.success,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        state.vulnerablePackages.take(20).forEach { pkg ->
            Text(
                "${pkg.name} ${pkg.version} → ${pkg.vulnIds.joinToString(
                    ", ",
                )} (fix: ${pkg.fixVersions.joinToString(", ").ifBlank { "none listed" }})",
                color = colors.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        HorizontalDivider(color = colors.border)
        // Execution targets card
        Text(
            "Run in target (local / Docker / SSH) & devcontainer",
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        state.devcontainerSummary?.let {
            Text("Devcontainer: $it", color = colors.accent, style = MaterialTheme.typography.bodySmall)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("local", "docker", "ssh").forEach { kind ->
                IntelliJButton(
                    kind.uppercase(),
                    { dispatch(PythonQualityIntent.TargetKindChange(kind)) },
                    style = if (state.targetKind == kind) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                )
            }
        }
        if (state.targetKind == "docker") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJButton("List containers", { dispatch(PythonQualityIntent.RefreshDocker) })
                IntelliJTextField(
                    value = state.selectedContainer,
                    onValueChange = { dispatch(PythonQualityIntent.SelectedContainerChange(it)) },
                    placeholder = "Container ID or name",
                    modifier = Modifier.weight(1f),
                )
                IntelliJTextField(
                    value = state.containerWorkdir,
                    onValueChange = { dispatch(PythonQualityIntent.ContainerWorkdirChange(it)) },
                    placeholder = "Workdir in container (-w)",
                    modifier = Modifier.weight(1f),
                )
            }
            if (state.dockerContainers.isNotEmpty()) {
                Text(
                    state.dockerContainers.joinToString("   ") {
                        "${it.name} (${it.id.take(8)})"
                    },
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else if (state.targetKind == "ssh") {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                IntelliJTextField(value = state.sshHost, onValueChange = {
                    dispatch(PythonQualityIntent.SshHostChange(it))
                }, placeholder = "Host", modifier = Modifier.weight(2f))
                IntelliJTextField(value = state.sshUser, onValueChange = {
                    dispatch(PythonQualityIntent.SshUserChange(it))
                }, placeholder = "User", modifier = Modifier.weight(1f))
                IntelliJTextField(value = state.sshPortText, onValueChange = {
                    dispatch(PythonQualityIntent.SshPortChange(it))
                }, placeholder = "Port", modifier = Modifier.weight(1f))
            }
            IntelliJTextField(
                value = state.sshWorkdir,
                onValueChange = { dispatch(PythonQualityIntent.SshWorkdirChange(it)) },
                placeholder = "Remote working directory (optional)",
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                value = state.targetCommand,
                onValueChange = { dispatch(PythonQualityIntent.TargetCommandChange(it)) },
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Run in target", {
                dispatch(PythonQualityIntent.RunTargetCommand)
            }, enabled = !state.targetBusy, style = ButtonStyle.PRIMARY)
        }
        if (state.targetOutput.isNotBlank()) {
            SelectionContainer {
                Text(
                    state.targetOutput,
                    color = colors.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().background(colors.surface).padding(Spacing.sm.dp),
                )
            }
        }

        state.message?.let { Text(it, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall) }
    }
}
