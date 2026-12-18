package su.kidoz.jetaprog.app.build

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.NuGetChange
import su.kidoz.jetaprog.build.dotnet.NuGetHit
import su.kidoz.jetaprog.build.dotnet.PackageReference
import su.kidoz.jetaprog.build.dotnet.validNuGetVersion
import java.io.File

@Composable
internal fun NuGetDialog(
    model: NuGetViewModel,
    session: DotNetSession,
    root: String,
) {
    val state by model.state.collectAsState()
    if (!state.visible) return
    val workspace by session.state.collectAsState()
    IntelliJDialog(
        onDismissRequest = { model.dispatch(NuGetIntent.Close) },
        maxWidth = Dimensions.dialogFilePickerWidth.dp,
    ) {
        NuGetPanel(root, workspace, state, model::dispatch)
    }
}

@Composable
internal fun NuGetPanel(
    root: String,
    workspace: DotNetWorkspace,
    state: NuGetState,
    dispatch: (NuGetIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val paths = remember(workspace.targets) { workspace.packageProjects() }
    val project = state.project?.takeIf { it in paths }
    val targets = remember(workspace.targets, project) { workspace.targets.filter { it.path == project } }
    val installed =
        remember(targets) {
            targets.flatMap { it.packages }.distinctBy { it.id.lowercase() }.sortedBy { it.id.lowercase() }
        }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = Dimensions.dialogSettingsHeight.dp)
            .background(colors.toolWindowBackground)
            .padding(Spacing.lg.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "NuGet packages",
                Modifier.weight(1f),
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleMedium,
            )
            IntelliJButton("Close", { dispatch(NuGetIntent.Close) }, enabled = !state.writing)
        }
        val review = state.review
        if (review != null) {
            NuGetReview(review, state.writing, dispatch)
        } else {
            IntelliJDropdown<String?>(
                selectedItem = project,
                items = paths,
                itemToString = {
                    it?.let { path -> File(path).relativeToOrSelf(File(root)).path }
                        ?: "Choose a C# project"
                },
                onItemSelected = { dispatch(NuGetIntent.Open(it)) },
                accessibleLabel = "Target project",
                modifier = Modifier.fillMaxWidth(),
            )
            val central = targets.firstOrNull()?.nuGet?.centralFile
            if (central != null) {
                Hint("Shared versions · ${File(central).relativeToOrSelf(File(root)).path}")
            }
            when {
                workspace.loading -> {
                    Hint("Syncing .NET…")
                }

                !workspace.evaluated || workspace.problem != null -> {
                    Hint(workspace.problem ?: "Sync this trusted workspace to search feeds and manage packages.")
                    IntelliJButton("Sync .NET", { dispatch(NuGetIntent.Sync) })
                }

                paths.isEmpty() -> {
                    Hint("No C# projects in the selected solution.")
                }

                project != null -> {
                    NuGetSearch(state, dispatch)
                    val entries = state.results ?: installed.map { it.hit() }
                    NuGetList(entries, state, dispatch, Modifier.weight(1f, fill = false))
                    state.selected?.takeUnless { state.searching }?.let { id ->
                        val current = installed.firstOrNull { it.id.equals(id, true) }
                        val shared =
                            targets
                                .firstOrNull()
                                ?.nuGet
                                ?.versions
                                ?.get(id.lowercase())
                        NuGetDetails(id, current, shared, state, dispatch)
                    }
                }
            }
            state.message?.let { Hint(it) }
            state.error?.let {
                SelectionContainer {
                    Text(
                        it,
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier =
                            Modifier
                                .heightIn(
                                    max = Dimensions.bottomPanelMinHeight.dp,
                                ).verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
    }
}

private fun PackageReference.hit(): NuGetHit {
    val restored = restoredVersion?.takeIf { it != version }?.let { "Restored $it" }
    return NuGetHit(id, version ?: restoredVersion.orEmpty(), restored.orEmpty())
}

@Composable
private fun Hint(text: String) {
    Text(text, color = LocalIntelliJColors.current.textSecondary, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun NuGetSearch(
    state: NuGetState,
    dispatch: (NuGetIntent) -> Unit,
) {
    val canSearch = state.term.isNotBlank() && !state.searching
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
        IntelliJTextField(
            state.term,
            { dispatch(NuGetIntent.Query(it)) },
            modifier = Modifier.weight(1f),
            placeholder = "Search configured NuGet feeds",
            inputModifier =
                Modifier.semantics { contentDescription = "Package search" }.onPreviewKeyEvent {
                    if (canSearch && it.type == KeyEventType.KeyDown && it.key == Key.Enter) {
                        dispatch(NuGetIntent.Search())
                        true
                    } else {
                        false
                    }
                },
        )
        IntelliJButton("Search", { dispatch(NuGetIntent.Search()) }, enabled = canSearch)
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        IntelliJCheckbox(
            checked = state.prerelease,
            onCheckedChange = { dispatch(NuGetIntent.Prerelease(it)) },
            label = "Include prerelease",
            enabled = !state.searching,
        )
        if (state.results != null) {
            IntelliJButton(
                if (state.searching) "Cancel search" else "Show installed",
                { dispatch(NuGetIntent.Installed) },
            )
        }
    }
}

@Composable
private fun NuGetList(
    entries: List<NuGetHit>,
    state: NuGetState,
    dispatch: (NuGetIntent) -> Unit,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    val heading =
        when {
            state.searching -> "Searching configured feeds…"
            state.results == null -> "Installed · ${entries.size}"
            state.listingVersions -> "Versions · ${entries.size}"
            else -> "Search results · ${entries.size}"
        }
    Text(heading, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
    if (entries.isEmpty() && !state.searching && state.error == null) {
        Hint(if (state.results == null) "Search for a package to add it to this project." else "No packages found.")
    }
    LazyColumn(
        modifier
            .fillMaxWidth()
            .heightIn(
                max = Dimensions.bottomPanelInitialHeight.dp,
            ).background(colors.treeBackground),
    ) {
        items(entries) { hit ->
            PopupListRow(
                selected =
                    state.selected.equals(hit.id, true) && (state.results == null || state.version == hit.version),
                onClick = { dispatch(NuGetIntent.Select(hit.id, hit.version.takeIf { state.results != null })) },
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text(
                    hit.id,
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.textPrimary,
                )
                if (hit.source.isNotBlank()) {
                    Text(
                        hit.source,
                        Modifier.weight(1f),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(hit.version, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun NuGetDetails(
    id: String,
    current: PackageReference?,
    shared: String?,
    state: NuGetState,
    dispatch: (NuGetIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val requested = current?.version
    HorizontalDivider(color = colors.border)
    Text(id, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
    val version = state.version.trim()
    val action = if (current == null) "Install" else "Update"
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJTextField(
            state.version,
            { dispatch(NuGetIntent.Version(it)) },
            modifier = Modifier.weight(1f),
            placeholder = "Version",
            inputModifier = Modifier.semantics { contentDescription = "Package version" },
        )
        IntelliJButton("Versions", { dispatch(NuGetIntent.Search(exact = true)) })
        IntelliJButton(
            action,
            { dispatch(NuGetIntent.Review(false)) },
            style = ButtonStyle.PRIMARY,
            enabled = validNuGetVersion(version) && requested != version,
        )
        if (current != null) IntelliJButton("Remove", { dispatch(NuGetIntent.Review(true)) })
    }
    Hint(
        when {
            requested != null -> "Currently requested · $requested"
            shared != null -> "Shared version · $shared"
            else -> "Enter a version or select one from Versions."
        },
    )
}

@Composable
private fun NuGetReview(
    change: NuGetChange,
    writing: Boolean,
    dispatch: (NuGetIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Column(
        Modifier.heightIn(max = Dimensions.dialogFilePickerListHeight.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text("${change.action} ${change.id}", color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
        Hint(change.project)
        val before = change.previous ?: change.sharedVersion
        val after = change.version
        val summary =
            when {
                after == null -> "Remove the project reference and restore packages."
                before == null || before == after -> "Request version $after and restore packages."
                else -> "Change the requested version from $before to $after and restore packages."
            }
        Text(summary, color = colors.textPrimary)
        change.centralFile?.let { centralFile ->
            Hint(centralFile)
            if (after == null || change.sharedVersion == after) {
                Hint("The shared version will be kept.")
            } else {
                Text(
                    "This changes a shared version. Other projects using this file may be affected.",
                    color = colors.warning,
                )
                change.consumers.forEach { Hint(it) }
            }
        }
        Hint("The .NET SDK will use configured package sources for this project.")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJButton(
            if (writing) "Applying…" else "Confirm ${change.action.lowercase()}",
            { dispatch(NuGetIntent.Apply) },
            style = if (change.version == null) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
            enabled = !writing,
        )
        IntelliJButton("Back", { dispatch(NuGetIntent.CancelReview) }, enabled = !writing)
    }
}
