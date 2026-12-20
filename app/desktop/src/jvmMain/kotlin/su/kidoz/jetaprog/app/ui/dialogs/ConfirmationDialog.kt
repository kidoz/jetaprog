package su.kidoz.jetaprog.app.ui.dialogs

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import kotlin.math.roundToInt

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
    ConfirmationDialogWithNotice(
        title = title,
        message = message,
        confirmLabel = confirmLabel,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        alternateLabel = alternateLabel,
        onAlternate = onAlternate,
        destructive = destructive,
        onReview = onReview,
        notice = {},
    )
}

@Composable
internal fun ConfirmationDialogWithNotice(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    alternateLabel: String? = null,
    onAlternate: (() -> Unit)? = null,
    destructive: Boolean = true,
    onReview: (() -> Unit)? = null,
    notice: @Composable () -> Unit,
) {
    IntelliJDialog(
        onDismissRequest = onDismiss,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogMinWidth.dp,
    ) {
        val cancel = remember { FocusRequester() }
        LaunchedEffect(Unit) { cancel.requestFocus() }
        val messageStyle = MaterialTheme.typography.bodyLarge
        val lineHeight = with(LocalDensity.current) { messageStyle.lineHeight.roundToPx().coerceAtLeast(1) }
        val scroll = key(message) { rememberScrollState() }
        val scrollable = scroll.viewportSize > 0 && scroll.maxValue > 0
        val scope = rememberCoroutineScope()
        val inset = Modifier.fillMaxWidth().padding(horizontal = Spacing.xl.dp)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = Spacing.xl.dp)
                    .onPreviewKeyEvent { event ->
                        if (!scrollable || event.isAltPressed || event.isCtrlPressed ||
                            event.isMetaPressed || event.isShiftPressed
                        ) {
                            return@onPreviewKeyEvent false
                        }
                        // Leave some overlap so a line crossing the edge can be read in full.
                        val page = (scroll.viewportSize * 0.85f).roundToInt()
                        val target =
                            when (event.key) {
                                Key.MoveHome -> 0
                                Key.MoveEnd -> scroll.maxValue
                                Key.DirectionDown -> scroll.value + lineHeight
                                Key.DirectionUp -> scroll.value - lineHeight
                                Key.PageDown -> scroll.value + page
                                Key.PageUp -> scroll.value - page
                                else -> return@onPreviewKeyEvent false
                            }
                        if (event.type == KeyEventType.KeyDown) {
                            scope.launch { scroll.scrollTo(target) }
                        }
                        true
                    },
            verticalArrangement = Arrangement.spacedBy(Spacing.lg.dp),
        ) {
            Column(inset, verticalArrangement = Arrangement.spacedBy(Spacing.lg.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f),
                        color = LocalIntelliJColors.current.textPrimary,
                        fontSize = MaterialTheme.typography.titleLarge.fontSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (scrollable) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(0.4f),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp, Alignment.End),
                        ) {
                            Text(
                                "PgUp / PgDn",
                                Modifier.semantics {
                                    contentDescription =
                                        "Up and Down scroll one line. Page Up and Page Down scroll one page."
                                },
                                color = LocalIntelliJColors.current.textSecondary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                "Home / End",
                                Modifier.semantics {
                                    contentDescription = "Home scrolls to the top. End scrolls to the bottom."
                                },
                                color = LocalIntelliJColors.current.textSecondary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                notice()
            }
            Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                Text(
                    text = message,
                    modifier = inset.verticalScroll(scroll),
                    color = LocalIntelliJColors.current.textSecondary,
                    style = messageStyle,
                )
                // Use the existing margin so showing the bar never rewraps the message.
                if (scrollable) {
                    Box(Modifier.matchParentSize().padding(end = Spacing.sm.dp)) {
                        VerticalScrollbar(
                            rememberScrollbarAdapter(scroll),
                            Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .semantics { contentDescription = "Confirmation message scrollbar" },
                        )
                    }
                }
            }
            FlowRow(
                modifier = inset,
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
