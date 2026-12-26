package su.kidoz.jetaprog.app.terminal

import su.kidoz.jetaprog.app.OutputHistory

/**
 * Snapshot of the terminal screen grid.
 */
internal data class TerminalScreenSnapshot(
    val lines: List<String>,
    val styledLines: List<TerminalStyledLine>,
    val images: List<TerminalPlacement>,
    val cursorRow: Int,
    val cursorColumn: Int,
    val cursorLineIndex: Int,
    val inputMode: TerminalInputMode = TerminalInputMode(),
    val isCursorVisible: Boolean = true,
    val title: String? = null,
    val directory: String? = null,
    val directorySource: String? = null,
    val lastCommandExit: Int? = null,
)

internal fun terminalCellWidth(codePoint: Int): Int =
    when {
        codePoint in ' '.code..'~'.code -> 1
        codePoint == ZERO_WIDTH_JOINER -> 0
        ZERO_WIDTH_RANGES.any { codePoint in it } -> 0
        Character.getType(codePoint).isZeroWidthCharacterType() -> 0
        Character.isEmojiPresentation(codePoint) || isWideCharacter(codePoint) -> 2
        else -> 1
    }

internal fun terminalCellWidth(character: Char): Int = terminalCellWidth(character.code)

internal fun terminalCellWidth(
    text: String,
    start: Int,
): Int {
    val base = text.codePointAt(start)
    val next = text.getOrNull(start + Character.charCount(base))
    return if (next == EMOJI_VARIATION_SELECTOR && Character.isEmoji(base)) 2 else terminalCellWidth(base)
}

/**
 * VT-style terminal emulator used by the desktop terminal panel.
 */
internal class TerminalEmulator(
    columns: Int = DEFAULT_COLUMNS,
    rows: Int = DEFAULT_ROWS,
    private val maxScrollbackLines: Int = DEFAULT_SCROLLBACK_LINES,
) {
    private var columns: Int = columns.coerceAtLeast(MIN_COLUMNS)
    private var rows: Int = rows.coerceAtLeast(MIN_ROWS)
    private var cursorRow: Int = 0
    private var cursorColumn: Int = 0
    private var savedCursorRow: Int = 0
    private var savedCursorColumn: Int = 0
    private var primaryCursorRow: Int = 0
    private var primaryCursorColumn: Int = 0
    private var scrollTop: Int = 0
    private var scrollBottom: Int = this.rows - 1
    private var isCursorVisible: Boolean = true
    private var parserState: ParserState = ParserState.Ground
    private val sequenceBuffer: StringBuilder = StringBuilder()
    private var sequenceOverflowed: Boolean = false
    private var controlStringType: Char = ' '
    private var scrollback = OutputHistory<TerminalStyledLine>(maxScrollbackLines)
    private var currentStyle: TerminalCellStyle = TerminalCellStyle()
    private var currentHyperlink: String? = null
    private val primaryGraphics = TerminalGraphics()
    private var graphics = primaryGraphics
    private var primaryScreen: MutableList<GridRow> = blankScreen()
    private var alternateScreen: MutableList<GridRow>? = null
    private var screen: MutableList<GridRow> = primaryScreen
    private var applicationCursorKeys: Boolean = false
    private var bracketedPaste: Boolean = false
    private var focusReporting: Boolean = false
    private var mouseTrackingMode: Int? = null
    private var sgrMouseEncoding = false
    private var applicationKeypad: Boolean = false
    private var joinNextCodePoint: Boolean = false
    private var title: String? = null
    internal var promptRevision: Long = 0
        private set

    private var directory: String? = null
    private var directorySource: String? = null
    private var lastCommandExit: Int? = null
    private val pendingResponses: ArrayDeque<String> = ArrayDeque()

    /**
     * Apply terminal output to the screen grid and return the updated snapshot.
     */
    internal fun accept(text: String): TerminalScreenSnapshot {
        text.codePoints().forEach { codePoint -> acceptCodePoint(codePoint) }
        return snapshot()
    }

    /**
     * Remove and return replies generated for terminal device queries.
     */
    internal fun drainResponses(): List<String> =
        buildList {
            while (pendingResponses.isNotEmpty()) {
                add(pendingResponses.removeFirst())
            }
        }

    internal fun clearTitle() {
        title = null
    }

    /**
     * Clear visible output and scrollback.
     */
    internal fun clear(): TerminalScreenSnapshot {
        setAlternateScreen(false)
        graphics.clear()
        scrollback = OutputHistory(maxScrollbackLines)
        primaryScreen = blankScreen()
        screen = primaryScreen
        cursorRow = 0
        cursorColumn = 0
        savedCursorRow = 0
        savedCursorColumn = 0
        mouseTrackingMode = null
        sgrMouseEncoding = false
        parserState = ParserState.Ground
        currentStyle = TerminalCellStyle()
        currentHyperlink = null
        joinNextCodePoint = false
        resetScrollRegion()
        sequenceBuffer.clear()
        sequenceOverflowed = false
        return snapshot()
    }

    /**
     * Resize both screen buffers while preserving visible content.
     */
    internal fun resize(
        columns: Int,
        rows: Int,
    ): TerminalScreenSnapshot {
        val newColumns = columns.coerceAtLeast(MIN_COLUMNS)
        val newRows = rows.coerceAtLeast(MIN_ROWS)
        if (newColumns == this.columns && newRows == this.rows) return snapshot()

        val oldColumns = this.columns
        val primaryAnchor = if (isAlternateScreenActive()) primaryCursorRow else cursorRow
        val resizedPrimary = resizeScreen(primaryScreen, oldColumns, newColumns, newRows, primaryAnchor)
        val resizedAlternate =
            alternateScreen?.let { resizeScreen(it, oldColumns, newColumns, newRows, cursorRow) }
        primaryScreen = resizedPrimary.first
        alternateScreen = resizedAlternate?.first
        primaryGraphics.shift(0, rows - 1, -resizedPrimary.second, 0 until newRows)
        if (resizedAlternate != null) graphics.shift(0, rows - 1, -resizedAlternate.second, 0 until newRows)
        this.columns = newColumns
        this.rows = newRows
        screen = alternateScreen ?: primaryScreen
        val activeRowOffset = resizedAlternate?.second ?: resizedPrimary.second
        cursorRow = (cursorRow - activeRowOffset).coerceIn(0, newRows - 1)
        cursorColumn = cursorColumn.coerceIn(0, newColumns)
        primaryCursorRow = (primaryCursorRow - resizedPrimary.second).coerceIn(0, newRows - 1)
        primaryCursorColumn = primaryCursorColumn.coerceIn(0, newColumns)
        savedCursorRow = (savedCursorRow - activeRowOffset).coerceIn(0, newRows - 1)
        savedCursorColumn = savedCursorColumn.coerceIn(0, newColumns)
        resetScrollRegion()
        return snapshot()
    }

    /**
     * Current screen and scrollback lines.
     */
    internal fun snapshot(): TerminalScreenSnapshot {
        val visible = visibleScreenLines()
        // Full-screen applications own the viewport. Keep shell history for the return to the primary screen.
        val history = if (isAlternateScreenActive()) EMPTY_HISTORY else scrollback
        val allLines = TerminalLines(history, visible)
        return TerminalScreenSnapshot(
            lines = allLines.plainText,
            styledLines = allLines,
            images = graphics.snapshot(history.firstLine + history.size),
            cursorRow = cursorRow,
            // The one-past-end position signals a pending wrap, never a drawable cell.
            cursorColumn = cursorColumn.coerceAtMost(columns - 1),
            cursorLineIndex = history.size + cursorRow,
            inputMode =
                TerminalInputMode(
                    applicationCursorKeys = applicationCursorKeys,
                    bracketedPaste = bracketedPaste,
                    focusReporting = focusReporting,
                    reportWheel = mouseTrackingMode != null && sgrMouseEncoding,
                    reportDrag = sgrMouseEncoding && (mouseTrackingMode == 1002 || mouseTrackingMode == 1003),
                    applicationKeypad = applicationKeypad,
                ),
            isCursorVisible = isCursorVisible,
            title = title,
            directory = directory,
            directorySource = directorySource,
            lastCommandExit = lastCommandExit,
        )
    }

    private fun visibleScreenLines(): List<TerminalStyledLine> {
        val lines = screen.map { row -> row.styled() }
        val lastContentRow = lines.indexOfLast { row -> row.plainText.isNotEmpty() }
        return lines.take(maxOf(lastContentRow, cursorRow, graphics.lastRow) + 1)
    }

    private fun acceptCodePoint(codePoint: Int) {
        if (codePoint <= Char.MAX_VALUE.code) {
            acceptCharacter(codePoint.toChar())
        } else if (parserState == ParserState.Ground) {
            putPrintable(codePoint)
        }
    }

    private fun acceptCharacter(character: Char) {
        when (parserState) {
            ParserState.Ground -> acceptGround(character)
            ParserState.Escape -> acceptEscape(character)
            ParserState.EscapeIntermediate -> acceptEscapeIntermediate(character)
            ParserState.Csi -> acceptCsi(character)
            ParserState.ControlString -> acceptControlString(character)
            ParserState.ControlStringEscape -> acceptControlStringEscape(character)
        }
    }

    private fun acceptGround(character: Char) {
        when (character) {
            ESC -> {
                parserState = ParserState.Escape
            }

            '\r' -> {
                cursorColumn = 0
                joinNextCodePoint = false
            }

            '\n' -> {
                lineFeed()
                joinNextCodePoint = false
            }

            '\b' -> {
                cursorColumn = (cursorColumn - 1).coerceAtLeast(0)
            }

            '\t' -> {
                cursorColumn = (cursorColumn + TAB_WIDTH - cursorColumn % TAB_WIDTH).coerceAtMost(columns - 1)
            }

            BEL -> {
                return
            }

            in C0_CONTROLS -> {
                return
            }

            else -> {
                putPrintable(character.code)
            }
        }
    }

    private fun acceptEscape(character: Char) {
        when (character) {
            in ESC_INTERMEDIATES -> {
                parserState = ParserState.EscapeIntermediate
            }

            '[' -> {
                startSequence(ParserState.Csi)
            }

            ']', 'P', '^', '_' -> {
                controlStringType = character
                startSequence(ParserState.ControlString)
            }

            'c' -> {
                clear()
            }

            '7' -> {
                saveCursor()
            }

            '8' -> {
                restoreCursor()
            }

            'D' -> {
                lineFeed()
            }

            'E' -> {
                cursorColumn = 0
                lineFeed()
            }

            'M' -> {
                reverseIndex()
            }

            '=' -> {
                applicationKeypad = true
            }

            '>' -> {
                applicationKeypad = false
            }
        }
        if (parserState == ParserState.Escape) parserState = ParserState.Ground
    }

    // Consume unsupported sequences such as ESC ( B (select ASCII) through their final byte.
    private fun acceptEscapeIntermediate(character: Char) {
        when (character) {
            in ESC_INTERMEDIATES, DEL -> return
            CAN, SUB -> parserState = ParserState.Ground
            in C0_CONTROLS -> acceptGround(character)
            else -> parserState = ParserState.Ground
        }
    }

    private fun startSequence(state: ParserState) {
        sequenceBuffer.clear()
        sequenceOverflowed = false
        parserState = state
    }

    private fun acceptControlString(character: Char) {
        when (character) {
            BEL -> finishControlString()
            ESC -> parserState = ParserState.ControlStringEscape
            else -> appendSequenceCharacter(character)
        }
    }

    private fun acceptControlStringEscape(character: Char) {
        if (character == '\\') {
            finishControlString()
        } else {
            appendSequenceCharacter(ESC)
            appendSequenceCharacter(character)
            parserState = ParserState.ControlString
        }
    }

    private fun finishControlString() {
        if (controlStringType == '_') {
            if (!sequenceOverflowed && sequenceBuffer.firstOrNull() == 'G') {
                graphics
                    .accept(sequenceBuffer.substring(1), cursorColumn.coerceAtMost(columns - 1), cursorRow)
                    ?.let { pendingResponses += it }
            } else {
                graphics.abort()
            }
        } else if (!sequenceOverflowed && controlStringType == ']') {
            executeOsc(sequenceBuffer.toString())
        }
        sequenceBuffer.clear()
        parserState = ParserState.Ground
    }

    private fun appendSequenceCharacter(character: Char) {
        if (sequenceBuffer.length >= MAX_CONTROL_SEQUENCE_LENGTH) {
            sequenceOverflowed = true
        } else {
            sequenceBuffer.append(character)
        }
    }

    private fun setShellDirectory(path: String) {
        directorySource = path
        directory = path
    }

    private fun executeOsc(sequence: String) {
        val command = sequence.substringBefore(';')
        val payload = sequence.substringAfter(';', missingDelimiterValue = "")
        when (command) {
            "0", "2" -> {
                title =
                    payload
                        .take(MAX_TITLE_LENGTH)
                        .filterNot { it.isISOControl() || it in '\u2028'..'\u202e' || it in '\u2066'..'\u2069' }
                        .trim()
                        .ifEmpty { null }
            }

            "7" -> {
                if (payload.startsWith("file://")) {
                    directorySource = payload
                    directory = runCatching { java.net.URI(payload).path }.getOrNull()
                }
            }

            "9" -> {
                if (payload.startsWith("9;")) setShellDirectory(payload.drop(2).trim('"'))
            }

            "133", "633" -> {
                val marker = payload.substringBefore(';')
                when (marker) {
                    "A", "D" -> {
                        // Prompt start or command completion. A directory update alone may come from an app.
                        promptRevision++
                        clearTitle()
                        if (marker == "D") {
                            lastCommandExit = payload.substringAfter(';', "").substringBefore(';').toIntOrNull()
                        }
                    }

                    "C" -> {
                        lastCommandExit = null
                    }

                    "P" -> {
                        if (payload.startsWith("P;Cwd=")) setShellDirectory(payload.removePrefix("P;Cwd="))
                    }
                }
            }

            "8" -> {
                val destination = payload.substringAfter(';', missingDelimiterValue = "")
                currentHyperlink = destination.ifBlank { null }
            }

            "10" -> {
                if (payload == "?") pendingResponses += "\u001b]10;rgb:dddd/dddd/dddd\u001b\\"
            }

            "11" -> {
                if (payload == "?") pendingResponses += "\u001b]11;rgb:1111/1111/1111\u001b\\"
            }
        }
    }

    private fun acceptCsi(character: Char) {
        if (character.code in CSI_FINAL_RANGE) {
            if (!sequenceOverflowed) executeCsi(character, sequenceBuffer.toString())
            sequenceBuffer.clear()
            parserState = ParserState.Ground
        } else {
            appendSequenceCharacter(character)
        }
    }

    private fun executeCsi(
        final: Char,
        sequence: String,
    ) {
        if ((final == 'h' || final == 'l') && sequence.startsWith('?')) {
            executePrivateMode(sequence, enabled = final == 'h')
            return
        }
        if (final == 'u' && sequence.startsWith('?')) {
            return
        }
        if (final == 'u' && sequence.startsWith('>')) return
        // Private CSI commands such as xterm's >4;2m (modifyOtherKeys) are not text attributes.
        if (final == 'm' && sequence.isNotEmpty() && sequence.first() in '<'..'?') return

        val params = parseCsiParams(sequence)
        when (final) {
            'A' -> {
                moveCursor(row = cursorRow - params.valueOrDefault(0, 1))
            }

            'B' -> {
                moveCursor(row = cursorRow + params.valueOrDefault(0, 1))
            }

            'C' -> {
                moveCursor(column = cursorColumn + params.valueOrDefault(0, 1))
            }

            'D' -> {
                moveCursor(column = cursorColumn - params.valueOrDefault(0, 1))
            }

            'E' -> {
                moveCursor(row = cursorRow + params.valueOrDefault(0, 1), column = 0)
            }

            'F' -> {
                moveCursor(row = cursorRow - params.valueOrDefault(0, 1), column = 0)
            }

            'G' -> {
                moveCursor(column = params.valueOrDefault(0, 1) - 1)
            }

            'H', 'f' -> {
                moveCursor(
                    row = params.valueOrDefault(0, 1) - 1,
                    column = params.valueOrDefault(1, 1) - 1,
                )
            }

            'J' -> {
                eraseDisplay(params.valueOrDefault(0, 0))
            }

            'K' -> {
                eraseLine(params.valueOrDefault(0, 0))
            }

            'X' -> {
                eraseCharacters(params.valueOrDefault(0, 1))
            }

            'P' -> {
                deleteCharacters(params.valueOrDefault(0, 1))
            }

            '@' -> {
                insertCharacters(params.valueOrDefault(0, 1))
            }

            'L' -> {
                insertLines(params.valueOrDefault(0, 1))
            }

            'M' -> {
                deleteLines(params.valueOrDefault(0, 1))
            }

            'S' -> {
                repeat(params.valueOrDefault(0, 1).coerceAtMost(scrollBottom - scrollTop + 1)) { scrollUp() }
            }

            'T' -> {
                repeat(params.valueOrDefault(0, 1).coerceAtMost(scrollBottom - scrollTop + 1)) { scrollDown() }
            }

            's' -> {
                saveCursor()
            }

            'u' -> {
                restoreCursor()
            }

            'r' -> {
                setScrollRegion(
                    top = params.valueOrDefault(0, 1) - 1,
                    bottom = params.valueOrDefault(1, rows) - 1,
                )
            }

            'm' -> {
                applyGraphicRendition(params)
            }

            'n' -> {
                if (params.valueOrDefault(0, 0) == CURSOR_POSITION_REPORT) reportCursorPosition()
            }

            'c' -> {
                reportDeviceAttributes(sequence)
            }
        }
    }

    private fun executePrivateMode(
        sequence: String,
        enabled: Boolean,
    ) {
        sequence.removePrefix("?").split(';').mapNotNull(String::toIntOrNull).forEach { mode ->
            when (mode) {
                1 -> applicationCursorKeys = enabled
                25 -> isCursorVisible = enabled
                47, 1047, 1049 -> setAlternateScreen(enabled)
                1000, 1002, 1003 -> setMouseTracking(mode, enabled)
                1004 -> focusReporting = enabled
                1006 -> sgrMouseEncoding = enabled
                2004 -> bracketedPaste = enabled
            }
        }
    }

    private fun setMouseTracking(
        mode: Int,
        enabled: Boolean,
    ) {
        if (enabled) {
            mouseTrackingMode = mode
        } else if (mouseTrackingMode == mode) {
            mouseTrackingMode = null
        }
    }

    private fun reportCursorPosition() {
        pendingResponses += "\u001b[${cursorRow + 1};${cursorColumn.coerceAtMost(columns - 1) + 1}R"
    }

    private fun reportDeviceAttributes(sequence: String) {
        pendingResponses += if (sequence.startsWith('>')) "\u001b[>0;0;0c" else "\u001b[?1;2c"
    }

    private fun applyGraphicRendition(params: List<Int?>) {
        val values = if (params.isEmpty()) listOf(0) else params.map { it ?: 0 }
        var index = 0
        while (index < values.size) {
            when (val value = values[index]) {
                0 -> currentStyle = TerminalCellStyle()
                1 -> currentStyle = currentStyle.copy(isBold = true)
                2 -> currentStyle = currentStyle.copy(isDim = true)
                3 -> currentStyle = currentStyle.copy(isItalic = true)
                4 -> currentStyle = currentStyle.copy(isUnderlined = true)
                7 -> currentStyle = currentStyle.copy(isInverse = true)
                9 -> currentStyle = currentStyle.copy(isStrikethrough = true)
                22 -> currentStyle = currentStyle.copy(isBold = false, isDim = false)
                23 -> currentStyle = currentStyle.copy(isItalic = false)
                24 -> currentStyle = currentStyle.copy(isUnderlined = false)
                27 -> currentStyle = currentStyle.copy(isInverse = false)
                29 -> currentStyle = currentStyle.copy(isStrikethrough = false)
                in 30..37 -> currentStyle = currentStyle.copy(foreground = ANSI_COLORS[value - 30])
                38 -> index = applyExtendedColor(values, index, foreground = true)
                39 -> currentStyle = currentStyle.copy(foreground = null)
                in 40..47 -> currentStyle = currentStyle.copy(background = ANSI_COLORS[value - 40])
                48 -> index = applyExtendedColor(values, index, foreground = false)
                49 -> currentStyle = currentStyle.copy(background = null)
                in 90..97 -> currentStyle = currentStyle.copy(foreground = ANSI_BRIGHT_COLORS[value - 90])
                in 100..107 -> currentStyle = currentStyle.copy(background = ANSI_BRIGHT_COLORS[value - 100])
            }
            index += 1
        }
    }

    private fun applyExtendedColor(
        values: List<Int>,
        start: Int,
        foreground: Boolean,
    ): Int {
        val mode = values.getOrNull(start + 1)
        val color =
            when (mode) {
                5 -> {
                    values.getOrNull(start + 2)?.let(::indexedColor)
                }

                2 -> {
                    val red = values.getOrNull(start + 2)
                    val green = values.getOrNull(start + 3)
                    val blue = values.getOrNull(start + 4)
                    if (red != null && green != null && blue != null) {
                        TerminalColor(red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))
                    } else {
                        null
                    }
                }

                else -> {
                    null
                }
            }
        if (color != null) {
            currentStyle =
                if (foreground) currentStyle.copy(foreground = color) else currentStyle.copy(background = color)
        }
        return start +
            if (mode == 2) {
                4
            } else if (mode == 5) {
                2
            } else {
                0
            }
    }

    private fun putPrintable(codePoint: Int) {
        val value = String(Character.toChars(codePoint))
        val cellWidth = terminalCellWidth(codePoint)
        if (cellWidth == 0 || joinNextCodePoint || shouldJoinRegionalIndicator(codePoint)) {
            appendToPreviousCell(value)
            joinNextCodePoint = codePoint == ZERO_WIDTH_JOINER
            return
        }
        putCell(TerminalCell(value, cellWidth.coerceAtMost(columns), currentStyle, currentHyperlink))
    }

    private fun putCell(cell: TerminalCell) {
        val wrapped = cursorColumn + cell.width > columns
        if (wrapped) {
            cursorColumn = 0
            lineFeed()
        }
        val row = screen[cursorRow]
        if (cursorColumn == 0) row.wrapped = wrapped
        row.directory = directorySource
        replaceCell(cursorRow, cursorColumn, cell)
        if (cell.width == WIDE_CELL_WIDTH) {
            replaceCell(cursorRow, cursorColumn + 1, TerminalCell.continuation())
        }
        cursorColumn += cell.width
    }

    private fun appendToPreviousCell(value: String) {
        val targetColumn = previousBaseColumn() ?: return
        val cell = screen[cursorRow][targetColumn]
        if (cell.text.length + value.length > MAX_CELL_TEXT_LENGTH) return
        val text = cell.text + value
        // VS16 can arrive in a later PTY read. Reapply wrapping if the symbol becomes wide.
        val width = terminalCellWidth(text, 0).coerceAtMost(columns)
        if (width > cell.width) {
            screen[cursorRow][targetColumn] = blankCell()
            cursorColumn = targetColumn
            putCell(cell.copy(text = text, width = width))
        } else {
            screen[cursorRow][targetColumn] = cell.copy(text = text)
        }
    }

    private fun previousBaseColumn(): Int? {
        var column = (cursorColumn - 1).coerceAtMost(columns - 1)
        if (column < 0) return null
        while (column > 0 && screen[cursorRow][column].isContinuation) column -= 1
        return column.takeIf { screen[cursorRow][it].text.isNotEmpty() }
    }

    private fun shouldJoinRegionalIndicator(codePoint: Int): Boolean {
        if (codePoint !in REGIONAL_INDICATORS) return false
        val previous = previousBaseColumn()?.let { screen[cursorRow][it].text } ?: return false
        return previous
            .codePoints()
            .toArray()
            .singleOrNull()
            ?.let { it in REGIONAL_INDICATORS } == true
    }

    private fun lineFeed() {
        if (cursorRow == scrollBottom) {
            scrollUp()
        } else if (cursorRow < rows - 1) {
            cursorRow += 1
        }
    }

    private fun reverseIndex() {
        if (cursorRow == scrollTop) scrollDown() else cursorRow = (cursorRow - 1).coerceAtLeast(0)
    }

    private fun scrollUp() {
        val removedLine = screen.removeAt(scrollTop).styled()
        if (!isAlternateScreenActive() && scrollTop == 0) {
            scrollback = scrollback.append(removedLine)
            graphics.shift(Int.MIN_VALUE, scrollBottom, -1, -scrollback.size..scrollBottom)
        } else {
            graphics.shift(scrollTop, scrollBottom, -1, scrollTop..scrollBottom)
        }
        screen.add(scrollBottom, blankLine())
    }

    private fun scrollDown() {
        graphics.shift(scrollTop, scrollBottom, 1, scrollTop..scrollBottom)
        screen.add(scrollTop, blankLine())
        screen.removeAt(scrollBottom + 1)
    }

    private fun replaceCell(
        row: Int,
        column: Int,
        cell: TerminalCell,
    ) {
        val line = screen[row]
        if (line[column].isContinuation && column > 0) line[column - 1] = blankCell()
        if (column + 1 < columns && line[column + 1].isContinuation) line[column + 1] = blankCell()
        line[column] = cell
    }

    private fun moveCursor(
        row: Int = cursorRow,
        column: Int = cursorColumn,
    ) {
        cursorRow = row.coerceIn(0, rows - 1)
        cursorColumn = column.coerceIn(0, columns - 1)
        joinNextCodePoint = false
    }

    private fun saveCursor() {
        savedCursorRow = cursorRow
        savedCursorColumn = cursorColumn
    }

    private fun restoreCursor() = moveCursor(savedCursorRow, savedCursorColumn)

    private fun setAlternateScreen(enabled: Boolean) {
        if (enabled) {
            if (isAlternateScreenActive()) return
            primaryCursorRow = cursorRow
            primaryCursorColumn = cursorColumn
            graphics.abort()
            graphics = TerminalGraphics()
            alternateScreen = blankScreen()
            screen = alternateScreen ?: primaryScreen
            cursorRow = 0
            cursorColumn = 0
        } else {
            if (!isAlternateScreenActive()) return
            graphics = primaryGraphics
            alternateScreen = null
            screen = primaryScreen
            moveCursor(primaryCursorRow, primaryCursorColumn)
        }
        resetScrollRegion()
    }

    private fun isAlternateScreenActive(): Boolean = alternateScreen != null

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> {
                graphics.erase(cursorRow + 1, rows - 1)
                eraseLine(0)
                for (row in cursorRow + 1 until rows) screen[row] = blankLine()
            }

            1 -> {
                for (row in 0 until cursorRow) screen[row] = blankLine()
                graphics.erase(0, cursorRow - 1)
                eraseLine(1)
            }

            2 -> {
                graphics.erase(0, rows - 1)
                for (row in 0 until rows) screen[row] = blankLine()
            }

            3 -> {
                primaryGraphics.erase(Int.MIN_VALUE, -1)
                scrollback = OutputHistory(maxScrollbackLines)
            }
        }
    }

    private fun eraseLine(mode: Int) {
        when (mode) {
            0 -> fillRow(cursorRow, cursorColumn, columns)
            1 -> fillRow(cursorRow, 0, cursorColumn + 1)
            2 -> fillRow(cursorRow, 0, columns)
        }
    }

    private fun eraseCharacters(count: Int) = fillRow(cursorRow, cursorColumn, cursorColumn + count)

    private fun deleteCharacters(count: Int) {
        val safeCount = count.coerceIn(0, columns - cursorColumn)
        val row = screen[cursorRow]
        for (column in cursorColumn until columns - safeCount) row[column] = row[column + safeCount]
        for (column in columns - safeCount until columns) row[column] = blankCell()
    }

    private fun insertCharacters(count: Int) {
        val safeCount = count.coerceIn(0, columns - cursorColumn)
        val row = screen[cursorRow]
        for (column in columns - 1 downTo cursorColumn + safeCount) row[column] = row[column - safeCount]
        for (column in cursorColumn until cursorColumn + safeCount) row[column] = blankCell()
    }

    private fun insertLines(count: Int) {
        if (cursorRow !in scrollTop..scrollBottom) return
        repeat(count.coerceIn(0, scrollBottom - cursorRow + 1)) {
            graphics.shift(cursorRow, scrollBottom, 1, cursorRow..scrollBottom)
            screen.add(cursorRow, blankLine())
            screen.removeAt(scrollBottom + 1)
        }
    }

    private fun deleteLines(count: Int) {
        if (cursorRow !in scrollTop..scrollBottom) return
        repeat(count.coerceIn(0, scrollBottom - cursorRow + 1)) {
            graphics.shift(cursorRow, scrollBottom, -1, cursorRow..scrollBottom)
            screen.removeAt(cursorRow)
            screen.add(scrollBottom, blankLine())
        }
    }

    private fun setScrollRegion(
        top: Int,
        bottom: Int,
    ) {
        if (top !in 0 until rows || bottom !in 0 until rows || top >= bottom) {
            resetScrollRegion()
        } else {
            scrollTop = top
            scrollBottom = bottom
            moveCursor(row = 0, column = 0)
        }
    }

    private fun resetScrollRegion() {
        scrollTop = 0
        scrollBottom = rows - 1
    }

    private fun fillRow(
        row: Int,
        fromColumn: Int,
        toColumnExclusive: Int,
    ) {
        for (column in fromColumn.coerceAtLeast(0) until toColumnExclusive.coerceAtMost(columns)) {
            replaceCell(row, column, blankCell())
        }
    }

    private fun blankCell(): TerminalCell = TerminalCell(style = currentStyle)

    private fun blankLine(): GridRow = GridRow(columns, blankCell())

    private fun blankScreen(): MutableList<GridRow> = MutableList(rows) { blankLine() }

    private fun resizeScreen(
        source: List<GridRow>,
        oldColumns: Int,
        newColumns: Int,
        newRows: Int,
        anchorRow: Int,
    ): Pair<MutableList<GridRow>, Int> {
        val removedTopRows =
            if (source.size > newRows) {
                (anchorRow - newRows + 1).coerceIn(0, source.size - newRows)
            } else {
                0
            }
        val visibleRows = source.drop(removedTopRows).take(newRows)
        val result = mutableListOf<GridRow>()
        visibleRows.forEach { oldRow ->
            val newRow = GridRow(newColumns, blankCell())
            for (column in 0 until minOf(oldColumns, newColumns)) newRow[column] = oldRow[column]
            newRow.directory = oldRow.directory
            newRow.wrapped = oldRow.wrapped
            result += newRow
        }
        while (result.size < newRows) result += GridRow(newColumns, blankCell())
        return result to removedTopRows
    }

    private fun parseCsiParams(sequence: String): List<Int?> {
        val parameterText =
            sequence.dropWhile { it == '?' || it == '>' || it == '=' }.takeWhile { it == ';' || it.isDigit() }
        if (parameterText.isEmpty()) return emptyList()
        return parameterText.split(';').map(String::toIntOrNull)
    }

    private fun List<Int?>.valueOrDefault(
        index: Int,
        default: Int,
    ): Int = getOrNull(index)?.takeIf { it > 0 } ?: default

    private fun indexedColor(index: Int): TerminalColor {
        val safeIndex = index.coerceIn(0, 255)
        if (safeIndex < ANSI_COLORS.size) return ANSI_COLORS[safeIndex]
        if (safeIndex < 16) return ANSI_BRIGHT_COLORS[safeIndex - ANSI_COLORS.size]
        if (safeIndex >= COLOR_CUBE_END) {
            val gray = GRAYSCALE_START + (safeIndex - COLOR_CUBE_END) * GRAYSCALE_STEP
            return TerminalColor(gray, gray, gray)
        }
        val cube = safeIndex - ANSI_EXTENDED_START
        return TerminalColor(
            COLOR_CUBE_LEVELS[cube / 36],
            COLOR_CUBE_LEVELS[cube / 6 % 6],
            COLOR_CUBE_LEVELS[cube % 6],
        )
    }

    private enum class ParserState {
        Ground,
        Escape,
        EscapeIntermediate,
        Csi,
        ControlString,
        ControlStringEscape,
    }

    /** Cells are immutable. Reuse a row's styled result until the parser actually edits it. */
    private class GridRow(
        columns: Int,
        blank: TerminalCell,
    ) {
        var directory: String? = null
        var wrapped = false
        private val cells = MutableList(columns) { blank }
        private var cached: TerminalStyledLine? = null

        operator fun get(column: Int): TerminalCell = cells[column]

        operator fun set(
            column: Int,
            cell: TerminalCell,
        ) {
            cells[column] = cell
            cached = null
        }

        fun styled(): TerminalStyledLine =
            cached ?: cells.toStyledLine(cells.size, directory, wrapped).also { cached = it }
    }

    internal data class TerminalCell(
        val text: String = "",
        val width: Int = 1,
        val style: TerminalCellStyle = TerminalCellStyle(),
        val hyperlink: String? = null,
        val isContinuation: Boolean = false,
    ) {
        companion object {
            fun continuation(): TerminalCell = TerminalCell(width = 0, isContinuation = true)
        }
    }

    private companion object {
        private const val DEFAULT_COLUMNS = 120
        private const val DEFAULT_ROWS = 30
        private const val DEFAULT_SCROLLBACK_LINES = 10_000
        private val EMPTY_HISTORY = OutputHistory<TerminalStyledLine>(0)
        private const val MIN_COLUMNS = 1
        private const val MIN_ROWS = 1
        private const val TAB_WIDTH = 8
        private const val ESC = '\u001b'
        private const val BEL = '\u0007'
        private const val CAN = '\u0018'
        private const val SUB = '\u001a'
        private const val DEL = '\u007f'
        private const val WIDE_CELL_WIDTH = 2
        private const val CURSOR_POSITION_REPORT = 6
        private const val MAX_TITLE_LENGTH = 512
        private const val MAX_CONTROL_SEQUENCE_LENGTH = 16_384
        private const val MAX_CELL_TEXT_LENGTH = 256
        private const val ANSI_EXTENDED_START = 16
        private const val COLOR_CUBE_END = 232
        private const val GRAYSCALE_START = 8
        private const val GRAYSCALE_STEP = 10
        private val C0_CONTROLS: CharRange = '\u0000'..'\u001f'
        private val ESC_INTERMEDIATES: CharRange = '\u0020'..'\u002f'
        private val CSI_FINAL_RANGE: IntRange = 0x40..0x7e
        private val COLOR_CUBE_LEVELS = intArrayOf(0, 95, 135, 175, 215, 255)
        private val ANSI_COLORS =
            listOf(
                TerminalColor(0, 0, 0),
                TerminalColor(205, 49, 49),
                TerminalColor(13, 188, 121),
                TerminalColor(229, 229, 16),
                TerminalColor(36, 114, 200),
                TerminalColor(188, 63, 188),
                TerminalColor(17, 168, 205),
                TerminalColor(229, 229, 229),
            )
        private val ANSI_BRIGHT_COLORS =
            listOf(
                TerminalColor(102, 102, 102),
                TerminalColor(241, 76, 76),
                TerminalColor(35, 209, 139),
                TerminalColor(245, 245, 67),
                TerminalColor(59, 142, 234),
                TerminalColor(214, 112, 214),
                TerminalColor(41, 184, 219),
                TerminalColor(255, 255, 255),
            )
    }
}

private fun List<TerminalEmulator.TerminalCell>.toStyledLine(
    columns: Int,
    directory: String?,
    wrapped: Boolean,
): TerminalStyledLine {
    val lastContentColumn = indexOfLast { it.text.isNotEmpty() || it.isContinuation }
    if (lastContentColumn < 0) return TerminalStyledLine("", emptyList())
    val segments = mutableListOf<TerminalStyledSegment>()
    var segmentText = StringBuilder()
    var segmentStart = 0
    var segmentWidth = 0
    var segmentStyle: TerminalCellStyle? = null
    var segmentHyperlink: String? = null

    fun flush() {
        val style = segmentStyle ?: return
        segments += TerminalStyledSegment(segmentText.toString(), segmentStart, segmentWidth, style, segmentHyperlink)
        segmentText = StringBuilder()
        segmentWidth = 0
    }

    var column = 0
    while (column <= lastContentColumn && column < columns) {
        val cell = this[column]
        if (cell.isContinuation) {
            column += 1
            continue
        }
        if (segmentStyle != cell.style || segmentHyperlink != cell.hyperlink) {
            flush()
            segmentStart = column
            segmentStyle = cell.style
            segmentHyperlink = cell.hyperlink
        }
        segmentText.append(cell.text.ifEmpty { " " })
        segmentWidth += cell.width
        column += cell.width.coerceAtLeast(1)
    }
    flush()
    return TerminalStyledLine(segments.joinToString("") { it.text }.trimEnd(), segments, directory, wrapped)
}

private const val ZERO_WIDTH_JOINER = 0x200d
private const val EMOJI_VARIATION_SELECTOR = '\ufe0f'
private val REGIONAL_INDICATORS: IntRange = 0x1f1e6..0x1f1ff
private val ZERO_WIDTH_RANGES: List<IntRange> =
    listOf(0x0300..0x036f, 0x1ab0..0x1aff, 0x1dc0..0x1dff, 0xfe00..0xfe0f, 0xe0100..0xe01ef)

// Unicode 17.0 EastAsianWidth.txt, merged W and F ranges. The JDK handles default emoji
// presentation separately, including regional indicators. Ambiguous symbols stay narrow.
// https://www.unicode.org/Public/17.0.0/ucd/EastAsianWidth.txt
private val WIDE_CHARACTER_RANGES: List<IntRange> =
    listOf(
        0x1100..0x115f,
        0x2329..0x232a,
        0x2630..0x2637,
        0x268a..0x268f,
        0x2e80..0x2e99,
        0x2e9b..0x2ef3,
        0x2f00..0x2fd5,
        0x2ff0..0x303e,
        0x3041..0x3096,
        0x3099..0x30ff,
        0x3105..0x312f,
        0x3131..0x318e,
        0x3190..0x31e5,
        0x31ef..0x321e,
        0x3220..0x3247,
        0x3250..0xa48c,
        0xa490..0xa4c6,
        0xa960..0xa97c,
        0xac00..0xd7a3,
        0xf900..0xfaff,
        0xfe10..0xfe19,
        0xfe30..0xfe52,
        0xfe54..0xfe66,
        0xfe68..0xfe6b,
        0xff01..0xff60,
        0xffe0..0xffe6,
        0x16fe0..0x16fe4,
        0x16ff0..0x16ff6,
        0x17000..0x18cd5,
        0x18cff..0x18d1e,
        0x18d80..0x18df2,
        0x1aff0..0x1aff3,
        0x1aff5..0x1affb,
        0x1affd..0x1affe,
        0x1b000..0x1b122,
        0x1b132..0x1b132,
        0x1b150..0x1b152,
        0x1b155..0x1b155,
        0x1b164..0x1b167,
        0x1b170..0x1b2fb,
        0x1d300..0x1d356,
        0x1d360..0x1d376,
        0x1f200..0x1f202,
        0x1f210..0x1f23b,
        0x1f240..0x1f248,
        0x1f250..0x1f251,
        0x1f260..0x1f265,
        0x20000..0x2fffd,
        0x30000..0x3fffd,
    )

private fun isWideCharacter(codePoint: Int): Boolean =
    WIDE_CHARACTER_RANGES.binarySearch { range ->
        when {
            codePoint < range.first -> 1
            codePoint > range.last -> -1
            else -> 0
        }
    } >= 0

private fun Int.isZeroWidthCharacterType(): Boolean =
    this == Character.NON_SPACING_MARK.toInt() ||
        this == Character.COMBINING_SPACING_MARK.toInt() ||
        this == Character.ENCLOSING_MARK.toInt() ||
        this == Character.FORMAT.toInt()
