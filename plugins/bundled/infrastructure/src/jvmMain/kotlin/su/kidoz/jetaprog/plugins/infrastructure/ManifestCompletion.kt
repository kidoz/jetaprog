package su.kidoz.jetaprog.plugins.infrastructure

import kotlinx.serialization.json.JsonPrimitive
import org.snakeyaml.engine.v2.nodes.Tag
import org.snakeyaml.engine.v2.schema.CoreSchema
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider

/** Kubernetes field and scalar completion for ordinary YAML and JSON documents. */
public val manifestCompletion: CompletionProvider =
    CompletionProvider { document, position, _ ->
        val text = document.getText()
        val json = document.languageId == LanguageId.JSON
        if (isTemplate(document.uri.value, text)) {
            null
        } else {
            val items = manifestItems(text, document.offsetAt(position), position, json, document.uri.value)
            items.takeIf { it.isNotEmpty() }?.let { CompletionList(it) }
        }
    }

/** Repair just the current token in a private copy so the YAML composer can resolve its parents. */
internal fun manifestItems(
    text: String,
    offset: Int,
    position: TextPosition,
    json: Boolean,
    uri: String = "",
): List<CompletionItem> {
    if (text.length > 1_000_000 || CARET in text || ("apiVersion" !in text && "kind" !in text)) return emptyList()
    var start = offset
    var end = offset
    while (start > 0 && isWord(text[start - 1])) start--
    while (end < text.length && isWord(text[end])) end++
    val quote = text.getOrNull(start - 1)?.takeIf { it == '"' || it == '\'' }
    if (quote != null) {
        start--
        if (text.getOrNull(end) == quote) end++
    }
    val before = text.substring(text.lastIndexOf('\n', start - 1) + 1, start).trimEnd()
    val value = before.endsWith(':')
    if (!value && before.isNotEmpty() && before.last() !in "{,-") return emptyList()
    val colon = text.substring(end).trimStart(' ', '\t').startsWith(':')
    val quoted = if (json || quote != null) "\"$CARET\"" else CARET
    val token =
        when {
            value && text.getOrNull(start - 1) == ':' -> " $quoted"
            value || colon -> quoted
            else -> "$quoted: null"
        }
    val fixed = text.replaceRange(start, end, token)
    val engine = Kubernetes(Manifest(fixed).parse(), completing = true, uri = uri)
    engine.inspect()
    val range =
        TextRange(
            TextPosition(position.line, position.column - (offset - start)),
            TextPosition(
                position.line,
                position.column + (end - offset),
            ),
        )
    return engine.suggestions.map { item ->
        val key = item.kind == CompletionItemKind.Property
        val string = key || item.detail !in scalarTypes
        val label = if (string) stringLiteral(item.label, json, quote) else item.label
        val space = if (!json && value && text.getOrNull(start - 1) == ':') " " else ""
        val suffix = if (key && !colon) ": " else ""
        item.copy(range = range, insertText = "$space$label$suffix")
    }
}

private val scalarTypes = setOf("boolean", "integer", "number")
private val resolver = CoreSchema().scalarResolver

private fun stringLiteral(
    label: String,
    json: Boolean,
    quote: Char?,
): String {
    if (!json && quote == '\'' && label.none(Char::isISOControl)) return "'${label.replace("'", "''")}'"
    if (json || quote != null || label.isEmpty() || label.first() == '-' || !label.all(::isWord) ||
        resolver.resolve(label, true) != Tag.STR
    ) {
        return JsonPrimitive(label).toString()
    }
    return label
}

private fun isWord(c: Char): Boolean = c.isLetterOrDigit() || c in "_-./"
