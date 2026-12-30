package su.kidoz.jetaprog.plugins.kotlin.providers

import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzerProvider

/**
 * Resolution-based go-to-definition (Phase 3).
 *
 * Resolves the reference under the cursor against the classpath and navigates to
 * the target declaration when its source is in the current file. Returns nothing
 * for references into compiled libraries or other files, leaving those to the
 * symbol-index navigation provider.
 */
public class KotlinSemanticDefinitionProvider(
    private val analyzer: KotlinSemanticAnalyzerProvider,
) : DefinitionProvider {
    override suspend fun provideDefinition(
        document: TextDocument,
        position: TextPosition,
    ): List<Location> {
        val filePath = document.uri.value.filePath()
        val semantics = analyzer.forFile(filePath) ?: return emptyList()
        val text = document.getText()
        val offset = position.toOffset(text)
        val location = semantics.definition(text, offset, filePath) ?: return emptyList()
        return listOf(
            Location(
                uri = document.uri.value,
                range =
                    TextRange(
                        start = text.offsetToPosition(location.startOffset),
                        end = text.offsetToPosition(location.endOffset),
                    ),
            ),
        )
    }

    private fun TextPosition.toOffset(text: String): Int {
        var offset = 0
        var currentLine = 0
        while (currentLine < line && offset < text.length) {
            when (text[offset]) {
                '\r' -> {
                    offset++
                    if (offset < text.length && text[offset] == '\n') offset++
                    currentLine++
                }

                '\n' -> {
                    offset++
                    currentLine++
                }

                else -> {
                    offset++
                }
            }
        }
        if (currentLine < line) return text.length
        var lineEnd = offset
        while (lineEnd < text.length && text[lineEnd] != '\r' && text[lineEnd] != '\n') lineEnd++
        return (offset + column).coerceIn(offset, lineEnd)
    }

    private fun String.offsetToPosition(offset: Int): TextPosition {
        val safe = offset.coerceIn(0, length)
        val prefix = substring(0, safe)
        val line = prefix.count { it == '\n' }
        val column = safe - (prefix.lastIndexOf('\n') + 1)
        return TextPosition(line, column)
    }
}
