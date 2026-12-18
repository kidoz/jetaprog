package su.kidoz.jetaprog.app.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * Confirmation dialog with an optional alternate action.
 */
@Composable
public fun ConfirmationDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    alternateLabel: String? = null,
    onAlternate: (() -> Unit)? = null,
    destructive: Boolean = true,
    onReview: (() -> Unit)? = null,
) {
    IntelliJDialog(
        onDismissRequest = onDismiss,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogMinWidth.dp,
    ) {
        val cancel = remember { FocusRequester() }
        LaunchedEffect(Unit) { cancel.requestFocus() }
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.xl.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg.dp),
        ) {
            Text(
                text = title,
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = message,
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 13.sp,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                IntelliJButton(text = "Cancel", onClick = onDismiss, modifier = Modifier.focusRequester(cancel))
                if (onReview != null) IntelliJButton(text = "Review", onClick = onReview)
                IntelliJButton(
                    text = confirmLabel,
                    onClick = onConfirm,
                    style =
                        when {
                            destructive -> ButtonStyle.DANGER
                            onAlternate != null -> ButtonStyle.SECONDARY
                            else -> ButtonStyle.PRIMARY
                        },
                )
                if (alternateLabel != null && onAlternate != null) {
                    IntelliJButton(
                        text = alternateLabel,
                        onClick = onAlternate,
                        style = ButtonStyle.PRIMARY,
                    )
                }
            }
        }
    }
}
