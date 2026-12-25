package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.Composable
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.notification.Notification
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.viewmodel.WorktreeClose
import su.kidoz.jetaprog.app.viewmodel.WorktreeCloseQuestion

/**
 * The question of closing a worktree whose changes the main checkout does not have.
 *
 * @param question The worktree and how many files only it holds.
 * @param onRemove Closes the session and removes the folder with those files.
 * @param onKeep Closes the session and leaves the folder.
 * @param onCancel Leaves the session and the folder as they are.
 */
@Composable
internal fun WorktreeCloseDialog(
    question: WorktreeCloseQuestion,
    onRemove: () -> Unit,
    onKeep: () -> Unit,
    onCancel: () -> Unit,
) {
    ConfirmationDialog(
        title = "Close worktree ${worktreeName(question.tree)}?",
        message = worktreeCloseMessage(question.files),
        confirmLabel = "Remove anyway",
        onConfirm = onRemove,
        onDismiss = onCancel,
        alternateLabel = "Keep the folder",
        onAlternate = onKeep,
    )
}

/** The name of the worktree [tree], the one its session tab shows. */
internal fun worktreeName(tree: AgentWorktree): String =
    agentSessionTabLabel(
        AgentCheckoutSummary(
            checkout = AgentCheckout.WORKTREE,
            label = "Worktree",
            branch = tree.branch,
            taskName = tree.taskName,
            path = tree.path,
        ),
    )

/** What the user reads before deciding: [files] changes exist only in the worktree. */
internal fun worktreeCloseMessage(files: Int): String =
    "$files ${if (files == 1) "file has" else "files have"} changes that are not in Main. " +
        "Removing the worktree loses them."

/**
 * The toast that tells how the folder of the worktree called [name] ended. A folder that
 * stayed on purpose comes with a pointer to where it opens again; nothing is said while the
 * user still has to answer.
 */
internal fun worktreeCloseNotice(
    name: String,
    outcome: WorktreeClose?,
): Notification? =
    when (outcome) {
        is WorktreeClose.Removed -> {
            Notification(
                severity = NotificationSeverity.SUCCESS,
                title = "Worktree $name removed",
                message = outcome.branchKept?.let { "Its branch $it was kept: it has commits Main does not have." },
            )
        }

        is WorktreeClose.Kept -> {
            val why = outcome.why
            if (why == null) {
                Notification(
                    severity = NotificationSeverity.INFO,
                    title = "Worktree $name kept",
                    message = "Its session opens again from the folder button in the strip.",
                )
            } else {
                Notification(
                    severity = NotificationSeverity.WARNING,
                    title = "Worktree $name closed, but its folder stayed",
                    message = why,
                )
            }
        }

        null -> {
            null
        }
    }
