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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.agent.ReviewAnchor
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.panels.FileBadge
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** A file or inclusive line-range comment collected before sending a revision request. */
@Immutable
public data class ReviewComment(
    val id: String,
    val path: String,
    val lines: String,
    val text: String,
    val scope: ReviewScope,
    val resolved: Boolean = false,
    val anchor: ReviewAnchor? = null,
    val needsRecheck: Boolean = false,
)

/** Renders a revision request as ordinary editable user text. */
internal fun reviewFeedbackPrompt(comments: List<ReviewComment>): String =
    buildString {
        append("Please revise the changes using this review feedback:\n")
        comments.forEachIndexed { index, comment ->
            append("\n${index + 1}. ${comment.promptText()}\n")
        }
    }

internal fun ReviewComment.promptText(): String =
    buildString {
        append(path)
        if (lines.isNotBlank()) append(":$lines")
        append(if (scope == ReviewScope.AGENT) " (Agent changes)" else " (Workspace changes; origin may be mixed)")
        if (scope == ReviewScope.WORKSPACE && anchor != null) append(" · ${anchor.side}")
        append("\n${text.trim()}")
    }

/** Accepts a one-based line or inclusive range; empty means the whole file. */
internal fun validReviewLines(lines: String): Boolean {
    if (lines.isBlank()) return true
    val parts = lines.split('-')
    if (parts.size !in 1..2) return false
    val start = parts.first().toIntOrNull() ?: return false
    val end = parts.last().toIntOrNull() ?: return false
    return start > 0 && end >= start
}

/** Batched line-range feedback stays editable in the composer before the user chooses Send or Queue. */
@Composable
internal fun AgentReviewFeedback(
    state: AgentUiState,
    paths: List<String>,
    dispatch: (AgentIntent) -> Unit,
    pendingAnnotation: ReviewAnnotationTarget? = null,
) {
    val colors = LocalIntelliJColors.current
    var expanded by remember(state.activeRecordId) { mutableStateOf(false) }
    var path by remember(state.activeRecordId, state.reviewScope) { mutableStateOf("") }
    var lines by remember(state.activeRecordId, state.reviewScope) { mutableStateOf("") }
    var comment by remember(state.activeRecordId, state.reviewScope) { mutableStateOf("") }
    LaunchedEffect(pendingAnnotation?.requestId, paths) {
        val target = pendingAnnotation ?: return@LaunchedEffect
        val matched = paths.firstOrNull { sameReviewPath(it, target.path, state.workspacePath) } ?: target.path
        path = matched
        lines = target.lines
        expanded = true
    }
    val pending = state.pendingFeedback()
    val cardShape = RoundedCornerShape(Dimensions.cornerRadius.dp)

    CompositionLocalProvider(LocalContentColor provides colors.textPrimary) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(colors.toolCardBackground)
                    .border(Dimensions.dividerThickness.dp, colors.divider, cardShape),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            DisclosureRow(
                label =
                    if (expanded) {
                        "Hide feedback"
                    } else {
                        "Review feedback (${state.reviewComments.count {
                            !it.resolved
                        }})"
                    },
                summary =
                    when {
                        expanded -> null
                        state.reviewComments.any { it.needsRecheck && !it.resolved } -> "Needs recheck"
                        pending.isNotEmpty() -> "Ready to preview"
                        state.reviewComments.any { !it.resolved } -> "In draft"
                        state.reviewComments.isNotEmpty() -> "Resolved"
                        else -> null
                    },
                expanded = expanded,
                onToggle = { expanded = !expanded },
                onClickLabel = "Show or hide review feedback",
                modifier = Modifier.padding(vertical = Spacing.xxs.dp),
            )
            if (expanded) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(
                                max = Dimensions.popupCompletionMaxHeight.dp,
                            ).verticalScroll(
                                rememberScrollState(),
                            ).padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Text(
                        "Choose a file, then add a comment. Lines are optional.",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    ) {
                        paths.forEach { candidate ->
                            val short = candidate.removePrefix(state.workspacePath.trimEnd('/') + "/")
                            val active = path == candidate
                            val chipShape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
                            Row(
                                modifier =
                                    Modifier
                                        .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                                        .agentFocusRing(chipShape)
                                        .clip(chipShape)
                                        .background(if (active) colors.treeSelectionBackground else colors.surface)
                                        .border(
                                            Dimensions.dividerThickness.dp,
                                            if (active) colors.accent else colors.divider,
                                            chipShape,
                                        ).semantics {
                                            contentDescription = "Comment on $candidate"
                                            selected = active
                                            role = Role.Button
                                        }.clickable(role = Role.Button) { path = candidate }
                                        .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                            ) {
                                FileBadge(short.substringAfterLast('/'))
                                Text(
                                    short,
                                    color = colors.textPrimary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (path.isNotBlank()) {
                        Text(path, color = colors.textMuted, fontSize = 11.sp, fontFamily = JetaProgFonts.codeFont)
                    }
                    FeedbackField(lines, { lines = it }, "Line or range (for example 12-18)")
                    FeedbackField(comment, { comment = it }, "Review comment")
                    if (!validReviewLines(lines)) {
                        Text("Use a positive line number or an ordered range.", color = colors.error, fontSize = 11.sp)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    ) {
                        IntelliJButton(
                            "Add comment",
                            enabled = path in paths && comment.isNotBlank() && validReviewLines(lines),
                            onClick = {
                                dispatch(AgentIntent.AddReviewComment(path, lines, comment))
                                comment = ""
                                lines = ""
                            },
                        )
                        IntelliJButton(
                            "Preview in composer",
                            style = ButtonStyle.PRIMARY,
                            enabled = pending.isNotEmpty(),
                            onClick = { dispatch(AgentIntent.ComposeReviewFeedback) },
                        )
                    }
                    state.reviewComments.forEach { item ->
                        val itemShape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .background(colors.surface)
                                    .border(Dimensions.dividerThickness.dp, colors.divider, itemShape)
                                    .padding(Spacing.sm.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
                            ) {
                                Text(
                                    "${item.path}${if (item.lines.isBlank()) "" else ":${item.lines}"}",
                                    color = colors.accent,
                                    fontSize = 11.sp,
                                    fontFamily = JetaProgFonts.codeFont,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(item.text, color = colors.textPrimary, fontSize = 12.sp)
                                val status =
                                    when {
                                        item.resolved -> "Resolved"
                                        item.needsRecheck -> "Needs recheck"
                                        item.inDraft(state.composerInput) -> "In draft"
                                        else -> "Open"
                                    }
                                Text(
                                    status + " · " + (item.anchor?.side ?: item.scope.name),
                                    color = colors.textSecondary,
                                )
                                if (item.needsRecheck) {
                                    item.anchor?.let { anchor ->
                                        Text("Original lines ${anchor.lines}", color = colors.textSecondary)
                                        Text(
                                            anchor.context.joinToString("\n"),
                                            color = colors.textPrimary,
                                            fontFamily = JetaProgFonts.codeFont,
                                        )
                                    }
                                    Text(
                                        "Choose a file and new range above, then reattach.",
                                        color = colors.textSecondary,
                                    )
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                                    IntelliJButton(if (item.resolved) "Reopen" else "Resolve", onClick = {
                                        dispatch(AgentIntent.ResolveNote(item.id, !item.resolved))
                                    })
                                    if (!item.resolved && item.scope == state.reviewScope && item.lines.isNotBlank()) {
                                        IntelliJButton(
                                            "Reattach",
                                            enabled =
                                                path in paths && lines.isNotBlank() && validReviewLines(lines),
                                            onClick = { dispatch(AgentIntent.ReattachNote(item.id, path, lines)) },
                                        )
                                    }
                                }
                            }
                            IconActionButton(
                                icon = Icons.Default.Close,
                                label = "Remove comment",
                                onClick = { dispatch(AgentIntent.RemoveReviewComment(item.id)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedbackField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.inputBackground)
                    .border(Dimensions.dividerThickness.dp, colors.inputBorder, shape)
                    .padding(Spacing.sm.dp),
        ) {
            @Suppress("DEPRECATION")
            BasicTextField(
                value,
                onChange,
                textStyle =
                    MaterialTheme.typography.bodySmall.copy(
                        color = colors.textPrimary,
                        fontFamily = JetaProgFonts.codeFont,
                    ),
                cursorBrush = SolidColor(colors.accent),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = Dimensions.popupCompletionMaxHeight.dp)
                        .semantics { contentDescription = label },
            )
        }
    }
}
