package su.kidoz.jetaprog.plugins.runtime.services

import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.InlayHint
import su.kidoz.jetaprog.plugins.api.services.InlayHintKind
import su.kidoz.jetaprog.plugins.api.services.InlayHintProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import kotlin.test.Test
import kotlin.test.assertEquals

private class RegistryInlayDoc(
    private val text: String,
) : TextDocument {
    override val uri: DocumentUri = DocumentUri.fromPath("/tmp/inlay.py")
    override val fileName: String = "inlay.py"
    override val languageId: LanguageId = LanguageId.PYTHON
    override val version: Int = 1
    override val isDirty: Boolean = false
    override val isUntitled: Boolean = false
    override val lineCount: Int = 1

    override fun getText(): String = text

    override fun getText(range: TextRange): String = text.substring(offsetAt(range.start), offsetAt(range.end))

    override fun getLine(lineNumber: Int): String = text

    override fun offsetAt(position: TextPosition): Int = (position.column).coerceIn(0, text.length)

    override fun positionAt(offset: Int): TextPosition = TextPosition(0, offset.coerceIn(0, text.length))

    override suspend fun save(): Boolean = true
}

class LanguageInlayHintsRegistryTest {
    @Test
    fun mergesInProcessProvidersDeduplicatesAndStopsAfterDispose() =
        runBlocking {
            val registry = LanguageRegistry(mockk(relaxed = true), mockk(relaxed = true))
            val doc = RegistryInlayDoc("x = 1")
            val fullRange = TextRange(TextPosition(0, 0), TextPosition(0, 5))

            val registration =
                registry.registerInlayHintProvider(
                    "python",
                    InlayHintProvider { _, range ->
                        assertEquals(fullRange, range)
                        listOf(
                            InlayHint(TextPosition(0, 1), ": int", InlayHintKind.TYPE),
                            InlayHint(TextPosition(0, 4), "value", InlayHintKind.PARAMETER, paddingRight = true),
                        )
                    },
                )
            registry.registerInlayHintProvider(
                "python",
                InlayHintProvider { _, _ -> listOf(InlayHint(TextPosition(0, 1), ": int", InlayHintKind.TYPE)) },
            )

            val merged = registry.provideInlayHints(doc, fullRange)
            assertEquals(2, merged.size, "Duplicate labels at the same position merge")
            assertEquals(": int", merged[0].label)
            assertEquals("value", merged[1].label)
            assertEquals(true, merged[1].paddingRight)

            registration.dispose()
            val afterOneDispose = registry.provideInlayHints(doc, fullRange)
            assertEquals(1, afterOneDispose.size, "Disposing one provider leaves the other active")
            assertEquals(": int", afterOneDispose.single().label)
        }
}
