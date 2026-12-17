package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.CloseButton
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Keep a navigation explanation visible without covering the source or taking editor focus. */
@Composable
internal fun NavigationHintBar(
    message: String,
    onDismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.warningMuted)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = colors.textPrimary,
            style = MaterialTheme.typography.bodySmall,
        )
        CloseButton(onClick = onDismiss, label = "Dismiss navigation hint")
    }
}
