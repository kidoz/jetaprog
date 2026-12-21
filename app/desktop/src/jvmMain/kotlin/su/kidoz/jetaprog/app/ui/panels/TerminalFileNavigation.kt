package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.terminal.TerminalFileHit
import su.kidoz.jetaprog.app.terminal.TerminalFileMatches
import su.kidoz.jetaprog.app.terminal.TerminalFileResolver
import su.kidoz.jetaprog.app.terminal.TerminalRows
import su.kidoz.jetaprog.app.terminal.TerminalStyledLine
import su.kidoz.jetaprog.app.terminal.fileAt
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.nio.file.Path

/** Both intents reveal the editor through its existing effect collector. */
internal fun terminalFileIntent(
    path: String,
    position: TextPosition?,
): EditorIntent =
    if (position == null) EditorIntent.OpenFile(path, requestFocus = true) else EditorIntent.NavigateTo(path, position)

/** Transient pointer and popup state, scoped to one tab and filter. */
internal class TerminalLinkState(
    val project: String,
    directory: String,
    integration: Boolean,
) {
    val resolver = TerminalFileResolver(project, directory, integration)
    var hover by mutableStateOf<TerminalFileHit?>(null)
    var preview by mutableStateOf<TerminalFileHit?>(null)
    var request by mutableStateOf<Request?>(null)
    var anchor = IntOffset.Zero

    data class Request(
        val hit: TerminalFileHit,
        val selected: Path? = null,
    )

    fun range(
        id: Long,
        line: TerminalStyledLine,
    ): IntRange? = preview?.spans?.firstOrNull { it.id == id && it.line == line }?.range

    fun activate(hit: TerminalFileHit) {
        hover = null
        preview = null
        request = Request(hit)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.terminalFileLinks(
    links: TerminalLinkState?,
    rows: TerminalRows,
    cell: TerminalCellSize,
    list: LazyListState,
    horizontal: ScrollState,
): Modifier {
    if (links == null) return this
    val current by rememberUpdatedState(rows)
    val padding = with(LocalDensity.current) { Spacing.sm.dp.roundToPx() }
    // Run before terminalMouse in the Initial pass. A consumed press never reaches the PTY.
    return pointerInput(links, cell, list, horizontal, padding) {
        awaitPointerEventScope {
            var pressed: TerminalFileHit? = null
            var origin = Offset.Zero
            val threshold = minOf(viewConfiguration.touchSlop, cell.width / 2)
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                val point = change.position
                val type = event.type
                if (type == PointerEventType.Exit || type == PointerEventType.Scroll) {
                    links.hover = null
                    pressed = null
                    continue
                }
                if (type == PointerEventType.Move && change.pressed) {
                    if ((point - origin).getDistance() > threshold) pressed = null
                    continue
                }
                val keys = event.keyboardModifiers
                val modified =
                    !keys.isShiftPressed && !keys.isAltPressed &&
                        (if (DefaultKeymap.isMac) keys.isMetaPressed else keys.isCtrlPressed)
                val item =
                    list.layoutInfo.visibleItemsInfo.firstOrNull {
                        point.y >= it.offset &&
                            point.y < it.offset + it.size
                    }
                val hit =
                    if (item != null && item.index < current.size && item.key == current.lineId(item.index)) {
                        val column = (point.x / cell.width).toInt()
                        current.fileAt(item.index, current[item.index].cursorTextRange(column).start)
                    } else {
                        null
                    }
                if (item != null && hit != null && hit != links.hover && links.request == null) {
                    links.anchor =
                        IntOffset(
                            point.x.toInt() - horizontal.value + padding,
                            item.offset + cell.height + padding,
                        )
                }
                when (type) {
                    PointerEventType.Move, PointerEventType.Enter -> {
                        links.hover = hit?.takeIf { links.request == null && (modified || !it.search) }
                    }

                    PointerEventType.Press -> {
                        links.hover = null
                        pressed = null
                        if (modified && event.button == PointerButton.Primary && hit != null && !change.isConsumed) {
                            origin = point
                            pressed = hit
                            change.consume()
                        }
                    }

                    PointerEventType.Release -> {
                        if (pressed != null && event.button == PointerButton.Primary) {
                            change.consume()
                            if (modified && hit != null && hit == pressed &&
                                (point - origin).getDistance() <= threshold
                            ) {
                                links.activate(hit)
                            }
                        }
                        pressed = null
                    }
                }
            }
        }
    }
}

@Composable
internal fun TerminalFileOverlay(
    links: TerminalLinkState,
    rows: TerminalRows,
    list: LazyListState,
    onOpen: (String, TextPosition?) -> Unit,
) {
    val open by rememberUpdatedState(onOpen)
    val request = links.request
    val hit = request?.hit
    var choices by remember(links, request) { mutableStateOf<TerminalFileMatches?>(null) }
    val valid = hit?.current(rows) == true
    LaunchedEffect(links, request, valid) {
        if (request == null) return@LaunchedEffect
        if (!valid) {
            links.request = null
            return@LaunchedEffect
        }
        val matches = links.resolver.resolve(request.hit, request.selected)
        val single = matches.paths.singleOrNull()
        if (single == null || !matches.complete) {
            choices = matches
        } else if (request.selected == null && request.hit.search) {
            // Search results can go stale. Revalidate through the same gate as a picker choice.
            links.request = request.copy(selected = single)
        } else {
            links.request = null
            open(single.toString(), request.hit.position)
        }
    }
    if (request == null) {
        TerminalFilePreview(links, rows, list)
    } else {
        choices?.let { matches ->
            val entries =
                matches.paths
                    .map { path ->
                        val select = { links.request = request.copy(selected = path) }
                        IdeContextMenuItem(path.relativeLabel(links.project), select)
                    }.toMutableList()
            if (entries.isEmpty()) entries += IdeContextMenuItem("No matching project file", {}, enabled = false)
            if (!matches.complete) entries += IdeContextMenuItem("Partial results", {}, enabled = false)
            IdeContextMenu(links.anchor, entries, onDismiss = { links.request = null })
        }
    }
}

private fun Path.relativeLabel(project: String): String =
    Path
        .of(project)
        .toAbsolutePath()
        .normalize()
        .relativize(this)
        .toString()

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TerminalFilePreview(
    links: TerminalLinkState,
    rows: TerminalRows,
    list: LazyListState,
) {
    var inside by remember(links) { mutableStateOf(false) }
    var label by remember(links) { mutableStateOf<String?>(null) }
    val hover = links.hover
    val current = (hover ?: links.preview)?.current(rows) == true && !list.isScrollInProgress
    LaunchedEffect(links, hover, current, inside) {
        if (!current) {
            links.preview = null
            links.hover = null
        } else if (hover == null) {
            if (inside) return@LaunchedEffect
            delay(180)
            links.preview = null
        } else {
            links.preview = null
            label = null
            val target =
                if (hover.search) {
                    hover.path
                } else {
                    delay(70)
                    val matches = links.resolver.resolve(hover)
                    if (matches.paths.isEmpty()) return@LaunchedEffect
                    matches.paths.singleOrNull()?.relativeLabel(links.project) ?: hover.path
                }
            links.preview = hover
            delay(300)
            label = target
        }
    }
    val preview = links.preview ?: return
    val target = label ?: return
    Popup(offset = links.anchor) {
        Column(
            Modifier
                .widthIn(max = Dimensions.popupHoverWidthMax.dp)
                .popupChrome(Dimensions.cornerRadius.dp)
                .onPointerEvent(PointerEventType.Enter) { inside = true }
                .onPointerEvent(PointerEventType.Exit) { inside = false }
                .clickable { links.activate(preview) }
                .padding(Spacing.sm.dp),
        ) {
            val colors = LocalIntelliJColors.current
            Text(
                target,
                color = colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                if (preview.search) "Find in Project" else "Open in Editor",
                color = colors.accent,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
