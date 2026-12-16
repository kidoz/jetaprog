package su.kidoz.jetaprog.plugins.java

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionSource
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JavaCompletionFilterTest {
    private val level = LanguageLevel("8", false, "Gradle", "app", "main")

    private fun filter(
        version: Int,
        preview: Boolean = false,
        descriptor: Boolean = false,
    ) = requireNotNull(javaCompletionFilter(level.copy(version = version.toString(), preview = preview), descriptor))

    private fun keyword(text: String) = CompletionItem(text, CompletionItemKind.Keyword)

    private fun snippet(text: String) =
        CompletionItem("template", CompletionItemKind.Snippet, insertText = text, insertTextIsSnippet = true)

    @Test
    fun unknownLevelsLeaveProviderSuggestionsAlone() {
        assertNull(javaCompletionFilter(null, false))
        assertNull(javaCompletionFilter(level.copy(stale = true), false))
        assertNull(javaCompletionFilter(level.copy(version = "unknown"), false))
        assertNull(javaCompletionFilter(level.copy(version = "0"), false))
    }

    @Test
    fun filtersSyntaxByReleaseAndPreview() {
        for ((word, release) in mapOf(
            "var" to 10,
            "record" to 16,
            "sealed" to 17,
            "non-sealed" to 17,
            "permits" to 17,
        )) {
            assertFalse(filter(release - 1)(keyword(word)), word)
            assertTrue(filter(release)(keyword(word)), word)
        }
        assertFalse(filter(13, true)(keyword("record")))
        assertTrue(filter(14, true)(keyword("record")))
        assertFalse(filter(12, true)(keyword("yield")))
        assertTrue(filter(13, true)(keyword("yield")))
        assertFalse(filter(18, true)(keyword("when")))
        assertTrue(filter(19, true)(keyword("when")))
        assertFalse(filter(8)(CompletionItem("var", source = CompletionSource.Keywords)))
        assertFalse(filter(6)(CompletionItem("Box", CompletionItemKind.Constructor, insertText = "Box<>()")))
        assertFalse(filter(8)(CompletionItem("record", insertTextIsSnippet = true)))
        assertFalse(
            filter(8)(CompletionItem("template", insertText = "record R() {}", source = CompletionSource.Templates)),
        )
    }

    @Test
    fun moduleDirectivesAndImportsHaveSeparateRules() {
        for (word in listOf("module", "requires", "exports", "opens", "provides", "uses")) {
            assertFalse(filter(8, descriptor = true)(keyword(word)))
            assertTrue(filter(9, descriptor = true)(keyword(word)))
            assertFalse(filter(25)(keyword(word)))
        }
        assertFalse(filter(17)(snippet("open module demo {}")))
        assertTrue(filter(17, descriptor = true)(snippet("open module demo {}")))
        assertFalse(filter(21)(snippet("import module java.base;")))
        assertTrue(filter(23, true)(snippet("import module java.base;")))
        assertTrue(filter(25)(snippet("import module java.base;")))
    }

    @Test
    fun usesActualInsertionsIncludingPlaceholdersAndCombinations() {
        val snippets =
            mapOf(
                "new Box<$0>()" to 7,
                "try (Resource r = open()) {}" to 7,
                "() -> $0" to 8,
                "String::length" to 8,
                "new Box<>() { $0 }" to 9,
                "try (in) {}" to 9,
                "var $0 = 1;" to 10,
                "(var x) -> x" to 11,
                "switch (x) { case 1 -> 2; default -> 3; }" to 14,
                "\"\"\"\n$0\n\"\"\"" to 15,
                "public record $0() {}" to 16,
                "if (x instanceof String s) {}" to 16,
                "public sealed interface A {}" to 17,
                "case String s -> $0" to 21,
                "if (obj instanceof Point(int x, int y)) {}" to 21,
                "_ -> $0" to 22,
            )
        for ((text, release) in snippets) {
            assertFalse(filter(release - 1)(snippet(text)), text)
            assertTrue(filter(release)(snippet(text)), text)
        }
        assertTrue(filter(15, true)(snippet("record R() {}")))
        assertFalse(filter(8)(snippet("() -> { var x = 1; }")))
    }

    @Test
    fun preservesIdentifiersOrdinaryControlFlowCommentsAndStrings() {
        val accepts = filter(6)
        assertTrue(accepts(CompletionItem("record", CompletionItemKind.Method)))
        assertTrue(accepts(CompletionItem("sealed", CompletionItemKind.Variable)))
        assertTrue(accepts(CompletionItem("module", CompletionItemKind.Module)))
        assertTrue(
            accepts(
                CompletionItem(
                    "record",
                    CompletionItemKind.Method,
                    insertText = "record($0)",
                    insertTextIsSnippet = true,
                ),
            ),
        )
        for (text in listOf(
            "record()",
            "obj.yield()",
            "call(var)",
            "obj instanceof String",
            "try {} finally {}",
            "/* var s = 1 */ print(\"->\");",
            "switch (x) { case 1: break; }",
        )) {
            assertTrue(accepts(snippet(text)), text)
        }
    }
}
