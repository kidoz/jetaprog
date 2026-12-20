package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.distinctTabNames
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Status choices for a breakpoint search, stored by identifier rather than display label. */
@Serializable
public enum class BreakpointStatusFilter(
    internal val label: String,
) {
    /** Enabled by the user, including muted or waiting markers. */
    ENABLED("Enabled"),

    /** Individually disabled by the user. */
    DISABLED("Disabled"),

    /** Waiting for a trigger. */
    WAITING("Waiting"),

    /** Activated by a trigger and verified. */
    ACTIVE("Active"),

    /** Verified by the current debug adapter. */
    VERIFIED("Verified"),

    /** Unverified in a live session. */
    UNVERIFIED("Unverified"),

    /** Temporarily muted in the debugger. */
    MUTED("Muted"),
}

/**
 * Reusable criteria for a breakpoint search. Null fields match all values.
 *
 * @property text Free text matched against locations, groups and status labels.
 * @property file Exact source file path.
 * @property group Exact group name, or an empty string for ungrouped markers.
 * @property status Live status to match.
 */
@Immutable
@Serializable
public data class BreakpointFilter(
    val text: String = "",
    val file: String? = null,
    val group: String? = null,
    val status: BreakpointStatusFilter? = null,
) {
    internal val hasFilters: Boolean get() = file != null || group != null || status != null
    internal val active: Boolean get() = hasFilters || text.isNotBlank()

    internal fun summary(
        files: Map<String, String>,
        includeText: Boolean = false,
    ): String =
        listOfNotNull(
            text.takeIf { includeText && it.isNotBlank() },
            files[file] ?: file,
            group?.ifEmpty { "Ungrouped" },
            status?.label,
        ).joinToString(" · ")

    internal fun matches(
        markers: List<BreakpointView>,
        live: Boolean,
        muted: Boolean,
    ): List<BreakpointView> {
        if (!active) return markers
        val query = text.trim()
        return markers.filter { bp ->
            if (file != null && bp.file != file) return@filter false
            if (group != null && bp.group.orEmpty() != group) return@filter false
            val mark = bp.mark(live, muted)
            val active = bp.activated && mark == BreakpointMark.VERIFIED
            val accepted =
                when (status) {
                    null -> true
                    BreakpointStatusFilter.ENABLED -> bp.enabled
                    BreakpointStatusFilter.ACTIVE -> active
                    else -> mark.name == status.name
                }
            accepted && (
                query.isEmpty() || bp.id.contains(query, true) ||
                    bp.group.orEmpty().contains(query, true) || mark.label.equals(query, true) ||
                    (active && query.equals("Active", true))
            )
        }
    }
}

/** Search and expansion are local to the panel or dialog. Closing search restores the original branches. */
internal class BreakpointSearch {
    var open by mutableStateOf(false)
        private set
    var filter by mutableStateOf(BreakpointFilter())
        private set
    var editing by mutableStateOf(false)
        private set
    private val focus = FocusRequester()

    @Composable
    fun collapsed(): MutableState<Set<String>> {
        val original = remember { mutableStateOf(emptySet<String>()) }
        return if (filter.active) remember(filter) { mutableStateOf(emptySet<String>()) } else original
    }

    private fun close() {
        filter = BreakpointFilter()
        open = false
        editing = false
    }

    @Composable
    fun shortcuts(presets: List<BreakpointPresetItem>): Modifier {
        val bindings = editorBindings()
        val keymap = LocalKeymapManager.current
        return Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val action = keymap?.findAction(event) ?: bindings.findAction(event)
            val preset = if (action == null) presets.shortcutTarget(event) else null
            when {
                preset != null -> {
                    filter = preset.filter
                    if (open) focus.requestFocus() else open = true
                }

                action == EditorActions.FIND -> {
                    if (open) focus.requestFocus() else open = true
                }

                open && event.key == Key.Escape -> {
                    if (filter.active) filter = BreakpointFilter() else close()
                }

                else -> {
                    return@onPreviewKeyEvent false
                }
            }
            true
        }
    }

    @Composable
    fun Toggle() {
        val shortcut = editorBindings().label(EditorActions.FIND)
        val label = if (open) "Close breakpoint search" else "Search breakpoints"
        ToolWindowButton(
            Icons.Default.Search,
            { if (open) close() else open = true },
            label,
            tint = if (open) LocalIntelliJColors.current.textLink else LocalIntelliJColors.current.iconDefault,
            tooltipText = if (open || shortcut == null) label else "$label ($shortcut)",
        )
    }

    @Composable
    fun Bar(
        markers: List<BreakpointView>,
        count: Int,
        presets: List<BreakpointPresetItem>,
        dispatch: (DebugIntent) -> Unit,
    ) {
        if (!open) return
        val colors = LocalIntelliJColors.current
        var popup by remember { mutableStateOf(false) }
        val files =
            remember(markers, filter.file) {
                val paths = (markers.map { it.file } + listOfNotNull(filter.file)).distinct().sorted()
                paths.zip(distinctTabNames(paths)).toMap()
            }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                IntelliJTextField(
                    value = filter.text,
                    onValueChange = { filter = filter.copy(text = it) },
                    modifier = Modifier.weight(1f),
                    inputModifier =
                        Modifier
                            .focusRequester(focus)
                            .onFocusChanged { editing = it.isFocused }
                            .semantics { contentDescription = "Search breakpoint locations" },
                    placeholder = "File or group",
                    trailingContent = {
                        Text(
                            "$count of ${markers.size}",
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    },
                )
                Box {
                    ToolWindowButton(
                        Icons.Default.FilterList,
                        { popup = true },
                        "Filter breakpoints",
                        tint = if (filter.hasFilters) colors.textLink else colors.iconDefault,
                        showTooltip = !popup,
                    )
                    if (popup) {
                        PopupChromeMenu(true, { popup = false }, alignment = Alignment.TopEnd) {
                            BreakpointFilterMenu(markers, files, filter, { filter = it }) {
                                popup = false
                                focus.requestFocus()
                            }
                        }
                    }
                }
                BreakpointPresets(presets, filter, files, dispatch) {
                    filter = it
                    focus.requestFocus()
                }
                if (filter.active) {
                    ToolWindowButton(Icons.Default.Close, {
                        filter = BreakpointFilter()
                        focus.requestFocus()
                    }, "Clear breakpoint filters")
                }
            }
            if (filter.hasFilters) {
                val summary = filter.summary(files)
                ToolWindowTooltip(summary) {
                    Text(
                        summary,
                        color = colors.textLink,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun BreakpointFilterMenu(
    markers: List<BreakpointView>,
    files: Map<String, String>,
    filter: BreakpointFilter,
    change: (BreakpointFilter) -> Unit,
    done: () -> Unit,
) {
    val groups = (markers.map { it.group.orEmpty() } + listOfNotNull(filter.group)).distinct().sorted()
    Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJDropdown(
            filter.file,
            listOf(null) + files.keys,
            { change(filter.copy(file = it)) },
            label = "File",
            itemToString = { files[it] ?: "All files" },
        )
        IntelliJDropdown(
            filter.group,
            listOf(null) + groups,
            { change(filter.copy(group = it)) },
            label = "Group",
            itemToString = { it?.ifEmpty { "Ungrouped" } ?: "All groups" },
        )
        IntelliJDropdown(
            filter.status,
            listOf(null) + BreakpointStatusFilter.entries,
            { change(filter.copy(status = it)) },
            label = "Status",
            itemToString = { it?.label ?: "All statuses" },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
            IntelliJButton("Reset", { change(BreakpointFilter(text = filter.text)) }, enabled = filter.hasFilters)
            IntelliJButton("Done", done)
        }
    }
}

@Composable
internal fun NoBreakpointMatches() {
    Text(
        "No matching breakpoints",
        modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        color = LocalIntelliJColors.current.textSecondary,
        style = MaterialTheme.typography.bodyMedium,
    )
}
