package su.kidoz.jetaprog.app.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

/** Number of modal overlays that are currently composed. */
private val openModalOverlays = MutableStateFlow(0)

/**
 * True while a [DialogOverlay]-based modal dialog is showing.
 *
 * These overlays live in the main window, so unlike platform dialogs they do
 * not stop its global shortcuts; shell actions check this to avoid running
 * behind an open dialog.
 */
internal fun isModalOverlayOpen(): Boolean = openModalOverlays.value > 0

/**
 * IntelliJ-styled modal dialog.
 */
@Composable
public fun IntelliJDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = 400.dp,
    maxWidth: Dp = 700.dp,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier =
                modifier
                    .widthIn(min = minWidth, max = maxWidth)
                    .shadow(16.dp, RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(LocalIntelliJColors.current.toolWindowBackground),
        ) {
            content()
        }
    }
}

/**
 * Modal overlay with backdrop for custom dialogs.
 */
@Composable
public fun DialogOverlay(
    isVisible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (!isVisible) return

    DisposableEffect(Unit) {
        openModalOverlays.update { it + 1 }
        onDispose { openModalOverlays.update { (it - 1).coerceAtLeast(0) } }
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(LocalIntelliJColors.current.dialogOverlay)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
        ) {
            content()
        }
    }
}

/**
 * Dialog container with consistent styling.
 */
@Composable
public fun DialogContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier =
            modifier
                .shadow(16.dp, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .background(LocalIntelliJColors.current.toolWindowBackground)
                .padding(16.dp),
    ) {
        content()
    }
}
