package su.kidoz.jetaprog.app.plugin

import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** Offline templates for clause starts. Leave expressions and arguments to the language server. */
internal object DotPrologSnippets : CompletionProvider {
    private val source =
        mapOf(
            "main" to ":- initialization(main).\n\nmain :-\n    $0true.",
            "module" to ":- module($0rules, []).",
            "use_module" to ":- use_module($0library(lists)).",
            "rule" to "$0predicate(X) :-\n    nonvar(X).",
            "dcg" to "$0word --> [token].",
            "test_" to "test_$0example :-\n    true.",
        )
    private val mappings = mapOf("clr_record" to ":- clr_record($0item, 'Shop.Item', item, [field('Name', atom)]).")
    private val contract =
        mappings +
            mapOf(
                "clr_module" to ":- clr_module('$0Rules').",
                "clr_namespace" to ":- clr_namespace('$0Shop').",
                "clr_import" to ":- clr_import('$0Shop.Stock', 'Units', units/2, [in(atom), out(integer)]).",
                "clr_export" to ":- clr_export($0positive/1, semidet, [in(value, integer)]).",
            )

    override suspend fun provideCompletionItems(
        document: TextDocument,
        position: TextPosition,
        context: CompletionContext,
    ): CompletionList? {
        val line = document.getLine(position.line)
        if (line.drop(position.column).isNotBlank()) return null
        val before = line.take(position.column).trimStart()
        val directive = before.startsWith(":-")
        val prefix = before.removePrefix(":-").trimStart()
        if (prefix.isEmpty() || prefix.any { !it.isLetter() && it != '_' }) return null
        val templates =
            when (document.fileName.substringAfterLast('.').lowercase()) {
                "dplmap" -> mappings
                "dpli" -> contract
                else -> source
            }
        val range = TextRange(TextPosition(position.line, position.column - prefix.length), position)
        val items =
            templates.mapNotNull { (label, body) ->
                if (!label.startsWith(prefix) || (directive && !body.startsWith(":- "))) return@mapNotNull null
                CompletionItem(
                    label = "$label snippet",
                    kind = CompletionItemKind.Snippet,
                    filterText = label,
                    insertText = if (directive) body.removePrefix(":- ") else body,
                    insertTextIsSnippet = true,
                    range = range,
                )
            }
        return if (items.isEmpty()) null else CompletionList(items)
    }
}
