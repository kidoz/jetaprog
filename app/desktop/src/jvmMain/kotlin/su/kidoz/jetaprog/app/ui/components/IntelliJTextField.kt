package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * Modern flat-styled text field with IntelliJ-inspired design.
 *
 * Features:
 * - 36dp minimum height for comfortable input
 * - 8dp rounded corners for modern flat design
 * - Subtle border that becomes more prominent on focus
 * - Hover state with slightly brighter background
 * - Better placeholder contrast
 *
 * @param value current text value.
 * @param onValueChange invoked when the text changes.
 * @param modifier modifier applied to the complete field, including its label and error.
 * @param label optional label displayed above the input.
 * @param placeholder text displayed when [value] is empty.
 * @param error optional validation message displayed below the input.
 * @param enabled whether the input accepts interaction.
 * @param singleLine whether the input is restricted to one line.
 * @param visualTransformation visual transformation applied to the displayed value.
 * @param inputModifier Modifier for the editable field, including focus and accessibility semantics.
 * @param trailingContent optional action or indicator displayed inside the input at its trailing edge.
 */
@Composable
public fun IntelliJTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    error: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    @Suppress("DEPRECATION")
    visualTransformation: VisualTransformation = VisualTransformation.None,
    inputModifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val typography = MaterialTheme.typography

    Column(modifier = modifier) {
        // Label
        label?.let {
            Text(
                text = it,
                color = if (error != null) colors.error else colors.textSecondary,
                style = typography.bodyMedium,
                modifier = Modifier.padding(bottom = Spacing.xs.dp),
            )
        }

        // TextField
        @Suppress("DEPRECATION")
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            visualTransformation = visualTransformation,
            textStyle = typography.bodyLarge.copy(color = if (enabled) colors.textPrimary else colors.textDisabled),
            cursorBrush = SolidColor(colors.accent),
            modifier =
                inputModifier
                    .semantics {
                        if (!label.isNullOrBlank()) contentDescription = label
                        if (error != null) error(error)
                    }.inputFrame(enabled, invalid = error != null),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = if (enabled) colors.inputPlaceholder else colors.textDisabled,
                                style = typography.bodyLarge,
                                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                    trailingContent?.let { content ->
                        Box(
                            modifier = Modifier.padding(start = Spacing.sm.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            content()
                        }
                    }
                }
            },
        )

        // Error message
        error?.let {
            Text(
                text = it,
                color = colors.error,
                style = typography.bodySmall,
                modifier = Modifier.padding(top = Spacing.xxs.dp),
            )
        }
    }
}
