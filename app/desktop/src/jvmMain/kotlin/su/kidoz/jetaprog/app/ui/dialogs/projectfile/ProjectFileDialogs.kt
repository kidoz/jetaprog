package su.kidoz.jetaprog.app.ui.dialogs.projectfile

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.FileIcon
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * Prompts for a single file or directory name.
 *
 * Used for New File, New Folder and Rename; Enter confirms, Escape cancels.
 */
@Composable
public fun ProjectFileNameDialog(
    title: String,
    confirmLabel: String,
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(title, initialName) { mutableStateOf(initialName) }
    val focusRequester = remember { FocusRequester() }
    val submit = { if (name.isNotBlank()) onConfirm(name.trim()) }

    DialogOverlay(isVisible = true, onDismiss = onDismiss) {
        LaunchedEffect(title, initialName) { focusRequester.requestFocus() }
        DialogContainer(
            modifier =
                Modifier
                    .width(400.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else {
                            when (event.key) {
                                Key.Enter -> {
                                    submit()
                                    true
                                }

                                Key.Escape -> {
                                    onDismiss()
                                    true
                                }

                                else -> {
                                    false
                                }
                            }
                        }
                    },
        ) {
            Text(
                text = title,
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(Spacing.md.dp))

            IntelliJTextField(
                value = name,
                onValueChange = { name = it },
                label = "Name",
                modifier = Modifier.fillMaxWidth(),
                inputModifier = Modifier.focusRequester(focusRequester),
            )
            Spacer(modifier = Modifier.height(Spacing.lg.dp))

            DialogButtons(
                confirmLabel = confirmLabel,
                confirmEnabled = name.isNotBlank(),
                onConfirm = submit,
                onDismiss = onDismiss,
            )
        }
    }
}

/**
 * Confirms deletion of [name], which cannot be undone from within the IDE.
 */
@Composable
public fun ProjectFileDeleteDialog(
    name: String,
    isDirectory: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ProjectFileDeleteDialog(listOf(DeleteTarget(name, isDirectory)), null, onConfirm, onDismiss)
}

internal data class DeleteTarget(
    val path: String,
    val directory: Boolean,
)

@Composable
internal fun ProjectFileDeleteDialog(
    targets: List<DeleteTarget>,
    trashName: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val single = targets.singleOrNull()
    val subject =
        when {
            single == null -> "${targets.size} items"
            single.directory -> "folder"
            else -> "file"
        }
    val title = if (trashName == null) "Delete $subject permanently?" else "Move $subject to $trashName?"
    val contents =
        when {
            single?.directory == true -> "This includes everything inside the folder. "
            targets.any { it.directory } -> "This includes everything inside the selected folders. "
            else -> ""
        }
    val consequence =
        when {
            trashName == null -> "This action cannot be undone."
            single == null -> "You can restore these items from the $trashName."
            else -> "You can restore this $subject from the $trashName."
        }
    val colors = LocalIntelliJColors.current
    val cancel = remember { FocusRequester() }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    DialogOverlay(onDismiss = onDismiss, scrim = colors.dialogOverlay.copy(alpha = 0.36f)) {
        BoxWithConstraints {
            val compact = maxHeight < 280.dp || maxWidth < 340.dp
            val gap = if (compact) Spacing.xs.dp else Spacing.lg.dp
            DialogContainer(
                modifier =
                    Modifier
                        .padding(if (compact) Spacing.xs.dp else Spacing.md.dp)
                        .width(460.dp)
                        .semantics { dialog() }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            val page = list.layoutInfo.viewportSize.height * 0.9f
                            when (event.key) {
                                Key.PageDown -> scope.launch { list.scrollBy(page) }
                                Key.PageUp -> scope.launch { list.scrollBy(-page) }
                                Key.MoveHome -> scope.launch { list.scrollToItem(0) }
                                Key.MoveEnd -> scope.launch { list.scrollToItem(targets.lastIndex) }
                                else -> return@onPreviewKeyEvent false
                            }
                            true
                        },
                contentPadding = if (compact) Spacing.md.dp else Spacing.xl.dp,
                cornerRadius = 12.dp,
            ) {
                LaunchedEffect(Unit) { cancel.requestFocus() }
                Text(
                    text = title,
                    modifier = Modifier.semantics { heading() },
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(gap))
                Box(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 180.dp)) {
                    LazyColumn(
                        state = list,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(end = Spacing.md.dp)
                                .focusProperties { canFocus = false },
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    ) {
                        items(targets) { target -> DeleteTargetRow(target) }
                    }
                    if (list.canScrollBackward || list.canScrollForward) {
                        Box(Modifier.matchParentSize()) {
                            VerticalScrollbar(
                                rememberScrollbarAdapter(list),
                                Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(if (compact) Spacing.xs.dp else Spacing.md.dp))
                Text(
                    text = contents + consequence,
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(gap))
                DialogButtons(
                    confirmLabel = if (trashName == null) "Delete $subject" else "Move to $trashName",
                    confirmEnabled = true,
                    onConfirm = onConfirm,
                    onDismiss = onDismiss,
                    cancelModifier = Modifier.focusRequester(cancel),
                    style = if (trashName == null) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
                )
            }
        }
    }
}

@Composable
private fun DeleteTargetRow(target: DeleteTarget) {
    val colors = LocalIntelliJColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        if (target.directory) {
            Icon(Icons.Default.Folder, "Folder", Modifier.size(Dimensions.iconLg.dp), colors.iconFolder)
        } else {
            FileIcon(target.path.substringAfterLast('/'))
        }
        Text(target.path, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun DialogButtons(
    confirmLabel: String,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    cancelModifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.PRIMARY,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJButton(text = "Cancel", onClick = onDismiss, modifier = cancelModifier)
        IntelliJButton(text = confirmLabel, onClick = onConfirm, style = style, enabled = confirmEnabled)
    }
}
