package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.terminal.TerminalEmulator
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TerminalGraphicsUiTest {
    @Test
    fun grokSpinnerKeepsSessionDividerInTheSameColumn() =
        runComposeUiTest {
            val spinner = mutableStateOf(' ')
            val family = mutableStateOf("JetBrains Mono")
            val label = "Project Architecture"
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    Terminal(
                        "│ \u001b[35m${spinner.value}\u001b[1;37m $label\u001b[0m  1m  │",
                        AppearanceSettings(fontFamily = family.value),
                    )
                }
            }

            val row = onNodeWithText(label, substring = true, useUnmergedTree = true)
            for (font in listOf("JetBrains Mono", "Iosevka", "Fira Code")) {
                runOnIdle { family.value = font }
                var divider = 0f
                for (symbol in " ⋅:⸬⁙·") {
                    runOnIdle { spinner.value = symbol }
                    if (font == "JetBrains Mono") row.saveUiArtifacts("terminal-grok-${symbol.code}")
                    val layouts = mutableListOf<TextLayoutResult>()
                    row.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
                    val layout = layouts.single()
                    val left = layout.getBoundingBox(layout.layoutInput.text.lastIndexOf('│')).left
                    if (symbol == ' ') divider = left
                    assertEquals(divider, left, 0.05f, "$font $symbol")
                }
            }
        }

    @Test
    fun claudeUpdateKeepsDiffBorderAligned() =
        runComposeUiTest {
            val label = "Update installed · Restart to update"
            val output = "reference\u001b[41G│\r\n\u001b[32m✔ $label\u001b[0m\u001b[41G│"
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    Terminal(output, AppearanceSettings())
                }
            }

            fun border(text: String): TextLayoutResult {
                val row = onNodeWithText(text, substring = true, useUnmergedTree = true)
                val layouts = mutableListOf<TextLayoutResult>()
                row.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
                return layouts.single()
            }

            val reference = border("reference")
            val update = border(label)
            onNodeWithText(label, substring = true, useUnmergedTree = true).saveUiArtifacts("terminal-claude-update")
            assertEquals(reference.getBoundingBox(40).left, update.getBoundingBox(40).left, 0.05f)
            assertEquals(reference.firstBaseline, update.firstBaseline, 0.05f)
        }

    @Test
    fun spinnerKeepsStatusTextOnTheSameCell() =
        runComposeUiTest {
            val spinner = mutableStateOf('·')
            val appearance = mutableStateOf<AppearanceSettings?>(null)
            val label = "Tomfoolering…"
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    Terminal(
                        "\u001b[38;2;215;119;87m${spinner.value} $label\u001b[0m (7s · ↓ 577 tokens)",
                        appearance.value,
                    )
                }
            }

            val row = onNodeWithText(label, substring = true, useUnmergedTree = true)
            for (family in listOf(null, "JetBrains Mono", "Iosevka", "Fira Code")) {
                runOnIdle { appearance.value = family?.let { AppearanceSettings(fontFamily = it) } }
                var baseline = 0f
                for (symbol in "·✢✳✶✻✽") {
                    runOnIdle { spinner.value = symbol }
                    if (family == null) row.saveUiArtifacts("terminal-spinner-${symbol.code}")
                    val layouts = mutableListOf<TextLayoutResult>()
                    row.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
                    val layout = layouts.single()
                    if (symbol == '·') baseline = layout.firstBaseline
                    val firstLetter = layout.getBoundingBox(2)
                    assertEquals(2 * firstLetter.width, firstLetter.left, 0.05f, "$family $symbol")
                    assertEquals(baseline, layout.firstBaseline, 0.05f, "$family $symbol")
                }
            }
        }

    @Test
    fun brailleUsesOneCellAndOnlyPaintsActiveDots() =
        runComposeUiTest {
            val text = "M⠁⢀⣿⠀M   "
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    Terminal("\u001b[48;2;45;45;45mM\u001b[38;2;255;255;255m" + text.drop(1))
                }
            }

            val row = onNodeWithText(text, useUnmergedTree = true)
            row.saveUiArtifacts("terminal-braille")
            val layouts = mutableListOf<TextLayoutResult>()
            row.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
            val layout = layouts.single()
            val cell = layout.getBoundingBox(0)
            for (index in 1..5) {
                val box = layout.getBoundingBox(index)
                assertEquals(cell.width, box.width, 0.05f)
                assertEquals(cell.top, box.top, 0.05f)
            }
            val pixels = row.captureToImage().toPixelMap()
            val background = Color(45, 45, 45)
            for (x in 0 until pixels.width) {
                assertEquals(background, pixels[x, 0])
                assertEquals(background, pixels[x, pixels.height - 1])
            }
            // U+2801 and U+2880 have just one dot each, in opposite corners.
            for (index in 1..4) {
                val box = layout.getBoundingBox(index)
                for (y in 0 until 4) {
                    for (x in 0 until 2) {
                        val px = (box.left + (x + 0.5f) * box.width / 2).toInt()
                        val py = ((y + 0.5f) * pixels.height / 4).toInt()
                        val active = index == 3 || (index == 1 && x == 0 && y == 0) || (index == 2 && x == 1 && y == 3)
                        assertEquals(active, pixels[px, py].red > 0.5f, "cell $index dot ($x, $y)")
                    }
                }
            }
        }

    @Test
    fun tallTerminalRestoresEnoughRowsForFullScreenGraphics() =
        runComposeUiTest {
            var rows = 0
            setContent {
                Box(Modifier.requiredSize(900.dp, 900.dp)) {
                    BottomPanel(
                        selectedTab = BottomTab.TERMINAL,
                        initialHeight = 720,
                        problemsCount = 0,
                        onSelectTab = {},
                        onClose = {},
                    ) {
                        Terminal("shell") { if (it is TerminalIntent.ResizeTerminal) rows = it.rows }
                    }
                }
            }
            runOnIdle { assertTrue(rows >= 36, "Expected at least 36 PTY rows, got $rows") }
        }

    @Composable
    private fun Terminal(
        output: String,
        appearance: AppearanceSettings? = null,
        onIntent: (TerminalIntent) -> Unit = {},
    ) {
        val frame = TerminalEmulator().accept("\u001b[?25l$output")
        val tab =
            TerminalTab(
                1,
                "Shell",
                ".",
                lines = frame.lines,
                styledLines = frame.styledLines,
                isCursorVisible = false,
                editorAppearance = appearance,
            )
        JetaProgTheme(darkTheme = true) { TerminalPanel(TerminalState(listOf(tab), 0), onIntent, embedded = true) }
    }
}
