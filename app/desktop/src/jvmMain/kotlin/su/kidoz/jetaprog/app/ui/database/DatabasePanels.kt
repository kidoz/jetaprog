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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseLayout
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.app.database.DatabaseStartup
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.ObjectAction
import su.kidoz.jetaprog.app.database.ObjectDraft
import su.kidoz.jetaprog.app.database.ObjectFolder
import su.kidoz.jetaprog.app.database.PendingDatabaseAction
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.database.extraFolders
import su.kidoz.jetaprog.app.database.snapshots
import su.kidoz.jetaprog.app.database.supportsDiagram
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.mcp.canShare
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.HorizontalDragHandle
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.SkeletonList
import su.kidoz.jetaprog.app.ui.components.ToolWindow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.coerceInDp
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.inputFrame
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseKeychain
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
    val workspace = LocalDatabaseWorkspace.current ?: remember { DatabaseWorkspace() }
    LaunchedEffect(workspace, state.layouts) { workspace.connections.restore(state.layouts) }
    val browseAll = workspace.connections.showAll && state.profiles.isNotEmpty()
    var customize by remember(state.selectedProfile) { mutableStateOf(false) }
    if (customize) DatabaseLayoutDialog(state, dispatch, workspace) { customize = false }
    var tools by remember(state.selectedProfile) { mutableStateOf(false) }
    if (tools) DatabaseAdminDialog(state, dispatch) { tools = false }
    var migrations by remember(state.selectedProfile) { mutableStateOf(false) }
    if (migrations) MigrationDialog(state, dispatch) { migrations = false }
    var compare by remember { mutableStateOf(false) }
    if (compare) SchemaComparisonDialog(state, dispatch) { compare = false }
    var pendingDeleteProfile by remember { mutableStateOf<DatabaseConnectionProfile?>(null) }
    var customHeight by remember { mutableStateOf<Dp?>(null) }
    val connectionsHeight =
        customHeight ?: minOf(
            Dimensions.databaseConnectionListHeight.dp,
            connectionRowHeight() * state.profiles.size.coerceAtLeast(1),
        )
    val canEdit = !state.isBusy && state.transaction == null
    val edit = { profile: DatabaseConnectionProfile ->
        dispatch(DatabaseIntent.ClearDialogTestState)
        dialogRequest = ConnectionDialogRequest(profile, isNew = false)
    }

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
            if (state.profiles.isNotEmpty()) {
                ToolWindowButton(
                    icon = if (browseAll) Icons.AutoMirrored.Filled.ArrowBack else Icons.Default.AccountTree,
                    onClick = { workspace.connections.showAll = !browseAll },
                    contentDescription = if (browseAll) "Back to selected connection" else "Browse all connections",
                )
            }
            ToolWindowButton(
                icon = Icons.Default.Add,
                onClick = addConnection,
                contentDescription = "Add connection",
                enabled = state.transaction == null && !state.isBusy,
            )
            state.selectedProfile?.let { profile ->
                DatabaseActions("Connection actions") {
                    add(IdeContextMenuItem("Manage connections…", { edit(profile) }, enabled = canEdit))
                    add(IdeContextMenuItem("Workspace layout…", { customize = true }))
                    if (profile.dialect.isSql) {
                        add(IdeContextMenuItem("Database tools…", { tools = true }))
                        add(IdeContextMenuItem("Compare schemas…", { compare = true }))
                        if (profile.dialect == DatabaseDialect.POSTGRESQL) {
                            add(IdeContextMenuItem("Project migrations…", { migrations = true }))
                        }
                    }
                    add(
                        IdeContextMenuItem(
                            "Test connection",
                            { dispatch(DatabaseIntent.TestConnection) },
                            enabled = !state.isBusy,
                        ),
                    )
                    explorerActions(state, profile, dispatch)
                    add(IdeContextMenuItem("Edit connection", { edit(profile) }, enabled = canEdit))
                    add(
                        IdeContextMenuItem("Duplicate without password", {
                            dispatch(DatabaseIntent.ClearDialogTestState)
                            dialogRequest =
                                ConnectionDialogRequest(
                                    profile.copy(
                                        id = DatabaseConnectionProfile.create().id,
                                        name = "${profile.name} copy",
                                    ),
                                    isNew = true,
                                )
                        }, enabled = canEdit),
                    )
                    if (profile.dialect == DatabaseDialect.POSTGRESQL || profile.dialect == DatabaseDialect.STARROCKS) {
                        val verb = if (state.includeSystemSchemas) "Exclude" else "Include"
                        val label = "$verb system schemas"
                        add(
                            IdeContextMenuItem(
                                label,
                                { dispatch(DatabaseIntent.ToggleSystemSchemas(!state.includeSystemSchemas)) },
                                enabled = !state.isBusy,
                            ),
                        )
                    }
                    add(
                        IdeContextMenuItem(
                            "Delete connection…",
                            { pendingDeleteProfile = profile },
                            enabled = canEdit,
                            isDestructive = true,
                            startsGroup = true,
                        ),
                    )
                }
            }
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
                        "Connect to a SQL database, MongoDB or Redis",
                        color = LocalIntelliJColors.current.textSecondary,
                    )
                    IntelliJButton("Add connection", onClick = addConnection, style = ButtonStyle.PRIMARY)
                }
            } else if (browseAll) {
                ConnectionExplorer(state, workspace.connections, dispatch, Modifier.weight(1f))
            } else {
                ConnectionList(
                    state = state,
                    height = connectionsHeight,
                    dispatch = dispatch,
                    canEdit = canEdit,
                    onEdit = edit,
                )
                HorizontalDragHandle(
                    onDelta = { delta ->
                        customHeight =
                            (connectionsHeight + delta).coerceInDp(
                                min = Dimensions.databaseConnectionListMinHeight.dp,
                                max = Dimensions.databaseConnectionListMaxHeight.dp,
                            )
                    },
                )
                ConnectionToolbar(state = state, dispatch = dispatch)
                val dialect = state.selectedProfile?.dialect
                val count = state.schemas.sumOf { it.tables.size }
                state.loads[state.selectedProfileId]?.let { load ->
                    val label =
                        when {
                            state.operation == DatabaseOperation.INTROSPECTING -> "Refreshing…"
                            load.stale -> "Stale"
                            load.limited -> "$count ${dialect.objectLabel()} · limit reached"
                            dialect?.isSql == false -> "$count ${dialect.objectLabel()} loaded"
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
                    workspace = workspace,
                    state = state,
                    profile = state.selectedProfile,
                    schemas = state.schemas,
                    filter = state.schemaFilter,
                    loaded = state.selectedProfileId in state.loads,
                    limited = state.loads[state.selectedProfileId]?.limited == true,
                    onScope = { state.selectedProfile?.let(edit) },
                    canEdit = canEdit,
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
            manager = state,
            onChoose = { chosen ->
                if (chosen == null) addConnection() else edit(chosen)
            },
            initialProfile = request.profile,
            isNew = request.isNew,
            hasStoredCredential = state.hasSessionCredential(request.profile.id),
            testState = state.dialogTestState,
            testing = state.operation == DatabaseOperation.TESTING,
            onTestConnection = { draft, credential, useEmpty ->
                dispatch(DatabaseIntent.TestProfileDraft(draft, credential, useEmptyCredential = useEmpty))
            },
            onClearTestState = { dispatch(DatabaseIntent.ClearDialogTestState) },
            onSave = { savedProfile, credential, clearCredential ->
                dispatch(DatabaseIntent.ClearDialogTestState)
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
private fun connectionRowHeight(): Dp =
    Dimensions.databaseConnectionRowHeight.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)

@Composable
private fun ConnectionList(
    state: DatabaseState,
    height: Dp,
    canEdit: Boolean,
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
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().selectableGroup()) {
                    items(state.profiles, key = { it.id }) { profile ->
                        ConnectionRow(
                            profile = profile,
                            selected = profile.id == state.selectedProfileId,
                            canEdit = canEdit,
                            tested = profile.id in state.connectionInfoByProfileId,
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
    canEdit: Boolean,
    tested: Boolean,
    access: DatabaseAccess?,
    hasSessionPassword: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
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
                .height(connectionRowHeight())
                .background(background)
                .hoverable(interactionSource)
                .onFocusChanged { focused = it.hasFocus }
                .focusOutline(colors.textLink)
                .semantics { stateDescription = "${profile.dialect.displayName}, ${profile.accessLabel()}" }
                .selectable(selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .width(Dimensions.databaseConnectionAccentWidth.dp)
                    .fillMaxHeight()
                    .background(
                        when {
                            profile.production -> colors.error
                            profile.environment.badge.isNotEmpty() -> environmentColor(profile.environment)
                            selected -> colors.treeSelectionAccent
                            else -> Color.Transparent
                        },
                    ),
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
                        text = profile.workspaceName,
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
                                    DatabaseAccess.SQL_READ -> "MCP SQL"
                                    DatabaseAccess.SQL_REVIEW -> "MCP SQL + review"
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
                            tint = if (selected) colors.treeForeground else colors.textSecondary,
                            modifier = Modifier.size(Dimensions.iconXs.dp),
                        )
                    }
                    if (tested) {
                        Box(
                            modifier =
                                Modifier
                                    .semantics { contentDescription = "Last test passed" }
                                    .size(Dimensions.databaseStatusDotSize.dp)
                                    .clip(CircleShape)
                                    .background(colors.success),
                        )
                    }
                }
                Text(
                    text = profile.targetSummary(),
                    color = if (selected) colors.treeForeground else colors.textSecondary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isHovered || focused) {
                ToolWindowButton(
                    icon = Icons.Default.Edit,
                    enabled = canEdit,
                    onClick = onEdit,
                    contentDescription = "Edit ${profile.name}",
                )
            }
        }
    }
}

@Composable
internal fun DialectBadge(dialect: DatabaseDialect) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val colors = LocalIntelliJColors.current
    val (bg, fg) =
        when (dialect) {
            DatabaseDialect.SQLSERVER, DatabaseDialect.ORACLE, DatabaseDialect.CLICKHOUSE,
            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB, DatabaseDialect.SQLITE,
            DatabaseDialect.POSTGRESQL,
            -> colors.infoMuted to colors.info

            DatabaseDialect.STARROCKS -> colors.warningMuted to colors.warning

            DatabaseDialect.MONGODB -> colors.successMuted to colors.success

            DatabaseDialect.REDIS -> colors.errorMuted to colors.error
        }
    Box(
        modifier =
            Modifier
                .width(Dimensions.databaseDialectBadgeWidth.dp * scale)
                .height(Dimensions.databaseDialectBadgeHeight.dp * scale)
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
    prominent: Boolean = false,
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
            fontSize = if (prominent) 11.sp else 9.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun DatabaseSharing(
    profile: DatabaseConnectionProfile,
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val startup = state.mcpStartup[profile.id]
    val active = state.mcpAccess[profile.id]
    val current = active ?: startup?.access
    val initial = state.mcpScopes[profile.id] ?: startup?.scope ?: DatabaseScope()
    val activity = state.mcpActivity?.takeIf { it.first == profile }?.second
    val refresh = { dispatch(DatabaseIntent.InspectMcpActivity(profile)) }
    val locked =
        active == null && startup?.needsPassword == true &&
            (startup.keychainId != null || !state.hasSessionCredential(profile.id))
    var rememberPassword by remember { mutableStateOf(startup?.keychainId != null) }
    var password by remember { mutableStateOf("") }
    var onOpen by remember { mutableStateOf(startup != null) }
    var rows by remember { mutableStateOf(current?.rows == true) }
    var writes by remember { mutableStateOf(current?.writes == true) }
    var sql by remember { mutableStateOf(current?.sql == true) }
    var objects by remember { mutableStateOf(initial.objects) }
    var ddl by remember { mutableStateOf(initial.migrations) }
    var section by remember { mutableStateOf("Permissions") }
    var rowLimit by remember { mutableStateOf(initial.maxRows.toString()) }
    var sizeLimit by remember { mutableStateOf(initial.maxKiB.toString()) }
    var deadline by remember { mutableStateOf(initial.timeoutSeconds.toString()) }
    val scope =
        DatabaseScope(
            objects,
            ddl && writes,
            rowLimit.toIntOrNull() ?: 0,
            sizeLimit.toIntOrNull() ?: 0,
            deadline.toIntOrNull() ?: 0,
        )
    val access =
        when {
            sql && writes -> DatabaseAccess.SQL_REVIEW
            sql -> DatabaseAccess.SQL_READ
            writes -> DatabaseAccess.REVIEW
            rows -> DatabaseAccess.READ
            else -> DatabaseAccess.METADATA
        }
    val canRestore = DatabaseStartup(access, scope, locked).allowed(profile)

    val canRemember =
        DatabaseKeychain.supported && onOpen && canRestore &&
            (startup?.needsPassword == true || state.hasSessionCredential(profile.id))

    fun apply(level: DatabaseAccess?) {
        val credential = if (locked && level != null) DatabaseCredential.fromPassword(password) else null
        val restore = level != null && onOpen && canRestore
        dispatch(
            DatabaseIntent.ShareWithMcp(
                profile,
                level,
                scope,
                restore,
                credential,
                rememberPassword = restore && canRemember && rememberPassword,
            ),
        )
        dismiss()
    }
    val colors = LocalIntelliJColors.current
    IntelliJDialog(dismiss, minWidth = Dimensions.dialogMinWidth.dp, maxWidth = Dimensions.dialogMinWidth.dp) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Spacing.xl.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Text("Share with MCP", color = colors.textPrimary)
            Text("${profile.name} · ${profile.targetSummary()}", color = colors.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                for (page in listOf("Permissions", "Limits", "Activity")) {
                    IntelliJButton(page, {
                        section = page
                        if (page == "Activity") refresh()
                    }, style = if (section == page) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY)
                }
            }
            if (section == "Activity") {
                DatabaseActivity(activity, refresh)
            } else if (section == "Limits") {
                Text(
                    "Limits apply to all MCP clients on this connection until sharing ends.",
                    color = colors.textSecondary,
                )
                DatabaseLimit("Rows per request or metadata page (1–200)", rowLimit) { rowLimit = it }
                DatabaseLimit("Result size in KiB (2–32)", sizeLimit) { sizeLimit = it }
                DatabaseLimit("Execution timeout in seconds (1–30)", deadline) { deadline = it }
            } else if (!profile.canShare()) {
                Text("Use Verify Full for remote connections before sharing.", color = colors.warning)
            } else {
                Text(
                    "Project clients can test this connection and inspect metadata until revoked or closed. Activity is logged locally.",
                    color = colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    fun preset(
                        change: Boolean,
                        migrate: Boolean,
                    ) {
                        rows = true
                        writes = change
                        ddl = migrate
                        sql = false
                    }
                    IntelliJButton("Read only", { preset(false, false) })
                    if (!profile.readOnly && profile.dialect != DatabaseDialect.CLICKHOUSE) {
                        IntelliJButton("Developer", { preset(true, false) })
                        if (profile.dialect == DatabaseDialect.POSTGRESQL) {
                            IntelliJButton("Administrator", { preset(true, true) })
                        }
                    }
                }
                Text("Allowed objects · blank allows all in scope", color = colors.textPrimary)
                IntelliJTextField(
                    value = objects,
                    onValueChange = {
                        objects = it
                        if (it.isNotBlank()) sql = false
                    },
                    placeholder = if (profile.dialect.isSql) "sales.orders, reporting.*" else "Comma-separated names",
                    inputModifier = Modifier.semantics { contentDescription = "Allowed database objects" },
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJCheckbox(
                    checked = rows,
                    onCheckedChange = {
                        rows = it
                        if (!it) {
                            writes = false
                            ddl = false
                            sql = false
                        }
                    },
                    label = if (profile.dialect == DatabaseDialect.REDIS) "Read keys and values" else "Read data",
                )
                if (profile.dialect.supportsReviewedSql) {
                    IntelliJCheckbox(
                        checked = sql,
                        onCheckedChange = { sql = it },
                        label = "Allow reviewed SELECT queries",
                        enabled = rows && objects.isBlank(),
                    )
                    if (sql) {
                        Text(
                            "Custom SQL can access all schemas allowed by this account. Use a restricted role.",
                            color = colors.warning,
                        )
                    }
                }
                if (!profile.readOnly && profile.dialect != DatabaseDialect.CLICKHOUSE) {
                    IntelliJCheckbox(
                        checked = writes,
                        onCheckedChange = {
                            writes = it
                            if (!it) ddl = false
                        },
                        label = "Allow changes after individual review",
                        enabled = rows,
                    )
                    if (writes && profile.dialect == DatabaseDialect.POSTGRESQL) {
                        IntelliJCheckbox(
                            checked = ddl,
                            onCheckedChange = { ddl = it },
                            label = "Allow reviewed migration execution",
                        )
                    }
                }
            }
            if (section == "Permissions" && profile.canShare()) {
                IntelliJCheckbox(
                    checked = onOpen && canRestore,
                    enabled = canRestore,
                    onCheckedChange = { onOpen = it },
                    label = "Share when this project opens",
                )
                if (canRemember) {
                    IntelliJCheckbox(
                        checked = rememberPassword,
                        onCheckedChange = { rememberPassword = it },
                        label = "Save password in macOS Keychain",
                    )
                }
                Text(
                    when {
                        profile.production -> {
                            "Production connections are shared for this session only."
                        }

                        sql || ddl -> {
                            "Custom SQL and migration execution are available for this session only."
                        }

                        objects.isBlank() -> {
                            "Specify allowed objects to enable sharing on open."
                        }

                        canRemember && rememberPassword -> {
                            "Project clients regain access. Revoke deletes the password."
                        }

                        onOpen -> {
                            "All project clients regain access. Passwords stay in memory until you quit."
                        }

                        else -> {
                            "Closing the project ends sharing. Revoke also clears saved permissions."
                        }
                    },
                    color = colors.textSecondary,
                )
                if (locked) {
                    @Suppress("DEPRECATION")
                    IntelliJTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = "Session password to resume sharing",
                        visualTransformation = PasswordVisualTransformation(),
                        inputModifier = Modifier.semantics { contentDescription = "MCP session password" },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (!scope.valid(profile, access)) {
                Text("Check allowed objects and operation limits.", color = colors.warning)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
                if (current != null) IntelliJButton("Revoke", { apply(null) })
                IntelliJButton("Cancel", dismiss)
                IntelliJButton(
                    when {
                        active != null -> "Update"
                        startup != null -> "Resume"
                        else -> "Share"
                    },
                    { apply(access) },
                    style = ButtonStyle.PRIMARY,
                    enabled = profile.canShare() && scope.valid(profile, access) && (!locked || password.isNotEmpty()),
                )
            }
        }
    }
}

@Composable
private fun DatabaseLimit(
    label: String,
    value: String,
    change: (String) -> Unit,
) {
    Text(label, color = LocalIntelliJColors.current.textPrimary)
    IntelliJTextField(
        value = value,
        onValueChange = { if (it.length <= 3 && it.all(Char::isDigit)) change(it) },
        inputModifier = Modifier.semantics { contentDescription = label },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DatabaseActivity(
    entries: List<String>?,
    refresh: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var filter by remember { mutableStateOf("") }
    val matches = entries.orEmpty().filter { it.contains(filter.trim(), ignoreCase = true) }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            value = filter,
            onValueChange = { filter = it },
            placeholder = "Filter by tool, outcome or time",
            inputModifier = Modifier.semantics { contentDescription = "Filter database activity" },
            modifier = Modifier.weight(1f),
        )
        IntelliJButton("Refresh log", refresh)
    }
    Text("Last 100 operations · UTC", color = colors.textSecondary)
    if (matches.isEmpty()) {
        Text(if (entries == null) "Loading activity…" else "No matching activity", color = colors.textSecondary)
    }
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = Dimensions.popupListMaxHeight.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        items(matches) { line ->
            SelectionContainer { Text(line, color = colors.textPrimary) }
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
        DatabaseSharing(profile, state, dispatch) { sharing = false }
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        IntelliJButton(
            text = if (profile?.id in state.loads) "Refresh" else "Load",
            onClick = { dispatch(DatabaseIntent.RefreshSchema) },
            enabled = state.selectedProfile != null && !state.isBusy,
        )
        IntelliJButton(
            text = "Console",
            onClick = { dispatch(DatabaseIntent.OpenSqlConsole()) },
            enabled = state.selectedProfile != null,
        )
        IntelliJButton(
            text =
                when {
                    access != null -> "MCP on"
                    profile?.id in state.mcpStartup -> "MCP paused"
                    else -> "MCP"
                },
            onClick = { sharing = true },
            enabled = profile != null,
        )
        if (profile != null && state.layouts[profile.id]?.hideConnect != true) {
            val connected = profile.id in state.explorerSessions
            ToolWindowButton(
                icon = if (connected) Icons.Default.LinkOff else Icons.Default.Link,
                onClick = {
                    if (connected) {
                        dispatch(DatabaseIntent.DisconnectExplorer(profile))
                    } else {
                        dispatch(DatabaseIntent.ConnectExplorer(profile))
                    }
                },
                contentDescription = if (connected) "Disconnect explorer" else "Connect explorer",
                enabled = !state.isBusy,
            )
        }
        if (state.isBusy && state.operation != DatabaseOperation.TRANSACTION) {
            ToolWindowButton(
                icon = Icons.Default.Cancel,
                onClick = { dispatch(DatabaseIntent.CancelOperation) },
                contentDescription = "Cancel database operation",
            )
        }
    }
    if (profile != null) {
        val status =
            when {
                state.connectingExplorer == profile.id -> "Connecting explorer…"
                state.testingProfile == profile.id -> "Testing connection…"
                profile.id in state.explorerFailures -> "Explorer connection failed"
                state.transaction?.profileId == profile.id -> "Connected · manual transaction"
                state.pendingPasswordPrompt?.profileId == profile.id -> "Authentication required"
                profile.id in state.failedTests -> "Last test failed · check connection settings"
                else -> null
            }
        if (status != null) InlineStatus(status, LocalIntelliJColors.current.textSecondary)
        if (profile.id in state.explorerFailures && !state.isBusy) {
            IntelliJButton("Retry explorer", { dispatch(DatabaseIntent.ConnectExplorer(profile)) })
        }
        state.explorerSessions[profile.id]?.let { server ->
            val details = "Explorer open · ${server.productName} ${server.productVersion}"
            val timing = state.connectMillis[profile.id]?.let { " · $it ms to open" }.orEmpty()
            InlineStatus(details + timing, LocalIntelliJColors.current.success)
        }
    }
    state.connectionInfo?.let { info ->
        InlineStatus(
            text =
                "Last test passed · ${info.productName} ${info.productVersion}" +
                    state.testDurations[profile?.id]?.let { " · $it ms" }.orEmpty(),
            color = LocalIntelliJColors.current.success,
        )
    }
}

private fun DatabaseDialect?.objectLabel(): String =
    when (this) {
        DatabaseDialect.MONGODB -> "collections"
        DatabaseDialect.REDIS -> "keys"
        else -> "objects"
    }

internal fun redisScanDraft(filter: String): String {
    val pattern =
        buildString {
            append('*')
            for (c in filter) {
                if (c in "*?[]\\") append('\\')
                append(c)
            }
            append('*')
        }
    return "SCAN 0 MATCH ${DatabaseDialect.REDIS.quoteIdentifier(pattern)}"
}

@Composable
private fun DatabaseSchemaTree(
    workspace: DatabaseWorkspace,
    state: DatabaseState,
    profile: DatabaseConnectionProfile?,
    schemas: List<DatabaseSchema>,
    filter: String,
    limited: Boolean,
    onScope: () -> Unit,
    canEdit: Boolean,
    loaded: Boolean,
    isLoading: Boolean,
    dispatch: (DatabaseIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val layout = state.layouts[profile?.id] ?: DatabaseLayout()
    val navigation =
        remember(profile?.id, layout.grouped, layout.startView) {
            workspace.explorer(profile, layout)
        }
    val view = navigation.view
    val search = remember { FocusRequester() }
    val bindings = editorBindings()
    val keymap = LocalKeymapManager.current
    var target by remember(profile) { mutableStateOf<TableStructure?>(null) }
    target?.let { SourceFilterDialog(state, it, null, dispatch) { target = null } }
    var draft by remember(profile) { mutableStateOf<ObjectDraft?>(null) }
    draft?.let { ObjectChangeDialog(state, it, dispatch) { draft = null } }
    val favorites = rememberFavorites(profile?.id)
    var expanded by navigation::expanded
    var collapsed by remember(profile?.id, filter, view) { mutableStateOf(setOf<String>()) }
    val searching = filter.isNotBlank()
    val toggles = if (searching) collapsed else expanded
    val visibleSchemas = remember(schemas, view, favorites.keys) { explorerObjects(schemas, view, favorites.keys) }
    val matches = remember(visibleSchemas, filter) { filterSchemas(visibleSchemas, filter) }
    val nodes =
        remember(matches, toggles, searching, view, profile) {
            val grouped = profile?.dialect?.takeIf { view == ExplorerView.GROUPED }
            SchemaRows(matches, toggles, searching, view != ExplorerView.ALL, grouped)
        }
    val originals =
        remember(schemas, searching, view) {
            if (searching) schemas.associateWithTables() else emptyMap()
        }
    val ownerIndices = remember(schemas) { schemas.indices.associateBy { SchemaTreeNode.schemaKey(schemas[it]) } }

    fun ownerFor(key: String) = ownerIndices[key]?.let(schemas::get)
    val focusManager = LocalFocusManager.current

    Column(
        modifier =
            modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                if (profile != null && event.type == KeyEventType.KeyDown &&
                    (keymap?.findAction(event) ?: bindings.findAction(event)) == EditorActions.FIND
                ) {
                    search.requestFocus()
                    true
                } else {
                    false
                }
            },
    ) {
        if (profile != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJTextField(
                    value = filter,
                    onValueChange = { dispatch(DatabaseIntent.UpdateSchemaFilter(it)) },
                    placeholder = "Filter loaded ${profile.dialect.objectLabel()}",
                    inputModifier =
                        Modifier
                            .focusRequester(search)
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
                DatabaseActions("Object view") {
                    ExplorerView.entries
                        .filter {
                            profile.dialect.isSql || it == ExplorerView.ALL ||
                                it == ExplorerView.FAVORITES
                        }.forEach { mode ->
                            add(IdeContextMenuItem(mode.title, { navigation.change(mode) }, enabled = mode != view))
                        }
                }
            }
            if (view != ExplorerView.ALL) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${view.title} · ${matches.sumOf { it.tables.size }}",
                        modifier = Modifier.weight(1f),
                        color = LocalIntelliJColors.current.textSecondary,
                    )
                    IntelliJButton("Show all", { navigation.change(ExplorerView.ALL) })
                }
            }
            if (favorites.failed) Text("Favorites are temporary.", color = LocalIntelliJColors.current.warning)
            if (loaded && profile.dialect.isSql && (limited || schemas.isEmpty())) {
                IntelliJButton(
                    "Change scope…",
                    onScope,
                    enabled = canEdit,
                    modifier = Modifier.padding(horizontal = Spacing.sm.dp),
                )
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
                            "Click Load to browse ${profile.dialect.displayName} schemas and tables."
                        },
                    modifier = Modifier.weight(1f),
                )
            }

            nodes.size == 0 || (!profile.dialect.isSql && schemas.all { it.tables.isEmpty() }) -> {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(Spacing.md.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    val count = schemas.sumOf { it.tables.size }
                    val objects = profile.dialect.objectLabel()
                    val message =
                        when {
                            view == ExplorerView.FAVORITES && visibleSchemas.isEmpty() -> {
                                "Use object actions to add favorites."
                            }

                            view != ExplorerView.ALL -> {
                                "No matches in ${view.title}."
                            }

                            !searching -> {
                                "No ${profile.dialect.objectLabel()} loaded."
                            }

                            limited || !profile.dialect.isSql -> {
                                "No match in $count loaded $objects."
                            }

                            else -> {
                                "No database objects match \"$filter\"."
                            }
                        }
                    Text(message, color = LocalIntelliJColors.current.textSecondary)
                    if (searching) IntelliJButton("Clear filter", { dispatch(DatabaseIntent.UpdateSchemaFilter("")) })
                    if (limited && profile.dialect == DatabaseDialect.REDIS) {
                        Text(
                            "Other keys may exist. SCAN uses a case-sensitive pattern. Review it before running.",
                            color = LocalIntelliJColors.current.textSecondary,
                        )
                        IntelliJButton("Prepare SCAN", {
                            dispatch(DatabaseIntent.OpenSqlConsole(profile.id, redisScanDraft(filter)))
                        })
                    }
                }
            }

            else -> {
                val listState = remember(navigation, filter, view) { navigation.position(view, filter) }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        // Filtered rows restart at the top and can reuse slots as the user types.
                        val rowKey: ((Int) -> Any)? = if (searching) null else { index -> nodes[index].key }
                        items(nodes.size, key = rowKey) { index ->
                            val row = nodes[index]
                            val node =
                                if (row is SchemaTreeNode.TableNode) {
                                    originals[row.key] ?: ownerFor(row.schemaKey)?.let {
                                        SchemaTreeNode.TableNode(it, row.schemaKey, row.table)
                                    } ?: row
                                } else {
                                    row
                                }
                            val table = node as? SchemaTreeNode.TableNode
                            val favoriteKey = table?.let { objectKey(it.schema, it.table) }
                            val toggle = {
                                val next = if (node.key in toggles) toggles - node.key else toggles + node.key
                                if (searching) collapsed = next else expanded = next
                            }
                            if (row is SchemaTreeNode.FolderNode) {
                                val owner = ownerFor(row.schemaKey) ?: row.schema
                                ExplorerFolder(
                                    state,
                                    profile,
                                    owner,
                                    row.folder,
                                    nodes.expanded(row.key),
                                    toggle,
                                    dispatch,
                                )
                                return@items
                            }
                            SchemaTreeRow(
                                onChange = { owner, selected, action ->
                                    val original = ownerFor(SchemaTreeNode.schemaKey(owner)) ?: owner
                                    draft = ObjectDraft(profile, original, selected, action)
                                },
                                layout = layout,
                                grouped = view == ExplorerView.GROUPED,
                                node = node,
                                favorite = favoriteKey in favorites.keys,
                                onFavorite = { favoriteKey?.let(favorites::toggle) },
                                canFavorite = favorites.loaded,
                                onFilter = {
                                    if (table != null) {
                                        target =
                                            TableStructure(
                                                profile,
                                                table.schema,
                                                table.table,
                                            )
                                    }
                                },
                                dialect = profile.dialect,
                                expanded = nodes.expanded(node.key),
                                onToggle = toggle,
                                onOpenConsole = { schema ->
                                    dispatch(DatabaseIntent.OpenSqlConsole(profile.id, schema = schema.name))
                                },
                                onPrepare = { command ->
                                    dispatch(DatabaseIntent.OpenSqlConsole(profile.id, command))
                                },
                                onDiagram = { schema, table ->
                                    val root = TableStructure(profile, schema, table, diagramFirst = true)
                                    dispatch(SqlIntent.Browse(listOf(root)))
                                },
                                onStructure = { schema, table ->
                                    dispatch(SqlIntent.Browse(listOf(TableStructure(profile, schema, table))))
                                },
                                onOpenTab = { schema, table ->
                                    dispatch(DatabaseIntent.PreviewTable(schema, table, keep = true))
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
    grouped: Boolean,
    layout: DatabaseLayout,
    favorite: Boolean,
    canFavorite: Boolean,
    onFavorite: () -> Unit,
    onFilter: () -> Unit,
    node: SchemaTreeNode,
    dialect: DatabaseDialect,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenConsole: (DatabaseSchema) -> Unit,
    onPrepare: (String) -> Unit,
    onDiagram: (DatabaseSchema, DatabaseTable) -> Unit,
    onStructure: (DatabaseSchema, DatabaseTable) -> Unit,
    onOpenTab: (DatabaseSchema, DatabaseTable) -> Unit,
    onChange: (DatabaseSchema, DatabaseTable?, ObjectAction) -> Unit,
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
            showActions = layout.actions || isHovered || focused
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
                    onClick = {
                        if (node is SchemaTreeNode.TableNode && !node.expandable) {
                            onPreviewTable(node.schema, node.table)
                        } else {
                            onToggle()
                        }
                    },
                )
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(
                    (Dimensions.databaseSchemaRowHeight + if (layout.roomy) Spacing.sm else 0).dp *
                        LocalDensity.current.fontScale.coerceAtLeast(1f),
                ).then(interaction)
                .padding(start = (Spacing.sm + node.depth * Spacing.md).dp, end = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        if (grouped && node.depth > 0) Spacer(Modifier.width(Spacing.md.dp))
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

        ObjectIcon(node, favorite)

        val displayLabel =
            when (node) {
                is SchemaTreeNode.FolderNode -> {
                    node.label
                }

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
                    if (layout.types) node.label else node.column.name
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
            var open by remember(node.key) { mutableStateOf(false) }
            if (showActions || open) {
                if (dialect.supportsDiagram && !node.schema.isSystem) {
                    DatabaseActions("Schema actions for ${node.schema.name}", { open = it }) {
                        add(IdeContextMenuItem("Create table…", { onChange(node.schema, null, ObjectAction.CREATE) }))
                    }
                }
                ToolWindowButton(
                    icon = Icons.Default.Terminal,
                    onClick = { onOpenConsole(node.schema) },
                    contentDescription = "Open console for ${node.schema.name}",
                )
            } else {
                Spacer(Modifier.width(Dimensions.compactActionSize.dp))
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
            val name = node.table.name
            var menuOpen by remember(node.key) { mutableStateOf(false) }
            val preview = if (dialect.isSql) "Preview 100 rows from $name" else "Preview $name"
            if (!layout.hidePreview) {
                ToolWindowButton(Icons.Default.PlayArrow, { onPreviewTable(node.schema, node.table) }, preview)
            }
            if (showActions || menuOpen) {
                DatabaseActions("Actions for $name", { menuOpen = it }) {
                    if (layout.hidePreview) {
                        add(IdeContextMenuItem(preview, { onPreviewTable(node.schema, node.table) }))
                    }
                    add(IdeContextMenuItem("Open in result tab", { onOpenTab(node.schema, node.table) }))
                    val star = if (favorite) "Remove from favorites" else "Add to favorites"
                    add(IdeContextMenuItem(star, onFavorite, enabled = canFavorite))
                    if (dialect.isSql) {
                        add(
                            IdeContextMenuItem(
                                "Filter at source…",
                                onFilter,
                                enabled = node.table.columns.isNotEmpty(),
                            ),
                        )
                        add(IdeContextMenuItem("Table structure…", { onStructure(node.schema, node.table) }))
                        if (dialect.supportsDiagram) {
                            add(IdeContextMenuItem("Schema diagram…", { onDiagram(node.schema, node.table) }))
                        }
                        if (dialect.supportsDiagram && node.table.type == "TABLE" && !node.schema.isSystem) {
                            for (action in ObjectAction.entries.drop(1)) {
                                add(
                                    IdeContextMenuItem(
                                        "${action.label}…",
                                        { onChange(node.schema, node.table, action) },
                                    ),
                                )
                            }
                        }
                        val inspect =
                            when {
                                dialect == DatabaseDialect.SQLSERVER || dialect == DatabaseDialect.ORACLE ||
                                    dialect == DatabaseDialect.CLICKHOUSE -> "Inspect columns"

                                dialect != DatabaseDialect.POSTGRESQL -> "Show create statement"

                                node.table.type.contains("VIEW", true) -> "View definition"

                                else -> "Inspect columns"
                            }
                        add(IdeContextMenuItem(inspect, { onInspectDdl(node.schema, node.table) }))
                    } else if (dialect == DatabaseDialect.MONGODB) {
                        val collection = dialect.quoteIdentifier(name)
                        add(
                            IdeContextMenuItem("Prepare find", {
                                onPrepare("""{"find": $collection, "filter": {}, "limit": 100}""")
                            }),
                        )
                        add(
                            IdeContextMenuItem("Prepare count", {
                                onPrepare("""{"count": $collection, "query": {}}""")
                            }),
                        )
                    } else if (dialect == DatabaseDialect.REDIS) {
                        val key = dialect.quoteIdentifier(name)
                        add(IdeContextMenuItem("Prepare TYPE", { onPrepare("TYPE $key") }))
                        add(IdeContextMenuItem("Prepare TTL", { onPrepare("TTL $key") }))
                    }
                    val copy = if (dialect.isSql) "Copy qualified name" else "Copy name"
                    add(
                        IdeContextMenuItem(copy, {
                            val fullName = dialect.qualifyTableName(node.schema, node.table)
                            onCopyQualifiedName(if (dialect.isSql) fullName else name)
                        }),
                    )
                }
            } else {
                Text(
                    text = compactTableType(node.table.type),
                    color = colors.textMuted,
                    fontSize = 10.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    modifier = Modifier.width(Dimensions.compactActionSize.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Full-width editor and bounded result grid for the bottom tool window.
 *
 * @param focusResults Request keyboard focus only on explicit Results navigation.
 * @param onFocusHandled Consume the request so later queries preserve editor focus.
 */
@Composable
public fun DatabaseQueryResultsPanel(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    modifier: Modifier = Modifier,
    focusResults: Boolean = false,
    onFocusHandled: () -> Unit = {},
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
        val workspace = LocalDatabaseWorkspace.current ?: remember { DatabaseWorkspace() }
        val memory = workspace.grid
        val view = workspace.current(run?.id, state.views(run))
        val grid = view == ResultView.RESULTS
        val liveIds = state.snapshots().map { it.run.id }.toSet() + state.run?.id
        LaunchedEffect(liveIds) { memory.retain(liveIds) }

        fun switch(next: ResultView) {
            workspace.show(run?.id, next)
        }
        val canRun =
            state.panelProfile != null && !state.isBusy && state.transaction == null && state.query.isNotBlank()
        var showInput by remember(state.run?.id, state.transaction?.token) {
            mutableStateOf(state.run == null && state.transaction == null)
        }
        val inputVisible by rememberUpdatedState(grid && showInput && state.transaction == null)
        val focus = remember { FocusRequester() }
        val fallback = if (shown?.columns.isNullOrEmpty()) Modifier.focusRequester(focus).focusGroup() else Modifier
        LaunchedEffect(focusResults, view) {
            if (focusResults && !grid) {
                switch(ResultView.RESULTS)
            } else if (focusResults) {
                focus.requestFocus()
                onFocusHandled()
            }
        }
        Column(Modifier.fillMaxSize().then(fallback)) {
            if (state.run != null || state.pinned != null || state.failedBatch != null ||
                !grid || (narrow && state.history.isNotEmpty())
            ) {
                ResultTabs(state, dispatch, grid && showInput, {
                    showInput = !grid || !showInput
                    switch(ResultView.RESULTS)
                }, { switch(ResultView.HISTORY) }, view, ::switch)
            }
            TransferStatus(state, dispatch)
            if (!grid) {
                androidx.compose.runtime.key(run?.id, view) {
                    WorkspaceDetails(view, workspace, state, run, shown, dispatch) { switch(ResultView.RESULTS) }
                }
                return@Column
            }
            if (showInput && state.transaction == null) {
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
                                    "[${it.dialect.shortBadge}] ${it.workspaceName}" +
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
                        IntelliJButton("History", { switch(ResultView.HISTORY) })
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
                    val placeholder =
                        if (sql) {
                            bindings.label(EditorActions.RUN_SQL)?.let { "SQL · $it to run" } ?: "Enter SQL statement"
                        } else {
                            "Enter a ${state.panelProfile?.dialect?.displayName} command"
                        }
                    var composition by remember { mutableStateOf<androidx.compose.ui.text.TextRange?>(null) }
                    var focused by remember { mutableStateOf(false) }
                    val inputHeight = if (compact) Dimensions.inputHeight else Dimensions.databaseQueryEditorHeight
                    // The controlled overload keeps the draft selection synchronous with Run and panel replacement.
                    @Suppress("DEPRECATION")
                    BasicTextField(
                        value = TextFieldValue(state.query, state.panelSelection, composition),
                        onValueChange = {
                            composition = it.composition
                            // BasicTextField collapses selection on blur, including disposal during a preview.
                            if (inputVisible && (focused || it.text != state.query)) {
                                dispatch(DatabaseIntent.UpdateQuery(it.text, it.selection))
                            }
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accent),
                        decorationBox = { inner ->
                            Box(
                                Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (state.query.isEmpty()) Text(placeholder, color = colors.textMuted)
                                inner()
                            }
                        },
                        singleLine = false,
                        modifier =
                            Modifier
                                .heightIn(max = inputHeight.dp)
                                .inputFrame(enabled = true)
                                .onFocusChanged { focused = it.isFocused }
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
                    focus = focus,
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

internal sealed interface SchemaTreeNode {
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

    class FolderNode(
        val schema: DatabaseSchema,
        val folder: ObjectFolder,
    ) : SchemaTreeNode {
        val schemaKey = SchemaTreeNode.schemaKey(schema)
        override val key = "folder:${folder.name}:$schemaKey"
        override val label = folder.label
        override val depth = 1
        override val expandable = true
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

private fun List<DatabaseSchema>.associateWithTables() =
    buildMap {
        for (schema in this@associateWithTables) {
            val key = SchemaTreeNode.schemaKey(schema)
            for (table in schema.tables) {
                val node = SchemaTreeNode.TableNode(schema, key, table)
                put(node.key, node)
            }
        }
    }

internal fun filterSchemas(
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
                    val name =
                        if ('.' in
                            needle
                        ) {
                            listOfNotNull(schema.catalog, schema.name, table.name).joinToString(".")
                        } else {
                            table.name
                        }
                    val tableMatches = name.contains(needle, ignoreCase = true)
                    if (tableMatches) {
                        table
                    } else {
                        val matchingColumns =
                            table.columns.filter { column ->
                                if ('.' in needle) {
                                    "$name.${column.name}".contains(needle, true)
                                } else {
                                    columnMatches.getOrPut(
                                        column.name,
                                    ) { column.name.contains(needle, ignoreCase = true) }
                                }
                            }
                        if (matchingColumns.isNotEmpty()) table.copy(columns = matchingColumns) else null
                    }
                }
            if (matchingTables.isNotEmpty()) schema.copy(tables = matchingTables) else null
        }
    }
}

/** Only store schema and table offsets. Column labels are built as they scroll into view. */
internal class SchemaRows(
    schemas: List<DatabaseSchema>,
    private val toggles: Set<String>,
    private val searching: Boolean,
    private val openSchemas: Boolean,
    grouped: DatabaseDialect? = null,
) {
    private class Header(
        val index: Int,
        val schema: DatabaseSchema,
        val table: DatabaseTable?,
        val folder: SchemaTreeNode.FolderNode? = null,
    )

    private val headers = mutableListOf<Header>()
    val size: Int

    init {
        var index = 0
        for (schema in schemas) {
            headers.add(Header(index++, schema, null))
            val key = SchemaTreeNode.schemaKey(schema)
            if (!expanded(key)) continue
            if (grouped != null && !searching) {
                for (folder in grouped.extraFolders()) {
                    headers.add(Header(index++, schema, null, SchemaTreeNode.FolderNode(schema, folder)))
                }
            }
            var lastView: Boolean? = null
            var visible = true
            for (table in schema.tables) {
                if (grouped != null && lastView != table.isView) {
                    lastView = table.isView
                    val group = if (table.isView) ObjectFolder.VIEWS else ObjectFolder.TABLES
                    val folder = SchemaTreeNode.FolderNode(schema, group)
                    headers.add(Header(index++, schema, null, folder))
                    visible = expanded(folder.key)
                }
                if (!visible) continue
                headers.add(Header(index++, schema, table))
                val open = if (toggles.isEmpty()) searching else expanded(SchemaTreeNode.tableKey(key, table))
                if (open) index += table.columns.size
            }
        }
        size = index
    }

    fun expanded(key: String): Boolean = (key in toggles) != (searching || (openSchemas && "/table:" !in key))

    fun startsGroup(index: Int): Boolean {
        val slot = headers.binarySearchBy(index) { it.index }
        return headers[slot - 1].table?.isView != headers[slot].table?.isView
    }

    operator fun get(index: Int): SchemaTreeNode {
        val slot = headers.binarySearchBy(index) { it.index }
        val header = headers[if (slot >= 0) slot else -slot - 2]
        header.folder?.let { return it }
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
