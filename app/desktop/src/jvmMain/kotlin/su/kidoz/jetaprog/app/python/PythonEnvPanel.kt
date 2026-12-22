package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.plugins.python.RuffBatchMode

@Composable
internal fun PythonEnvPanel(
    model: PythonEnvPanelModel,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    val colors = LocalIntelliJColors.current
    val filteredPackages =
        state.packages.filter {
            state.packageFilter.isBlank() || it.name.contains(state.packageFilter, ignoreCase = true)
        }

    Row(modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text("Interpreter", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            Text(state.currentLabel, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
            state.currentPython?.let {
                Text(it, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            state.versionRequest?.let {
                Text(".python-version: $it", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJButton("Refresh", { model.dispatch(PythonEnvIntent.Refresh) }, enabled = !state.loading)
                IntelliJCheckbox(
                    checked = state.useUv,
                    onCheckedChange = { model.dispatch(PythonEnvIntent.UseUv(it)) },
                    label = "Use uv for venvs/packages",
                )
                IntelliJButton(
                    "Create .venv",
                    { model.dispatch(PythonEnvIntent.CreateVenv) },
                    enabled = !state.busy && state.currentPython != null,
                )
            }

            state.message?.let {
                Text(
                    it,
                    color =
                        if (it.contains("failed", ignoreCase = true) ||
                            it.contains("error", ignoreCase = true)
                        ) {
                            colors.error
                        } else {
                            colors.success
                        },
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            HorizontalDivider(color = colors.border)
            Text("Pyright & mypy settings", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            val draft = state.draftSettings
            Text(
                "typeCheckingMode: ${draft.pyrightTypeCheckingMode}",
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                PythonAnalysisSettings.TYPE_CHECK_MODES.forEach { mode ->
                    IntelliJButton(
                        text = mode,
                        onClick = {
                            model.dispatch(
                                PythonEnvIntent.DraftAnalysisSettings(draft.copy(pyrightTypeCheckingMode = mode)),
                            )
                        },
                        style =
                            if (draft.pyrightTypeCheckingMode ==
                                mode
                            ) {
                                ButtonStyle.PRIMARY
                            } else {
                                ButtonStyle.SECONDARY
                            },
                    )
                }
            }
            IntelliJTextField(
                value = draft.pyrightExtraPaths,
                onValueChange = {
                    model.dispatch(
                        PythonEnvIntent.DraftAnalysisSettings(draft.copy(pyrightExtraPaths = it)),
                    )
                },
                label = "Pyright extraPaths (comma-separated)",
                modifier = Modifier.fillMaxWidth(),
            )
            IntelliJTextField(
                value = draft.pyrightStubPath,
                onValueChange = {
                    model.dispatch(
                        PythonEnvIntent.DraftAnalysisSettings(draft.copy(pyrightStubPath = it)),
                    )
                },
                label = "Pyright stubPath",
                modifier = Modifier.fillMaxWidth(),
            )
            IntelliJCheckbox(
                checked = draft.mypyEnabled,
                onCheckedChange = {
                    model.dispatch(
                        PythonEnvIntent.DraftAnalysisSettings(draft.copy(mypyEnabled = it)),
                    )
                },
                label = "Run mypy alongside Pyright (when installed)",
            )
            IntelliJTextField(
                value = draft.mypyExtraArgs,
                onValueChange = {
                    model.dispatch(
                        PythonEnvIntent.DraftAnalysisSettings(draft.copy(mypyExtraArgs = it)),
                    )
                },
                label = "mypy extra args (e.g. --strict)",
                modifier = Modifier.fillMaxWidth(),
            )
            IntelliJCheckbox(
                checked = draft.inlayHintsEnabled,
                onCheckedChange = {
                    model.dispatch(
                        PythonEnvIntent.DraftAnalysisSettings(draft.copy(inlayHintsEnabled = it)),
                    )
                },
                label = "Inline type & parameter hints",
            )
            IntelliJButton(
                "Apply Python settings",
                { model.dispatch(PythonEnvIntent.ApplyAnalysisSettings) },
                style = ButtonStyle.PRIMARY,
            )

            HorizontalDivider(color = colors.border)
            Text(
                "Discovered interpreters (${state.candidates.size})",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
            )
            state.candidates.take(25).forEach { candidate ->
                Row(
                    Modifier.fillMaxWidth().background(colors.background).padding(vertical = Spacing.xs.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(candidate.label, color = colors.textPrimary, style = MaterialTheme.typography.bodySmall)
                        Text(
                            candidate.path,
                            color = colors.textMuted,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (candidate.path == state.currentPython) {
                        Text("Selected", color = colors.accent, style = MaterialTheme.typography.labelSmall)
                    } else {
                        IntelliJButton(
                            "Use",
                            { model.dispatch(PythonEnvIntent.SelectInterpreter(candidate.path)) },
                            enabled = !state.busy,
                        )
                    }
                }
            }
        }

        Column(
            Modifier.weight(1f).fillMaxSize().padding(Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text("Code quality (Ruff)", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton(
                    "Organize imports",
                    { model.dispatch(PythonEnvIntent.Ruff(RuffBatchMode.OrganizeImports)) },
                )
                IntelliJButton("Fix all safe lint", { model.dispatch(PythonEnvIntent.Ruff(RuffBatchMode.FixAllSafe)) })
            }

            HorizontalDivider(color = colors.border)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Installed packages (${filteredPackages.size})",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            IntelliJTextField(
                value = state.packageFilter,
                onValueChange = { model.dispatch(PythonEnvIntent.PackageFilter(it)) },
                placeholder = "Filter packages…",
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJTextField(
                    value = state.installInput,
                    onValueChange = { model.dispatch(PythonEnvIntent.InstallInput(it)) },
                    placeholder = "Package spec (e.g. httpx==0.28)",
                    modifier = Modifier.weight(1f),
                )
                IntelliJButton(
                    "Install",
                    { model.dispatch(PythonEnvIntent.Install) },
                    enabled =
                        !state.busy && state.currentPython != null,
                    style = ButtonStyle.PRIMARY,
                )
            }

            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(filteredPackages, key = { it.name }) { pkg ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            pkg.name,
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(Spacing.sm.dp))
                        Text(pkg.version, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(Spacing.sm.dp))
                        IntelliJButton(
                            "Uninstall",
                            { model.dispatch(PythonEnvIntent.Uninstall(pkg.name)) },
                            enabled = !state.busy,
                        )
                    }
                }
            }
        }
    }
}
