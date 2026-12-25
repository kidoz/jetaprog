@file:Suppress("DEPRECATION")

package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.unit.sp
import org.junit.jupiter.api.Test
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.folding.DependencyFolding
import su.kidoz.jetaprog.lsp.protocol.LspInlayHint
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InlayHintsProjectionTest {
    @Test
    fun resolvesLspPositionsPaddingAndSorting() {
        val text = "abc = 1\ndef func(param):\n    return param\n"
        val line1Start = text.indexOf("def")
        val raw =
            listOf(
                LspInlayHint("int", LspPosition(0, 3), paddingLeft = true),
                LspInlayHint("param", LspPosition(1, 9), paddingRight = true),
                LspInlayHint("", LspPosition(1, 5)),
                LspInlayHint("out", LspPosition(99, 0)),
            )
        val resolved = resolveInlayHints(raw, text)
        assertEquals(2, resolved.size)
        assertEquals(3, resolved[0].sourceOffset)
        assertEquals(" int", resolved[0].label)
        assertEquals(line1Start + 9, resolved[1].sourceOffset)
        assertEquals("param ", resolved[1].label)
    }

    @Test
    fun insertsVirtualLabelsAndMapsOffsetsThroughBaseMapping() {
        val source = "val x = 1\nfoo(1)\n"
        val base = AnnotatedString(source)
        val typeOffset = source.indexOf('x') + 1
        val paramOffset = source.lastIndexOf('1')
        val hints = listOf(EditorInlayHint(typeOffset, ": Int"), EditorInlayHint(paramOffset, "x: "))
        val transformed =
            buildInlayTransformedText(
                baseText = base,
                baseMapping = OffsetMapping.Identity,
                hints = hints,
                lineOffsets = lineStartOffsets(source),
                visibleSourceLines = setOf(0, 1),
                style = SpanStyle(fontWeight = FontWeight.Bold),
            )
        assertEquals("val x: Int = 1\nfoo(x: 1)\n", transformed.text.text)
        val mapping = transformed.offsetMapping
        assertEquals(typeOffset, mapping.originalToTransformed(typeOffset))
        assertEquals(typeOffset, mapping.transformedToOriginal(typeOffset + 2))
        for (offset in listOf(0, 4, typeOffset, paramOffset, source.length)) {
            val mapped = mapping.originalToTransformed(offset)
            val roundTrip = mapping.transformedToOriginal(mapped)
            assertEquals(offset, roundTrip, "round trip at $offset via $mapped")
        }
        assertEquals(paramOffset, mapping.transformedToOriginal(transformed.text.text.indexOf("x: 1") + 1))
        assertTrue(transformed.text.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
    }

    @Test
    fun hintsFollowTheirSourceLinesAcrossPagesWithoutSplittingParagraphs() {
        val text = "auto value = 1;\n".repeat(6_500)
        val lines = EditorLineIndex(text)
        val hints = listOf(EditorInlayHint(lines.start(247) + 10, ": A"), EditorInlayHint(lines.start(886) + 10, ": B"))
        for ((row, label) in listOf(247 to ": A", 886 to ": B")) {
            val pages = assertNotNull(editorParagraphs(lines, requiredEditorRows(row..row + 32, 0), 21.sp))
            val base = pages.highlight(emptyList())
            val display =
                buildInlayTransformedText(
                    base,
                    assertNotNull(pages.viewport),
                    hints,
                    lineStartOffsets(text),
                    (0 until lines.lineCount).toSet(),
                    SpanStyle(),
                )
            assertEquals(base.length + label.length, display.text.length)
            assertEquals(base.paragraphStyles.size, display.text.paragraphStyles.size)
            val offset = lines.start(row) + 10
            val start = display.offsetMapping.originalToTransformed(offset)
            assertEquals(label, display.text.text.substring(start, start + label.length))
            assertEquals(offset, display.offsetMapping.transformedToOriginal(start + 1))
        }
    }

    @Test
    fun skipsHintsInsideFoldedRangesAndComposesWithFoldProjection() {
        val text = "import a\nimport b\n\nvalue = 1\n"
        val lines = EditorLineIndex(text)
        val folds = DependencyFolding.detect(text, LanguageId.PYTHON)
        assertTrue(folds.isNotEmpty())
        val projection = FoldProjection(lines, folds)
        val visibleOffset = text.indexOf("1")
        val hints = listOf(EditorInlayHint(text.indexOf('a'), "HIDDEN"), EditorInlayHint(visibleOffset, "int"))
        val transformed =
            buildInlayTransformedText(
                baseText = AnnotatedString(projection.text),
                baseMapping = projection,
                hints = hints,
                lineOffsets = lineStartOffsets(text),
                visibleSourceLines = projection.visibleSourceLines.toSet(),
                style = SpanStyle(),
                hiddenRanges = folds.map { it.start until it.end },
            )
        assertTrue("HIDDEN" !in transformed.text.text)
        assertTrue("int" in transformed.text.text)
        val mappedValue = transformed.offsetMapping.originalToTransformed(visibleOffset)
        val roundTrip = transformed.offsetMapping.transformedToOriginal(mappedValue)
        assertEquals(visibleOffset, roundTrip)
    }
}
