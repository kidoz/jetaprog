package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun QuickEvaluateDialog(
    evaluation: QuickEvaluation,
    dispatch: (DebugIntent) -> Unit,
    watchedExpressions: Set<String>,
    onFocusWatch: (String) -> Unit,
) {
    IntelliJDialog(
        onDismissRequest = { dispatch(DebugIntent.CloseQuickEvaluate) },
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogNewProjectWidth.dp,
    ) {
        QuickEvaluateContent(evaluation, dispatch, watchedExpressions, onFocusWatch)
    }
}

@Composable
internal fun QuickEvaluateContent(
    evaluation: QuickEvaluation,
    dispatch: (DebugIntent) -> Unit,
    watchedExpressions: Set<String> = emptySet(),
    onFocusWatch: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    var input by remember { mutableStateOf(evaluation.expression) }
    val expression = input.trim()
    val ready = expression.isNotEmpty() && !evaluation.loading
    val evaluate: () -> Unit = {
        if (ready) dispatch(DebugIntent.EvaluateExpression(expression))
    }
    val actions =
        VariableWatchActions(watchedExpressions, dispatch) { existing ->
            dispatch(DebugIntent.CloseQuickEvaluate)
            onFocusWatch(existing)
        }
    LaunchedEffect(focus) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
        Text("Quick Evaluate", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
        IntelliJTextField(
            value = input,
            onValueChange = { input = it },
            label = "C# expression",
            placeholder = "e.g. count + 1",
            inputModifier =
                Modifier.focusRequester(focus).onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)) {
                        evaluate()
                        true
                    } else {
                        false
                    }
                },
        )
        if (evaluation.loading) {
            Text("Evaluating…", color = colors.textSecondary)
        } else if (evaluation.expression == expression) {
            QuickEvaluateResult(evaluation, actions)
        }
        HorizontalDivider(color = colors.border)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            if (expression in watchedExpressions) {
                IntelliJButton(
                    "Focus Existing Watch",
                    { actions.focus(expression) },
                    enabled = ready,
                )
            } else {
                IntelliJButton(
                    "Add to Watches",
                    { dispatch(DebugIntent.AddWatch(expression)) },
                    enabled = ready,
                )
                IntelliJButton(
                    "Add as Disabled Watch",
                    { dispatch(DebugIntent.AddWatch(expression, enabled = false)) },
                    enabled = ready,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton("Close", { dispatch(DebugIntent.CloseQuickEvaluate) })
                IntelliJButton("Evaluate", evaluate, style = ButtonStyle.PRIMARY, enabled = ready)
            }
        }
    }
}

@Composable
private fun QuickEvaluateResult(
    evaluation: QuickEvaluation,
    actions: VariableWatchActions,
) {
    val value = evaluation.error ?: evaluation.result ?: return
    val colors = LocalIntelliJColors.current
    val title =
        when {
            evaluation.error != null -> "Evaluation failed"
            !evaluation.type.isNullOrBlank() -> "Result · ${evaluation.type}"
            else -> "Result"
        }
    val bounds = Modifier.heightIn(max = Dimensions.popupListMaxHeight.dp)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Text(title, color = colors.textSecondary)
        if (evaluation.variables.isNotEmpty()) {
            VariableList(evaluation.variables, bounds, actions) {
                actions.dispatch(DebugIntent.ToggleEvaluationVariable(it))
            }
        } else {
            SelectionContainer {
                Text(
                    value,
                    fontFamily = JetaProgFonts.codeFont,
                    color = if (evaluation.error != null) colors.error else colors.textPrimary,
                    modifier = bounds.verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}
