package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractor
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractorDescriptor

/** Matches Just modules and root justfiles regardless of capitalization. */
public val justSymbols: SymbolExtractorDescriptor =
    SymbolExtractorDescriptor(
        LanguageId.JUST.value,
        setOf("just"),
        setOf("justfile", ".justfile"),
    ) { JustSymbolExtractor() }

/** Lists what a justfile defines, for the workspace's symbol index. */
public class JustSymbolExtractor : SymbolExtractor {
    override val languageId: String = justSymbols.languageId
    override val supportedExtensions: Set<String> = justSymbols.extensions
    override val supportedFileNames: Set<String> = justSymbols.fileNames

    override fun extractSymbols(
        content: String,
        filePath: String,
    ): List<IndexedSymbol> {
        val justfile = JustfileParser.parse(content)
        return justfile.items.filterIsInstance<JustNamedItem>().mapNotNull { item -> symbol(justfile, item, filePath) }
    }

    /** The symbol for [item], or null for a setting, which names nothing to navigate to. */
    private fun symbol(
        justfile: Justfile,
        item: JustNamedItem,
        filePath: String,
    ): IndexedSymbol? {
        if (item is JustSetting) return null
        val offset = item.nameRange.startOffset
        return IndexedSymbol(
            name = item.name,
            qualifiedName = item.name,
            kind = kindOf(item),
            filePath = filePath,
            offset = offset,
            nameLength = item.nameRange.length,
            line = justfile.lineOf(offset),
            column = justfile.columnOf(offset),
            signature = signatureOf(item),
            languageId = languageId,
        )
    }

    private fun kindOf(item: JustNamedItem): NavigationSymbolKind =
        when (item) {
            is JustRecipe, is JustFunction -> NavigationSymbolKind.FUNCTION

            is JustVariable -> NavigationSymbolKind.VARIABLE

            is JustModule -> NavigationSymbolKind.MODULE

            // An alias is another name for a recipe, which the command line invokes.
            is JustAlias -> NavigationSymbolKind.PROPERTY

            is JustSetting -> NavigationSymbolKind.PROPERTY
        }

    private fun signatureOf(item: JustNamedItem): String? =
        when (item) {
            is JustRecipe -> item.signature.ifEmpty { null }
            is JustFunction -> item.parameters.joinToString(prefix = "(", postfix = ")") { it.name }
            is JustVariable -> ":= " + abbreviated(item.value.text)
            is JustAlias -> ":= " + item.target
            is JustModule -> item.path?.let { "'$it'" }
            is JustSetting -> null
        }

    /** A value cut short when it is too long to be read at a glance. */
    private fun abbreviated(text: String): String = if (text.length > MAX_SHOWN) text.take(MAX_SHOWN) + "…" else text

    private companion object {
        /** How much of a value a signature shows. */
        const val MAX_SHOWN = 60
    }
}
