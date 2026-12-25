package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.panels.FileBadge
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val BRING_LIST_MAX_HEIGHT = 132
private const val BANNER_MULTI_ACTION_DETAIL_MIN_WIDTH = 520

/**
 * Compact status banner describing a background checkout that needs attention or is actively working.
 *
 * @property checkout The hidden checkout this banner refers to.
 * @property title Short headline such as `Worktree needs approval` or `Worktree ready · 2 files`.
 * @property detail Optional single-line context (command, question, active file, or branch).
 * @property tone Visual emphasis level for dot and surface tint.
 * @property actionLabel Primary action text (`Switch`, `Review`).
 * @property opensReview Whether the primary action should open review after switching checkouts.
 * @property blocking Whether this banner requires user attention and cannot be dismissed.
 * @property canBring Whether a worktree bring-back summary can be opened right from this banner.
 * @property dismissKey Stable identity used to reset dismissal when the background status changes.
 */
@Immutable
internal data class BackgroundCheckoutBanner(
    val checkout: AgentCheckout,
    val path: String,
    val title: String,
    val detail: String?,
    val tone: StatusTone,
    val actionLabel: String,
    val opensReview: Boolean,
    val blocking: Boolean,
    val canBring: Boolean,
    val otherActiveCount: Int = 0,
    val dismissKey: String,
)

/**
 * Derives a compact banner when any hidden checkout is running, waiting on the user, failed, or
 * has unreviewed edits. Returns null when all background checkouts are idle and quiet.
 */
internal fun backgroundCheckoutBanner(switcher: AgentWorkspaceSwitcherState): BackgroundCheckoutBanner? {
    val other = switcher.background ?: return null
    val otherActiveCount =
        switcher.backgrounds.count { candidate ->
            candidate.path != other.path &&
                (
                    candidate.needsAttention ||
                        candidate.isRunning ||
                        candidate.status == AgentSessionStatus.REVIEW_READY ||
                        candidate.pendingFiles > 0
                )
        }
    val canBring = switcher.canBring(other)
    return when {
        other.status == AgentSessionStatus.WAITING_APPROVAL -> {
            BackgroundCheckoutBanner(
                checkout = other.checkout,
                path = other.path,
                title = "${other.label} needs approval",
                detail = other.activitySummary ?: other.title,
                tone = StatusTone.WARNING,
                actionLabel = "Switch",
                opensReview = false,
                blocking = true,
                canBring = false,
                otherActiveCount = otherActiveCount,
                dismissKey = "${other.path}:approval:${other.activitySummary}",
            )
        }

        other.waitingForInput -> {
            BackgroundCheckoutBanner(
                checkout = other.checkout,
                path = other.path,
                title = "${other.label} needs your input",
                detail = other.activitySummary ?: other.title,
                tone = StatusTone.WARNING,
                actionLabel = "Switch",
                opensReview = false,
                blocking = true,
                canBring = false,
                otherActiveCount = otherActiveCount,
                dismissKey = "${other.path}:question:${other.activitySummary}",
            )
        }

        other.status == AgentSessionStatus.FAILED -> {
            BackgroundCheckoutBanner(
                checkout = other.checkout,
                path = other.path,
                title = "${other.label} failed",
                detail = other.activitySummary ?: other.title,
                tone = StatusTone.ERROR,
                actionLabel = "Switch",
                opensReview = false,
                blocking = true,
                canBring = canBring,
                otherActiveCount = otherActiveCount,
                dismissKey = "${other.path}:failed:${other.activitySummary}",
            )
        }

        other.isRunning -> {
            BackgroundCheckoutBanner(
                checkout = other.checkout,
                path = other.path,
                title = "${other.label} is working",
                detail = other.activitySummary ?: other.title ?: other.branch,
                tone = StatusTone.ACCENT,
                actionLabel = "Switch",
                opensReview = false,
                blocking = false,
                canBring = false,
                otherActiveCount = otherActiveCount,
                dismissKey = "${other.path}:running:${other.title}",
            )
        }

        other.status == AgentSessionStatus.REVIEW_READY || other.pendingFiles > 0 -> {
            val fileWord = if (other.pendingFiles == 1) "file" else "files"
            BackgroundCheckoutBanner(
                checkout = other.checkout,
                path = other.path,
                title = "${other.label} ready · ${other.pendingFiles} $fileWord",
                detail = other.title ?: other.branch,
                tone = StatusTone.ACCENT,
                actionLabel = "Review",
                opensReview = true,
                blocking = false,
                canBring = canBring,
                otherActiveCount = otherActiveCount,
                dismissKey = "${other.path}:review:${other.pendingFiles}:${other.bringableFiles}",
            )
        }

        else -> {
            null
        }
    }
}

/**
 * Parallel-run status strip rendered above the active attention strip whenever the hidden checkout
 * is running, blocked on user input, failed, or ready for review.
 */
@Composable
internal fun AgentBackgroundCheckoutBanner(
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions,
    modifier: Modifier = Modifier,
) {
    val banner = backgroundCheckoutBanner(switcher) ?: return
    var dismissedKey by remember { mutableStateOf<String?>(null) }
    var showingBringSummary by remember(banner.dismissKey) { mutableStateOf(false) }
    if (!banner.blocking && dismissedKey == banner.dismissKey) return

    val colors = LocalIntelliJColors.current
    val stripBackground =
        when (banner.tone) {
            StatusTone.WARNING -> colors.warning.copy(alpha = 0.08f)
            StatusTone.ERROR -> colors.error.copy(alpha = 0.08f)
            StatusTone.ACCENT -> colors.accentSubtle.copy(alpha = 0.22f)
            else -> colors.toolCardBackground
        }
    val worktree = switcher.allWorktrees.firstOrNull { it.path == banner.path }
    val target = worktree?.let(::agentSessionTabLabel) ?: switcher.main.label
    val headline = if (worktree == null) banner.title else banner.title.replaceFirst(worktree.label, target)

    Column(modifier = modifier.fillMaxWidth().background(stripBackground)) {
        Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val showDetail = !banner.canBring || maxWidth >= BANNER_MULTI_ACTION_DETAIL_MIN_WIDTH.dp
            val narrow = maxWidth < Dimensions.toolWindowDefaultWidth.dp
            FlowRow(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                        .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                StatusDot(banner.tone.color())
                Text(
                    text = headline,
                    modifier = if (narrow) Modifier else Modifier.widthIn(max = this@BoxWithConstraints.maxWidth / 2),
                    overflow = TextOverflow.Ellipsis,
                    color = colors.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = if (narrow) 2 else 1,
                )
                if (banner.otherActiveCount > 0) {
                    StatusChip(
                        text = "+${banner.otherActiveCount} more",
                        tone = StatusTone.NEUTRAL,
                        fontSize = 10.sp,
                    )
                }
                val detailText = banner.detail?.takeIf { !narrow && showDetail && it.isNotBlank() }
                if (detailText != null) {
                    Text(
                        text = detailText,
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (banner.canBring && worktree != null) {
                    BannerActionChip(
                        label = if (showingBringSummary) "Hide files" else "Bring…",
                        contentDesc = "Preview worktree files to bring into main",
                        accent = false,
                        onClick = {
                            if (worktree.bringablePaths.isNotEmpty()) {
                                showingBringSummary = !showingBringSummary
                            } else {
                                actions.onBringWorktreeChanges(worktree.path)
                            }
                        },
                    )
                }
                BannerActionChip(
                    label = if (banner.opensReview || narrow) banner.actionLabel else "Open $target",
                    contentDesc =
                        if (banner.opensReview) {
                            "Review background checkout · $headline"
                        } else {
                            "Switch to background checkout · $headline"
                        },
                    accent = true,
                    onClick = {
                        if (banner.checkout == AgentCheckout.WORKTREE) {
                            val reviewWorktree = actions.onReviewWorktree
                            val reviewHandler = actions.onReviewCheckout
                            when {
                                banner.opensReview && reviewWorktree != null -> reviewWorktree(banner.path)
                                banner.opensReview && reviewHandler != null -> reviewHandler(banner.checkout)
                                else -> actions.onSelectWorktree(banner.path)
                            }
                        } else {
                            val reviewHandler = actions.onReviewCheckout
                            if (banner.opensReview && reviewHandler != null) {
                                reviewHandler(banner.checkout)
                            } else {
                                actions.onSelectCheckout(banner.checkout)
                            }
                        }
                    },
                )
                if (!banner.blocking) {
                    IconActionButton(
                        icon = Icons.Default.Close,
                        label = "Dismiss background status",
                        onClick = { dismissedKey = banner.dismissKey },
                    )
                }
            }
        }
        if (showingBringSummary && worktree != null && worktree.bringablePaths.isNotEmpty()) {
            BringSummaryCard(
                worktreeBranch = worktree.branch,
                mainBranch = switcher.main.branch,
                paths = worktree.bringablePaths,
                onConfirm = {
                    showingBringSummary = false
                    actions.onBringWorktreeChanges(worktree.path)
                },
                onCancel = { showingBringSummary = false },
                modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            )
        }
    }
}

/**
 * Non-destructive pre-bring summary listing the exact relative files that will be copied from the
 * linked worktree into the main checkout for review.
 */
@Composable
internal fun BringSummaryCard(
    worktreeBranch: String?,
    mainBranch: String?,
    paths: List<String>,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val fileWord = if (paths.size == 1) "file" else "files"
    val routeLabel =
        when {
            worktreeBranch != null && mainBranch != null -> "$worktreeBranch → $mainBranch"
            worktreeBranch != null -> "$worktreeBranch → main"
            else -> null
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surface)
                .border(Dimensions.dividerThickness.dp, colors.accent.copy(alpha = 0.65f), shape)
                .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
            Text(
                text = "Bring ${paths.size} $fileWord into main",
                color = colors.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            IconActionButton(
                icon = Icons.Default.Close,
                label = "Cancel bring summary",
                onClick = onCancel,
            )
        }
        routeLabel?.let { route ->
            Text(
                text = route,
                color = colors.accent,
                fontSize = 10.5.sp,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "Copies these worktree files into main for review. Nothing is committed or merged.",
            color = colors.textSecondary,
            fontSize = 11.sp,
        )
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = BRING_LIST_MAX_HEIGHT.dp)
                    .verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                    .background(colors.toolCardBackground)
                    .border(
                        Dimensions.dividerThickness.dp,
                        colors.divider,
                        RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                    ).padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            paths.forEach { path ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    FileBadge(path.substringAfterLast('/'))
                    Text(
                        text = path,
                        color = colors.textPrimary,
                        fontSize = 11.sp,
                        fontFamily = JetaProgFonts.codeFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            IntelliJButton(
                text = "Bring to main",
                style = ButtonStyle.PRIMARY,
                onClick = onConfirm,
                modifier = Modifier.semantics { contentDescription = "Confirm bring changes to main" },
            )
            IntelliJButton(
                text = "Cancel",
                style = ButtonStyle.SECONDARY,
                onClick = onCancel,
            )
        }
    }
}

@Composable
private fun BannerActionChip(
    label: String,
    contentDesc: String,
    accent: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    Box(
        modifier =
            Modifier
                .agentFocusRing(shape)
                .clip(shape)
                .background(if (accent) colors.accentSubtle.copy(alpha = 0.3f) else colors.surface)
                .border(
                    Dimensions.dividerThickness.dp,
                    if (accent) colors.accent else colors.divider,
                    shape,
                ).semantics {
                    contentDescription = contentDesc
                    role = Role.Button
                }.clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (accent) colors.accent else colors.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}
