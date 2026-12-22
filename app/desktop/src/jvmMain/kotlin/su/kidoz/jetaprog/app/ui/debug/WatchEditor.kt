package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

internal val editWatchShortcut = KeyboardShortcut(Key.F2)

@Composable
internal fun Modifier.watchActions(
    onEdit: () -> Unit,
    onClick: () -> Unit = {},
): Modifier {
    val focus = remember { FocusRequester() }
    return focusRequester(focus)
        .onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown || !editWatchShortcut.matches(it)) return@onPreviewKeyEvent false
            onEdit()
            true
        }.combinedClickable(
            interactionSource = null,
            indication = null,
            onDoubleClick = onEdit,
            onClick = {
                focus.requestFocus()
                onClick()
            },
        )
}

@Composable
internal fun WatchEditor(
    watch: WatchView,
    watches: List<WatchView>,
    dispatch: (DebugIntent) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    var draft by remember(watch.id) {
        mutableStateOf(TextFieldValue(watch.expr, selection = TextRange(0, watch.expr.length)))
    }
    val expression = draft.text.trim()
    val error =
        when {
            expression.isEmpty() -> "Enter a watch expression"
            watches.any { it.id != watch.id && it.expr == expression } -> "Already in Watches"
            else -> null
        }
    val save = {
        if (error == null) {
            if (expression != watch.expr) dispatch(DebugIntent.EditWatch(watch.id, expression))
            onDismiss()
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
    Column(
        Modifier
            .fillMaxWidth()
            .onFocusChanged {
                if (it.hasFocus) {
                    hadFocus = true
                } else if (hadFocus) {
                    onDismiss()
                }
            }.focusGroup()
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    it.key == Key.Escape -> onDismiss()
                    editWatchShortcut.matches(it) -> Unit
                    else -> return@onPreviewKeyEvent false
                }
                true
            }.padding(horizontal = Spacing.sm.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(Dimensions.treeNodeHeight.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            @Suppress("DEPRECATION")
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                textStyle =
                    TextStyle(
                        color = colors.textPrimary,
                        fontFamily = JetaProgFonts.codeFont,
                        fontSize = 12.sp,
                    ),
                cursorBrush = SolidColor(colors.accent),
                modifier =
                    Modifier
                        .weight(1f)
                        .focusRequester(focus)
                        .focusOutline(if (error == null) colors.inputBorderFocused else colors.error)
                        .background(colors.inputBackground)
                        .onPreviewKeyEvent {
                            if (it.type != KeyEventType.KeyDown || (it.key != Key.Enter && it.key != Key.NumPadEnter)) {
                                return@onPreviewKeyEvent false
                            }
                            save()
                            true
                        }.semantics { contentDescription = "Edit watch expression" }
                        .padding(Spacing.xs.dp),
            )
            ToolWindowButton(Icons.Default.Check, save, "Save watch", enabled = error == null)
            ToolWindowButton(Icons.Default.Close, onDismiss, "Cancel watch edit")
        }
        if (error != null) Text(error, color = colors.error, fontSize = 12.sp)
    }
}
