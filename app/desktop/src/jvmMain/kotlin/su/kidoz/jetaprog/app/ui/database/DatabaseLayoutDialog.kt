package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseLayout
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

internal val LocalGridRowHeight = staticCompositionLocalOf { Dimensions.databaseResultRowHeight.dp }

@Composable
internal fun DatabaseLayoutDialog(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    workspace: DatabaseWorkspace,
    close: () -> Unit,
) {
    val profile = state.selectedProfile ?: return
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val saved = state.layouts[profile.id] ?: DatabaseLayout()
    val navigation = workspace.explorer(profile, saved)
    val view = navigation.view
    var draft by remember(profile, saved) { mutableStateOf(saved) }

    fun DatabaseLayout.captureView(): DatabaseLayout =
        copy(
            startFilter = state.schemaFilter,
            startView = view.name,
            grouped = view == ExplorerView.GROUPED,
            startExpanded = navigation.expanded,
            openBranch = profile.id in workspace.connections.expanded,
            branchObjects = workspace.connections.expandedObjects[profile.id].orEmpty(),
        )

    fun DatabaseLayout.clearView(): DatabaseLayout =
        copy(
            startView = null,
            startFilter = null,
            startExpanded = emptySet(),
            openBranch = false,
            branchObjects = emptySet(),
        )

    IntelliJDialog(
        onDismissRequest = close,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Workspace layout · ${profile.name}", color = colors.textPrimary)
            Text("Saved for this connection on this computer", color = colors.textSecondary)
            IntelliJCheckbox(
                draft.roomy,
                { draft = draft.copy(roomy = it) },
                label = "Wider row spacing in explorer and results",
            )
            IntelliJCheckbox(draft.actions, { draft = draft.copy(actions = it) }, label = "Always show object actions")
            IntelliJCheckbox(
                !draft.hidePreview,
                { draft = draft.copy(hidePreview = !it) },
                label = "Show preview button beside each object",
            )
            IntelliJCheckbox(
                !draft.hideConnect,
                { draft = draft.copy(hideConnect = !it) },
                label = "Show connect button on the toolbar",
            )
            if (profile.dialect.isSql) {
                IntelliJCheckbox(
                    draft.types,
                    { draft = draft.copy(types = it) },
                    label = "Show column types in the explorer",
                )
                IntelliJCheckbox(
                    draft.grouped,
                    { draft = draft.clearView().copy(grouped = it) },
                    label = "Start with tables and views grouped",
                )
                IntelliJCheckbox(
                    draft.startFilter != null,
                    { checked ->
                        draft = if (checked) draft.captureView() else draft.clearView()
                    },
                    label = "Save filter, view and expanded object names on this computer",
                )
                if (draft.startFilter != null) {
                    Text(
                        "${view.title} · ${state.schemaFilter.ifBlank { "No filter" }}",
                        maxLines = 1,
                        color = colors.textSecondary,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = space) {
                IntelliJButton("Restore defaults", { draft = DatabaseLayout() })
                Spacer(Modifier.weight(1f))
                IntelliJButton("Cancel", close)
                IntelliJButton("Save layout", {
                    val layout = if (draft.startFilter != null) draft.captureView() else draft
                    dispatch(SqlIntent.SetLayout(profile.id, layout))
                    close()
                }, style = ButtonStyle.PRIMARY)
            }
        }
    }
}
