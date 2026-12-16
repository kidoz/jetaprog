package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.folding.DependencyFold
import su.kidoz.jetaprog.editor.folding.DependencyFolding
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.ReplacementPreview

internal fun ReplacementPreview.fieldValue(source: String): TextFieldValue {
    val range = TextRange(sourceAnchor, sourceCaret)
    return TextFieldValue(source.replaceRange(range.min, range.max, insertion), TextRange(anchor, caret))
}

internal fun ReplacementPreview.restore(state: EditorState): FoldedReplacement {
    val range = TextRange(sourceAnchor, sourceCaret)
    val folds = DependencyFolding.detect(state.content, state.languageId)
    return FoldedReplacement(
        TextFieldValue(state.content, range),
        folds.filter { it.start < range.max && it.end > range.min },
    )
}

/** The original document stays in the model while the field edits a proposed replacement. */
internal class FoldedReplacement(
    val original: TextFieldValue,
    folds: List<DependencyFold>,
) {
    val keys = folds.map { it.key }.toSet()
    private val label = folds.map { it.label }.distinct().singleOrNull() ?: "declarations"
    val description = "${folds.sumOf { it.declarationCount }} folded $label"

    // Compose resets its internal composing range after the editor moves an IME edit
    // to a more recent selection. The next candidate may arrive as a plain insertion.
    var rebasedCandidate: TextFieldValue? = null

    private val start = original.selection.min
    private val tail = original.text.length - original.selection.max

    // A pointer move or edit outside the proposed text must never change the replacement target.
    fun contains(value: TextFieldValue): Boolean {
        val end = value.text.length - tail
        return end > start && value.selection.min >= start && value.selection.max <= end &&
            value.text.regionMatches(0, original.text, 0, start) &&
            value.text.regionMatches(end, original.text, original.selection.max, tail)
    }

    // Keep only the inserted text. IME composition and the untouched source belong to the live field.
    fun snapshot(value: TextFieldValue): ReplacementPreview =
        ReplacementPreview(
            original.selection.start,
            original.selection.end,
            value.text.substring(start, value.text.length - tail),
            value.selection.start,
            value.selection.end,
        )

    val excerpt: String =
        original.text
            .substring(start, minOf(original.selection.max, start + EXCERPT_LIMIT))
            .trim()
            .lineSequence()
            .first()

    private companion object {
        const val EXCERPT_LIMIT = 100
    }
}

@Composable
internal fun FoldedReplacementBar(
    preview: FoldedReplacement,
    composing: Boolean,
    apply: () -> Unit,
    cancel: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    FlowRow(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.toolWindowHeader)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = "Preview · ${preview.description} · Save paused",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
            )
            Text(
                text = "Original · ${preview.excerpt}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = JetaProgFonts.codeFont,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            IntelliJButton("Cancel (Esc)", cancel)
            IntelliJButton("Replace (Enter)", apply, style = ButtonStyle.PRIMARY, enabled = !composing)
        }
    }
}
