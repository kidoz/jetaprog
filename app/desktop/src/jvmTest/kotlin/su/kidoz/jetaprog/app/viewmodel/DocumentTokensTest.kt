package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import su.kidoz.jetaprog.editor.syntax.xml.XmlLexer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class DocumentTokensTest {
    private val cache = DocumentTokens()
    private val lexer = KotlinLexer()
    private val source = "val a = 1\nval b = 2"

    @Test
    fun onlyUnchangedBuffersWithTheSameLexerReuseTokens() {
        val original = cache.tokenize("A", lexer, source)
        cache.tokenize("B", lexer, source)
        assertSame(original, cache.tokenize("A", lexer, source))
        val changed = cache.tokenize("A", lexer, "fun other() {}")
        assertNotSame(original, changed)
        assertEquals(lexer.tokenize("fun other() {}").toList(), changed.toList())
        val xml = XmlLexer()
        val replaced = cache.tokenize("A", xml, "fun other() {}")
        assertNotSame(changed, replaced)
        cache.remove("A")
        assertNotSame(replaced, cache.tokenize("A", xml, "fun other() {}"))
    }

    @Test
    fun evictsLeastRecentlyUsedResultsAndSkipsOversizedTokenLists() {
        val a = cache.tokenize("A", lexer, source)
        val b = cache.tokenize("B", lexer, source)
        cache.tokenize("C", lexer, source)
        assertSame(a, cache.tokenize("A", lexer, source))
        cache.tokenize("D", lexer, source)
        assertNotSame(b, cache.tokenize("B", lexer, source))
        val large = "val a = 1\n".repeat(6000)
        assertNotSame(cache.tokenize("big", lexer, large), cache.tokenize("big", lexer, large))
        assertSame(a, cache.tokenize("A", lexer, source))
        cache.clear()
        assertNotSame(a, cache.tokenize("A", lexer, source))
    }
}
