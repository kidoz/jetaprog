package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.notification.Notification
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.Elevation
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val MAX_VISIBLE_TOASTS = 3

/**
 * Renders the active toast stack at the bottom-right of the host [Box].
 *
 * Use as the last child of the main shell so it overlays every other surface
 * but stays beneath modal dialogs. The overlay subscribes to [center] and
 * auto-dismisses each notification after its [Notification.autoDismissMs].
 * In [compact] mode [NotificationSummary] opens the list via [showInbox] and [closeInbox].
 */
@Composable
public fun NotificationOverlay(
    center: NotificationCenter,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showInbox: Boolean = false,
    closeInbox: () -> Unit = {},
) {
    var details by remember { mutableStateOf<Notification?>(null) }
    val notifications by center.notifications.collectAsState()
    val visible = notifications.takeLast(MAX_VISIBLE_TOASTS)
    LaunchedEffect(compact, notifications.isEmpty()) {
        if (!compact || notifications.isEmpty()) closeInbox()
    }
    if (compact && showInbox && notifications.isNotEmpty()) {
        DialogOverlay(isVisible = true, onDismiss = closeInbox) {
            DialogContainer(Modifier.width(Dimensions.notificationDetailsWidth.dp)) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    notifications.asReversed().forEach { item ->
                        key(item.id) {
                            NotificationToast(item, { details = item }, { center.dismiss(item.id) }, closeInbox)
                        }
                    }
                }
                IntelliJButton("Close", onClick = closeInbox)
            }
        }
    } else {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
            Column(
                modifier = Modifier.padding(Dimensions.notificationStackPadding.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                horizontalAlignment = Alignment.End,
            ) {
                visible.forEach { notification ->
                    key(notification.id) {
                        notification.autoDismissMs?.takeIf { notification.actions.isEmpty() }?.let { ms ->
                            LaunchedEffect(notification.id) {
                                delay(ms)
                                center.dismiss(notification.id)
                            }
                        }
                        if (!compact) {
                            NotificationToast(
                                notification = notification,
                                onDetails = { details = notification },
                                onDismiss = { center.dismiss(notification.id) },
                            )
                        }
                    }
                }
            }
        }
    }
    details?.let { notification ->
        DialogOverlay(isVisible = true, onDismiss = { details = null }) {
            DialogContainer(modifier = Modifier.width(Dimensions.notificationDetailsWidth.dp)) {
                Column(
                    modifier = Modifier.padding(Spacing.lg.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                ) {
                    Text(notification.title, color = LocalIntelliJColors.current.textPrimary)
                    Text(
                        notification.message.orEmpty(),
                        color = LocalIntelliJColors.current.textSecondary,
                        modifier =
                            Modifier
                                .heightIn(max = Dimensions.notificationDetailsHeight.dp)
                                .verticalScroll(rememberScrollState()),
                    )
                    IntelliJButton("Close", onClick = { details = null })
                }
            }
        }
    }
}

@Composable
private fun NotificationToast(
    notification: Notification,
    onDetails: () -> Unit,
    onDismiss: () -> Unit,
    onAction: () -> Unit = {},
) {
    val stripe = notification.severity.stripe()
    val icon = notification.severity.icon()
    val iconTint = notification.severity.iconTint()

    Row(
        modifier =
            Modifier
                .widthIn(max = Dimensions.notificationWidth.dp)
                .width(Dimensions.notificationWidth.dp)
                // IntrinsicSize.Min, not wrapContentHeight: the severity stripe fills
                // the toast height, which is a no-op under plain wrap constraints.
                .height(IntrinsicSize.Min)
                .shadow(Elevation.popup.dp, RoundedCornerShape(Dimensions.cornerRadius.dp))
                .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                .background(LocalIntelliJColors.current.notificationBackground)
                .border(
                    width = 1.dp,
                    color = LocalIntelliJColors.current.notificationBorder,
                    shape = RoundedCornerShape(Dimensions.cornerRadius.dp),
                ),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier =
                Modifier
                    .width(Dimensions.notificationStripeWidth.dp)
                    .fillMaxHeight()
                    .background(stripe),
        )

        Row(
            modifier = Modifier.padding(Spacing.md.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = notification.severity.contentDescription(),
                tint = iconTint,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
            ) {
                Text(
                    text = notification.title,
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                notification.message?.let {
                    Text(
                        text = it,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        color = LocalIntelliJColors.current.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                if (notification.message != null) {
                    NotificationActionLink(label = "Show details", onClick = onDetails)
                }
                if (notification.actions.isNotEmpty()) {
                    Spacer(modifier = Modifier.size(Spacing.xxs.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                    ) {
                        notification.actions.forEach { action ->
                            NotificationActionLink(
                                label = action.label,
                                onClick = {
                                    onAction()
                                    action.onClick()
                                    onDismiss()
                                },
                            )
                        }
                    }
                }
            }

            CloseButton(onClick = onDismiss)
        }
    }
}

@Composable
private fun NotificationActionLink(
    label: String,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Text(
        text = label,
        color = if (hovered) LocalIntelliJColors.current.accentHover else LocalIntelliJColors.current.textLink,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier =
            Modifier
                .hoverable(source)
                .clickable(onClick = onClick),
    )
}

@Composable
private fun CloseButton(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        modifier =
            Modifier
                .size(Dimensions.iconMd.dp)
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(if (hovered) LocalIntelliJColors.current.surfaceHover else Color.Transparent)
                .hoverable(source)
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Dismiss notification",
            tint = LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(Dimensions.iconXs.dp),
        )
    }
}

@Composable
private fun NotificationSeverity.stripe(): Color =
    when (this) {
        NotificationSeverity.INFO -> LocalIntelliJColors.current.notificationInfoStripe
        NotificationSeverity.SUCCESS -> LocalIntelliJColors.current.notificationSuccessStripe
        NotificationSeverity.WARNING -> LocalIntelliJColors.current.notificationWarningStripe
        NotificationSeverity.ERROR -> LocalIntelliJColors.current.notificationErrorStripe
    }

private fun NotificationSeverity.icon(): ImageVector =
    when (this) {
        NotificationSeverity.INFO -> Icons.Default.Info
        NotificationSeverity.SUCCESS -> Icons.Default.CheckCircle
        NotificationSeverity.WARNING -> Icons.Default.Warning
        NotificationSeverity.ERROR -> Icons.Default.Error
    }

@Composable
private fun NotificationSeverity.iconTint(): Color = stripe()

private fun NotificationSeverity.contentDescription(): String =
    when (this) {
        NotificationSeverity.INFO -> "Information"
        NotificationSeverity.SUCCESS -> "Success"
        NotificationSeverity.WARNING -> "Warning"
        NotificationSeverity.ERROR -> "Error"
    }

/** The agent owns the bottom edge while drafting or approving, so notices use a status entry. */
@Composable
internal fun NotificationSummary(
    center: NotificationCenter,
    onOpen: () -> Unit,
) {
    val items by center.notifications.collectAsState()
    val latest = items.lastOrNull() ?: return
    val colors = LocalIntelliJColors.current
    ToolWindowTooltip(latest.title) {
        Row(
            Modifier
                .height(Dimensions.statusBarHeight.dp)
                .background(colors.statusBarBackground)
                .focusOutline()
                .clickable(onClick = onOpen)
                .padding(horizontal = Spacing.sm.dp)
                .semantics { contentDescription = "Notifications (${items.size}) · ${latest.title}" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Icon(
                Icons.Default.Notifications,
                null,
                tint = latest.severity.iconTint(),
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
            Text(items.size.toString(), color = colors.textPrimary, fontSize = 12.sp)
        }
    }
}
