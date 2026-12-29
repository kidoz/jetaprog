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
    val nodes = page.root?.children.orEmpty()
    var selected by remember(page) { mutableIntStateOf(0) }
    val target = nodes.getOrNull(selected)?.target
    val title = if (page.mode == HierarchyMode.TYPES) "Type Hierarchy" else "Call Hierarchy"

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
        LaunchedEffect(page, selected) { if (nodes.isNotEmpty()) list.revealSelection(selected) }
        Column(
            modifier
                .padding(Spacing.sm.dp)
                .width(Dimensions.popupUsagesWidth.dp)
                .popupChrome()
                .focusRequester(focus)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.Escape -> onIntent(NavigationIntent.HideHierarchy)
                        Key.DirectionLeft -> if (page.previous != null) onIntent(NavigationIntent.HierarchyBack)
                        Key.DirectionUp -> selected = (selected - 1).coerceAtLeast(0)
                        Key.DirectionDown -> if (selected < nodes.lastIndex) selected++
                        Key.DirectionRight -> target?.let { onIntent(NavigationIntent.ExploreHierarchy(it)) }
                        Key.Enter, Key.NumPadEnter -> target?.let(::activate)
                        else -> return@onKeyEvent false
                    }
                    true
                }.focusable(),
        ) {
            Row(
                Modifier.fillMaxWidth().background(colors.surfaceElevated).padding(Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (page.previous != null) {
                    IntelliJButton("Back", { onIntent(NavigationIntent.HierarchyBack) })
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
                if (page.mode != HierarchyMode.TYPES && page.root != null && !page.root.chooseRoot) {
                    IntelliJButton(
                        if (page.mode == HierarchyMode.CALLERS) "Show callees" else "Show callers",
                        { onIntent(NavigationIntent.ToggleCallDirection) },
                    )
                }
            }
            if (nodes.isEmpty()) {
                Text(
                    page.message ?: if (page.root == null) "Loading hierarchy…" else page.mode.emptyMessage(),
                    modifier = Modifier.padding(Spacing.lg.dp),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = Dimensions.popupListMaxHeight.dp),
                    state = list,
                ) {
                    itemsIndexed(nodes) { index, node ->
                        PopupListRow(
                            selected = selected == index,
                            onClick = { activate(node.target) },
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        ) {
                            Text(
                                if (page.root?.chooseRoot == true) "Symbol" else node.relation(page.mode),
                                color = colors.textLink,
                                fontSize = 11.sp,
                            )
                            Text(
                                if (node.callSites.size >
                                    1
                                ) {
                                    "${node.target.name} · ${node.callSites.size} calls"
                                } else {
                                    node.target.name
                                },
                                modifier = Modifier.weight(1f),
                                color = colors.textPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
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
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (page.root?.chooseRoot == true) {
                            "Enter to choose   Esc to close"
                        } else {
                            "Enter to open   → to explore   ← to go back   Esc to close"
                        },
                        modifier = Modifier.weight(1f),
                        color = colors.textMuted,
                        fontSize = 11.sp,
                    )
                    if (target != null) {
                        IntelliJButton("Explore", { onIntent(NavigationIntent.ExploreHierarchy(target)) })
                    }
                }
            }
        }
    }
}

private fun HierarchyNode.relation(mode: HierarchyMode): String =
    when (mode) {
        HierarchyMode.CALLERS -> "Caller"
        HierarchyMode.CALLEES -> "Callee"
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
    }
