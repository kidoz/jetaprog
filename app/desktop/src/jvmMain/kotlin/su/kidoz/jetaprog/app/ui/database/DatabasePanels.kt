package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.PendingDatabaseAction
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.mcp.canShare
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.HorizontalDragHandle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.SkeletonList
import su.kidoz.jetaprog.app.ui.components.ToolWindow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.coerceInDp
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

private data class ConnectionDialogRequest(
    val profile: DatabaseConnectionProfile,
    val isNew: Boolean,
)

private val ROW_LIMIT_OPTIONS: List<Int> = listOf(100, 500, 1_000, 5_000)

/** Database connection navigator with profile actions and an expandable schema tree. */
@Composable
public fun DatabaseToolWindow(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dialogRequest by remember { mutableStateOf<ConnectionDialogRequest?>(null) }
    var pendingDeleteProfile by remember { mutableStateOf<DatabaseConnectionProfile?>(null) }
    var connectionsHeight by remember { mutableStateOf(Dimensions.databaseConnectionListHeight.dp) }

    val addConnection = {
        dispatch(DatabaseIntent.ClearDialogTestState)
        dialogRequest = ConnectionDialogRequest(DatabaseConnectionProfile.create(), isNew = true)
    }
    ToolWindow(
        title = "Database",
        isVisible = true,
        onClose = onClose,
        modifier = modifier,
        icon = Icons.Default.Storage,
        actions = {
            ToolWindowButton(
                icon = Icons.Default.Add,
                onClick = addConnection,
                contentDescription = "Add connection",
                enabled = state.transaction == null && !state.isBusy,
            )
            ToolWindowButton(
                icon = Icons.Default.Terminal,
                onClick = { dispatch(DatabaseIntent.OpenSqlConsole()) },
                contentDescription = "New database console tab",
                enabled = state.selectedProfile != null,
            )
            ToolWindowButton(
                icon = Icons.Default.Edit,
                onClick = {
                    state.selectedProfile?.let { selected ->
                        dispatch(DatabaseIntent.ClearDialogTestState)
                        dialogRequest = ConnectionDialogRequest(selected, isNew = false)
                    }
                },
                contentDescription = "Edit connection",
                enabled = state.selectedProfile != null && !state.isBusy && state.transaction == null,
            )
            ToolWindowButton(
                icon = Icons.Default.Refresh,
                onClick = {
                    if (state.selectedProfile != null && !state.isBusy) dispatch(DatabaseIntent.RefreshSchema)
                },
                contentDescription = "Refresh schema",
                enabled = state.selectedProfile != null && !state.isBusy,
            )
            ToolWindowButton(
                icon = Icons.Default.ContentCopy,
                onClick = {
                    state.selectedProfile?.let { original ->
                        dispatch(DatabaseIntent.ClearDialogTestState)
                        dialogRequest =
                            ConnectionDialogRequest(
                                original.copy(
                                    id = DatabaseConnectionProfile.create().id,
                                    name = "${original.name} copy",
                                ),
                                isNew = true,
                            )
                    }
                },
                contentDescription = "Duplicate connection without password",
                enabled = state.selectedProfile != null && !state.isBusy && state.transaction == null,
            )
            ToolWindowButton(
                icon = Icons.Default.Delete,
                onClick = { pendingDeleteProfile = state.selectedProfile },
                contentDescription = "Delete connection",
                enabled = state.selectedProfile != null && !state.isBusy && state.transaction == null,
            )
        },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (state.profiles.isEmpty() && !state.isLoadingProfiles) {
                Column(
                    Modifier.fillMaxWidth().weight(1f).padding(Spacing.md.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.CenterVertically),
                ) {
                    Text(
                        "Connect to PostgreSQL, StarRocks, MongoDB or Redis",
                        color = LocalIntelliJColors.current.textSecondary,
                    )
                    IntelliJButton("Add connection", onClick = addConnection, style = ButtonStyle.PRIMARY)
                }
            } else {
                ConnectionList(
                    state = state,
                    height = connectionsHeight,
                    dispatch = dispatch,
                    onEdit = { profile ->
                        if (state.transaction == null) {
                            dispatch(DatabaseIntent.ClearDialogTestState)
                            dialogRequest = ConnectionDialogRequest(profile, isNew = false)
                        }
                    },
                )
                HorizontalDragHandle(
                    onDelta = { delta ->
                        connectionsHeight =
                            (connectionsHeight + delta).coerceInDp(
                                min = Dimensions.databaseConnectionListMinHeight.dp,
                                max = Dimensions.databaseConnectionListMaxHeight.dp,
                            )
                    },
                )
                ConnectionToolbar(state = state, dispatch = dispatch)
                state.loads[state.selectedProfileId]?.let { load ->
                    val label =
                        when {
                            state.operation == DatabaseOperation.INTROSPECTING -> "Refreshing…"
                            load.stale -> "Stale"
                            load.limited -> "Partial · Edit scope"
                            state.schemas.isEmpty() -> "No schemas in scope"
                            else -> "${state.schemas.size} loaded"
                        }
                    Text(
                        "$label · ${load.time}",
                        color =
                            if (load.stale ||
                                load.limited
                            ) {
                                LocalIntelliJColors.current.warning
                            } else {
                                LocalIntelliJColors.current.textSecondary
                            },
                        modifier = Modifier.padding(horizontal = Spacing.sm.dp),
                    )
                }
                DatabaseSchemaTree(
                    profile = state.selectedProfile,
                    schemas = state.schemas,
                    filter = state.schemaFilter,
                    includeSystemSchemas = state.includeSystemSchemas,
                    loaded = state.selectedProfileId in state.loads,
                    isLoading = state.operation == DatabaseOperation.INTROSPECTING,
                    dispatch = dispatch,
                    modifier = Modifier.weight(1f),
                )
            }
            state.error?.let { error ->
                DatabaseErrorBanner(
                    message = error,
                    retry = state.authRetryAction.takeIf { state.isAuthError },
                    dispatch = dispatch,
                    compact = true,
                )
            }
        }
    }

    dialogRequest?.let { request ->
        DatabaseConnectionDialog(
            initialProfile = request.profile,
            isNew = request.isNew,
            hasStoredCredential = state.hasSessionCredential(request.profile.id),
            testState = state.dialogTestState,
            onTestConnection = { draft, credential, useEmpty ->
                dispatch(DatabaseIntent.TestProfileDraft(draft, credential, useEmptyCredential = useEmpty))
            },
            onClearTestState = { dispatch(DatabaseIntent.ClearDialogTestState) },
            onSave = { savedProfile, credential, clearCredential ->
                dispatch(DatabaseIntent.SaveProfile(savedProfile, credential, clearCredential = clearCredential))
                dialogRequest = null
            },
            onDismiss = {
                dispatch(DatabaseIntent.ClearDialogTestState)
                dialogRequest = null
            },
        )
    }

    pendingDeleteProfile?.let { profile ->
        val target = "${profile.dialect.displayName} · ${profile.targetSummary()}"
        ConfirmationDialog(
            title = "Delete connection",
            message = "Delete \"${profile.name}\" ($target)? Saved profiles only; no server data is touched.",
            confirmLabel = "Delete",
            onConfirm = {
                dispatch(DatabaseIntent.DeleteProfile(profile.id))
                pendingDeleteProfile = null
            },
            onDismiss = { pendingDeleteProfile = null },
        )
    }
}

@Composable
private fun ConnectionList(
    state: DatabaseState,
    height: Dp,
    dispatch: (DatabaseIntent) -> Unit,
    onEdit: (DatabaseConnectionProfile) -> Unit,
) {
    when {
        state.isLoadingProfiles -> {
            SkeletonList(
                rowHeight = Dimensions.databaseSchemaRowHeight.dp,
                count = 3,
                modifier = Modifier.fillMaxWidth().height(height),
            )
        }

        else -> {
            val listState = rememberLazyListState()
            Box(modifier = Modifier.fillMaxWidth().height(height)) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(state.profiles, key = { it.id }) { profile ->
                        ConnectionRow(
                            profile = profile,
                            selected = profile.id == state.selectedProfileId,
                            connected = profile.id in state.connectionInfoByProfileId,
                            access = state.mcpAccess[profile.id],
                            hasSessionPassword = state.hasSessionCredential(profile.id),
                            onSelect = { dispatch(DatabaseIntent.SelectProfile(profile.id)) },
                            onEdit = { onEdit(profile) },
                        )
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(listState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun ConnectionRow(
    profile: DatabaseConnectionProfile,
    selected: Boolean,
    connected: Boolean,
    access: DatabaseAccess?,
    hasSessionPassword: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val colors = LocalIntelliJColors.current

    val background =
        when {
            selected -> colors.treeSelectionBackground
            isHovered -> colors.treeHoverBackground
            else -> Color.Transparent
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.databaseConnectionRowHeight.dp)
                .background(background)
                .hoverable(interactionSource)
                .clickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .width(Dimensions.databaseConnectionAccentWidth.dp)
                    .fillMaxHeight()
                    .background(if (selected) colors.treeSelectionAccent else Color.Transparent),
        )
        Row(
            modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            DialectBadge(dialect = profile.dialect)
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    Text(
                        text = profile.name,
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (access != null) {
                        CompactTag(
                            text =
                                when (access) {
                                    DatabaseAccess.METADATA -> "MCP metadata"
                                    DatabaseAccess.READ -> "MCP read"
                                    DatabaseAccess.REVIEW -> "MCP review"
                                },
                            background = colors.infoMuted,
                            foreground = colors.info,
                        )
                    }
                    if (profile.readOnly) {
                        CompactTag(
                            text = "RO",
                            background = colors.surfaceContainer,
                            foreground = colors.textSecondary,
                        )
                    }
                    if (hasSessionPassword) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = "Session password cached",
                            tint = colors.textMuted,
                            modifier = Modifier.size(Dimensions.iconXs.dp),
                        )
                    }
                    if (connected) {
                        Box(
                            modifier =
                                Modifier
                                    .size(Dimensions.databaseStatusDotSize.dp)
                                    .clip(CircleShape)
                                    .background(colors.success),
                        )
                    }
                }
                Text(
                    text = profile.targetSummary(),
                    color = colors.textMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isHovered) {
                ToolWindowButton(
                    icon = Icons.Default.Edit,
                    onClick = onEdit,
                    contentDescription = "Edit ${profile.name}",
                )
            }
        }
    }
}

@Composable
internal fun DialectBadge(dialect: DatabaseDialect) {
    val colors = LocalIntelliJColors.current
    val (bg, fg) =
        when (dialect) {
            DatabaseDialect.POSTGRESQL -> colors.infoMuted to colors.info
            DatabaseDialect.STARROCKS -> colors.warningMuted to colors.warning
            DatabaseDialect.MONGODB -> colors.successMuted to colors.success
            DatabaseDialect.REDIS -> colors.errorMuted to colors.error
        }
    Box(
        modifier =
            Modifier
                .width(Dimensions.databaseDialectBadgeWidth.dp)
                .height(Dimensions.databaseDialectBadgeHeight.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = dialect.shortBadge,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = JetaProgFonts.codeFont,
        )
    }
}

@Composable
internal fun CompactTag(
    text: String,
    background: Color,
    foreground: Color,
) {
    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(background)
                .padding(horizontal = Spacing.xs.dp),
    ) {
        Text(
            text = text,
            color = foreground,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DatabaseSharing(
    profile: DatabaseConnectionProfile,
    current: DatabaseAccess?,
    dismiss: () -> Unit,
    apply: (DatabaseAccess?) -> Unit,
) {
    var rows by remember { mutableStateOf(current?.rows == true) }
    var writes by remember { mutableStateOf(current?.writes == true) }
    val colors = LocalIntelliJColors.current
    IntelliJDialog(dismiss, minWidth = Dimensions.dialogMinWidth.dp, maxWidth = Dimensions.dialogMinWidth.dp) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Spacing.xl.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Text("Share with MCP", color = colors.textPrimary)
            Text("${profile.name} · ${profile.targetSummary()}", color = colors.textPrimary)
            Text(
                "This project’s MCP clients can see the connection name, test the connection and inspect metadata " +
                    "until you revoke access or close the project. Refresh the client’s tools after changes.",
                color = colors.textSecondary,
            )
            if (!profile.canShare()) {
                Text("Use Verify Full for remote connections before sharing.", color = colors.warning)
            } else {
                IntelliJCheckbox(
                    checked = rows,
                    onCheckedChange = {
                        rows = it
                        if (!it) writes = false
                    },
                    label = if (profile.dialect == DatabaseDialect.REDIS) "Read keys and values" else "Read data",
                )
                if (profile.dialect == DatabaseDialect.POSTGRESQL && !profile.readOnly) {
                    IntelliJCheckbox(
                        checked = writes,
                        onCheckedChange = { writes = it },
                        label = "Allow changes after individual review",
                        enabled = rows,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
                if (current != null) IntelliJButton("Revoke", { apply(null) })
                IntelliJButton("Cancel", dismiss)
                IntelliJButton(
                    if (current == null) "Share" else "Update",
                    {
                        apply(
                            when {
                                writes -> DatabaseAccess.REVIEW
                                rows -> DatabaseAccess.READ
                                else -> DatabaseAccess.METADATA
                            },
                        )
                    },
                    style = ButtonStyle.PRIMARY,
                    enabled = profile.canShare(),
                )
            }
        }
    }
}

@Composable
private fun ConnectionToolbar(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val profile = state.selectedProfile
    val access = state.mcpAccess[profile?.id]
    var sharing by remember(profile, access) { mutableStateOf(false) }
    if (sharing && profile != null) {
        DatabaseSharing(profile, access, { sharing = false }) {
            sharing = false
            dispatch(DatabaseIntent.ShareWithMcp(profile, it))
        }
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        IntelliJButton(
            text = "Test",
            onClick = { dispatch(DatabaseIntent.TestConnection) },
            enabled = state.selectedProfile != null && !state.isBusy,
        )
        IntelliJButton(
            text = "Load",
            onClick = { dispatch(DatabaseIntent.RefreshSchema) },
            enabled = state.selectedProfile != null && !state.isBusy,
        )
        IntelliJButton(
            text = "Console",
            onClick = { dispatch(DatabaseIntent.OpenSqlConsole()) },
            enabled = state.selectedProfile != null,
        )
        IntelliJButton(
            text = if (access == null) "MCP" else "MCP on",
            onClick = { sharing = true },
            enabled = profile != null,
        )
        if (state.isBusy && state.operation != DatabaseOperation.TRANSACTION) {
            ToolWindowButton(
                icon = Icons.Default.Cancel,
                onClick = { dispatch(DatabaseIntent.CancelOperation) },
                contentDescription = "Cancel database operation",
            )
        }
    }
    state.connectionInfo?.let { info ->
        InlineStatus(
            text = "${info.productName} ${info.productVersion}",
            color = LocalIntelliJColors.current.success,
        )
    }
}

@Composable
private fun DatabaseSchemaTree(
    profile: DatabaseConnectionProfile?,
    schemas: List<DatabaseSchema>,
    filter: String,
    includeSystemSchemas: Boolean,
    loaded: Boolean,
    isLoading: Boolean,
    dispatch: (DatabaseIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(profile?.id) { mutableStateOf(setOf<String>()) }
    var collapsed by remember(profile?.id, filter) { mutableStateOf(setOf<String>()) }
    val searching = filter.isNotBlank()
    val toggles = if (searching) collapsed else expanded
    val matches = remember(schemas, filter) { filterSchemas(schemas, filter) }
    val nodes = remember(matches, toggles, searching) { SchemaRows(matches, toggles, searching) }
    val focusManager = LocalFocusManager.current

    Column(modifier = modifier.fillMaxWidth()) {
        if (profile != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJTextField(
                    value = filter,
                    onValueChange = { dispatch(DatabaseIntent.UpdateSchemaFilter(it)) },
                    placeholder = "Filter loaded objects",
                    inputModifier =
                        Modifier
                            .semantics { contentDescription = "Filter database objects" }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when {
                                    event.key == Key.Escape && filter.isNotEmpty() -> {
                                        dispatch(DatabaseIntent.UpdateSchemaFilter(""))
                                        true
                                    }

                                    event.key == Key.DirectionDown && nodes.size > 0 -> {
                                        focusManager.moveFocus(FocusDirection.Down)
                                    }

                                    else -> {
                                        false
                                    }
                                }
                            },
                    modifier = Modifier.weight(1f),
                )
                if (profile.dialect.isSql) {
                    IntelliJCheckbox(
                        checked = includeSystemSchemas,
                        onCheckedChange = { dispatch(DatabaseIntent.ToggleSystemSchemas(it)) },
                        label = "Sys",
                    )
                }
            }
        }

        when {
            isLoading && schemas.isEmpty() -> {
                SkeletonList(
                    rowHeight = Dimensions.databaseSchemaRowHeight.dp,
                    count = 6,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }

            profile == null -> {
                EmptyNavigatorMessage(
                    text = "Select a connection to browse schemas.",
                    modifier = Modifier.weight(1f),
                )
            }

            schemas.isEmpty() -> {
                EmptyNavigatorMessage(
                    text =
                        if (loaded) {
                            "No schemas in scope. Edit connection to change scope."
                        } else if (profile.dialect == DatabaseDialect.MONGODB) {
                            "Click Load to browse MongoDB collections."
                        } else if (profile.dialect == DatabaseDialect.REDIS) {
                            "Click Load to browse Redis keys."
                        } else if (profile.dialect == DatabaseDialect.STARROCKS) {
                            "Click Load to browse StarRocks catalog databases and tables."
                        } else {
                            "Click Load to browse PostgreSQL schemas and tables."
                        },
                    modifier = Modifier.weight(1f),
                )
            }

            nodes.size == 0 -> {
                EmptyNavigatorMessage(
                    text = "No database objects match \"$filter\".",
                    modifier = Modifier.weight(1f),
                )
            }

            else -> {
                val listState = rememberLazyListState()
                LaunchedEffect(profile.id, filter) {
                    if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                        listState.scrollToItem(0)
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        // Filtered rows restart at the top and can reuse slots as the user types.
                        val rowKey: ((Int) -> Any)? = if (searching) null else { index -> nodes[index].key }
                        items(nodes.size, key = rowKey) { index ->
                            val node = nodes[index]
                            SchemaTreeRow(
                                node = node,
                                dialect = profile.dialect,
                                expanded = nodes.expanded(node.key),
                                onToggle = {
                                    val next = if (node.key in toggles) toggles - node.key else toggles + node.key
                                    if (searching) collapsed = next else expanded = next
                                },
                                onOpenConsole = { schema ->
                                    dispatch(DatabaseIntent.OpenSqlConsole(profile.id, schema = schema.name))
                                },
                                onPreviewTable = { schema, table ->
                                    dispatch(DatabaseIntent.PreviewTable(schema, table))
                                },
                                onInspectDdl = { schema, table ->
                                    dispatch(DatabaseIntent.InspectTableDdl(schema, table))
                                },
                                onCopyQualifiedName = { qualified ->
                                    copyToClipboard(qualified)
                                },
                            )
                        }
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(listState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SchemaTreeRow(
    node: SchemaTreeNode,
    dialect: DatabaseDialect,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenConsole: (DatabaseSchema) -> Unit,
    onPreviewTable: (DatabaseSchema, DatabaseTable) -> Unit,
    onInspectDdl: (DatabaseSchema, DatabaseTable) -> Unit,
    onCopyQualifiedName: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var showActions = false
    val interaction =
        if (node is SchemaTreeNode.ColumnNode) {
            Modifier
        } else {
            val focusManager = LocalFocusManager.current
            var focused by remember { mutableStateOf(false) }
            val interactionSource = remember { MutableInteractionSource() }
            val isHovered by interactionSource.collectIsHoveredAsState()
            showActions = isHovered || focused
            Modifier
                .background(if (isHovered) colors.treeHoverBackground else Color.Transparent)
                .hoverable(interactionSource)
                .onFocusChanged { focused = it.hasFocus }
                .focusGroup()
                .focusOutline()
                .semantics {
                    if (node.expandable) stateDescription = if (expanded) "Expanded" else "Collapsed"
                }.onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> {
                            focusManager.moveFocus(FocusDirection.Down)
                        }

                        Key.DirectionUp -> {
                            focusManager.moveFocus(FocusDirection.Up)
                        }

                        Key.DirectionLeft, Key.DirectionRight -> {
                            if (!node.expandable) return@onPreviewKeyEvent false
                            if (expanded == (event.key == Key.DirectionLeft)) onToggle()
                            true
                        }

                        else -> {
                            false
                        }
                    }
                }.clickable(
                    enabled = node.expandable || node is SchemaTreeNode.TableNode,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onToggle,
                )
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.databaseSchemaRowHeight.dp)
                .then(interaction)
                .padding(start = (Spacing.sm + node.depth * Spacing.md).dp, end = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        if (node.expandable) {
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = colors.textSecondary,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        } else {
            Spacer(modifier = Modifier.width(Dimensions.iconSm.dp))
        }

        val (objectIcon, iconTint) =
            when (node) {
                is SchemaTreeNode.SchemaNode -> {
                    Icons.Default.Folder to colors.iconFolder
                }

                is SchemaTreeNode.TableNode -> {
                    if (node.table.type.contains("VIEW", ignoreCase = true)) {
                        Icons.AutoMirrored.Filled.ViewList to colors.info
                    } else {
                        Icons.Default.TableChart to colors.accent
                    }
                }

                is SchemaTreeNode.ColumnNode -> {
                    Icons.Default.ViewColumn to colors.textMuted
                }
            }
        Icon(
            imageVector = objectIcon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )

        val displayLabel =
            when (node) {
                is SchemaTreeNode.SchemaNode -> {
                    if (dialect == DatabaseDialect.STARROCKS && !node.schema.catalog.isNullOrBlank()) {
                        "${node.schema.catalog}.${node.schema.name}"
                    } else {
                        node.schema.name
                    }
                }

                is SchemaTreeNode.TableNode -> {
                    node.table.name
                }

                is SchemaTreeNode.ColumnNode -> {
                    node.label
                }
            }
        Text(
            text = displayLabel,
            color =
                when {
                    node is SchemaTreeNode.ColumnNode -> colors.textSecondary
                    node is SchemaTreeNode.SchemaNode && node.schema.isSystem -> colors.textMuted
                    else -> colors.textPrimary
                },
            fontSize = 11.sp,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (node is SchemaTreeNode.SchemaNode) {
            if (showActions) {
                ToolWindowButton(
                    icon = Icons.Default.Terminal,
                    onClick = { onOpenConsole(node.schema) },
                    contentDescription = "Open console for ${node.schema.name}",
                )
            }
            Text(
                text =
                    node.schema.tables.size
                        .toString(),
                color = colors.textMuted,
                fontSize = 10.sp,
                fontFamily = JetaProgFonts.codeFont,
            )
        }

        if (node is SchemaTreeNode.TableNode) {
            if (showActions) {
                ToolWindowButton(
                    icon = Icons.Default.PlayArrow,
                    onClick = { onPreviewTable(node.schema, node.table) },
                    contentDescription =
                        if (dialect.isSql) {
                            "Preview 100 rows from ${node.table.name}"
                        } else {
                            "Preview ${node.table.name}"
                        },
                )
                if (dialect.isSql) {
                    ToolWindowButton(
                        icon = Icons.Default.Code,
                        onClick = { onInspectDdl(node.schema, node.table) },
                        contentDescription = "Inspect DDL for ${node.table.name}",
                    )
                }
                ToolWindowButton(
                    icon = Icons.Default.ContentCopy,
                    onClick = { onCopyQualifiedName(dialect.qualifyTableName(node.schema, node.table)) },
                    contentDescription = "Copy qualified name for ${node.table.name}",
                )
            } else {
                Text(
                    text = compactTableType(node.table.type),
                    color = colors.textMuted,
                    fontSize = 10.sp,
                    fontFamily = JetaProgFonts.codeFont,
                )
            }
        }
    }
}

/** Full-width SQL editor and bounded query result grid for the bottom tool window. */
@Composable
public fun DatabaseQueryResultsPanel(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current

    BoxWithConstraints(modifier.fillMaxSize().background(colors.background)) {
        val compact = maxHeight < (Dimensions.databaseQueryEditorHeight * 4).dp
        val narrow = maxWidth < Dimensions.databaseConsoleBarCompactWidth.dp
        val showLimit = maxWidth >= Dimensions.databaseConsoleBarTightWidth.dp
        val sql = state.panelProfile?.dialect?.isSql != false
        val running = state.operation == DatabaseOperation.EXECUTING
        val pinned = state.pinned?.takeIf { state.showPinned }
        val context = pinned?.run?.context ?: state.queryContext
        val shown = pinned?.result ?: state.result
        val run = pinned?.run ?: state.run
        val bindings = editorBindings()
        val manager = LocalKeymapManager.current
        val memory = remember { GridMemory() }
        LaunchedEffect(state.run?.id, state.pinned?.run?.id) {
            memory.retain(setOf(state.run?.id, state.pinned?.run?.id))
        }
        var history by remember { mutableStateOf(false) }
        if (history) SqlHistory(state, dispatch) { history = false }
        val canRun =
            state.panelProfile != null && !state.isBusy && state.transaction == null && state.query.isNotBlank()
        var showInput by remember(state.run?.id) { mutableStateOf(state.run == null) }
        Column(Modifier.fillMaxSize()) {
            if (state.run != null || state.pinned != null || (narrow && state.history.isNotEmpty())) {
                ResultTabs(state, dispatch, showInput, { showInput = !showInput }, { history = true })
            }
            if (showInput) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(colors.surface)
                            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.profiles.isNotEmpty()) {
                        IntelliJDropdown<DatabaseConnectionProfile?>(
                            selectedItem = state.panelProfile,
                            items = state.profiles,
                            onItemSelected = { profile -> profile?.let { dispatch(SqlIntent.BindPanel(it.id)) } },
                            itemToString = { profile ->
                                val scope = state.panelSchema?.takeIf { profile?.id == state.panelProfileId }
                                profile?.let {
                                    "[${it.dialect.shortBadge}] ${it.name}" +
                                        scope?.let { " · $it" }.orEmpty()
                                }
                                    ?: "Choose connection"
                            },
                            accessibleLabel = "Connection",
                            modifier =
                                Modifier
                                    .weight(
                                        1f,
                                        fill = false,
                                    ).widthIn(max = Dimensions.databaseProfilePickerWidth.dp),
                        )
                    } else {
                        Text(
                            text = "No connection selected",
                            color = colors.textMuted,
                            fontSize = 11.sp,
                        )
                    }

                    if (showLimit) {
                        IntelliJDropdown(
                            selectedItem = state.rowLimit,
                            items = ROW_LIMIT_OPTIONS,
                            onItemSelected = { dispatch(DatabaseIntent.UpdateRowLimit(it)) },
                            itemToString = { "Limit $it" },
                            modifier = Modifier.width(Dimensions.databaseRowLimitDropdownWidth.dp),
                        )
                    }

                    if (state.history.isNotEmpty() && !narrow && state.run == null) {
                        IntelliJButton("History", { history = true })
                    } else if (!narrow || state.selectedProfile == null) {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    if (!state.isBusy || !narrow) {
                        IntelliJButton(
                            text = if (running) "Running…" else "Run",
                            onClick = { dispatch(DatabaseIntent.ExecuteQuery) },
                            style = ButtonStyle.PRIMARY,
                            enabled = canRun,
                            icon = Icons.Default.PlayArrow,
                        )
                    }
                    if (sql) {
                        IntelliJButton(
                            text = "Explain",
                            onClick = { dispatch(DatabaseIntent.ExplainQuery) },
                            enabled = canRun,
                        )
                    }
                    if (state.isBusy && state.operation != DatabaseOperation.TRANSACTION) {
                        IntelliJButton(
                            text = "Stop",
                            onClick = { dispatch(DatabaseIntent.CancelOperation) },
                            style = ButtonStyle.DANGER,
                            icon = Icons.Default.Cancel,
                        )
                    }
                    IntelliJButton(
                        text = "Clear",
                        onClick = { dispatch(DatabaseIntent.ClearResult) },
                        enabled = !state.isBusy && (state.result != null || state.error != null || state.queryStopped),
                    )
                }

                // Resolve the shortcut from the same keymap as the editor.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    IntelliJTextField(
                        value = state.query,
                        onValueChange = { dispatch(DatabaseIntent.UpdateQuery(it)) },
                        placeholder =
                            if (sql) {
                                bindings.label(EditorActions.RUN_SQL)?.let { "SQL · $it to run" }
                                    ?: "Enter SQL statement"
                            } else {
                                "Enter a ${state.panelProfile?.dialect?.displayName} command"
                            },
                        singleLine = false,
                        inputModifier =
                            Modifier
                                .semantics { contentDescription = if (sql) "SQL statement" else "Database command" }
                                .onPreviewKeyEvent { keyEvent ->
                                    val isRunShortcut =
                                        keyEvent.type == KeyEventType.KeyDown &&
                                            (manager?.findAction(keyEvent) ?: bindings.findAction(keyEvent)) ==
                                            EditorActions.RUN_SQL
                                    if (isRunShortcut && canRun) {
                                        dispatch(DatabaseIntent.ExecuteQuery)
                                        true
                                    } else {
                                        false
                                    }
                                },
                        modifier =
                            Modifier.fillMaxWidth().heightIn(
                                max =
                                    if (compact) {
                                        Dimensions.inputHeight.dp
                                    } else {
                                        Dimensions.databaseQueryEditorHeight.dp
                                    },
                            ),
                    )
                }

                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(Dimensions.editorGuideWidth.dp)
                            .background(colors.divider),
                )
            }
            state.error?.takeIf { pinned == null }?.let { error ->
                DatabaseErrorBanner(
                    message = error,
                    retry = state.authRetryAction.takeIf { state.isAuthError },
                    dispatch = dispatch,
                    compact = false,
                )
            }

            if (shown != null) {
                QueryResultGrid(
                    original = shown,
                    memory = memory,
                    state = state,
                    run = run,
                    dispatch = dispatch,
                    context = context,
                    compact = compact,
                    modifier = Modifier.weight(1f),
                )
            } else if (state.error == null) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val target = context?.let { " · ${it.profileName}" }.orEmpty()
                    Text(
                        text =
                            when {
                                running && context?.explain == true -> "Explaining query…$target"
                                running -> "Executing query…$target"
                                state.queryStopped -> "Stop requested$target"
                                state.panelProfile == null -> "Choose a connection to run a command."
                                else -> "Run a query or preview a table from the Database explorer."
                            },
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun DatabaseErrorBanner(
    message: String,
    retry: PendingDatabaseAction?,
    dispatch: (DatabaseIntent) -> Unit,
    compact: Boolean,
) {
    val colors = LocalIntelliJColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.errorMuted)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = Icons.Default.Error,
            contentDescription = "Database error",
            tint = colors.error,
            modifier = Modifier.padding(top = Spacing.xxs.dp).size(Dimensions.iconSm.dp),
        )
        SelectionContainer(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(max = if (compact) 48.dp else 96.dp)
                    .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = message,
                color = colors.textPrimary,
                fontSize = 11.sp,
                fontFamily = JetaProgFonts.codeFont,
            )
        }
        if (retry != null) {
            IntelliJButton(
                text = "Password",
                onClick = { dispatch(DatabaseIntent.RequestPasswordPrompt(retry)) },
                style = ButtonStyle.SECONDARY,
            )
        }
        ToolWindowButton(
            icon = Icons.Default.ContentCopy,
            onClick = { copyToClipboard(message) },
            contentDescription = "Copy error message",
        )
    }
}

@Composable
private fun EmptyNavigatorMessage(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().padding(Spacing.md.dp), contentAlignment = Alignment.Center) {
        Text(text = text, color = LocalIntelliJColors.current.textMuted, fontSize = 11.sp)
    }
}

@Composable
internal fun InlineStatus(
    text: String,
    color: Color,
) {
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
    )
}

private sealed interface SchemaTreeNode {
    val key: String
    val label: String
    val depth: Int
    val expandable: Boolean

    data class SchemaNode(
        val schema: DatabaseSchema,
    ) : SchemaTreeNode {
        override val key: String = schemaKey(schema)
        override val label: String = schema.name
        override val depth: Int = 0
        override val expandable: Boolean = schema.tables.isNotEmpty()
    }

    data class TableNode(
        val schema: DatabaseSchema,
        val schemaKey: String,
        val table: DatabaseTable,
    ) : SchemaTreeNode {
        override val key: String = tableKey(schemaKey, table)
        override val label: String = table.name
        override val depth: Int = 1
        override val expandable: Boolean = table.columns.isNotEmpty()
    }

    data class ColumnNode(
        val tableKey: String,
        val column: DatabaseColumn,
    ) : SchemaTreeNode {
        override val key: String = "$tableKey/column:${column.name}"
        override val label: String = "${column.name}: ${column.typeName}${if (column.nullable) "?" else ""}"
        override val depth: Int = 2
        override val expandable: Boolean = false
    }

    companion object {
        fun schemaKey(schema: DatabaseSchema): String = "schema:${schema.catalog}:${schema.name}"

        fun tableKey(
            schemaKey: String,
            table: DatabaseTable,
        ): String = "$schemaKey/table:${table.name}"
    }
}

private fun filterSchemas(
    schemas: List<DatabaseSchema>,
    rawFilter: String,
): List<DatabaseSchema> {
    val needle = rawFilter.trim()
    if (needle.isEmpty()) return schemas
    // Identifiers such as id and created_at often occur on every table.
    val columnMatches = HashMap<String, Boolean>()
    return schemas.mapNotNull { schema ->
        val schemaMatches =
            schema.name.contains(needle, ignoreCase = true) ||
                schema.catalog?.contains(needle, ignoreCase = true) == true
        if (schemaMatches) {
            schema
        } else {
            val matchingTables =
                schema.tables.mapNotNull { table ->
                    val tableMatches = table.name.contains(needle, ignoreCase = true)
                    if (tableMatches) {
                        table
                    } else {
                        val matchingColumns =
                            table.columns.filter { column ->
                                columnMatches.getOrPut(column.name) { column.name.contains(needle, ignoreCase = true) }
                            }
                        if (matchingColumns.isNotEmpty()) table.copy(columns = matchingColumns) else null
                    }
                }
            if (matchingTables.isNotEmpty()) schema.copy(tables = matchingTables) else null
        }
    }
}

/** Only store schema and table offsets. Column labels are built as they scroll into view. */
private class SchemaRows(
    schemas: List<DatabaseSchema>,
    private val toggles: Set<String>,
    private val searching: Boolean,
) {
    private class Header(
        val index: Int,
        val schema: DatabaseSchema,
        val table: DatabaseTable?,
    )

    private val headers = mutableListOf<Header>()
    val size: Int

    init {
        var index = 0
        for (schema in schemas) {
            headers.add(Header(index++, schema, null))
            val key = SchemaTreeNode.schemaKey(schema)
            if (!expanded(key)) continue
            for (table in schema.tables) {
                headers.add(Header(index++, schema, table))
                val open = if (toggles.isEmpty()) searching else expanded(SchemaTreeNode.tableKey(key, table))
                if (open) index += table.columns.size
            }
        }
        size = index
    }

    fun expanded(key: String): Boolean = (key in toggles) != searching

    operator fun get(index: Int): SchemaTreeNode {
        val slot = headers.binarySearchBy(index) { it.index }
        val header = headers[if (slot >= 0) slot else -slot - 2]
        val table = header.table ?: return SchemaTreeNode.SchemaNode(header.schema)
        val schemaKey = SchemaTreeNode.schemaKey(header.schema)
        if (index == header.index) return SchemaTreeNode.TableNode(header.schema, schemaKey, table)
        val key = SchemaTreeNode.tableKey(schemaKey, table)
        return SchemaTreeNode.ColumnNode(key, table.columns[index - header.index - 1])
    }
}

private fun compactTableType(rawType: String): String =
    when (rawType.uppercase()) {
        "MATERIALIZED VIEW" -> "mv"
        "PARTITIONED TABLE" -> "part"
        "FOREIGN TABLE" -> "ext"
        "VIEW" -> "view"
        "COLLECTION" -> "coll"
        "KEY" -> "key"
        else -> "tbl"
    }

private const val MAX_CSV_INITIAL_CAPACITY = 4_194_304L

internal fun resultToCsv(result: DatabaseQueryResult): String {
    val rowLength = result.rows.lastOrNull()?.sumOf { (it?.length ?: 0) + 1L } ?: 0L
    val capacity = (rowLength * (result.rows.size + 1L)).coerceAtMost(MAX_CSV_INITIAL_CAPACITY)
    return buildString(capacity.toInt()) {
        result.columns.forEachIndexed { index, column ->
            if (index > 0) append(',')
            appendCsvField(column.label)
        }
        for (row in result.rows) {
            append('\n')
            for (index in row.indices) {
                if (index > 0) append(',')
                val value = row[index] ?: continue
                appendCsvField(value)
            }
        }
    }
}

private fun StringBuilder.appendCsvField(value: String) {
    if (value.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
        append(value)
        return
    }
    append('"')
    for (char in value) {
        if (char == '"') append('"')
        append(char)
    }
    append('"')
}

internal fun copyToClipboard(text: String) {
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }.onFailure { /* Clipboard may be unavailable. */ }
}
