package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle

internal class GitInspection(
    val lines: IntRange,
    val marker: Boolean = false,
)

internal class GitGutter {
    var pages by mutableStateOf<GitLinePages?>(null)
    var comparison by mutableStateOf<GitLineComparison?>(null)
    var error by mutableStateOf<String?>(null)
    var request by mutableStateOf<GitInspection?>(null)

    fun marker(line: Int) {
        request = GitInspection(line..line, marker = true)
    }

    fun inspect(range: IntRange) {
        request = GitInspection(range)
    }

    suspend fun load(target: GitInspection): List<LineReview> {
        val diff = checkNotNull(comparison)
        if (target.marker) return diff.markerEdits(target.lines.first).map { LineReview(it.newLines, local = it) }
        return checkNotNull(pages).reviews(target.lines, diff)
    }
}

internal suspend fun <T> lineResult(block: suspend () -> T): Result<T> =
    try {
        Result.success(withContext(Dispatchers.Default) { block() })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

/** Each effect owns one input snapshot. Replacing the document, revision or text drops its old result immediately. */
@Composable
internal fun rememberGitGutter(
    document: String,
    index: EditorLineIndex,
    enabled: Boolean,
    selection: () -> TextRange,
): GitGutter? {
    val commands = LocalEditorLineCommands.current ?: return null
    val observe = commands.history ?: return null
    if (!enabled || !document.startsWith("file:")) return null
    var revision by remember(commands, document) { mutableStateOf<Result<GitLinePages>?>(null) }
    LaunchedEffect(commands, document) {
        observe(document).catch { emit(Result.failure(it)) }.collectLatest { result ->
            revision = null
            revision = lineResult { GitLinePages(result.getOrThrow()) }
        }
    }
    val current = revision
    val gutter = remember(document, index) { GitGutter() }
    LaunchedEffect(gutter, current) {
        // Keep a request made during the initial read, but invalidate one tied to an older HEAD.
        if (gutter.pages != null || gutter.error != null) gutter.request = null
        gutter.comparison = null
        gutter.pages = current?.getOrNull()
        gutter.error = current?.exceptionOrNull()?.let { it.message ?: "Git history unavailable." }
        val pages = gutter.pages ?: return@LaunchedEffect
        delay(120)
        lineResult {
            val context = currentCoroutineContext()
            GitLineComparison(pages.base, gitRows(index.text)) { context.ensureActive() }
        }.onSuccess { gutter.comparison = it }
            .onFailure { gutter.error = it.message ?: "Cannot compare this file." }
    }
    val inspect by rememberUpdatedState {
        val range = selection()
        gutter.inspect(selectedGitLines(index, range.start, range.end))
    }
    DisposableEffect(commands) {
        commands.inspect = { inspect() }
        commands.toggleBlame = { commands.annotate = !commands.annotate }
        onDispose {
            commands.inspect = null
            commands.toggleBlame = null
        }
    }
    return gutter
}

@Composable
internal fun GitAnnotation(
    gutter: GitGutter,
    line: Int,
) {
    val comparison = gutter.comparison
    val source = comparison?.baseLine(line)
    var name by remember(gutter.pages, source) { mutableStateOf<String?>(null) }
    LaunchedEffect(gutter.pages, source) {
        if (source == null) return@LaunchedEffect
        val pages = gutter.pages ?: return@LaunchedEffect
        name =
            lineResult {
                val row = pages.attribution(source)
                "${row.date}  ${row.author}"
            }.getOrElse { "Blame unavailable" }
    }
    val label =
        when {
            gutter.error != null -> if (line == 0) "Blame unavailable" else ""
            comparison == null -> ""
            source != null -> name ?: "…"
            comparison.edit(line) != null -> "Uncommitted"
            else -> ""
        }
    Text(
        label,
        modifier =
            Modifier
                .width(Dimensions.toolWindowMinWidth.dp)
                .fillMaxHeight()
                .clickable(onClickLabel = "Inspect line ${line + 1}") { gutter.inspect(line..line) }
                .padding(horizontal = Spacing.xs.dp),
        style = editorTextStyle(),
        color = LocalIntelliJColors.current.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
