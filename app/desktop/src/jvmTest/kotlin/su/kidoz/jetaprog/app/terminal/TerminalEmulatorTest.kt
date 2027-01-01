package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TerminalEmulatorTest {
    @Test
    fun shellMarkersTrackTheFolderAndLastCommandWithoutPrintingControlData() {
        val emulator = TerminalEmulator()
        val first = emulator.accept("\u001b]7;file://localhost/home/path%20here\u0007\u001b]133;D;2\u0007")
        assertEquals("/home/path here", first.directory)
        assertEquals(2, first.lastCommandExit)
        val second = emulator.accept("\u001b]9;9;\"D:\\Code\"\u001b\\\u001b]633;C\u0007ready")
        assertEquals("D:\\Code", second.directory)
        assertEquals(null, second.lastCommandExit)
        assertEquals(listOf("ready"), second.lines)
    }

    @Test
    fun blankScreenSnapshotKeepsOnlyCursorRow() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.snapshot()

        assertEquals(listOf(""), snapshot.lines)
        assertEquals(0, snapshot.cursorLineIndex)
    }

    @Test
    fun carriageReturnOverwritesCurrentLine() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("hello\rHE")

        assertEquals("HEllo", snapshot.lines.first())
    }

    @Test
    fun characterSetSelectionDoesNotPrintOnBlankLinesOrAfterText() {
        val emulator = TerminalEmulator()

        val reset = "\u001b[?2004l\u001b(B\u000f\u001b[0m"
        val snapshot = emulator.accept("$reset\r\nMessage$reset")

        assertEquals(listOf("", "Message"), snapshot.lines)
        assertEquals(7, snapshot.cursorColumn)
    }

    @Test
    fun splitEscapeSequencesConsumeOnlyTheirOwnFinalByte() {
        val emulator = TerminalEmulator()

        emulator.accept("\u001b")
        emulator.accept("(")
        emulator.accept("BB\u001b(%")
        val snapshot = emulator.accept("5!\u001b(\u001b[1BOK")

        assertEquals(listOf("B!", "  OK"), snapshot.lines)
        assertEquals(4, snapshot.cursorColumn)
    }

    @Test
    fun cancelAndSubstituteAbortCharacterSetSelection() {
        val emulator = TerminalEmulator()

        val snapshot = emulator.accept("\u001b(\u0018B\u001b(\u001aB\u001b(\u007fB")

        assertEquals(listOf("BB"), snapshot.lines)
    }

    @Test
    fun csiCursorMovementWritesAtRequestedCell() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("a\u001b[2;4Hb")

        assertEquals("a", snapshot.lines[0])
        assertEquals("   b", snapshot.lines[1])
    }

    @Test
    fun csiEraseLineClearsFromCursorToEnd() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("abcdef\u001b[1G\u001b[K")

        assertEquals("", snapshot.lines.first())
    }

    @Test
    fun scrollbackKeepsLinesThatLeaveVisibleGrid() {
        val emulator = TerminalEmulator(columns = 20, rows = 3)

        val snapshot = emulator.accept("one\r\ntwo\r\nthree\r\nfour")

        assertEquals("one", snapshot.lines[0])
        assertEquals("two", snapshot.lines[1])
        assertEquals("three", snapshot.lines[2])
        assertEquals("four", snapshot.lines[3])
    }

    @Test
    fun oscTitleSequenceIsNotRendered() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("before\u001b]0;title\u0007after")

        assertEquals("beforeafter", snapshot.lines.first())
    }

    @Test
    fun oscHyperlinkSequenceWithStringTerminatorIsNotRendered() {
        val emulator = TerminalEmulator(columns = 40, rows = 5)

        val snapshot = emulator.accept("a\u001b]8;;https://example.com\u001b\\link\u001b]8;;\u001b\\b")

        assertEquals("alinkb", snapshot.lines.first())
    }

    @Test
    fun alternateScreenRestoresPrimaryScreen() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        emulator.accept("prompt")
        emulator.accept("\u001b[?1049h")
        assertEquals("alternate", emulator.accept("alternate").lines.first())

        val snapshot = emulator.accept("\u001b[?1049l")

        assertEquals("prompt", snapshot.lines.first())
    }

    @Test
    fun alternateScreenHidesShellHistoryUntilExit() {
        val emulator = TerminalEmulator(columns = 20, rows = 3, maxScrollbackLines = 2)
        val shell = emulator.accept("history\r\n".repeat(8) + "prompt")

        val fullScreen = emulator.accept("\u001b[?1049hheader\u001b[3;1Hfooter")
        assertEquals(listOf("header", "", "footer"), fullScreen.lines)
        assertEquals(2, fullScreen.cursorLineIndex)

        val restored = emulator.accept("\u001b[?1049l")
        assertEquals(shell.lines, restored.lines)
        assertEquals(shell.cursorLineIndex, restored.cursorLineIndex)
    }

    @Test
    fun alternateScreenDoesNotAppendToScrollback() {
        val emulator = TerminalEmulator(columns = 20, rows = 2)

        emulator.accept("main")
        emulator.accept("\u001b[?1049h")
        emulator.accept("one\r\ntwo\r\nthree")

        val snapshot = emulator.accept("\u001b[?1049l")

        assertEquals(listOf("main"), snapshot.lines)
    }

    @Test
    fun privateModeTracksApplicationCursorKeys() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        assertEquals(false, emulator.snapshot().inputMode.applicationCursorKeys)
        assertEquals(true, emulator.accept("\u001b[?1h").inputMode.applicationCursorKeys)
        assertEquals(false, emulator.accept("\u001b[?1l").inputMode.applicationCursorKeys)
    }

    @Test
    fun scrollRegionKeepsRowsOutsideMarginsStable() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        emulator.accept("top\u001b[2;1Hone\u001b[3;1Htwo\u001b[4;1Hthree\u001b[5;1Hbottom")
        val snapshot = emulator.accept("\u001b[2;4r\u001b[4;1H\n")

        assertEquals(listOf("top", "two", "three", "", "bottom"), snapshot.lines)
    }

    @Test
    fun insertLinesRespectScrollRegionBottom() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        emulator.accept("top\u001b[2;1Hone\u001b[3;1Htwo\u001b[4;1Hthree\u001b[5;1Hbottom")
        val snapshot = emulator.accept("\u001b[2;4r\u001b[3;1H\u001b[L")

        assertEquals(listOf("top", "one", "", "two", "bottom"), snapshot.lines)
    }

    @Test
    fun privateModeTracksCursorVisibility() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        assertEquals(true, emulator.snapshot().isCursorVisible)
        assertEquals(false, emulator.accept("\u001b[?25l").isCursorVisible)
        assertEquals(true, emulator.accept("\u001b[?25h").isCursorVisible)
    }

    @Test
    fun fullWidthClaudePromptDoesNotPushIncrementalRedrawsDownOneRow() {
        val emulator = TerminalEmulator(columns = 8, rows = 3)
        emulator.accept("❯ abcdef\r\u001b[1B✳ Busy…")

        val snapshot = emulator.accept("\r✻\u001b[3GDone\u001b[K\r\u001b[1B❯ ")

        assertEquals(listOf("❯ abcdef", "✻ Done", "❯"), snapshot.lines)
        assertEquals(2, snapshot.cursorColumn)
        assertEquals(2, snapshot.cursorLineIndex)
    }

    @Test
    fun spinnerFramesReplaceOnlyTheFirstCellOfTheStatusLine() {
        val emulator = TerminalEmulator(columns = 12, rows = 2)
        emulator.accept("* Working")

        for (frame in "✳✶✻✽") {
            val snapshot = emulator.accept("\r$frame")
            assertEquals("$frame Working", snapshot.lines.single())
            assertEquals(1, snapshot.cursorColumn)
        }
    }

    @Test
    fun textSymbolsAndWideGlyphsUseTheirOwnCellWidths() {
        for (symbol in "❯✓⬢⚠") assertEquals(1, terminalCellWidth(symbol), symbol.toString())
        for (symbol in listOf("✅", "⭐", "界", "Ａ", "🚀")) {
            assertEquals(2, terminalCellWidth(symbol.codePointAt(0)), symbol)
        }
    }

    @Test
    fun emojiPresentationCanArriveAfterTheTextSymbolAtTheRightMargin() {
        val emulator = TerminalEmulator(columns = 4, rows = 2)
        emulator.accept("abc⚠")

        val snapshot = emulator.accept("\ufe0f!")

        assertEquals(listOf("abc", "⚠\ufe0f!"), snapshot.lines)
        assertEquals(3, snapshot.cursorColumn)
    }

    @Test
    fun wideGlyphsFitWhenTheViewportShrinksToOneColumn() {
        val emulator = TerminalEmulator(columns = 1, rows = 3)

        val snapshot = emulator.accept("界⚠\ufe0f!")

        assertEquals(listOf("界", "⚠\ufe0f", "!"), snapshot.lines)
        assertEquals(2, snapshot.cursorLineIndex)
    }

    @Test
    fun wideSymbolsAdvanceCursorByTwoCells() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("✅|")

        assertEquals("✅|", snapshot.lines.first())
        assertEquals(3, snapshot.cursorColumn)
    }

    @Test
    fun overwritingWideSymbolClearsContinuationCell() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("✅|\r A")

        assertEquals(" A|", snapshot.lines.first())
    }

    @Test
    fun modifyOtherKeysDoesNotStyleTheClaudeCodeScreen() {
        val emulator = TerminalEmulator()
        emulator.accept("\u001b[>4;2m\u001b[?1049h\u001b[2J\u001b[H")

        val snapshot = emulator.accept("\u001b[1mClaude Code\u001b[22m\r\n❯ prompt")
        val styles = snapshot.styledLines.map { it.segments.single().style }
        assertEquals(listOf(TerminalCellStyle(isBold = true), TerminalCellStyle()), styles)
    }

    @Test
    fun sgrStylesAndTrueColorArePreserved() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("\u001b[1;4;38;2;10;20;30;48;5;196mstyled\u001b[0m plain")
        val styled =
            snapshot.styledLines
                .first()
                .segments
                .first()

        assertEquals("styled", styled.text)
        assertTrue(styled.style.isBold)
        assertTrue(styled.style.isUnderlined)
        assertEquals(TerminalColor(10, 20, 30), styled.style.foreground)
        assertEquals(TerminalColor(255, 0, 0), styled.style.background)
        assertEquals(
            TerminalCellStyle(),
            snapshot.styledLines
                .first()
                .segments
                .last()
                .style,
        )
    }

    @Test
    fun codexStartupQueriesGenerateTerminalReplies() {
        val emulator = TerminalEmulator(columns = 80, rows = 24)

        emulator.accept("\u001b[4;7H\u001b[6n\u001b]10;?\u001b\\\u001b]11;?\u001b\\\u001b[?u\u001b[c")
        val responses = emulator.drainResponses()

        assertTrue("\u001b[4;7R" in responses)
        assertTrue(responses.any { it.startsWith("\u001b]10;rgb:") })
        assertTrue(responses.any { it.startsWith("\u001b]11;rgb:") })
        assertFalse(responses.any { it.endsWith("u") })
        assertTrue("\u001b[?1;2c" in responses)
    }

    @Test
    fun codexExitKeepsTheResumeCommandSeparateFromEarlierShellOutput() {
        val emulator = TerminalEmulator()
        val shell = listOf("earlier command", "output", "a longer line of shell output", "$ codex")
        emulator.accept(shell.joinToString("\r\n", postfix = "\r\n"))
        emulator.accept("\u001b[?1049h\u001b[>7uCodex\u001b[<1u\u001b[?1049l\u001b[<1u\u001b[<u")

        val snapshot = emulator.accept("Disconnected.\r\nTo reconnect, run:\r\n  \u001b[36mcodex resume id\u001b[0m")

        assertEquals(shell + listOf("Disconnected.", "To reconnect, run:", "  codex resume id"), snapshot.lines)
        val command =
            snapshot.styledLines
                .last()
                .segments
                .last()
        assertEquals("codex resume id", command.text)
        assertEquals(TerminalColor(17, 168, 205), command.style.foreground)
    }

    @Test
    fun onlyPlainCsiURestoresTheSavedCursor() {
        val emulator = TerminalEmulator()
        emulator.accept("a\u001b[sb")
        val snapshot = emulator.accept("\u001b[=1uc\u001b[>7ud\u001b[?ue\u001b[<uf\u001b[u!")

        assertEquals("a!cdef", snapshot.lines.single())
    }

    @Test
    fun codexInputModesAreTracked() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val enabled = emulator.accept("\u001b[?2004h\u001b[?1004h\u001b=").inputMode
        assertTrue(enabled.bracketedPaste)
        assertTrue(enabled.focusReporting)
        assertTrue(enabled.applicationKeypad)

        val disabled = emulator.accept("\u001b[?2004l\u001b[?1004l\u001b>").inputMode
        assertFalse(disabled.bracketedPaste)
        assertFalse(disabled.focusReporting)
        assertFalse(disabled.applicationKeypad)
    }

    @Test
    fun dragReportsRequireMotionTrackingAndSgrEncoding() {
        val emulator = TerminalEmulator()
        assertFalse(emulator.accept("\u001b[?1002h").inputMode.reportDrag)
        assertTrue(emulator.accept("\u001b[?1006h").inputMode.reportDrag)
        assertFalse(emulator.accept("\u001b[?1000h").inputMode.reportDrag)
        assertTrue(emulator.accept("\u001b[?1003h").inputMode.reportDrag)
        assertFalse(emulator.accept("\u001b[?1006l").inputMode.reportDrag)
        assertFalse(emulator.accept("\u001b[?1003l\u001b[?1006h").inputMode.reportDrag)
        assertFalse(emulator.accept("\u001b[?1002h\u001bc").inputMode.reportDrag)
    }

    @Test
    fun wheelReportsRequireBothMouseTrackingAndSgrEncoding() {
        val emulator = TerminalEmulator()

        assertFalse(emulator.accept("\u001b[?1006h").inputMode.reportWheel)
        assertTrue(emulator.accept("\u001b[?1000h").inputMode.reportWheel)
        assertFalse(emulator.accept("\u001b[?1000l").inputMode.reportWheel)
        assertTrue(emulator.accept("\u001b[?1002h").inputMode.reportWheel)
        assertFalse(emulator.accept("\u001b[?1006l").inputMode.reportWheel)
        assertTrue(emulator.accept("\u001b[?1003;1006h").inputMode.reportWheel)
        assertFalse(emulator.accept("\u001bc").inputMode.reportWheel)
    }

    @Test
    fun supplementaryAndCombiningUnicodeRemainIntact() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("A\u0301 🧑\u200d💻")

        assertEquals("A\u0301 🧑\u200d💻", snapshot.lines.first())
        assertEquals(4, snapshot.cursorColumn)
    }

    @Test
    fun resizingAlternateScreenAlsoResizesPrimaryScreen() {
        val emulator = TerminalEmulator(columns = 10, rows = 3)
        emulator.accept("primary")
        emulator.accept("\u001b[?1049h")

        emulator.resize(columns = 4, rows = 2)
        emulator.accept("alt")
        val restored = emulator.accept("\u001b[?1049l\u001b[2;4HX")

        assertEquals("prim", restored.lines.first())
        assertEquals("   X", restored.lines[1])
    }

    @Test
    fun oscTitleAndHyperlinkMetadataAreRetained() {
        val emulator = TerminalEmulator(columns = 30, rows = 5)

        val snapshot =
            emulator.accept(
                "\u001b]0;Codex task\u0007\u001b]8;;https://example.com\u001b\\link\u001b]8;;\u001b\\",
            )

        assertEquals("Codex task", snapshot.title)
        assertEquals(
            "https://example.com",
            snapshot.styledLines
                .first()
                .segments
                .first()
                .hyperlink,
        )
    }

    @Test
    fun titlesAreSingleLineAndExpireOnCommandCompletion() {
        val emulator = TerminalEmulator()
        emulator.accept("\u001b]2;  Fix\r\n\u202e")
        val snapshot = emulator.accept(" tests  \u001b\\\u001b]9;9;D:\\src\u0007")
        assertEquals("Fix tests", snapshot.title)
        assertEquals(null, emulator.accept("\u001b]633;D;1\u0007").title)
        assertEquals(null, emulator.accept("\u001b]0;old\u0007\u001b]2;  \u0007").title)
    }

    @Test
    fun oversizedOscIsDiscardedWithoutChangingTitle() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)
        emulator.accept("\u001b]0;original\u0007")

        val snapshot =
            emulator.accept(
                "\u001b]0;discarded" + "x".repeat(100_000) + "\u0007safe",
            )

        assertEquals("original", snapshot.title)
        assertEquals("safe", snapshot.lines.first())
    }

    @Test
    fun oversizedCsiAndDcsRecoverAtTheirTerminators() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot =
            emulator.accept(
                "\u001b[" + "1;".repeat(50_000) + "Hcsi" +
                    "\u001bP" + "x".repeat(100_000) + "\u001b\\dcs",
            )

        assertEquals("csidcs", snapshot.lines.first())
    }

    @Test
    fun attackerControlledScrollCountsAreBoundedByScreenHeight() =
        runTest {
            val emulator = TerminalEmulator(columns = 20, rows = 3)

            val snapshot =
                withContext(Dispatchers.Default) {
                    withTimeout(2_000) {
                        emulator.accept(
                            "one\r\ntwo\r\nthree\u001b[2147483647Safter" +
                                "\u001b[2147483647T!",
                        )
                    }
                }

            assertEquals("          !", snapshot.lines.last())
        }

    @Test
    fun combiningCharactersCannotGrowOneCellWithoutBound() {
        val emulator = TerminalEmulator(columns = 20, rows = 5)

        val snapshot = emulator.accept("A" + "\u0301".repeat(100_000) + "|")

        assertTrue(snapshot.lines.first().endsWith("|"))
        assertTrue(snapshot.lines.first().length <= 300)
    }

    @Test
    fun filteredHistoryReusesOnlyRetainedRowsAndRechecksTheLiveScreen() {
        val emulator = TerminalEmulator(columns = 48, rows = 4, maxScrollbackLines = 71)
        val filter = TerminalRowFilter("warn")

        fun checkRows(snapshot: TerminalScreenSnapshot) {
            val result = filter.apply(snapshot.styledLines)
            val hits = snapshot.lines.indices.filter { snapshot.lines[it].contains("warn", ignoreCase = true) }
            assertEquals(hits.map { snapshot.lines[it] }, List(result.size) { result[it].plainText })
            assertEquals(hits.map { result.firstLine + it }, List(result.size) { result.lineId(it) })
        }
        val original = emulator.accept("Init\r\nWARN: bootstrap")
        checkRows(original)
        checkRows(emulator.accept("\r\u001b[2KDone"))
        for (i in 1..220) {
            val tag = if (i % 3 == 0) "WARNING" else "info"
            checkRows(emulator.accept("\r\n$tag $i"))
        }
        checkRows(emulator.resize(columns = 40, rows = 6))
        checkRows(emulator.accept("\u001b[?1049hWARN alternate"))
        checkRows(emulator.accept("\u001b[?1049l"))
        checkRows(emulator.clear())
        checkRows(emulator.accept("warn after clear"))
        assertEquals(listOf("Init", "WARN: bootstrap"), original.lines)
        assertEquals(
            "WARN: bootstrap",
            original.styledLines
                .last()
                .segments
                .single()
                .text,
        )
    }

    @Test
    fun immutableSnapshotsFollowEditsAndRetainUnchangedStyles() {
        val emulator = TerminalEmulator(columns = 48, rows = 4)
        val original = emulator.accept("\u001b[31mred\u001b[0m\r\ncafe")
        assertEquals(original.lines, emulator.snapshot().lines)
        assertEquals(original.lines, original.lines.toList())
        assertEquals(original.lines.toList().hashCode(), original.lines.hashCode())
        assertEquals(original.styledLines, original.styledLines.toList())
        val edited = emulator.accept("\u0301")
        assertTrue(original.lines != edited.lines)
        assertTrue(original.styledLines != edited.styledLines)
        assertEquals("cafe", original.lines.last())
        assertEquals("cafe\u0301", edited.lines.last())
        assertEquals(original.styledLines.first(), edited.styledLines.first())
        assertEquals("cfe\u0301", emulator.accept("\r\u001b[1C\u001b[P").lines.last())
        assertEquals("c fe\u0301", emulator.accept("\u001b[@").lines.last())
        assertEquals("c", emulator.accept("\u001b[K").lines.last())
        assertEquals("cafe\u0301", edited.styledLines.last().plainText)
    }
}
