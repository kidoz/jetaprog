package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.vcs.GitConflict
import su.kidoz.jetaprog.vcs.GitIntegration
import su.kidoz.jetaprog.vcs.RebaseAction
import su.kidoz.jetaprog.vcs.RebasePlan
import su.kidoz.jetaprog.vcs.containsConflictMarkers

@Composable
internal fun RebaseEditor(
    initial: RebasePlan,
    state: VcsState,
    onDismiss: () -> Unit,
    onApply: (RebasePlan) -> Unit,
) {
    var plan by remember(initial) { mutableStateOf(initial) }
    val palette = LocalIntelliJColors.current

    fun move(
        from: Int,
        to: Int,
    ) {
        val steps = plan.steps.toMutableList()
        steps.add(to, steps.removeAt(from))
        plan = plan.copy(steps = steps)
    }
    IntelliJDialog(onDismiss, maxWidth = Dimensions.dialogFilePickerWidth.dp) {
        Column(
            Modifier.fillMaxWidth().padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text("Rebase ${plan.branch} onto ${plan.target.name}", color = palette.textPrimary, fontSize = 14.sp)
            Text(state.repositoryPath, color = palette.textMuted, fontSize = 12.sp)
            Text(
                "Replay from top to bottom. This rewrites history. Dropped commits will be omitted.",
                color = palette.warning,
                fontSize = 12.sp,
            )
            LazyColumn(
                Modifier.heightIn(max = Dimensions.dialogFilePickerListHeight.dp).background(palette.background),
            ) {
                itemsIndexed(plan.steps, key = { _, step -> step.commit.hash }) { index, step ->
                    Row(
                        Modifier.fillMaxWidth().padding(Spacing.xs.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    ) {
                        IntelliJDropdown(
                            step.action,
                            RebaseAction.entries,
                            { action ->
                                val steps = plan.steps.toMutableList()
                                steps[index] = step.copy(action = action)
                                plan = plan.copy(steps = steps)
                            },
                            Modifier.width(Dimensions.gitLogAuthorColumnWidth.dp),
                            itemToString = { it.name.lowercase() },
                            accessibleLabel = "Action for ${step.commit.shortHash}",
                        )
                        Text(
                            step.commit.shortHash,
                            color = palette.accent,
                            fontFamily = JetaProgFonts.codeFont,
                            fontSize = 12.sp,
                        )
                        Text(
                            step.commit.message,
                            color =
                                if (step.action ==
                                    RebaseAction.DROP
                                ) {
                                    palette.error
                                } else {
                                    palette.textPrimary
                                },
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ToolWindowButton(
                            Icons.Default.KeyboardArrowUp,
                            { move(index, index - 1) },
                            "Move ${step.commit.shortHash} up",
                            enabled = index > 0,
                        )
                        ToolWindowButton(
                            Icons.Default.KeyboardArrowDown,
                            { move(index, index + 1) },
                            "Move ${step.commit.shortHash} down",
                            enabled = index < plan.steps.lastIndex,
                        )
                    }
                }
            }
            val hint =
                if (plan.valid) {
                    "Squash combines messages. Fixup keeps the earlier message."
                } else {
                    "Start with a pick and keep at least one commit."
                }
            Text(
                state.error ?: hint,
                color =
                    if (plan.valid &&
                        state.error == null
                    ) {
                        palette.textSecondary
                    } else {
                        palette.error
                    },
                fontSize = 12.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
                IntelliJButton("Cancel", onDismiss, enabled = !state.isBusy)
                IntelliJButton(
                    "Start rebase",
                    { onApply(plan) },
                    style = ButtonStyle.DANGER,
                    enabled = plan.valid && !state.isBusy,
                )
            }
        }
    }
}

internal data class ConflictBlock(
    val range: IntRange,
    val left: String,
    val right: String,
)

private val marker = Regex("""(?m)^(<{7,}|>{7,}|\|{7,}|={7,})(?: [^\r\n]*)?(?:\r?\n|$)""")

/** Never span two conflict blocks if a user has partially edited a marker. */
internal fun firstConflict(
    text: String,
    startIndex: Int = 0,
): ConflictBlock? {
    val markers = marker.findAll(text, startIndex).take(4).toList()
    val start = markers.firstOrNull() ?: return null
    val width = start.groupValues[1].length
    if (!start.value.startsWith('<')) return null
    val base = markers.getOrNull(1)?.takeIf { it.groupValues[1] == "|".repeat(width) }
    val dividerIndex = if (base == null) 1 else 2
    val divider = markers.getOrNull(dividerIndex) ?: return null
    val end = markers.getOrNull(dividerIndex + 1) ?: return null
    if (divider.value.trimEnd() != "=".repeat(width) || end.groupValues[1] != ">".repeat(width)) return null
    return ConflictBlock(
        start.range.first..end.range.last,
        text.substring(start.range.last + 1, (base ?: divider).range.first),
        text.substring(divider.range.last + 1, end.range.first),
    )
}

@Composable
internal fun ConflictEditor(
    file: GitConflict,
    state: VcsState,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    val palette = LocalIntelliJColors.current
    var result by remember(file) { mutableStateOf(file.working) }
    var showBase by remember(file) { mutableStateOf(false) }
    val block = remember(result) { firstConflict(result) }
    val unresolved = remember(result) { containsConflictMarkers(result) }
    val rebase = state.integration == GitIntegration.REBASE
    IntelliJDialog(onDismiss, maxWidth = Dimensions.dialogSettingsWidth.dp) {
        Column(
            Modifier.fillMaxWidth().padding(Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text("Resolve ${file.path}", color = palette.textPrimary, fontSize = 14.sp)
            Text(state.repositoryPath, color = palette.textMuted, fontSize = 12.sp)
            Row(
                Modifier.fillMaxWidth().height(Dimensions.dialogFilePickerListHeight.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                ConflictPane(if (rebase) "Onto branch" else "Current", file.ours, Modifier.weight(1f))
                if (showBase) {
                    ConflictPane("Common ancestor", file.base.orEmpty(), Modifier.weight(1f))
                } else {
                    ConflictPane("Result", result, Modifier.weight(1f), block?.range) { result = it }
                }
                ConflictPane(if (rebase) "Replayed commit" else "Incoming", file.theirs, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                if (file.base != null) {
                    IntelliJButton(if (showBase) "Show result" else "Show base", { showBase = !showBase })
                }
                if (!showBase && block != null) {
                    fun take(value: String) {
                        result = result.replaceRange(block.range, value)
                    }
                    IntelliJButton("Take left", { take(block.left) })
                    IntelliJButton("Take right", { take(block.right) })
                    IntelliJButton("Take both", { take(block.left + block.right) })
                }
            }
            val hint =
                when {
                    showBase -> "Show the result to resume editing."
                    !unresolved -> "Ready to stage."
                    block == null -> "Edit the result to remove incomplete conflict markers."
                    else -> "Edit the result or choose a side for the highlighted block."
                }
            Text(
                state.error ?: hint,
                color =
                    if (unresolved ||
                        state.error != null
                    ) {
                        palette.warning
                    } else {
                        palette.success
                    },
                fontSize = 12.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
                IntelliJButton("Cancel", onDismiss, enabled = !state.isBusy)
                IntelliJButton(
                    "Save and stage",
                    { onApply(result) },
                    style = ButtonStyle.PRIMARY,
                    enabled = !unresolved && !state.isBusy && !showBase && state.integration != null,
                )
            }
        }
    }
}

@Composable
internal fun ConflictPane(
    title: String,
    value: String,
    modifier: Modifier,
    highlight: IntRange? = null,
    onChange: ((String) -> Unit)? = null,
) {
    val palette = LocalIntelliJColors.current
    Column(modifier.background(palette.background).padding(Spacing.sm.dp)) {
        Text(title, color = if (onChange != null) palette.accent else palette.textSecondary, fontSize = 12.sp)
        @Suppress("DEPRECATION")
        BasicTextField(
            value = value,
            onValueChange = { onChange?.invoke(it) },
            readOnly = onChange == null,
            visualTransformation =
                remember(highlight, palette) {
                    if (highlight == null) {
                        VisualTransformation.None
                    } else {
                        VisualTransformation { input ->
                            val marked =
                                buildAnnotatedString {
                                    append(input)
                                    if (highlight.last < input.length) {
                                        addStyle(
                                            SpanStyle(background = palette.treeSelectionBackground),
                                            highlight.first,
                                            highlight.last + 1,
                                        )
                                    }
                                }
                            TransformedText(marked, OffsetMapping.Identity)
                        }
                    }
                },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .semantics { contentDescription = "$title content" }
                    .padding(top = Spacing.sm.dp),
            textStyle =
                TextStyle(
                    color = palette.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                    fontSize = 12.sp,
                ),
            cursorBrush = SolidColor(palette.accent),
        )
    }
}
