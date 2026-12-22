package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.app.mcp.McpMergeBlock
import su.kidoz.jetaprog.app.mcp.McpMergeDiff
import su.kidoz.jetaprog.app.mcp.McpMergeResults
import su.kidoz.jetaprog.app.mcp.McpMergeReview
import su.kidoz.jetaprog.app.mcp.fileLines
import su.kidoz.jetaprog.app.mcp.preview
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.inputFrame
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun McpMergePanel(
    review: McpMergeReview,
    busy: Boolean,
    error: String?,
    onIntent: (SettingsIntent) -> Unit,
) {
    // Keep drafts outside lazy items so scrolling and switching versions preserve the text and caret.
    var choices by remember(review.id) { mutableStateOf(emptyMap<Int, Boolean>()) }
    var drafts by remember(review.id) { mutableStateOf(emptyMap<Int, TextFieldValue>()) }
    var preview by remember(review.id) { mutableStateOf<SettingsIntent.ApplyMcpMerge?>(null) }
    val reviewScroll = remember(review.id) { LazyListState() }
    val snapshot = preview
    if (snapshot != null && !review.submitted) {
        MergePreview(review, snapshot, busy, { preview = null }, onIntent)
        return
    }
    val custom = drafts.filterKeys { it !in choices }.mapValues { it.value.text }
    val results = McpMergeResults(choices, custom)
    val action = if (review.redo) "redo" else "undo"
    val unresolved = review.conflicts.size - choices.size - custom.size
    val validation = results.error(review.conflicts)
    val accepted = review.accepted(results).size
    val colors = LocalIntelliJColors.current
    val heading = remember { BringIntoViewRequester() }
    LaunchedEffect(review) { heading.bringIntoView() }
    Text(
        "Review $action · Saved files changed",
        modifier = Modifier.bringIntoViewRequester(heading),
        color = colors.textPrimary,
        fontSize = 14.sp,
    )
    McpNote("Compare the expected text, the saved file and the proposed $action. Unrelated edits stay in place.")
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = Dimensions.dialogFilePickerListHeight.dp),
        state = reviewScroll,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        for (file in review.files) {
            items(file.blocks) { block ->
                val key = block.conflict
                MergeBlock(
                    file.relative,
                    block,
                    action,
                    choices[key],
                    drafts[key],
                    busy || review.submitted,
                    choose = { if (key != null) choices = choices + (key to it) },
                    edit = {
                        if (key != null) {
                            choices = choices - key
                            drafts = drafts + (key to it)
                        }
                    },
                )
            }
        }
    }
    if (review.submitted) {
        if (!busy) {
            McpNote(error ?: "This review expired.")
            McpNote("Copy any edited results you need before closing this review.")
            IntelliJButton("Close review", { onIntent(SettingsIntent.CancelMcpMerge(review.id)) })
        }
        return
    }
    when {
        unresolved > 0 -> McpNote("Unresolved conflicts · $unresolved")
        validation != null -> McpNote(validation)
        accepted == 0 -> McpNote("All current changes will be kept.")
        else -> McpNote("Selected for $action · $accepted")
    }
    if (review.edit.tool == "rename_symbol") McpNote("A partial rename can leave unresolved references.")
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJButton(
            if (accepted == 0 && unresolved == 0) "Keep current files" else "Preview merge",
            {
                val resolution = SettingsIntent.ApplyMcpMerge(review.id, choices, custom)
                if (accepted == 0) onIntent(resolution) else preview = resolution
            },
            enabled = !busy && validation == null,
            style = ButtonStyle.PRIMARY,
        )
        IntelliJButton("Cancel merge", { onIntent(SettingsIntent.CancelMcpMerge(review.id)) }, enabled = !busy)
    }
}

@Composable
private fun MergeBlock(
    relative: String,
    block: McpMergeBlock,
    action: String,
    choice: Boolean?,
    draft: TextFieldValue?,
    busy: Boolean,
    choose: (Boolean) -> Unit,
    edit: (TextFieldValue) -> Unit,
) {
    val editing = draft != null && choice == null
    val colors = LocalIntelliJColors.current
    val useProposed = if (block.conflict == null) block.parts.isNotEmpty() else choice
    val status =
        when {
            block.parts.isEmpty() -> "Keep saved edit"
            block.current == block.proposed -> "Already matches"
            block.conflict == null -> "Apply $action"
            editing -> "Edited result"
            choice == null -> "Choose a version"
            choice -> "Use proposed"
            else -> "Keep current"
        }
    Column(
        Modifier.fillMaxWidth().background(colors.background).padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        McpNote("$relative · Line ${block.line} · $status")
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            MergeText("Expected", block.expected, Modifier.weight(1f))
            MergeText("Current", block.current, Modifier.weight(1f), useProposed == false)
            MergeText("Proposed $action", block.proposed, Modifier.weight(1f), useProposed == true)
        }
        if (block.conflict != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton(
                    "Keep current",
                    { choose(false) },
                    enabled = !busy,
                    style = if (choice == false) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                )
                IntelliJButton(
                    "Use proposed",
                    { choose(true) },
                    enabled = !busy,
                    style = if (choice == true) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                )
                IntelliJButton(
                    "Edit result",
                    {
                        val initial = if (choice == true) block.proposed else block.current
                        edit(draft ?: TextFieldValue(initial, TextRange(initial.length)))
                    },
                    enabled = !busy,
                    style = if (editing) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                )
            }
            if (editing) MergeEditor(block, requireNotNull(draft), busy, edit)
        }
    }
}

@Composable
private fun MergeEditor(
    block: McpMergeBlock,
    value: TextFieldValue,
    readOnly: Boolean,
    edit: (TextFieldValue) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }

    // Desktop collapses the selection just before focus moves to an insertion button.
    // Use the last range shown while focused, resetting it whenever the text changes.
    var range by remember(value.text) { mutableStateOf(value.selection) }
    SideEffect { if (focused) range = value.selection }

    fun insert(text: String) {
        val updated = value.text.replaceRange(range.min, range.max, text)
        edit(TextFieldValue(updated, TextRange(range.min + text.length)))
        focus.requestFocus()
    }
    val detail =
        when {
            value.text == block.current -> "Unchanged"
            value.text.isEmpty() -> "Deletes this region"
            value.text.endsWith("\r\n") -> "Ends with CRLF"
            value.text.endsWith("\n") -> "Ends with LF"
            value.text.endsWith("\r") -> "Ends with CR"
            else -> "No trailing line break"
        }
    McpNote("Result · $detail")
    @Suppress("DEPRECATION")
    BasicTextField(
        value = value,
        onValueChange = edit,
        readOnly = readOnly,
        minLines = 2,
        maxLines = 6,
        textStyle = TextStyle(fontFamily = JetaProgFonts.codeFont, fontSize = 12.sp, color = colors.textPrimary),
        cursorBrush = SolidColor(colors.accent),
        modifier =
            Modifier
                .focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = "Merge result at line ${block.line}" }
                .inputFrame(enabled = true)
                .padding(Spacing.sm.dp),
    )
    if (!readOnly) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton("Insert current", { insert(block.current) }, enabled = block.current.isNotEmpty())
            IntelliJButton("Insert proposed", { insert(block.proposed) }, enabled = block.proposed.isNotEmpty())
        }
    }
}

@Composable
private fun MergeText(
    label: String,
    text: String,
    modifier: Modifier,
    selected: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    val background = if (selected) colors.diffAddedBackground else colors.background
    Column(modifier.background(background).padding(Spacing.xs.dp)) {
        McpNote(label)
        Text(
            remember(text) {
                if (text.isEmpty()) "(empty)" else text.fileLines().joinToString("\n") { JsonPrimitive(it).toString() }
            },
            fontFamily = JetaProgFonts.codeFont,
            fontSize = 12.sp,
            color = LocalIntelliJColors.current.textPrimary,
        )
    }
}

@Composable
private fun MergePreview(
    review: McpMergeReview,
    snapshot: SettingsIntent.ApplyMcpMerge,
    busy: Boolean,
    back: () -> Unit,
    onIntent: (SettingsIntent) -> Unit,
) {
    val diffs by produceState<List<McpMergeDiff>?>(null, review, snapshot) {
        value =
            withContext(Dispatchers.Default) {
                review.preview(McpMergeResults(snapshot.choices, snapshot.customResults))
            }
    }
    val colors = LocalIntelliJColors.current
    val heading = remember { BringIntoViewRequester() }
    val action = if (review.redo) "redo" else "undo"
    LaunchedEffect(review) { heading.bringIntoView() }
    Text(
        "Preview $action · Final changes",
        modifier = Modifier.bringIntoViewRequester(heading),
        color = colors.textPrimary,
        fontSize = 14.sp,
    )
    val files = diffs
    if (files == null) {
        McpNote("Preparing preview…")
    }
    McpMergeBrowser(files, busy) {
        if (review.edit.tool == "rename_symbol") McpNote("A partial rename can leave unresolved references.")
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            if (files != null) {
                IntelliJButton("Confirm merge", { onIntent(snapshot) }, enabled = !busy, style = ButtonStyle.PRIMARY)
            }
            IntelliJButton("Back to review", back, enabled = !busy)
            IntelliJButton("Cancel merge", { onIntent(SettingsIntent.CancelMcpMerge(review.id)) }, enabled = !busy)
        }
    }
}
