package su.kidoz.jetaprog.editor.navigation.index

import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CSharpSymbolExtractorTest {
    @Test
    fun genericAndTupleReturnsKeepEditorOffsetsAndSkipCallExpressions() {
        val content =
            listOf(
                "public partial class Store {",
                "    protected override async Task<(Row? row, int count)> Load() {",
                "        await Wait();",
                "        return Fetch();",
                "    }",
                "    private (int first, int last) Range() => (0, 1);",
                "    private Task<",
                "        string",
                "    > Save() => Persist();",
                "    public static Dictionary<string, List<T>> Map<T>(this T key) {",
                "        new Log();",
                "        return new Dictionary<string, List<T>>();",
                "    }",
                "}",
            ).joinToString("\r\n")
        val methods =
            CSharpSymbolExtractor()
                .extractSymbols(content, "Store.cs")
                .filter { it.kind == NavigationSymbolKind.METHOD }
        assertEquals(listOf("Load", "Range", "Save", "Map"), methods.map { it.name })
        for (symbol in methods) assertEquals(content.indexOf(symbol.name), symbol.offset)
    }

    @Test
    fun `unions and closed classes are types`() {
        val source = "public union Outcome(int, string);\npublic closed class Result {}"
        val symbols = CSharpSymbolExtractor().extractSymbols(source, "Outcome.cs")
        assertEquals(listOf("Outcome", "Result"), symbols.map { it.name })
        assertTrue(symbols.all { it.kind == NavigationSymbolKind.CLASS })
    }

    @Test
    fun `extracts C sharp declarations for navigation fallback`() {
        val source =
            """
            namespace Sample;

            public record User(string Name);
            public interface IUserService {}
            public sealed class UserService
            {
                private readonly IUserStore store;
                public string DisplayName { get; init; }
                public async Task<User> LoadAsync(int id) => await store.LoadAsync(id);
            }
            public enum UserState { Active, Disabled }
            public readonly struct UserId {}
            """.trimIndent()

        val symbols = CSharpSymbolExtractor().extractSymbols(source, "/workspace/UserService.cs")
        val symbolsByName = symbols.groupBy { it.name }

        assertEquals(NavigationSymbolKind.NAMESPACE, symbolsByName.getValue("Sample").single().kind)
        assertEquals(NavigationSymbolKind.CLASS, symbolsByName.getValue("User").single().kind)
        assertEquals(NavigationSymbolKind.INTERFACE, symbolsByName.getValue("IUserService").single().kind)
        assertEquals(NavigationSymbolKind.CLASS, symbolsByName.getValue("UserService").single().kind)
        assertEquals(NavigationSymbolKind.FIELD, symbolsByName.getValue("store").single().kind)
        assertEquals(NavigationSymbolKind.PROPERTY, symbolsByName.getValue("DisplayName").single().kind)
        assertEquals(NavigationSymbolKind.METHOD, symbolsByName.getValue("LoadAsync").single().kind)
        assertEquals(NavigationSymbolKind.ENUM, symbolsByName.getValue("UserState").single().kind)
        assertEquals(NavigationSymbolKind.STRUCT, symbolsByName.getValue("UserId").single().kind)
        assertTrue(symbols.all { it.languageId == "csharp" })
    }
}
