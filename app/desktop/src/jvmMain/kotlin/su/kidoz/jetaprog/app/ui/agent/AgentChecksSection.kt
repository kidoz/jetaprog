package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant

/** Persistent active checkout identity; switch controls refer to a different checkout. */
@Composable
internal fun AgentWorkspaceContext(
    workspace: String,
    description: String = "Active workspace",
    actions: (@Composable () -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val resolved = workspace.ifBlank { "Workspace unavailable" }
    var showPath by remember(workspace) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().background(colors.surface)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimensions.breadcrumbsHeight.dp)
                    .padding(horizontal = Spacing.md.dp, vertical = Spacing.xxs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = null,
                tint = if (workspace.isBlank()) colors.textMuted else colors.iconFolder,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
            BoxWithConstraints(Modifier.weight(1f)) {
                val style = LocalTextStyle.current.copy(fontFamily = JetaProgFonts.codeFont, fontSize = 11.sp)
                val measure = rememberTextMeasurer()
                val width = constraints.maxWidth
                val label =
                    remember(resolved, width, measure, style) {
                        workspaceLabel(resolved) { measure.measure(it, style, softWrap = false).size.width <= width }
                    }
                Text(
                    label,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadius.dp))
                            .semantics {
                                contentDescription = description
                                stateDescription = resolved
                            }.clickable(enabled = workspace.isNotBlank(), onClickLabel = "Show full path") {
                                showPath = true
                            },
                    style = style,
                    color = if (workspace.isBlank()) colors.textMuted else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
                PopupChromeMenu(showPath, { showPath = false }) {
                    SelectionContainer {
                        Text(
                            resolved,
                            modifier = Modifier.padding(Spacing.sm.dp),
                            color = colors.textPrimary,
                            fontFamily = JetaProgFonts.codeFont,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
            actions?.invoke()
        }
        Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
    }
}

/** Collapsible command evidence, shared by the expanded and docked agent surfaces. */
@Composable
internal fun AgentChecksSection(
    checks: List<AgentCheck>,
    workspace: String,
    modifier: Modifier = Modifier,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    detailMaxHeight: Dp = Dimensions.popupCompletionMaxHeight.dp,
    showOutputLabel: Boolean = false,
    owner: String? = null,
    dispatch: ((AgentIntent) -> Unit)? = null,
) {
    var localExpanded by remember { mutableStateOf(false) }
    val showingDetails = expanded ?: localExpanded
    val colors = LocalIntelliJColors.current
    CompositionLocalProvider(LocalContentColor provides colors.textPrimary) {
        Column(modifier.fillMaxWidth().background(colors.toolCardBackground)) {
            Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth >= Dimensions.toolWindowDefaultWidth.dp
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = Dimensions.popupRowHeight.dp)
                            .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadius.dp))
                            .semantics {
                                stateDescription = if (showingDetails) "Expanded" else "Collapsed"
                            }.clickable(
                                role = Role.Button,
                                onClickLabel = "Show or hide check evidence",
                            ) {
                                localExpanded = !showingDetails
                                onExpandedChange?.invoke(localExpanded)
                            }.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Icon(
                        if (showingDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(Dimensions.iconMd.dp),
                    )
                    Text(
                        "Checks",
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (wide && showOutputLabel && checks.isNotEmpty()) {
                        Text(
                            if (showingDetails) "Hide output" else "View output",
                            modifier = Modifier.padding(horizontal = Spacing.xs.dp),
                            fontSize = 11.sp,
                            color = colors.textSecondary,
                        )
                    }
                    StatusChip(
                        text = remember(checks) { checkSummary(checks) },
                        tone = checkStatusTone(checks),
                    )
                }
            }
            if (showingDetails) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(
                                Dimensions.dividerThickness.dp,
                            ).background(colors.divider),
                )
                LazyColumn(
                    Modifier
                        .heightIn(max = detailMaxHeight)
                        .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    item {
                        Text(
                            workspace,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    if (checks.isEmpty()) {
                        item {
                            Text(
                                "No command evidence in this session.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    val attempts = checks.asReversed()
                    val ordered =
                        if (showOutputLabel) {
                            val summary = summaryCheck(checks)
                            attempts.sortedBy { it != summary }
                        } else {
                            attempts
                        }
                    val failures = latestFailures(checks)
                    items(ordered, key = { "${it.turnId}:${it.tool.id}" }) { check ->
                        CheckEvidence(check)
                        if (check.status == CheckStatus.FAILED && dispatch != null) {
                            if (check in failures) {
                                CheckFixAction(check) { include ->
                                    dispatch(
                                        AgentIntent.DraftCheckFix(
                                            owner,
                                            workspace,
                                            check.turnId,
                                            check.tool.id,
                                            check.tool.checkRevision,
                                            include,
                                        ),
                                    )
                                }
                            } else {
                                Text("A newer attempt supersedes this result.", color = colors.textSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CheckEvidence(check: AgentCheck) {
    val colors = LocalIntelliJColors.current
    val tone =
        when (check.status) {
            CheckStatus.PASSED -> StatusTone.SUCCESS
            CheckStatus.FAILED -> StatusTone.ERROR
            CheckStatus.STALE, CheckStatus.UNVERIFIED -> StatusTone.WARNING
            CheckStatus.RUNNING -> StatusTone.ACCENT
        }
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surface)
                .border(Dimensions.dividerThickness.dp, colors.divider, shape)
                .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            StatusDot(tone.color())
            Text(
                "${check.status.label} · ${check.tool.name}",
                color = tone.color(),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            check.tool.durationMillis?.let { ms ->
                val text = formatDuration(ms).removePrefix(" · ")
                if (text.isNotEmpty()) {
                    Text(text, color = colors.textMuted, fontSize = 11.sp)
                }
            }
        }
        check.tool.startedAtEpochMillis?.let { time ->
            Text(Instant.ofEpochMilli(time).toString(), color = colors.textMuted, fontSize = 10.sp)
        }
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                Text(
                    check.tool.command ?: check.tool.args,
                    fontFamily = JetaProgFonts.codeFont,
                    fontSize = 12.sp,
                    color = colors.textPrimary,
                )
                Text(checkExplanation(check), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                check.tool.result?.let { result ->
                    CodeBlock(
                        text = result,
                        tint = if (check.status == CheckStatus.FAILED) colors.error else null,
                    )
                }
            }
        }
    }
}

/** Keep the checkout visible on desktop runtimes that only support trailing ellipses. */
private fun workspaceLabel(
    path: String,
    fits: (String) -> Boolean,
): String {
    if (fits(path)) return path
    var low = 0
    var high = path.codePointCount(0, path.length)

    fun suffix(count: Int) = path.substring(path.offsetByCodePoints(path.length, -count))
    while (low < high) {
        val count = (low + high + 1) / 2
        if (fits("…" + suffix(count))) low = count else high = count - 1
    }
    val tail = suffix(low)
    val separator = tail.indexOfAny(charArrayOf('/', '\\'))
    return "…" + if (separator >= 0 && separator < tail.lastIndex) tail.substring(separator) else tail
}

@Composable
private fun CheckFixAction(
    check: AgentCheck,
    insert: (Boolean) -> Unit,
) {
    var include by remember(check) { mutableStateOf(false) }
    val excerpt = check.failureExcerpt()
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        if (excerpt.isNotBlank()) {
            IntelliJButton(if (include) "Omit output" else "Include output excerpt", onClick = { include = !include })
            if (include) CodeBlock(text = excerpt, tint = null)
        }
        IntelliJButton("Draft fix request", onClick = { insert(include) })
    }
}
