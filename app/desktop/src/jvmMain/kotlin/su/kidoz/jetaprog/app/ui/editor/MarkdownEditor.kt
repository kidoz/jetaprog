package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.editing.TextEditingOps
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxTheme
import su.kidoz.jetaprog.settings.model.EditorSettings

/**
 * View mode for markdown editor.
 */
public enum class MarkdownViewMode {
    /** Show only the code editor. */
    EDITOR,

    /** Show both editor and preview side by side. */
    SPLIT,

    /** Show only the preview. */
    PREVIEW,
}

/**
 * Markdown editor with live preview support.
 *
 * @param onFindUsages Passed to the code editor it hosts for its Find Usages context-menu item.
 * @param goToDeclarationShortcut Printed next to the code editor's Go to Declaration item.
 * @param findUsagesShortcut Printed next to the code editor's Find Usages item.
 * @param focusRequest Passed to the code editor it hosts: incremented by the shell
 * whenever the editor was revealed, so the keyboard moves into it.
 * @param onClipboardChange Records a clipboard edit as a separate undo step.
 * @param onFocusRequestHandled Reports that [focusRequest] was served.
 */
@Composable
public fun MarkdownEditor(
    state: EditorState,
    onContentChange: (String) -> Unit,
    onIntent: (EditorIntent) -> Unit = {},
    onGoToDefinition: (TextPosition) -> Unit = {},
    indentUnit: String = TextEditingOps.DEFAULT_INDENT_UNIT,
    settings: EditorSettings = EditorSettings.DEFAULT,
    modifier: Modifier = Modifier,
    syntaxTheme: SyntaxTheme? = null,
    onFindUsages: ((TextPosition) -> Unit)? = null,
    goToDeclarationShortcut: String? = null,
    findUsagesShortcut: String? = null,
    focusRequest: Int = 0,
    onClipboardChange: (String) -> Unit = onContentChange,
    onFocusRequestHandled: () -> Unit = {},
    onSaveSelection: ((String, Int) -> Unit)? = null,
    onInsertSnippet: (() -> Unit)? = null,
) {
    val choices = remember { mutableStateMapOf<String, MarkdownViewMode>() }
    val document = state.activeDocumentUri?.value.orEmpty()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val viewMode =
            choices[document]
                ?: if (maxWidth >= Dimensions.fullStatusWidth.dp) MarkdownViewMode.SPLIT else MarkdownViewMode.EDITOR
        val content = state.content

        Column(modifier = Modifier.fillMaxSize()) {
            // View mode toolbar
            MarkdownToolbar(
                currentMode = viewMode,
                onModeChange = { choices[document] = it },
            )

            // Content area
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
            ) {
                // Editor panel
                if (viewMode == MarkdownViewMode.EDITOR || viewMode == MarkdownViewMode.SPLIT) {
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                    ) {
                        CodeEditor(
                            state = state,
                            onContentChange = onContentChange,
                            onClipboardChange = onClipboardChange,
                            onSaveSelection = onSaveSelection,
                            onInsertSnippet = onInsertSnippet,
                            onCompletionRequest = { triggerKind, triggerCharacter, filterText ->
                                onIntent(
                                    EditorIntent.RequestCompletion(
                                        triggerKind = triggerKind,
                                        triggerCharacter = triggerCharacter,
                                        filterText = filterText,
                                    ),
                                )
                            },
                            onCompletionSelect = { onIntent(EditorIntent.ApplyCompletion(it)) },
                            onCompletionMoveUp = { onIntent(EditorIntent.CompletionMoveUp) },
                            onCompletionMoveDown = { onIntent(EditorIntent.CompletionMoveDown) },
                            onCompletionDismiss = { onIntent(EditorIntent.DismissCompletion) },
                            onCompletionFilterChange = { onIntent(EditorIntent.UpdateCompletionFilter(it)) },
                            onCursorMove = { onIntent(EditorIntent.MoveCursor(it)) },
                            onGoToDefinition = onGoToDefinition,
                            onHoverRequest = { onIntent(EditorIntent.RequestHover(it)) },
                            onHoverDismiss = { onIntent(EditorIntent.DismissHover) },
                            onSignatureHelpNextSignature = { onIntent(EditorIntent.NextSignature) },
                            onSignatureHelpPreviousSignature = { onIntent(EditorIntent.PreviousSignature) },
                            onSignatureHelpDismiss = { onIntent(EditorIntent.DismissSignatureHelp) },
                            onFormatDocument = { onIntent(EditorIntent.FormatDocument) },
                            onIntent = onIntent,
                            onFindUsages = onFindUsages,
                            goToDeclarationShortcut = goToDeclarationShortcut,
                            findUsagesShortcut = findUsagesShortcut,
                            indentUnit = indentUnit,
                            settings = settings,
                            modifier = Modifier.fillMaxSize(),
                            syntaxTheme = syntaxTheme,
                            focusRequest = focusRequest,
                            onFocusRequestHandled = onFocusRequestHandled,
                        )
                    }
                }

                // Divider between panels
                if (viewMode == MarkdownViewMode.SPLIT) {
                    Box(
                        modifier =
                            Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(LocalIntelliJColors.current.border),
                    )
                }

                // Preview panel
                if (viewMode == MarkdownViewMode.PREVIEW || viewMode == MarkdownViewMode.SPLIT) {
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(LocalIntelliJColors.current.background),
                    ) {
                        key(document) {
                            MarkdownPreview(content = content, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownToolbar(
    currentMode: MarkdownViewMode,
    onModeChange: (MarkdownViewMode) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(32.dp)
                .background(LocalIntelliJColors.current.toolWindowBackground)
                .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        Text(
            text = "Markdown",
            fontSize = 12.sp,
            color = LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.weight(1f),
        )

        // View mode buttons
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
        ) {
            ViewModeButton(
                icon = Icons.Default.Code,
                label = "Editor",
                isSelected = currentMode == MarkdownViewMode.EDITOR,
                onClick = { onModeChange(MarkdownViewMode.EDITOR) },
            )
            ViewModeButton(
                icon = Icons.Default.VerticalSplit,
                label = "Split",
                isSelected = currentMode == MarkdownViewMode.SPLIT,
                onClick = { onModeChange(MarkdownViewMode.SPLIT) },
            )
            ViewModeButton(
                icon = Icons.Default.Preview,
                label = "Preview",
                isSelected = currentMode == MarkdownViewMode.PREVIEW,
                onClick = { onModeChange(MarkdownViewMode.PREVIEW) },
            )
        }
    }
}

@Composable
private fun ViewModeButton(
    icon: ImageVector,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val backgroundColor =
        if (isSelected) {
            LocalIntelliJColors.current.selectionBackground
        } else {
            LocalIntelliJColors.current.toolWindowBackground
        }
    val iconColor =
        if (isSelected) {
            LocalIntelliJColors.current.accent
        } else {
            LocalIntelliJColors.current.textSecondary
        }

    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(backgroundColor)
                .clickable(onClick = onClick)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconColor,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            fontSize = 11.sp,
            color = iconColor,
        )
    }
}
