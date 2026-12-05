package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractorRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JustSymbolExtractorTest {
    @Test
    fun listsWhatAJustfileDefines() {
        val content =
            """
            set quiet
            # Builds the project.
            build target="all":
              echo
            version := "1.0"
            alias b := build
            mod tools
            greet(name) := "hi " + name
            """.trimIndent()

        val symbols = JustSymbolExtractor().extractSymbols(content, "/p/justfile")

        assertEquals(listOf("build", "version", "b", "tools", "greet"), symbols.map { it.name })
        assertEquals(
            listOf(
                NavigationSymbolKind.FUNCTION,
                NavigationSymbolKind.VARIABLE,
                NavigationSymbolKind.PROPERTY,
                NavigationSymbolKind.MODULE,
                NavigationSymbolKind.FUNCTION,
            ),
            symbols.map { it.kind },
        )
        // Each symbol is where its name is written.
        val build = symbols.first()
        assertEquals(2, build.line)
        assertEquals(0, build.column)
        assertEquals(5, build.nameLength)
        assertEquals(content.indexOf("build"), build.offset)
        assertEquals("target=\"all\"", build.signature)
        assertEquals("(name)", symbols.last().signature)
        assertEquals(":= build", symbols[2].signature)
        assertEquals("just", build.languageId)
    }

    @Test
    fun isFoundForJustfilesAndJustModulesHoweverTheyAreNamed() {
        val registry = SymbolExtractorRegistry()
        registry.register(JustSymbolExtractor())

        assertEquals("/p/justfile", registry.getForFile("/p/justfile")?.let { "/p/justfile" })
        assertTrue(registry.getForFile("/p/Justfile") is JustSymbolExtractor)
        assertTrue(registry.getForFile("/home/u.name/justfile") is JustSymbolExtractor)
        assertTrue(registry.getForFile("/p/.justfile") is JustSymbolExtractor)
        assertTrue(registry.getForFile("/p/tools/deploy.just") is JustSymbolExtractor)
        assertNull(registry.getForFile("/p/justfile.bak"))
        assertNull(registry.getForFile("/p/main.kt"))
    }
}
