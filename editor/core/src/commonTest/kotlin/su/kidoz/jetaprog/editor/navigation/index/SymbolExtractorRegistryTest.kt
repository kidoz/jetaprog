package su.kidoz.jetaprog.editor.navigation.index

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SymbolExtractorRegistryTest {
    @Test
    fun matchingFilesAndListingLanguagesNeverInvokeFactories() {
        val registry = SymbolExtractorRegistry()
        registry.register(typeScriptSymbols)
        registry.register(javaSymbols)
        val indexer = SymbolIndexer(InMemorySymbolIndex(), registry)

        assertEquals(setOf("typescript", "java"), registry.getRegisteredLanguages())
        for (extension in listOf("ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs")) {
            assertTrue(indexer.canIndex("src/app.$extension"))
        }
        assertTrue(indexer.canIndex("Main.JAVA"))
        assertFalse(indexer.canIndex("Main.java.bak"))
        assertNull(registry.getForFile("notes.txt"))
        assertEquals(0, indexer.indexFile("notes.txt", "class Notes {}"))
        assertTrue(registry.getInitializedLanguages().isEmpty())

        assertEquals(1, indexer.indexFile("src/app.JS", "export class Widget {}"))
        assertEquals(setOf("typescript"), registry.getInitializedLanguages())
        val js = assertNotNull(registry.getForFile("src/app.js"))
        assertSame(js, registry.getByExtension("TSX"))
        assertSame(js, registry.getByLanguage("typescript"))
        assertSame(js, registry.getForFile("src/app.mts"))
        assertEquals(setOf("typescript"), registry.getInitializedLanguages())
    }

    @Test
    fun registrationsShareAnInstanceAcrossAliasesButKeepSessionsIndependent() {
        var creations = 0
        val descriptor =
            SymbolExtractorDescriptor("example", setOf("ex"), setOf("BuildFile", ".buildfile")) {
                creations++
                JavaSymbolExtractor()
            }
        val first = SymbolExtractorRegistry().apply { register(descriptor) }
        val second = SymbolExtractorRegistry().apply { register(descriptor) }
        val indexer = SymbolIndexer(InMemorySymbolIndex(), first)
        assertTrue(indexer.canIndex("dir.with.dots/BuildFile"))
        assertTrue(indexer.canIndex("C:\\work\\.BUILDFILE"))
        assertFalse(indexer.canIndex("BuildFile.bak"))
        assertEquals(0, creations)

        val instance = assertNotNull(first.getForFile("C:\\work\\BuildFile"))
        assertSame(instance, first.getForFile(".buildfile"))
        assertSame(instance, first.getByExtension("EX"))
        assertSame(instance, first.getByLanguage("example"))
        assertEquals(1, creations)
        assertTrue(second.getInitializedLanguages().isEmpty())
        assertNotSame(instance, second.getForFile("module.ex"))
        assertEquals(2, creations)
    }

    @Test
    fun releasePreservesAliasesAndOnlyRecreatesRequestedFactories() {
        val registry = SymbolExtractorRegistry()
        val java = JavaSymbolExtractor()
        registry.register(java)
        registry.register(typeScriptSymbols)
        registry.register(prologSymbols)
        registry.register(SymbolExtractorDescriptor("unused", setOf("unused")) { error("Unexpected creation") })
        val original = assertNotNull(registry.getForFile("web.js"))
        assertNotNull(registry.getByLanguage("dotprolog"))

        registry.releaseExtractors()
        registry.releaseExtractors()
        assertEquals(setOf("java"), registry.getInitializedLanguages())
        assertSame(java, registry.getByExtension("JAVA"))
        assertTrue(registry.canIndex("rules.dpli"))
        assertTrue(registry.canIndex("page.tsx"))
        assertEquals(setOf("java", "typescript", "dotprolog", "unused"), registry.getRegisteredLanguages())

        val rebuilt = assertNotNull(registry.getForFile("page.tsx"))
        assertNotSame(original, rebuilt)
        assertSame(rebuilt, registry.getByLanguage("typescript"))
        assertSame(rebuilt, registry.getByExtension("JS"))
        assertEquals(setOf("java", "typescript"), registry.getInitializedLanguages())
    }

    @Test
    fun releaseReachesWholeNameAliasesAfterLanguageReplacement() {
        val registry = SymbolExtractorRegistry()
        registry.register(SymbolExtractorDescriptor("java", emptySet(), setOf("BuildFile")) { JavaSymbolExtractor() })
        val original = assertNotNull(registry.getForFile("BuildFile"))
        registry.register(javaSymbols)
        registry.releaseExtractors()

        val rebuilt = assertNotNull(registry.getForFile("dir/buildfile"))
        assertNotSame(original, rebuilt)
        assertSame(rebuilt, registry.getForFile("BuildFile"))
        assertNotSame(rebuilt, assertNotNull(registry.getByLanguage("java")))
    }

    @Test
    fun existingExtractorsKeepPrecedenceOverWholeNameFallbacks() {
        val registry = SymbolExtractorRegistry()
        val java = JavaSymbolExtractor()
        registry.register(java)
        registry.register(
            SymbolExtractorDescriptor("other", emptySet(), setOf("Main.java")) { error("Unexpected lookup") },
        )

        assertSame(java, registry.getForFile("/p/Main.java"))
        assertSame(java, registry.getByLanguage("java"))
        assertEquals(setOf("java"), registry.getInitializedLanguages())
    }
}
