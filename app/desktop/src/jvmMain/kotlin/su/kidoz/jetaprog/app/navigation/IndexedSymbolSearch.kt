package su.kidoz.jetaprog.app.navigation

import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol
import su.kidoz.jetaprog.editor.navigation.index.SymbolIndex
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbol
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbolIndex

/**
 * One symbol found in a local index.
 *
 * @property name Symbol name.
 * @property kind Symbol kind, as the index recorded it.
 * @property filePath Absolute file path.
 * @property line Zero-based line of the symbol name.
 * @property column Zero-based UTF-16 column reported by the index, if available.
 * @property signature Optional declaration signature to distinguish overloaded symbols.
 */
public data class IndexedSymbolLookup(
    val name: String,
    val kind: String,
    val filePath: String,
    val line: Int,
    val column: Int? = null,
    val signature: String? = null,
)

/**
 * Looks up names in the symbol indexes Go to Symbol already fills.
 *
 * The workspace index covers languages with a registered extractor. The Kotlin
 * index covers Kotlin. A blank query, or a name neither index extracted, returns
 * an empty list. This does not call a language server.
 */
public class IndexedSymbolSearch internal constructor(
    private val workspaceIndex: SymbolIndex,
    private val kotlinIndex: () -> KotlinSymbolIndex?,
) {
    /** Searches a workspace with an existing Kotlin index. */
    public constructor(
        workspaceIndex: SymbolIndex,
        kotlinIndex: KotlinSymbolIndex,
    ) : this(workspaceIndex, { kotlinIndex })

    /**
     * Returns matches for [query], best workspace matches first, then Kotlin matches.
     *
     * @param limit Maximum number of matches.
     */
    public suspend fun search(
        query: String,
        limit: Int,
    ): List<IndexedSymbolLookup> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) return emptyList()
        val matches =
            workspaceIndex
                .findByPattern(trimmed, SearchScope.PROJECT, limit)
                .mapTo(linkedSetOf()) { it.symbol.toLookup() }
        // Workspace results rank first. Only request Kotlin symbols if they can still appear.
        if (matches.size < limit) {
            kotlinIndex()?.search(trimmed, limit)?.mapTo(matches) { it.toLookup() }
        }
        return matches.take(limit)
    }
}

private fun IndexedSymbol.toLookup(): IndexedSymbolLookup =
    IndexedSymbolLookup(
        name = name,
        kind = kind.name,
        filePath = filePath,
        line = line,
        column = column,
        signature = signature,
    )

private fun KotlinSymbol.toLookup(): IndexedSymbolLookup =
    IndexedSymbolLookup(
        name = name,
        kind = kind.name,
        filePath = filePath,
        line = nameRange.start.line,
        column = nameRange.start.column,
        signature = signature,
    )
