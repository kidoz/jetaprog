package su.kidoz.jetaprog.editor.syntax.config

import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConfigLexerTest {
    @Test
    fun yamlBlocksAndImageTagsKeepTheirContent() {
        val lexer = YamlLexer()
        val text = "script: |-\r\n  ---\r\n  # literal\r\nimage: nginx:1.27 # tag\n---\nkind: Pod"
        val tokens = lexer.tokenize(text)
        assertEquals(TokenType.STRING, tokens.tokenAt(text.indexOf('#'))?.type)
        assertEquals(TokenType.COMMENT_LINE, tokens.tokenAt(text.lastIndexOf('#'))?.type)
        assertEquals(TokenType.STRING, tokens.tokenAt(text.indexOf(":1"))?.type)
        assertEquals(TokenType.KEYWORD, tokens.tokenAt(text.lastIndexOf("---"))?.type)
        val cache = IncrementalTokenizer(lexer)
        cache.tokenize(text)
        val edited = text.replace("|-", "foo")
        assertEquals(lexer.tokenize(edited).toList(), cache.tokenize(edited).toList())
    }

    @Test
    fun hclTemplatesAndHeredocEdits() {
        val lexer = HclLexer()
        val text = "value = <<-END\n  \${upper(var.name)} \$\${escaped}\n  END\ncount = 3 # comment"
        val tokens = lexer.tokenize(text)
        assertTrue(tokens.isOrdered)
        assertEquals(2, tokens.count { it.type == TokenType.STRING_TEMPLATE })
        assertEquals(TokenType.FUNCTION, tokens.tokenAt(text.indexOf("upper"))?.type)
        assertEquals(TokenType.NUMBER, tokens.tokenAt(text.indexOf('3'))?.type)
        val cache = IncrementalTokenizer(lexer)
        cache.tokenize(text)
        val edited = text.replace("-END", "-OTHER")
        assertEquals(lexer.tokenize(edited).toList(), cache.tokenize(edited).toList())
        assertEquals(TokenType.STRING, cache.tokenize(edited).tokenAt(edited.indexOf('3'))?.type)
    }
}
