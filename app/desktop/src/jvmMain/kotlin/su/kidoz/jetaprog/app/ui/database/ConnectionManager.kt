package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.folder
import su.kidoz.jetaprog.app.database.matchesConnection
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseEnvironment

@Composable
internal fun environmentColor(environment: DatabaseEnvironment): Color {
    val colors = LocalIntelliJColors.current
    return when (environment) {
        DatabaseEnvironment.UNSPECIFIED, DatabaseEnvironment.LOCAL -> colors.textSecondary
        DatabaseEnvironment.DEVELOPMENT -> colors.success
        DatabaseEnvironment.TESTING -> colors.info
        DatabaseEnvironment.STAGING -> colors.warning
    }
}

internal val DatabaseConnectionProfile.environmentName: String
    get() = if (production) "Production" else environment.title

@Composable
internal fun EnvironmentPicker(
    profile: DatabaseConnectionProfile,
    change: (DatabaseConnectionProfile) -> Unit,
    modifier: Modifier,
) {
    IntelliJDropdown(
        selectedItem = profile.environmentName,
        items = DatabaseEnvironment.entries.map { it.title } + "Production",
        onItemSelected = { name ->
            val environment = DatabaseEnvironment.entries.firstOrNull { it.title == name }
            change(
                profile.copy(
                    production = environment == null,
                    environment =
                        environment ?: DatabaseEnvironment.UNSPECIFIED,
                ),
            )
        },
        label = "Environment",
        modifier = modifier,
    )
}

@Composable
internal fun ConnectionLock(profile: DatabaseConnectionProfile) {
    if (profile.readOnly) {
        Icon(
            Icons.Default.Lock,
            profile.accessLabel(),
            Modifier.size(Dimensions.iconSm.dp),
            LocalIntelliJColors.current.textSecondary,
        )
    }
}

@Composable
internal fun ConnectionAccent(profile: DatabaseConnectionProfile) {
    val color =
        when {
            profile.production -> LocalIntelliJColors.current.error
            profile.environment.badge.isNotEmpty() -> environmentColor(profile.environment)
            else -> Color.Transparent
        }
    androidx.compose.foundation.layout.Box(
        Modifier
            .width(Dimensions.databaseConnectionAccentWidth.dp)
            .size(Dimensions.iconSm.dp)
            .background(color),
    )
}

@Composable
internal fun SavedConnections(
    state: DatabaseState,
    current: String,
    enabled: Boolean,
    choose: (DatabaseConnectionProfile?) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var search by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("All connections") }
    val sections =
        remember(state.profiles, state.recentConnections, search, mode) {
            val matches = state.profiles.filter { it.matchesConnection(search) }
            when (mode) {
                "Recent" -> mapOf("Recent" to state.recentConnections.mapNotNull(matches.associateBy { it.id }::get))
                "Favorites" -> mapOf("Favorites" to matches.filter { it.favorite })
                else -> matches.groupBy { it.folder }.toSortedMap()
            }.filterValues { it.isNotEmpty() }
        }
    Column(
        Modifier
            .width(Dimensions.dialogSettingsNavWidth.dp)
            .fillMaxHeight()
            .background(colors.surface)
            .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJButton("New connection", {
            choose(null)
        }, icon = Icons.Default.Add, enabled = enabled, modifier = Modifier.fillMaxWidth())
        IntelliJTextField(
            search,
            { search = it },
            placeholder = "Search connections",
            inputModifier = Modifier.semantics { contentDescription = "Search saved connections" },
        )
        IntelliJDropdown(
            mode,
            listOf("All connections", "Recent", "Favorites"),
            { mode = it },
            accessibleLabel = "Connection view",
            modifier = Modifier.fillMaxWidth(),
        )
        if (sections.isEmpty()) {
            Text(
                when {
                    search.isNotBlank() -> "No matching connections"
                    mode == "Recent" -> "Select a connection in the explorer to see it here."
                    else -> "Mark a connection as a favorite and save it."
                },
                color = colors.textSecondary,
            )
        }
        LazyColumn(Modifier.weight(1f)) {
            sections.forEach { (folder, profiles) ->
                item {
                    Text(
                        "$folder  ·  ${profiles.size}",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(Spacing.sm.dp),
                    )
                }
                items(profiles, key = { it.id }) { profile ->
                    val active = profile.id == current
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(
                                if (active) colors.treeSelectionBackground else Color.Transparent,
                            ).focusOutline(colors.textLink)
                            .selectable(active, enabled = enabled, role = Role.Tab) { choose(profile) }
                            .padding(Spacing.sm.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    ) {
                        ConnectionAccent(profile)
                        DialectBadge(profile.dialect)
                        Column(Modifier.weight(1f)) {
                            Text(
                                profile.workspaceName,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                profile.targetSummary(),
                                color = if (active) colors.treeForeground else colors.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ConnectionLock(profile)
                        if (profile.favorite) {
                            Icon(
                                Icons.Default.Star,
                                "Favorite",
                                Modifier.size(Dimensions.iconSm.dp),
                                tint = colors.textPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EngineSearch(choose: (DatabaseDialect) -> Unit) {
    var search by remember { mutableStateOf("") }
    val colors = LocalIntelliJColors.current
    IntelliJTextField(search, { search = it }, label = "Find database engine", placeholder = "Name or abbreviation")
    val matches =
        DatabaseDialect.entries.filter {
            it.displayName.contains(search.trim(), true) || it.shortBadge.contains(search.trim(), true)
        }
    if (matches.isEmpty()) Text("No matching engines", color = colors.textSecondary)
    for (dialect in matches) {
        Row(
            Modifier
                .fillMaxWidth()
                .focusOutline()
                .clickable { choose(dialect) }
                .padding(Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DialectBadge(dialect)
            Text(dialect.displayName, color = colors.textPrimary, modifier = Modifier.weight(1f))
            Text(
                if (dialect ==
                    DatabaseDialect.SQLITE
                ) {
                    "Local file"
                } else {
                    "Port ${dialect.defaultPort}"
                },
                color = colors.textSecondary,
            )
        }
    }
}
