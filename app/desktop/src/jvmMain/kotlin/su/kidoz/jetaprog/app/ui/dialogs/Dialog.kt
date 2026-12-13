package su.kidoz.jetaprog.app.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.Elevation
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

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

private class ModalFocusStack {
    val root = FocusRequester()
    val dialogs = mutableListOf<FocusRequester>()
    var returnTo by mutableStateOf<FocusRequester?>(null)
    val active: FocusRequester get() = dialogs.lastOrNull() ?: root
}

private val LocalModalFocus = staticCompositionLocalOf<ModalFocusStack?> { null }

/** Remembers the focused workspace control across nested in-window dialogs. */
@Composable
internal fun ModalFocusHost(content: @Composable () -> Unit) {
    val stack = remember { ModalFocusStack() }
    LaunchedEffect(stack.returnTo) {
        stack.returnTo?.let { target ->
            if (target == stack.active && !target.restoreFocusedChild()) target.requestFocus()
            stack.returnTo = null
        }
    }
    CompositionLocalProvider(LocalModalFocus provides stack) {
        Box(Modifier.focusRequester(stack.root).focusGroup(), propagateMinConstraints = true) { content() }
    }
}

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

    val stack = LocalModalFocus.current
    val group = remember { FocusRequester() }
    val focused = remember { mutableStateOf(false) }
    DisposableEffect(group) {
        stack?.active?.saveFocusedChild()
        stack?.dialogs?.add(group)
        openModalOverlays.update { it + 1 }
        onDispose {
            val wasActive = stack?.active == group
            stack?.dialogs?.remove(group)
            openModalOverlays.update { (it - 1).coerceAtLeast(0) }
            if (wasActive) stack.returnTo = stack.active
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(LocalIntelliJColors.current.dialogOverlay)
            .onKeyEvent { event ->
                if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                    onDismiss()
                    true
                } else {
                    false
                }
            }.focusRequester(group)
            .onFocusChanged { focused.value = it.hasFocus }
            .focusProperties {
                onExit = {
                    if (stack == null || stack.active == group) {
                        val direction = requestedFocusDirection
                        if (direction == FocusDirection.Next || direction == FocusDirection.Previous) {
                            // A focus group takes a spatial entry direction, even for Tab traversal.
                            val edge = if (direction == FocusDirection.Next) FocusDirection.Down else FocusDirection.Up
                            group.requestFocus(edge)
                        }
                        cancelFocusChange()
                    }
                }
            }.focusGroup(),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } })
        Box(Modifier.pointerInput(Unit) { detectTapGestures {} }) { content() }
    }
    LaunchedEffect(group, focused.value) {
        if (!focused.value && (stack == null || (stack.active == group && stack.returnTo == null))) group.requestFocus()
    }
}

/**
 * Dialog container with consistent styling.
 */
@Composable
public fun DialogContainer(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DialogContainer(modifier, Spacing.lg.dp, content)
}

@Composable
internal fun DialogContainer(
    modifier: Modifier,
    contentPadding: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .shadow(Elevation.dialog.dp, RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                .background(LocalIntelliJColors.current.toolWindowBackground)
                .padding(contentPadding),
    ) {
        content()
    }
}
