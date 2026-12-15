package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.build.java.JavaLevels
import su.kidoz.jetaprog.app.build.java.JavaScope
import su.kidoz.jetaprog.app.build.java.PROJECT_LEVEL
import su.kidoz.jetaprog.app.build.java.standardScope
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingSection
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.java.JavaFeature
import su.kidoz.jetaprog.settings.model.JavaLevelOverride

internal val LanguageLevel.javaLabel: String
    get() =
        buildString {
            append("Java $version")
            if (preview) append(" preview")
            if (stale) {
                append(" (stale)")
            } else if (estimated) {
                append(" (estimated)")
            }
        }

@Composable
internal fun JavaSettingsPanel(
    levels: JavaLevels,
    active: JavaScope?,
    overrides: Map<String, JavaLevelOverride>,
    editable: Boolean,
    onIntent: (SettingsIntent) -> Unit,
    sync: (() -> Unit)?,
) {
    val choices = (levels.scopes + listOfNotNull(active)).distinct().ifEmpty { listOf(standardScope(".", "main")) }
    var selected by remember(active?.label) { mutableStateOf(active?.label) }
    val scope = choices.firstOrNull { it.label == selected } ?: choices.first()
    val effective = scope.effective(overrides)
    val colors = LocalIntelliJColors.current
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJDropdown(
            selectedItem = scope,
            items = choices,
            label = "Module and source set",
            itemToString = { it.label },
            onItemSelected = { selected = it.label },
        )
        Text(
            effective?.javaLabel ?: "Java level unknown",
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        val build = scope.effective(emptyMap())
        Text(
            text = build?.let { "${it.origin} · ${it.javaLabel}" } ?: scope.origin,
            color = if (scope.stale) colors.warning else colors.textSecondary,
        )
        if (scope.toolchain != null || scope.api != null || scope.target != null) {
            val toolchain = scope.toolchain?.let { "JDK toolchain $it" }
            val api = scope.api?.let { "Platform API $it" }
            val target = scope.target?.let { "Bytecode $it" }
            Text(listOfNotNull(toolchain, api, target).joinToString(" · "), color = colors.textSecondary)
        }
        if (sync != null) IntelliJButton("Sync Gradle", sync)
        if (editable) {
            JavaChoice("Project language level", PROJECT_LEVEL, overrides, onIntent)
            JavaChoice("Module language level", scope.module, overrides, onIntent)
        } else {
            Text("Select Workspace to edit Java levels.", color = colors.textSecondary)
        }
        if (effective != null && !effective.estimated && effective != build) {
            val mismatch = build != null && (effective.version != build.version || effective.preview != build.preview)
            Text(
                "${effective.origin} controls native assistance. Build and server settings stay unchanged.",
                color = if (mismatch) colors.warning else colors.textSecondary,
            )
        }
        JavaFeatures(effective)
    }
}

@Composable
private fun JavaChoice(
    label: String,
    key: String,
    overrides: Map<String, JavaLevelOverride>,
    onIntent: (SettingsIntent) -> Unit,
) {
    val choice = overrides[key]
    val automatic = if (key == PROJECT_LEVEL) "Auto from build" else "Inherit project"
    IntelliJDropdown(
        selectedItem = choice?.version ?: 0,
        items = listOf(0) + (5..27).reversed(),
        label = label,
        itemToString = { if (it == 0) automatic else "Java $it" },
        onItemSelected = {
            val level =
                if (it == 0) {
                    null
                } else if (it == choice?.version) {
                    choice
                } else {
                    JavaLevelOverride(it)
                }
            onIntent(SettingsIntent.SetJavaLevel(key, level))
        },
    )
    if (choice != null && choice.version >= 12) {
        IntelliJCheckbox(
            checked = choice.preview,
            label = "Enable Java ${choice.version} preview features",
            onCheckedChange = { onIntent(SettingsIntent.SetJavaLevel(key, choice.copy(preview = it))) },
        )
    }
}

@Composable
private fun JavaFeatures(level: LanguageLevel?) {
    val colors = LocalIntelliJColors.current
    val version = level?.version?.toIntOrNull()
    SettingSection("LANGUAGE FEATURES") {
        for (feature in JavaFeature.entries) {
            val enabled = version != null && feature.available(version, level.preview)
            val label =
                when {
                    !enabled -> "Java ${feature.since}+"
                    version < feature.since -> "Preview"
                    else -> "Available"
                }
            Row(
                Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text(feature.title, Modifier.weight(1f), color = colors.textPrimary)
                Text(label, color = if (enabled) colors.success else colors.textSecondary)
            }
        }
    }
}
