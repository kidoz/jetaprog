package su.kidoz.jetaprog.editor.navigation.index

import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.syntax.rust.RustLexer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RustSymbolExtractorTest {
    @Test
    fun indexesNestedItemsAndImplMethodsWithoutExpandingMacrosOrStrings() {
        val content =
            """
            /**/ pub mod nested {
                pub struct Store<T>(T);
                pub trait Read { type Output; fn read(&self); }
                impl<T> Read for Store<T> {
                    type Output = T;
                    fn read(&self) { let _ = br#"fn fake() {}"#; }
                }
                /* /* nested */ struct Invisible; */
                macro_rules! declare { () => { struct Hidden; } }
                pub const fn r#match() {}
                static mut COUNT: u32 = 0u32;
            }
            pub enum Status { Active }
            """.trimIndent()
        val symbols = RustSymbolExtractor().extractSymbols(content, "src/lib.rs")
        assertEquals(
            listOf(
                "nested",
                "Store",
                "Read",
                "Output",
                "read",
                "Output",
                "read",
                "declare",
                "match",
                "COUNT",
                "Status",
            ),
            symbols.map { it.name },
        )
        val method = symbols.single { it.qualifiedName == "nested::Store::read" }
        assertEquals(NavigationSymbolKind.METHOD, method.kind)
        assertEquals(5, method.line)
        assertEquals(11, method.column)
        for (symbol in symbols) {
            assertEquals(symbol.name, content.substring(symbol.offset, symbol.offset + symbol.nameLength))
        }
    }

    @Test
    fun unfinishedCharacterEscapesStayInsideTheSource() {
        for (text in listOf("'\\", "b'\\", "r#", "br#", "0u32")) {
            val tokens = RustLexer().tokenize(text)
            assertTrue(tokens.isOrdered)
            assertEquals(text.length, tokens.last().end)
        }
    }
}
