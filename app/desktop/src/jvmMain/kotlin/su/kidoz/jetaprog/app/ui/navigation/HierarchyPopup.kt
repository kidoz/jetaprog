package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.NavigationPopupPosition
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationTarget

/** Load another level only when requested, so recursive calls never expand automatically. */
@Composable
internal fun HierarchyPopup(
    page: HierarchyPage,
    modifier: Modifier = Modifier,
    projectPath: String = "",
    onIntent: (NavigationIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val all = remember(page) { page.impact ?: page.root?.edges().orEmpty() }
    var sites by remember(page) { mutableStateOf<HierarchyEdge?>(null) }
    var language by remember(page) { mutableStateOf<String?>(null) }
    var relation by remember(page) { mutableStateOf<String?>(null) }
    var evidence by remember(page) { mutableStateOf<String?>(null) }
    val modules = page.mode == HierarchyMode.DEPENDENTS || page.mode == HierarchyMode.IMPORTS
    val nodes =
        remember(all, sites, language, relation, evidence) {
            sites?.sites(page.mode) ?: all.filter {
                (language == null || it.language() == language) &&
                    (relation == null || it.node.relation(page.mode) == relation) &&
                    (evidence == null || it.origin() == evidence)
            }
        }
    var selected by remember(page, nodes) { mutableIntStateOf(0) }
    val edge = nodes.getOrNull(selected)
    val target = edge?.node?.target
    val title =
        when {
            sites != null -> "Call sites"
            page.impact != null -> "Impact"
            modules -> "Module dependencies"
            page.mode == HierarchyMode.TYPES -> "Type Hierarchy"
            else -> "Call Hierarchy"
        }

    fun back() {
        if (sites != null) {
            sites = null
        } else if (page.previous != null) {
            onIntent(NavigationIntent.HierarchyBack)
        }
    }

    fun activate(symbol: NavigationTarget) {
        if (page.root?.chooseRoot == true) {
            onIntent(NavigationIntent.ExploreHierarchy(symbol))
        } else {
            onIntent(NavigationIntent.OpenHierarchyTarget(symbol))
        }
    }

    Popup(
        popupPositionProvider = NavigationPopupPosition,
        onDismissRequest = { onIntent(NavigationIntent.HideHierarchy) },
        properties = PopupProperties(focusable = true),
    ) {
        LaunchedEffect(page) { focus.requestFocus() }
        LaunchedEffect(page, nodes, selected) { if (nodes.isNotEmpty()) list.revealSelection(selected) }
        Column(
            modifier
                .padding(Spacing.sm.dp)
                .width(Dimensions.popupUsagesWidth.dp)
                .popupChrome()
                .focusRequester(focus)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.Escape -> {
                            onIntent(NavigationIntent.HideHierarchy)
                        }

                        Key.DirectionLeft -> {
                            back()
                        }

                        Key.DirectionUp -> {
                            selected = (selected - 1).coerceAtLeast(0)
                        }

                        Key.DirectionDown -> {
                            if (selected < nodes.lastIndex) selected++
                        }

                        Key.DirectionRight -> {
                            if (sites ==
                                null
                            ) {
                                target?.let { onIntent(NavigationIntent.ExploreHierarchy(it)) }
                            }
                        }

                        Key.Enter, Key.NumPadEnter -> {
                            target?.let(::activate)
                        }

                        else -> {
                            return@onKeyEvent false
                        }
                    }
                    true
                }.focusable(),
        ) {
            Row(
                Modifier.fillMaxWidth().background(colors.surfaceElevated).padding(Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (page.previous != null || sites != null) {
                    IntelliJButton("Back", ::back)
                }
                Text(
                    when {
                        page.root?.chooseRoot == true -> "Choose a symbol"
                        page.root?.approximate == true -> "$title · ${page.root.target.name} (syntax matches)"
                        else -> page.root?.let { "$title · ${it.target.name}" } ?: title
                    },
                    modifier = Modifier.weight(1f),
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val path = page.root?.target?.filePath ?: page.sourcePath
                if (!modules && sites == null && !page.root.isChooser() && path.isScript()) {
                    IntelliJButton("Modules", { onIntent(NavigationIntent.ShowModules) })
                }
                if (sites == null && page.mode != HierarchyMode.TYPES && page.root != null && !page.root.chooseRoot) {
                    IntelliJButton(
                        when (page.mode) {
                            HierarchyMode.IMPORTS -> "Show dependents"
                            HierarchyMode.DEPENDENTS -> "Show imports"
                            HierarchyMode.CALLERS -> "Show callees"
                            else -> "Show callers"
                        },
                        { onIntent(NavigationIntent.ToggleCallDirection) },
                    )
                }
            }
            if (sites == null && page.impact != null) {
                Row(
                    Modifier.fillMaxWidth().padding(Spacing.sm.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Filter("Languages", all.map { it.language() }, language) { language = it }
                    Filter("Relations", all.map { it.node.relation(page.mode) }, relation) { relation = it }
                    Filter("Evidence", all.map { it.origin() }, evidence) { evidence = it }
                    Text(
                        listOfNotNull(page.message, "${nodes.size} of ${all.size} edges").joinToString(" · "),
                        fontSize = 11.sp,
                        color = colors.textSecondary,
                    )
                }
            }
            if (nodes.isEmpty()) {
                Text(
                    if (all.isNotEmpty()) {
                        "No matches for these filters"
                    } else {
                        page.message ?: if (page.root == null) "Loading hierarchy…" else page.mode.emptyMessage()
                    },
                    modifier = Modifier.padding(Spacing.lg.dp),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = Dimensions.popupListMaxHeight.dp),
                    state = list,
                ) {
                    itemsIndexed(nodes) { index, row ->
                        val node = row.node
                        PopupListRow(
                            selected = selected == index,
                            onClick = { activate(node.target) },
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        ) {
                            Text(
                                when {
                                    page.root?.chooseRoot == true -> "Symbol"
                                    sites != null -> "Site"
                                    page.impact != null -> "${row.depth} · ${node.relation(page.mode)}"
                                    else -> node.relation(page.mode)
                                },
                                color = colors.textLink,
                                fontSize = 11.sp,
                            )
                            Text(
                                when {
                                    sites != null -> {
                                        node.target.position.let {
                                            "Line ${it.line + 1}, column ${it.column + 1}"
                                        }
                                    }

                                    page.impact != null -> {
                                        "${row.parent.name} → ${node.target.name}"
                                    }

                                    node.callSites.size > 1 -> {
                                        "${node.target.name} · ${node.callSites.size} calls"
                                    }

                                    else -> {
                                        node.target.name
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                color = colors.textPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (page.impact != null && sites == null) {
                                Text(row.origin(), fontSize = 11.sp, color = colors.textMuted)
                            }
                            val file = searchResultPath(node.target.filePath, projectPath)
                            Text(
                                "$file:${node.target.position.line + 1}",
                                modifier = Modifier.weight(1f),
                                color = colors.textSecondary,
                                textAlign = TextAlign.End,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.StartEllipsis,
                            )
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(Spacing.sm.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        when {
                            page.root?.chooseRoot == true -> "Enter to choose   Esc to close"
                            sites != null -> "Enter to open   ← to go back"
                            else -> "Enter to open   → to explore   ← to go back"
                        },
                        modifier = Modifier.weight(1f),
                        color = colors.textMuted,
                        fontSize = 11.sp,
                    )
                    if (page.impact == null && sites == null && !page.root.isChooser()) {
                        IntelliJButton("Impact", { onIntent(NavigationIntent.ShowImpact) })
                    }
                    if (edge != null && edge.node.callSites.isNotEmpty()) {
                        IntelliJButton("Sites (${edge.node.callSites.size})", { sites = edge })
                    }
                    if (target != null && sites == null) {
                        IntelliJButton("Explore", { onIntent(NavigationIntent.ExploreHierarchy(target)) })
                    }
                }
            }
        }
    }
}

private fun HierarchyNode.relation(mode: HierarchyMode): String =
    when (mode) {
        HierarchyMode.CALLERS -> {
            "Caller"
        }

        HierarchyMode.CALLEES -> {
            "Callee"
        }

        HierarchyMode.IMPORTS -> {
            "Import"
        }

        HierarchyMode.DEPENDENTS -> {
            "Dependent"
        }

        HierarchyMode.TYPES -> {
            when {
                isImplementation -> "Implementation"
                target.kind.name in setOf("METHOD", "FUNCTION", "PROPERTY") -> if (isSupertype) "Super" else "Override"
                isSupertype -> "Supertype"
                else -> "Subtype"
            }
        }
    }

private fun HierarchyMode.emptyMessage(): String =
    when (this) {
        HierarchyMode.CALLERS -> "No callers found"
        HierarchyMode.CALLEES -> "No callees found"
        HierarchyMode.TYPES -> "No related types found"
        HierarchyMode.IMPORTS -> "No project imports found"
        HierarchyMode.DEPENDENTS -> "No project dependents found"
    }

private fun HierarchyNode?.isChooser(): Boolean = this?.chooseRoot == true

private fun String.isScript(): Boolean =
    substringAfterLast('.').lowercase() in
        setOf("js", "ts", "tsx", "jsx", "py", "pyi", "pyw", "mjs", "cjs", "mts", "cts")

private fun HierarchyEdge.origin(): String = if (approximate) "Syntax" else "Semantic"

private fun HierarchyEdge.language(): String =
    node.target.languageId.takeUnless { it == "unknown" }
        ?: node.target.filePath
            .substringAfterLast('.', "Other")
            .lowercase()

private fun HierarchyEdge.sites(mode: HierarchyMode): List<HierarchyEdge> {
    val caller = if (mode == HierarchyMode.CALLERS) node.target else parent
    return node.callSites.map { range ->
        copy(node = HierarchyNode(caller.copy(position = range.start, endPosition = range.end)))
    }
}

@Composable
private fun Filter(
    label: String,
    values: List<String>,
    selected: String?,
    change: (String?) -> Unit,
) {
    val options = values.distinct().sorted()
    if (options.size > 1) {
        IntelliJButton(selected ?: label, { change(options.getOrNull(options.indexOf(selected) + 1)) })
    }
}
