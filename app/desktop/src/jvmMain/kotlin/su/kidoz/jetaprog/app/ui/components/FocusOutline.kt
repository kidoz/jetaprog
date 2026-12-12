package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

/** Marks keyboard focus independently from hover and selection, without changing layout. */
@Composable
internal fun Modifier.focusOutline(filled: Boolean = false): Modifier {
    var focused by remember { mutableStateOf(false) }
    val palette = LocalIntelliJColors.current
    val color = if (filled) palette.buttonPrimaryForeground else palette.inputBorderFocused
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    return onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(Dimensions.activeRule.dp, color, shape) else Modifier)
}
