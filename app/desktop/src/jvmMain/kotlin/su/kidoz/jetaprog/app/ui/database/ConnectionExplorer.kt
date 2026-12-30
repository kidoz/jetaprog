package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.database.BrowseConnection
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.folder
import su.kidoz.jetaprog.app.database.matchesConnection
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseSchema

internal class ConnectionNavigation {
    var showAll by mutableStateOf(false)
    var query by mutableStateOf("")
    var expanded by mutableStateOf(emptySet<String>())
    var expandedObjects by mutableStateOf(emptyMap<String, Set<String>>())
    var closedFolders by mutableStateOf(emptySet<String>())
    val position = LazyListState()

    private val restored = mutableSetOf<String>()

    fun restore(layouts: Map<String, su.kidoz.jetaprog.app.database.DatabaseLayout>) {
        for ((id, layout) in layouts) {
            if (!restored.add(id)) continue
            if (layout.openBranch) expanded = expanded + id
            if (layout.branchObjects.isNotEmpty()) expandedObjects = expandedObjects + (id to layout.branchObjects)
        }
    }

    fun retain(profiles: Set<String>) {
        restored.retainAll(profiles)
        expanded = expanded.intersect(profiles)
        expandedObjects = expandedObjects.filterKeys { it in profiles }
        if (profiles.isEmpty()) {
            showAll = false
            query = ""
            closedFolders = emptySet()
        }
    }
}

private data class Branch(
    val profile: DatabaseConnectionProfile,
    val schemas: List<DatabaseSchema>,
)

private fun branches(
    state: DatabaseState,
    search: String,
) = state.profiles
    .mapNotNull { profile ->
        val schemas = state.schemasByProfileId[profile.id].orEmpty()
        if (profile.matchesConnection(search)) {
            Branch(profile, schemas)
        } else {
            filterSchemas(schemas, search).takeIf { it.isNotEmpty() }?.let { Branch(profile, it) }
        }
    }.map { branch ->
        val grouped =
            branch.schemas.map { schema ->
                if (schema.tables.any { it.isView }) {
                    schema.copy(
                        tables = schema.tables.sortedBy { it.isView },
                    )
                } else {
                    schema
                }
            }
        branch.copy(schemas = grouped)
    }.groupBy { it.profile.folder }
    .toSortedMap()

internal fun MutableList<IdeContextMenuItem>.explorerActions(
    state: DatabaseState,
    profile: DatabaseConnectionProfile,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val connected = profile.id in state.explorerSessions
    add(
        IdeContextMenuItem(
            if (connected) "Reconnect explorer" else "Connect explorer",
            { dispatch(DatabaseIntent.ConnectExplorer(profile)) },
            enabled = !state.isBusy,
        ),
    )
    if (connected) {
        add(
            IdeContextMenuItem(
                "Disconnect explorer",
                { dispatch(DatabaseIntent.DisconnectExplorer(profile)) },
                enabled = !state.isBusy,
            ),
        )
    }
}

@Composable
internal fun Modifier.treeNavigation(
    expanded: Boolean?,
    toggle: () -> Unit,
): Modifier {
    val manager = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionDown -> {
                manager.moveFocus(FocusDirection.Down)
            }

            Key.DirectionUp -> {
                manager.moveFocus(FocusDirection.Up)
            }

            Key.DirectionLeft, Key.DirectionRight -> {
                if (expanded == null) return@onPreviewKeyEvent false
                if (expanded == (event.key == Key.DirectionLeft)) toggle()
                true
            }

            else -> {
                false
            }
        }
    }
}

@Composable
internal fun ConnectionExplorer(
    state: DatabaseState,
    navigation: ConnectionNavigation,
    dispatch: (DatabaseIntent) -> Unit,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    val search = navigation.query.trim()
    val searching = search.isNotEmpty()
    val list = if (searching) remember(search) { LazyListState() } else navigation.position

    fun open(
        profile: DatabaseConnectionProfile,
        filter: String? = null,
    ) {
        dispatch(BrowseConnection(profile, filter = filter))
        navigation.showAll = false
    }
    val searchFocus = remember { FocusRequester() }
    val keymap = LocalKeymapManager.current
    val bindings = editorBindings()
    Column(
        modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown &&
                (keymap?.findAction(event) ?: bindings.findAction(event)) == EditorActions.FIND
            ) {
                searchFocus.requestFocus()
                true
            } else {
                false
            }
        },
    ) {
        IntelliJTextField(
            navigation.query,
            { navigation.query = it },
            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            placeholder = "Connections and loaded objects",
            inputModifier =
                Modifier.focusRequester(searchFocus).semantics {
                    contentDescription =
                        "Search all connections"
                },
            trailingContent = {
                if (navigation.query.isNotEmpty()) {
                    ToolWindowButton(
                        Icons.Default.Close,
                        { navigation.query = "" },
                        "Clear search",
                    )
                }
            },
        )
        if (state.isBusy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Working…", modifier = Modifier.weight(1f).padding(Spacing.sm.dp), color = colors.textSecondary)
                if (state.transactionStatus == null) {
                    IntelliJButton("Stop", { dispatch(DatabaseIntent.CancelOperation) })
                }
            }
        }
        val sections =
            key(state.profiles, state.schemasByProfileId, search) {
                produceState<Map<String, List<Branch>>?>(null) {
                    if (searching) delay(100)
                    value = withContext(Dispatchers.Default) { branches(state, search) }
                }.value
            }
        if (sections == null) {
            InlineStatus("Searching…", colors.textSecondary)
            return@Column
        }
        if (sections.isEmpty()) InlineStatus("No match in saved connections or loaded objects.", colors.textSecondary)
        var searchFolders by remember(search) { mutableStateOf(emptySet<String>()) }
        val closed = if (searching) searchFolders else navigation.closedFolders
        var hidden by remember(search) { mutableStateOf(emptySet<String>()) }
        var folded by remember(search) { mutableStateOf(emptyMap<String, Set<String>>()) }
        val toggles = if (searching) folded else navigation.expandedObjects
        val openIds = navigation.expanded
        val nodes =
            remember(sections, toggles, searching, openIds, hidden, closed) {
                sections.values
                    .flatten()
                    .filter {
                        it.profile.folder !in closed &&
                            if (searching) it.profile.id !in hidden else it.profile.id in openIds
                    }.associate { branch ->
                        val id = branch.profile.id
                        id to SchemaRows(branch.schemas, toggles[id].orEmpty(), searching, true)
                    }
            }
        Box(Modifier.weight(1f)) {
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                for ((folder, profiles) in sections) {
                    item(key = "folder:$folder") {
                        Disclosure("$folder · ${profiles.size}", folder !in closed, {
                            if (searching) {
                                searchFolders = closed.toggle(folder)
                            } else {
                                navigation.closedFolders =
                                    closed.toggle(folder)
                            }
                        })
                    }
                    if (folder in closed) continue
                    for (branch in profiles) {
                        val profile = branch.profile
                        val id = profile.id
                        val rows = nodes[id]
                        item(key = "profile:$id") {
                            val active = state.selectedProfileId == id
                            val status = state.loads[id]
                            val loaded = status != null || id in state.schemasByProfileId
                            val count = state.schemasByProfileId[id].orEmpty().sumOf { it.tables.size }
                            val objects =
                                when {
                                    status?.stale == true -> "Stale"
                                    status?.limited == true -> "Partial"
                                    !loaded -> "Not loaded"
                                    count == 1 -> "1 object"
                                    else -> "$count objects"
                                }
                            val label =
                                when {
                                    state.connectingExplorer == id -> {
                                        "Connecting…"
                                    }

                                    id in state.explorerSessions -> {
                                        val elapsed = state.connectMillis[id]?.let { " · $it ms to open" }.orEmpty()
                                        "Session open$elapsed · $objects"
                                    }

                                    id in state.explorerFailures -> {
                                        "Connection failed · $objects"
                                    }

                                    id in state.failedTests -> {
                                        "Check connection · $objects"
                                    }

                                    else -> {
                                        objects
                                    }
                                }
                            val toggle = {
                                if (searching) {
                                    hidden = hidden.toggle(id)
                                } else {
                                    navigation.expanded = openIds.toggle(id)
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().background(
                                    if (active) colors.treeSelectionBackground else Color.Transparent,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ToolWindowButton(
                                    if (rows == null) Icons.Default.ChevronRight else Icons.Default.ExpandMore,
                                    toggle,
                                    if (rows == null) "Expand ${profile.name}" else "Collapse ${profile.name}",
                                )
                                ConnectionAccent(profile)
                                Box(Modifier.padding(start = Spacing.xs.dp)) { DialectBadge(profile.dialect) }
                                Column(
                                    Modifier
                                        .weight(
                                            1f,
                                        ).focusOutline()
                                        .treeNavigation(rows != null, toggle)
                                        .semantics { stateDescription = if (rows == null) "Collapsed" else "Expanded" }
                                        .clickable { open(profile) }
                                        .padding(Spacing.xs.dp),
                                ) {
                                    Text(
                                        profile.workspaceName,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (active) colors.treeForeground else colors.textSecondary,
                                        fontSize = 11.sp,
                                    )
                                }
                                ConnectionLock(profile)
                                ToolWindowButton(
                                    Icons.Default.Refresh,
                                    {
                                        navigation.expanded = navigation.expanded + id
                                        hidden = hidden - id
                                        dispatch(BrowseConnection(profile, load = true))
                                    },
                                    if (loaded) "Refresh ${profile.name}" else "Load ${profile.name}",
                                    enabled = !state.isBusy,
                                )
                                DatabaseActions("Explorer actions for ${profile.name}") {
                                    explorerActions(state, profile, dispatch)
                                    add(
                                        IdeContextMenuItem("New console", {
                                            dispatch(DatabaseIntent.OpenSqlConsole(profile.id))
                                        }),
                                    )
                                }
                            }
                            if (rows != null && rows.size == 0) {
                                InlineStatus(
                                    if (loaded) "No objects in scope" else "Load objects to browse this connection.",
                                    colors.textSecondary,
                                )
                            }
                        }
                        if (rows == null) continue
                        items(rows.size, key = { "node:$id:${rows[it].key}" }) { index ->
                            val node = rows[index]
                            val table = node as? SchemaTreeNode.TableNode
                            if (table != null && profile.dialect.isSql && rows.startsGroup(index)) {
                                Text(
                                    if (table.table.isView) "Views" else "Tables",
                                    modifier =
                                        Modifier.padding(
                                            start = (Spacing.lg * (1 + node.depth)).dp,
                                            top = Spacing.xs.dp,
                                        ),
                                    fontSize = 11.sp,
                                    color = colors.textSecondary,
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth().padding(start = (Spacing.lg * (1 + node.depth)).dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (node.expandable) {
                                    Disclosure(node.label, rows.expanded(node.key), {
                                        val next = toggles + (id to toggles[id].orEmpty().toggle(node.key))
                                        if (searching) folded = next else navigation.expandedObjects = next
                                    }, Modifier.weight(1f), node)
                                } else {
                                    val inset = (Dimensions.iconSm + Spacing.sm).dp
                                    Box(Modifier.padding(start = inset)) { ObjectIcon(node) }
                                    Text(
                                        node.label,
                                        Modifier.weight(1f).padding(Spacing.xs.dp),
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (table != null) {
                                    ToolWindowButton(Icons.AutoMirrored.Filled.OpenInNew, {
                                        open(profile, table.table.name)
                                    }, "Reveal ${table.table.name} in ${profile.name}")
                                }
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

private fun Set<String>.toggle(key: String) = if (key in this) this - key else this + key

@Composable
internal fun ObjectIcon(
    node: SchemaTreeNode,
    favorite: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    val (icon, tint) =
        when {
            node is SchemaTreeNode.SchemaNode -> Icons.Default.Folder to colors.iconFolder
            node is SchemaTreeNode.ColumnNode -> Icons.Default.ViewColumn to colors.textMuted
            favorite -> Icons.Default.Star to colors.warning
            node is SchemaTreeNode.TableNode && node.table.isView -> Icons.AutoMirrored.Filled.ViewList to colors.info
            else -> Icons.Default.TableChart to colors.accent
        }
    Icon(icon, null, Modifier.size(Dimensions.iconSm.dp), tint)
}

@Composable
private fun Disclosure(
    label: String,
    open: Boolean,
    toggle: () -> Unit,
    modifier: Modifier = Modifier,
    node: SchemaTreeNode? = null,
) {
    val colors = LocalIntelliJColors.current
    Row(
        modifier
            .fillMaxWidth()
            .focusOutline()
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
            .treeNavigation(open, toggle)
            .clickable(onClick = toggle)
            .padding(Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (open) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
            null,
            Modifier.size(Dimensions.iconSm.dp),
            tint = colors.textSecondary,
        )
        if (node != null) ObjectIcon(node)
        Text(
            label,
            color = colors.textPrimary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
