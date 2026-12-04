package su.kidoz.jetaprog.common.completion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CompletionTypeExtractorTest {
    @Test
    fun readsReturnTypesFromCompletionDetailsAcrossServers() {
        // rust-analyzer
        assertEquals("usize", CompletionTypeExtractor.extractFromDetail("fn len(&self) -> usize"))
        assertEquals(
            "Result<Int, Error>",
            CompletionTypeExtractor.extractFromDetail("pub fn parse(s: &str) -> Result<Int, Error>"),
        )
        // gopls, including a method whose signature opens with its receiver
        assertEquals("string", CompletionTypeExtractor.extractFromDetail("func(x int) string"))
        assertEquals("error", CompletionTypeExtractor.extractFromDetail("func (r *Reader) Read() error"))
        // pyright
        assertEquals("str", CompletionTypeExtractor.extractFromDetail("def format(x: int) -> str"))
        // TypeScript: a property and a method
        assertEquals("string", CompletionTypeExtractor.extractFromDetail("(property) User.name: string"))
        assertEquals(
            "string",
            CompletionTypeExtractor.extractFromDetail("(method) String.substring(start: number, end?: number): string"),
        )
        assertEquals("boolean", CompletionTypeExtractor.extractFromDetail("(x: number) => boolean"))
        // clangd reports a function's return type, sometimes as a whole signature
        assertEquals("int", CompletionTypeExtractor.extractFromDetail("int (int x)"))
        assertEquals("char", CompletionTypeExtractor.extractFromDetail("const char *"))
        assertEquals("boolean", CompletionTypeExtractor.extractFromDetail("boolean equals(Object anObject)"))
        // Java reports variables by (qualified) type
        assertEquals("java.lang.String", CompletionTypeExtractor.extractFromDetail("java.lang.String"))
    }

    @Test
    fun declinesDetailsThatAreNotAType() {
        assertNull(CompletionTypeExtractor.extractFromDetail(null))
        assertNull(CompletionTypeExtractor.extractFromDetail(""))
        assertNull(CompletionTypeExtractor.extractFromDetail("auto"))
        // Several return values: no single type to filter by
        assertNull(CompletionTypeExtractor.extractFromDetail("func(x int) (int, error)"))
        assertNull(CompletionTypeExtractor.extractFromDetail("import java.util.List"))
    }

    @Test
    fun readsParameterTypesAcrossLanguages() {
        assertEquals("Int", CompletionTypeExtractor.extractParameterType("count: Int = 0"))
        assertEquals("List<String>", CompletionTypeExtractor.extractParameterType("vararg items: List<String>"))
        assertEquals("Vec<i32>", CompletionTypeExtractor.extractParameterType("mut values: &mut Vec<i32>"))
        assertEquals("char", CompletionTypeExtractor.extractParameterType("const char *name"))
        assertEquals("List<String>", CompletionTypeExtractor.extractParameterType("final List<String> items"))
        assertEquals("String", CompletionTypeExtractor.extractParameterType("String... args"))
        assertEquals("context.Context", CompletionTypeExtractor.extractParameterType("ctx context.Context"))
        assertEquals("int", CompletionTypeExtractor.extractParameterType("count int"))
        assertEquals("String", CompletionTypeExtractor.extractParameterType("String"))
    }

    @Test
    fun declinesUntypedParameterNames() {
        // A bare lowercase word is a name in JavaScript or Python, not a type.
        assertNull(CompletionTypeExtractor.extractParameterType("x"))
        assertNull(CompletionTypeExtractor.extractParameterType("self"))
    }

    @Test
    fun readsADeclaredTypeFromHoverText() {
        assertEquals(
            "Int",
            CompletionTypeExtractor.extractFromHover("```kotlin\nval total: Int\n```\nRunning total", "total"),
        )
        assertEquals(
            "String?",
            CompletionTypeExtractor.extractFromHover("```kotlin\nvar name: String? = null\n```", "name"),
        )
        assertEquals("usize", CompletionTypeExtractor.extractFromHover("```rust\nlet mut count: usize\n```", "count"))
        assertEquals(
            "number",
            CompletionTypeExtractor.extractFromHover("```ts\n(local variable) count: number\n```", "count"),
        )
        assertEquals("int", CompletionTypeExtractor.extractFromHover("total: int", "total"))
        assertEquals("int", CompletionTypeExtractor.extractFromHover("```go\nvar count int\n```", "count"))
        assertEquals(
            "String",
            CompletionTypeExtractor.extractFromHover("```java\nprivate final String title;\n```", "title"),
        )
        assertEquals("char", CompletionTypeExtractor.extractFromHover("```cpp\nconst char *s\n```", "s"))
        assertEquals(
            "Map<String, Integer>",
            CompletionTypeExtractor.extractFromHover("```java\nMap<String, Integer> cache;\n```", "cache"),
        )
    }

    @Test
    fun findsTheHoveredSymbolInsideASignatureLine() {
        // A declaration line can be a whole signature, not just the one parameter.
        assertEquals("String", CompletionTypeExtractor.extractFromHover("fun render(title: String): Int", "title"))
        assertEquals(
            "Int",
            CompletionTypeExtractor.extractFromHover("class User(val name: String, val age: Int)", "age"),
        )
        assertEquals(
            "String",
            CompletionTypeExtractor.extractFromHover("class User(val name: String, val age: Int)", "name"),
        )
    }

    @Test
    fun declinesHoversThatDeclareNoTypeForTheSymbol() {
        assertNull(CompletionTypeExtractor.extractFromHover("val count = 0", "count"))
        assertNull(CompletionTypeExtractor.extractFromHover("```java\nprivate final String title;\n```", "name"))
        assertNull(CompletionTypeExtractor.extractFromHover("```kotlin\nval total: Int\n```", "tot"))
        // Without a code block the trailing word is prose, not a type before the name
        assertNull(CompletionTypeExtractor.extractFromHover("Returns the total", "total"))
        assertNull(CompletionTypeExtractor.extractFromHover("Total", "total"))
        assertNull(CompletionTypeExtractor.extractFromHover("```java\nint total\n```", "sub total"))
    }

    @Test
    fun readsADeclaredTypeFromTheDeclarationLineOfADefinition() {
        // A line of source is trusted the way a code block is, so `Type name` applies too.
        assertEquals("Int", CompletionTypeExtractor.extractFromDeclaration("    var total: Int = 0", "total"))
        assertEquals("Int", CompletionTypeExtractor.extractFromDeclaration("fun add(amount: Int): Int {", "amount"))
        assertEquals("String", CompletionTypeExtractor.extractFromDeclaration("class Order(val id: String) {", "id"))
        assertEquals("int", CompletionTypeExtractor.extractFromDeclaration("int total = 0", "total"))
        assertNull(CompletionTypeExtractor.extractFromDeclaration("val count = 1", "count"))
        assertNull(CompletionTypeExtractor.extractFromDeclaration("var total: Int = 0", "name"))
    }
}
