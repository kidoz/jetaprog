package su.kidoz.jetaprog.app.ui.dialogs.settings.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * A row for displaying a setting with label, description, and control.
 */
@Composable
public fun SettingRow(
    label: String,
    description: String? = null,
    modifier: Modifier = Modifier,
    control: @Composable () -> Unit,
) {
    BoxWithConstraints(
        modifier =
            modifier
                .revealSetting(label)
                .fillMaxWidth(),
    ) {
        val stacked = description != null && maxWidth < Dimensions.settingsRowBreakpoint.dp
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(vertical = if (stacked) Spacing.xs.dp else Spacing.sm.dp),
            maxItemsInEachRow = if (stacked) 1 else 2,
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = Spacing.md.dp)) {
                Text(
                    text = label,
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 13.sp,
                )
                description?.let {
                    Text(
                        text = it,
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = Spacing.xxs.dp),
                    )
                }
            }
            control()
        }
    }
}

/**
 * A section header for grouping settings.
 */
@Composable
public fun SettingSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.revealSetting(title).padding(bottom = Spacing.lg.dp)) {
        Text(
            text = title,
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 11.sp,
            modifier = Modifier.padding(bottom = Spacing.sm.dp),
        )
        content()
    }
}

internal val LocalSettingTarget = compositionLocalOf<String?> { null }

@Composable
private fun Modifier.revealSetting(name: String): Modifier {
    if (!name.equals(LocalSettingTarget.current, ignoreCase = true)) return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(name) { requester.bringIntoView() }
    return bringIntoViewRequester(requester).background(LocalIntelliJColors.current.treeSelectionInactive)
}
