package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** One pending structured question, independently identified from tool approvals. */
@Immutable
public data class AgentQuestion(
    val id: String,
    val message: String,
    val fields: List<AgentQuestionField>,
    val answers: Map<String, List<String>> = emptyMap(),
    val error: String? = null,
)

/** A primitive or choice field; optional fields may be left unanswered. */
@Immutable
public data class AgentQuestionField(
    val id: String,
    val title: String,
    val description: String?,
    val type: String,
    val required: Boolean,
    val choices: Map<String, String> = emptyMap(),
)

/** A single actionable question card above the status strip, never duplicated in the transcript. */
@Composable
internal fun AgentQuestionSection(
    question: AgentQuestion,
    agentName: String,
    dispatch: (AgentIntent) -> Unit,
    maxHeight: Dp,
) {
    val colors = LocalIntelliJColors.current
    val cardShape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    CompositionLocalProvider(LocalContentColor provides colors.textPrimary) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(colors.toolCardBackground)
                        .border(Dimensions.dividerThickness.dp, colors.agentCardBorder, cardShape)
                        .padding(Spacing.md.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(Dimensions.iconMd.dp),
                    )
                    Text(
                        "$agentName needs your input",
                        color = colors.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                }
                Column(
                    Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Text(question.message, color = colors.textPrimary, fontSize = 12.sp)
                    Text(
                        "Only provide non-sensitive information.",
                        color = colors.textMuted,
                        fontSize = 11.sp,
                    )
                    question.fields.forEach { field ->
                        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                            Text(
                                "${field.title}${if (field.required) " (required)" else " (optional)"}",
                                color = colors.textPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            field.description?.let {
                                Text(it, color = colors.textSecondary, fontSize = 11.sp)
                            }
                            val values = question.answers[field.id].orEmpty()
                            if (field.choices.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                                    verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                                ) {
                                    field.choices.entries.forEachIndexed { index, (value, label) ->
                                        val chosen = value in values
                                        QuestionChoiceChip(
                                            number = index + 1,
                                            label = label,
                                            chosen = chosen,
                                            onClick = {
                                                val updated =
                                                    if (chosen) {
                                                        values - value
                                                    } else if (field.type == "array") {
                                                        values + value
                                                    } else {
                                                        listOf(value)
                                                    }
                                                dispatch(AgentIntent.AnswerQuestion(question.id, field.id, updated))
                                            },
                                        )
                                    }
                                }
                            } else {
                                QuestionTextField(
                                    value = values.firstOrNull().orEmpty(),
                                    placeholder = field.title,
                                    onValueChange = {
                                        dispatch(
                                            AgentIntent.AnswerQuestion(
                                                question.id,
                                                field.id,
                                                if (it.isEmpty()) emptyList() else listOf(it),
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    }
                    question.error?.let {
                        Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(Dimensions.dividerThickness.dp)
                            .background(colors.divider),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    IntelliJButton(
                        "Send answer",
                        style = ButtonStyle.PRIMARY,
                        onClick = { dispatch(AgentIntent.ResolveQuestion(question.id, "accept")) },
                    )
                    IntelliJButton(
                        "Decline",
                        style = ButtonStyle.SECONDARY,
                        onClick = { dispatch(AgentIntent.ResolveQuestion(question.id, "decline")) },
                    )
                    IntelliJButton(
                        "Cancel question",
                        style = ButtonStyle.SECONDARY,
                        onClick = { dispatch(AgentIntent.ResolveQuestion(question.id, "cancel")) },
                    )
                }
            }
        }
    }
}

@Composable
private fun QuestionChoiceChip(
    number: Int,
    label: String,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val fill = if (chosen) colors.treeSelectionBackground else colors.surface
    val stroke = if (chosen) colors.accent else colors.border
    Row(
        modifier =
            Modifier
                .heightIn(min = Dimensions.chipHeight.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .background(fill)
                .border(Dimensions.dividerThickness.dp, stroke, shape)
                .semantics {
                    selected = chosen
                    role = Role.Button
                }.clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        if (chosen) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        } else {
            KeyHint(number.toString())
        }
        Text(
            text = label,
            color = colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = if (chosen) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
private fun QuestionTextField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.inputBackground)
                .border(Dimensions.dividerThickness.dp, colors.inputBorder, shape)
                .padding(Spacing.sm.dp),
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = colors.inputPlaceholder, fontSize = 12.sp)
        }
        @Suppress("DEPRECATION")
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle =
                MaterialTheme.typography.bodySmall.copy(
                    color = colors.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                ),
            cursorBrush = SolidColor(colors.accent),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = placeholder },
        )
    }
}
