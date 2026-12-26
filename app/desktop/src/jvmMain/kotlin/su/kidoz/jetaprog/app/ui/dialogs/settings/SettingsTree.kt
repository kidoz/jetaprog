package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.model.SettingField

/**
 * Navigation tree for settings categories.
 */
@Composable
public fun SettingsTree(
    selectedCategory: SettingsCategory,
    selectedSubItem: String?,
    onSelectCategory: (SettingsCategory) -> Unit,
    onSelectSubItem: (SettingsCategory, String?) -> Unit,
    modifier: Modifier = Modifier,
    searchQuery: String = "",
) {
    val query = searchQuery.trim()
    val visibleCategories =
        SettingsCategory.entries.filter { category ->
            query.isEmpty() ||
                category.displayName.contains(query, ignoreCase = true) ||
                matchingSettings(category, query).isNotEmpty()
        }

    Column(
        modifier =
            modifier
                .padding(Spacing.sm.dp)
                .verticalScroll(rememberScrollState()),
    ) {
        if (visibleCategories.isEmpty()) {
            Text(
                text = "Nothing matches \"$query\"",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(Spacing.sm.dp),
            )
        }
        visibleCategories.forEach { category ->
            key(category) {
                CategoryTreeItem(
                    category = category,
                    isSelected = selectedCategory == category,
                    selectedSubItem = if (selectedCategory == category) selectedSubItem else null,
                    onSelect = { onSelectCategory(category) },
                    onSelectSubItem = { onSelectSubItem(category, it) },
                    searchQuery = query,
                )
            }
        }
    }
}

@Composable
private fun CategoryTreeItem(
    category: SettingsCategory,
    isSelected: Boolean,
    selectedSubItem: String?,
    onSelect: () -> Unit,
    onSelectSubItem: (String?) -> Unit,
    modifier: Modifier = Modifier,
    searchQuery: String = "",
) {
    var userExpanded by remember { mutableStateOf(isSelected) }
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val allSubItems = getSubItems(category)
    val categoryMatches = searchQuery.isNotEmpty() && category.displayName.contains(searchQuery, ignoreCase = true)
    // While searching, only matching sub-items are listed (all of them when the
    // category name itself is the match) and they are always revealed.
    val subItems =
        when {
            searchQuery.isEmpty() || categoryMatches -> allSubItems
            else -> matchingSettings(category, searchQuery)
        }
    val hasSubItems = subItems.isNotEmpty()
    val isExpanded = if (searchQuery.isNotEmpty()) hasSubItems else userExpanded

    Column(modifier = modifier) {
        // Main category item
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        when {
                            isSelected && selectedSubItem == null -> LocalIntelliJColors.current.treeSelectionBackground
                            isHovered -> LocalIntelliJColors.current.surfaceHover
                            else -> LocalIntelliJColors.current.backgroundDarker
                        },
                    ).hoverable(interactionSource)
                    .focusOutline()
                    .semantics { selected = isSelected && selectedSubItem == null }
                    .clickable {
                        onSelect()
                        if (hasSubItems) userExpanded = !userExpanded
                    }.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Expand/collapse icon
            if (hasSubItems) {
                Icon(
                    imageVector = if (isExpanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.textSecondary,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Box(modifier = Modifier.size(16.dp))
            }

            // Category icon
            Icon(
                imageVector = getCategoryIcon(category),
                contentDescription = null,
                tint =
                    if (isSelected) {
                        LocalIntelliJColors.current.accent
                    } else {
                        LocalIntelliJColors.current.textSecondary
                    },
                modifier =
                    Modifier
                        .padding(start = Spacing.xs.dp)
                        .size(16.dp),
            )

            // Category name
            Text(
                text = category.displayName,
                color =
                    if (isSelected) {
                        LocalIntelliJColors.current.textPrimary
                    } else {
                        LocalIntelliJColors.current.textSecondary
                    },
                fontSize = 13.sp,
                modifier = Modifier.padding(start = Spacing.sm.dp),
            )
        }

        // Sub-items
        if (isExpanded && hasSubItems) {
            subItems.forEach { subItem ->
                SubItemTreeItem(
                    name = subItem,
                    isSelected = selectedSubItem == subItem,
                    onSelect = { onSelectSubItem(subItem) },
                )
            }
        }
    }
}

@Composable
private fun SubItemTreeItem(
    name: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = 32.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(
                    when {
                        isSelected -> LocalIntelliJColors.current.treeSelectionBackground
                        isHovered -> LocalIntelliJColors.current.surfaceHover
                        else -> LocalIntelliJColors.current.backgroundDarker
                    },
                ).hoverable(interactionSource)
                .focusOutline()
                .semantics { selected = isSelected }
                .clickable(onClick = onSelect)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            color =
                if (isSelected) {
                    LocalIntelliJColors.current.textPrimary
                } else {
                    LocalIntelliJColors.current.textSecondary
                },
            fontSize = 12.sp,
        )
    }
}

private fun getCategoryIcon(category: SettingsCategory): ImageVector =
    when (category) {
        SettingsCategory.APPEARANCE -> Icons.Default.Palette
        SettingsCategory.EDITOR -> Icons.Default.TextFields
        SettingsCategory.LANGUAGES -> Icons.Default.Code
        SettingsCategory.TOOLS -> Icons.Default.Build
        SettingsCategory.PLUGINS -> Icons.Default.Extension
        SettingsCategory.PERFORMANCE -> Icons.Default.Memory
        SettingsCategory.KEYMAP -> Icons.Default.Keyboard
    }

private val editorSections =
    listOf("Tabs & Indentation", "Display", "Code Folding", "Editing", "Automatic Saving", "Save Actions")

private fun getSubItems(category: SettingsCategory): List<String> =
    when (category) {
        SettingsCategory.APPEARANCE -> listOf("Theme", "Font", "UI Scale")
        SettingsCategory.EDITOR -> editorSections
        SettingsCategory.LANGUAGES -> listOf(".NET", "Java", "Kotlin", "Vala", "LSP Servers")
        SettingsCategory.TOOLS -> listOf("Build Systems", "MCP Servers", "External Tools", "Terminal", "Automation")
        SettingsCategory.PLUGINS -> emptyList()
        SettingsCategory.PERFORMANCE -> emptyList()
        SettingsCategory.KEYMAP -> listOf("Shortcuts")
    }

private val searchableRows =
    mapOf(
        SettingsCategory.APPEARANCE to
            listOf(
                "Color Theme",
                "Font Family",
                "Font Size",
                "Font Ligatures",
                "Line Height",
                "UI Scale",
                "Show Toolbar Labels",
                "Compact Mode",
            ),
        SettingsCategory.EDITOR to
            listOf(
                "Tab Size",
                "Indentation Style",
                "Max Line Length",
                "Show Line Numbers",
                "Word Wrap",
                "Show Whitespace",
                "Highlight Current Line",
                "Collapse imports by default",
                "Bracket Matching",
                "Auto-Close Brackets",
                "Auto-Save",
                "Save After Editing",
                "Auto-Save Delay",
                "Save on Focus Loss",
                "Save When Idle",
                "Trim Trailing Whitespace",
                "Insert Final Newline",
            ),
        SettingsCategory.PERFORMANCE to PerformanceSettings.labels.values.toList(),
        SettingsCategory.PLUGINS to listOf("Update Policy", "Allow Pre-release Versions", "Installed Plugins"),
        SettingsCategory.TOOLS to listOf("Auto-detect Build Systems"),
    )

private fun String.searchKey(): String = filter { it.isLetterOrDigit() }.lowercase()

private val terminalKeywords =
    listOf(
        "powershell",
        "cmd",
        "bash",
        "wsl",
        "shellprofile",
        "avoidpersistentgradleandcodexdaemons",
        "cursor",
        "scrollback",
        "clipboard",
        "conpty",
        "tabtitle",
        "applicationtitle",
        "runningprogram",
        "shellanddirectory",
    )

internal fun matchingSettings(
    category: SettingsCategory,
    query: String,
): List<String> {
    val needle = query.searchKey()
    if (needle.isEmpty()) return emptyList()
    return (searchableRows[category].orEmpty() + getSubItems(category))
        .distinct()
        .filter {
            needle in it.searchKey() ||
                (it == "Save When Idle" && needle == "idletime") ||
                (it == "Save on Focus Loss" && needle == "saveonterminalfocus") ||
                (it == "Terminal" && terminalKeywords.any { keyword -> needle in keyword }) ||
                (it == PerformanceSettings.labels[SettingField.INDEX_HEAP] && needle in "memorypressure") ||
                (it == PerformanceSettings.labels[SettingField.INDEX_IDLE] && needle in "symbolindexes") ||
                (it == PerformanceSettings.labels[SettingField.AUTOMATIC_UNLOADING] && needle in "idletimeouts") ||
                (
                    it == ".NET" &&
                        listOf("dotnet", "sdk", "roslyn", "netcoredbg", "csharp", "dotprolog").any { alias ->
                            needle in
                                alias
                        }
                )
        }
}

internal fun firstSettingMatch(query: String): SettingsIntent? {
    if (query.isBlank()) return null
    for (category in SettingsCategory.entries) {
        if (category.displayName.contains(
                query.trim(),
                ignoreCase = true,
            )
        ) {
            return SettingsIntent.SelectCategory(category)
        }
        matchingSettings(category, query).firstOrNull()?.let { return SettingsIntent.SelectSubItem(it, category) }
    }
    return null
}
