package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.PendingDatabaseAction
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
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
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

private data class SelectedCell(
    val rowIndex: Int,
    val columnIndex: Int,
    val columnLabel: String,
    val columnType: String,
    val value: String?,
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
            )
            ToolWindowButton(
                icon = Icons.Default.Terminal,
                onClick = { dispatch(DatabaseIntent.OpenSqlConsole()) },
                contentDescription = "New SQL console tab",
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
                enabled = state.selectedProfile != null && !state.isBusy,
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
                icon = Icons.Default.Delete,
                onClick = { pendingDeleteProfile = state.selectedProfile },
                contentDescription = "Delete connection",
                enabled = state.selectedProfile != null && !state.isBusy,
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
                    Text("Connect to PostgreSQL or StarRocks", color = LocalIntelliJColors.current.textSecondary)
                    IntelliJButton("Add connection", onClick = addConnection, style = ButtonStyle.PRIMARY)
                }
            } else {
                ConnectionList(
                    state = state,
                    height = connectionsHeight,
                    dispatch = dispatch,
                    onEdit = { profile ->
                        dispatch(DatabaseIntent.ClearDialogTestState)
                        dialogRequest = ConnectionDialogRequest(profile, isNew = false)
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
                DatabaseSchemaTree(
                    profile = state.selectedProfile,
                    schemas = state.schemas,
                    filter = state.schemaFilter,
                    includeSystemSchemas = state.includeSystemSchemas,
                    isLoading = state.operation == DatabaseOperation.INTROSPECTING,
                    dispatch = dispatch,
                    modifier = Modifier.weight(1f),
                )
            }
            state.error?.let { error ->
                DatabaseErrorBanner(
                    message = error,
                    showPasswordAction = state.isAuthError && state.selectedProfile != null,
                    onRequestPassword = {
                        dispatch(DatabaseIntent.RequestPasswordPrompt(PendingDatabaseAction.REFRESH_SCHEMA))
                    },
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
private fun ConnectionToolbar(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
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
        if (state.isBusy) {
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
    isLoading: Boolean,
    dispatch: (DatabaseIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(profile?.id) { mutableStateOf(setOf<String>()) }
    val filteredSchemas = remember(schemas, filter) { filterSchemas(schemas, filter) }
    val effectiveExpanded =
        remember(filteredSchemas, expanded, filter) {
            if (filter.isNotBlank()) {
                buildSet {
                    filteredSchemas.forEach { schema ->
                        val schemaKey = SchemaTreeNode.schemaKey(schema)
                        add(schemaKey)
                        schema.tables.forEach { table ->
                            add(SchemaTreeNode.tableKey(schemaKey, table))
                        }
                    }
                }
            } else {
                expanded
            }
        }
    val nodes = remember(filteredSchemas, effectiveExpanded) { flattenSchemaTree(filteredSchemas, effectiveExpanded) }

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
                    placeholder = "Filter objects…",
                    modifier = Modifier.weight(1f),
                )
                IntelliJCheckbox(
                    checked = includeSystemSchemas,
                    onCheckedChange = { dispatch(DatabaseIntent.ToggleSystemSchemas(it)) },
                    label = "Sys",
                )
            }
        }

        when {
            isLoading -> {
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
                        if (profile.dialect == DatabaseDialect.STARROCKS) {
                            "Click Load to browse StarRocks catalog databases and tables."
                        } else {
                            "Click Load to browse PostgreSQL schemas and tables."
                        },
                    modifier = Modifier.weight(1f),
                )
            }

            nodes.isEmpty() -> {
                EmptyNavigatorMessage(
                    text = "No database objects match \"$filter\".",
                    modifier = Modifier.weight(1f),
                )
            }

            else -> {
                val listState = rememberLazyListState()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(nodes, key = { it.key }) { node ->
                            SchemaTreeRow(
                                node = node,
                                dialect = profile.dialect,
                                expanded = node.key in effectiveExpanded,
                                onToggle = {
                                    expanded =
                                        if (node.key in expanded) expanded - node.key else expanded + node.key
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
    onPreviewTable: (DatabaseSchema, DatabaseTable) -> Unit,
    onInspectDdl: (DatabaseSchema, DatabaseTable) -> Unit,
    onCopyQualifiedName: (String) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val colors = LocalIntelliJColors.current

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.databaseSchemaRowHeight.dp)
                .background(if (isHovered) colors.treeHoverBackground else Color.Transparent)
                .hoverable(interactionSource)
                .clickable(enabled = node.expandable, onClick = onToggle)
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
            if (isHovered) {
                ToolWindowButton(
                    icon = Icons.Default.PlayArrow,
                    onClick = { onPreviewTable(node.schema, node.table) },
                    contentDescription = "Preview 100 rows from ${node.table.name}",
                )
                ToolWindowButton(
                    icon = Icons.Default.Code,
                    onClick = { onInspectDdl(node.schema, node.table) },
                    contentDescription = "Inspect DDL for ${node.table.name}",
                )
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

    Column(modifier = modifier.fillMaxSize().background(colors.background)) {
        // Console context & actions bar
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.profiles.isNotEmpty() && state.selectedProfile != null) {
                IntelliJDropdown(
                    selectedItem = state.selectedProfile!!,
                    items = state.profiles,
                    onItemSelected = { dispatch(DatabaseIntent.SelectProfile(it.id)) },
                    itemToString = { "[${it.dialect.shortBadge}] ${it.name}" },
                    modifier = Modifier.width(Dimensions.databaseProfilePickerWidth.dp),
                )
            } else {
                Text(
                    text = "No connection selected",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                )
            }

            IntelliJDropdown(
                selectedItem = state.rowLimit,
                items = ROW_LIMIT_OPTIONS,
                onItemSelected = { dispatch(DatabaseIntent.UpdateRowLimit(it)) },
                itemToString = { "Limit $it" },
                modifier = Modifier.width(Dimensions.databaseRowLimitDropdownWidth.dp),
            )

            if (state.queryHistory.isNotEmpty()) {
                IntelliJDropdown(
                    selectedItem = state.queryHistory.first(),
                    items = state.queryHistory,
                    onItemSelected = { dispatch(DatabaseIntent.UpdateQuery(it)) },
                    itemToString = { sql ->
                        val singleLine = sql.replace('\n', ' ').trim()
                        if (singleLine.length <= HISTORY_PREVIEW_CHARS) {
                            singleLine
                        } else {
                            singleLine.take(HISTORY_PREVIEW_CHARS) + "…"
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            IntelliJButton(
                text = if (state.operation == DatabaseOperation.EXECUTING) "Running…" else "Run",
                onClick = { dispatch(DatabaseIntent.ExecuteQuery) },
                style = ButtonStyle.PRIMARY,
                enabled = state.selectedProfile != null && !state.isBusy && state.query.isNotBlank(),
                icon = Icons.Default.PlayArrow,
            )
            IntelliJButton(
                text = "Explain",
                onClick = { dispatch(DatabaseIntent.ExplainQuery) },
                enabled = state.selectedProfile != null && !state.isBusy && state.query.isNotBlank(),
            )
            if (state.isBusy) {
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
                enabled = state.result != null || state.error != null,
            )
        }

        // SQL input with Cmd/Ctrl+Enter execution shortcut
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            IntelliJTextField(
                value = state.query,
                onValueChange = { dispatch(DatabaseIntent.UpdateQuery(it)) },
                placeholder = "Enter SQL statement (Cmd/Ctrl+Enter to run)",
                singleLine = false,
                inputModifier =
                    Modifier.onPreviewKeyEvent { keyEvent ->
                        val isRunShortcut =
                            keyEvent.type == KeyEventType.KeyDown &&
                                keyEvent.key == Key.Enter &&
                                (keyEvent.isMetaPressed || keyEvent.isCtrlPressed)
                        if (isRunShortcut && state.selectedProfile != null && !state.isBusy &&
                            state.query.isNotBlank()
                        ) {
                            dispatch(DatabaseIntent.ExecuteQuery)
                            true
                        } else {
                            false
                        }
                    },
                modifier = Modifier.fillMaxWidth().height(Dimensions.databaseQueryEditorHeight.dp),
            )
        }

        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.editorGuideWidth.dp)
                    .background(colors.divider),
        )

        state.error?.let { error ->
            DatabaseErrorBanner(
                message = error,
                showPasswordAction = state.isAuthError && state.selectedProfile != null,
                onRequestPassword = {
                    dispatch(DatabaseIntent.RequestPasswordPrompt(PendingDatabaseAction.EXECUTE_QUERY))
                },
                compact = false,
            )
        }

        state.result?.let { result ->
            QueryResultGrid(
                result = result,
                rowLimit = state.rowLimit,
                modifier = Modifier.weight(1f),
            )
        } ?: Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text =
                    if (state.operation == DatabaseOperation.EXECUTING) {
                        "Executing query…"
                    } else {
                        "Run a query (Cmd/Ctrl+Enter) or preview a table from the Database explorer."
                    },
                color = colors.textMuted,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun DatabaseErrorBanner(
    message: String,
    showPasswordAction: Boolean,
    onRequestPassword: () -> Unit,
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
        if (showPasswordAction) {
            IntelliJButton(
                text = "Password",
                onClick = onRequestPassword,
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
private fun QueryResultGrid(
    result: DatabaseQueryResult,
    rowLimit: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    var selectedCell by remember(result) { mutableStateOf<SelectedCell?>(null) }

    Column(modifier = modifier.fillMaxWidth()) {
        // Result status strip + CSV copy
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val status =
                if (result.columns.isEmpty()) {
                    "${result.affectedRows ?: 0} rows affected · ${result.elapsedMillis} ms"
                } else {
                    val limitNote = if (result.truncated) " (limited at $rowLimit)" else ""
                    "${result.rows.size} rows$limitNote · ${result.columns.size} cols · ${result.elapsedMillis} ms"
                }
            Text(
                text = status,
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontFamily = JetaProgFonts.codeFont,
                modifier = Modifier.weight(1f),
            )
            if (result.columns.isNotEmpty()) {
                IntelliJButton(
                    text = "Copy CSV",
                    onClick = { copyToClipboard(resultToCsv(result)) },
                    icon = Icons.Default.ContentCopy,
                )
            }
        }

        result.warnings.forEach { warning ->
            InlineStatus(warning, colors.warning)
        }

        if (result.columns.isNotEmpty()) {
            val columnWidths = remember(result) { computeColumnWidths(result) }
            val horizontalScroll = rememberScrollState()
            val listState = rememberLazyListState()

            Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Sticky 2-line column header synchronized horizontally with rows
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(horizontalScroll)
                            .background(colors.surfaceContainer),
                ) {
                    RowNumberCell(text = "#", header = true)
                    result.columns.forEachIndexed { colIndex, column ->
                        HeaderResultCell(
                            label = column.label,
                            typeName = column.typeName,
                            width = columnWidths[colIndex],
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().horizontalScroll(horizontalScroll),
                    ) {
                        itemsIndexed(result.rows) { rowIndex, row ->
                            val rowBg =
                                if (rowIndex % 2 == 1) {
                                    colors.surface.copy(alpha = 0.55f)
                                } else {
                                    Color.Transparent
                                }
                            Row(modifier = Modifier.background(rowBg)) {
                                RowNumberCell(text = (rowIndex + 1).toString(), header = false)
                                row.forEachIndexed { colIndex, value ->
                                    val column = result.columns.getOrNull(colIndex)
                                    val isSelected =
                                        selectedCell?.rowIndex == rowIndex && selectedCell?.columnIndex == colIndex
                                    DataResultCell(
                                        value = value,
                                        width = columnWidths[colIndex],
                                        selected = isSelected,
                                        onClick = {
                                            if (column != null) {
                                                selectedCell =
                                                    SelectedCell(
                                                        rowIndex = rowIndex,
                                                        columnIndex = colIndex,
                                                        columnLabel = column.label,
                                                        columnType = column.typeName,
                                                        value = value,
                                                    )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(listState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                    HorizontalScrollbar(
                        adapter = rememberScrollbarAdapter(horizontalScroll),
                        modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
                    )
                }
            }

            selectedCell?.let { cell ->
                CellInspectorBar(
                    cell = cell,
                    onCopy = { copyToClipboard(cell.value ?: "NULL") },
                    onDismiss = { selectedCell = null },
                )
            }
        }
    }
}

@Composable
private fun RowNumberCell(
    text: String,
    header: Boolean,
) {
    val colors = LocalIntelliJColors.current
    Box(
        modifier =
            Modifier
                .width(Dimensions.databaseResultRowNumberWidth.dp)
                .height(
                    if (header) {
                        Dimensions.databaseResultHeaderHeight.dp
                    } else {
                        Dimensions.databaseResultRowHeight.dp
                    },
                ).border(Dimensions.editorGuideWidth.dp, colors.borderSubtle)
                .padding(horizontal = Spacing.xs.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = text,
            color = colors.textMuted,
            fontSize = 10.sp,
            fontFamily = JetaProgFonts.codeFont,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

@Composable
private fun HeaderResultCell(
    label: String,
    typeName: String,
    width: Dp,
) {
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            Modifier
                .width(width)
                .height(Dimensions.databaseResultHeaderHeight.dp)
                .border(Dimensions.editorGuideWidth.dp, colors.borderSubtle)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = colors.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = typeName,
            color = colors.textMuted,
            fontSize = 10.sp,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DataResultCell(
    value: String?,
    width: Dp,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val background =
        when {
            selected -> colors.treeSelectionBackground
            isHovered -> colors.treeHoverBackground
            else -> Color.Transparent
        }

    Box(
        modifier =
            Modifier
                .width(width)
                .height(Dimensions.databaseResultRowHeight.dp)
                .background(background)
                .border(
                    Dimensions.editorGuideWidth.dp,
                    if (selected) colors.accent else colors.borderSubtle,
                ).hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = Spacing.sm.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value == null) {
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                        .background(colors.surfaceContainer)
                        .padding(horizontal = Spacing.xs.dp),
            ) {
                Text(
                    text = "NULL",
                    color = colors.textMuted,
                    fontSize = 10.sp,
                    fontStyle = FontStyle.Italic,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = 1,
                )
            }
        } else {
            Text(
                text = value.replace('\n', ' '),
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CellInspectorBar(
    cell: SelectedCell,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.databaseCellInspectorHeight.dp)
                .background(colors.surfaceElevated)
                .border(Dimensions.editorGuideWidth.dp, colors.divider)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text(
                text = "Row ${cell.rowIndex + 1} · ${cell.columnLabel} (${cell.columnType})",
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = JetaProgFonts.codeFont,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ToolWindowButton(
                icon = Icons.Default.ContentCopy,
                onClick = onCopy,
                contentDescription = "Copy cell value",
            )
            ToolWindowButton(
                icon = Icons.Default.Close,
                onClick = onDismiss,
                contentDescription = "Close cell inspector",
            )
        }
        SelectionContainer(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = cell.value ?: "NULL",
                color = if (cell.value == null) colors.textMuted else colors.textPrimary,
                fontSize = 11.sp,
                fontStyle = if (cell.value == null) FontStyle.Italic else FontStyle.Normal,
                fontFamily = JetaProgFonts.codeFont,
            )
        }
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
private fun InlineStatus(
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
                        val matchingColumns = table.columns.filter { it.name.contains(needle, ignoreCase = true) }
                        if (matchingColumns.isNotEmpty()) table.copy(columns = matchingColumns) else null
                    }
                }
            if (matchingTables.isNotEmpty()) schema.copy(tables = matchingTables) else null
        }
    }
}

private fun flattenSchemaTree(
    schemas: List<DatabaseSchema>,
    expanded: Set<String>,
): List<SchemaTreeNode> =
    buildList {
        schemas.forEach { schema ->
            val schemaNode = SchemaTreeNode.SchemaNode(schema)
            add(schemaNode)
            if (schemaNode.key in expanded) {
                schema.tables.forEach { table ->
                    val tableNode = SchemaTreeNode.TableNode(schema, schemaNode.key, table)
                    add(tableNode)
                    if (tableNode.key in expanded) {
                        table.columns.forEach { column -> add(SchemaTreeNode.ColumnNode(tableNode.key, column)) }
                    }
                }
            }
        }
    }

private fun compactTableType(rawType: String): String =
    when (rawType.uppercase()) {
        "MATERIALIZED VIEW" -> "mv"
        "PARTITIONED TABLE" -> "part"
        "FOREIGN TABLE" -> "ext"
        "VIEW" -> "view"
        else -> "tbl"
    }

private fun computeColumnWidths(result: DatabaseQueryResult): List<Dp> {
    val sampleRows = result.rows.take(COLUMN_WIDTH_SAMPLE_ROWS)
    return result.columns.mapIndexed { index, column ->
        val headerChars = maxOf(column.label.length, column.typeName.length)
        val dataChars =
            sampleRows.maxOfOrNull { row ->
                row.getOrNull(index)?.substringBefore('\n')?.length ?: NULL_LABEL_LENGTH
            } ?: 0
        val estimatedDp = (maxOf(headerChars, dataChars) * CHAR_WIDTH_DP + CELL_HORIZONTAL_PADDING_DP)
        estimatedDp
            .coerceIn(Dimensions.databaseResultCellMinWidth, Dimensions.databaseResultCellMaxWidth)
            .dp
    }
}

internal fun resultToCsv(result: DatabaseQueryResult): String =
    buildString {
        appendLine(result.columns.joinToString(",") { escapeCsv(it.label) })
        result.rows.forEach { row ->
            appendLine(row.joinToString(",") { value -> if (value == null) "" else escapeCsv(value) })
        }
    }.trimEnd()

private fun escapeCsv(value: String): String =
    if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
        "\"${value.replace("\"", "\"\"")}\""
    } else {
        value
    }

private fun copyToClipboard(text: String) {
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}

private const val HISTORY_PREVIEW_CHARS = 48
private const val COLUMN_WIDTH_SAMPLE_ROWS = 50
private const val CHAR_WIDTH_DP = 8
private const val CELL_HORIZONTAL_PADDING_DP = 24
private const val NULL_LABEL_LENGTH = 4
