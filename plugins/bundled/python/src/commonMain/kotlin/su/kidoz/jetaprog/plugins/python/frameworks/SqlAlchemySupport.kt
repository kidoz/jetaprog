package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** SQLAlchemy model attribute completion on class attribute access. */
internal object SqlAlchemySupport {
    private val mappedAttr = Regex("""^\s+([A-Za-z_]\w*)\s*(?::\s*Mapped\b|=\s*(?:[\w.]+\.)?Column\s*\()""")
    private val receiverDot = Regex("""([A-Za-z_]\w*)\s*\.\s*([A-Za-z_]\w*)?$""")

    fun modelAttributes(text: String): Map<String, List<String>> {
        if ("Column(" !in text && "Mapped[" !in text) return emptyMap()
        val index = PythonSourceIndex(text)
        val result = mutableMapOf<String, MutableList<String>>()
        for (cls in index.classes) {
            val body = text.substring(cls.bodyStart, cls.bodyEnd.coerceAtLeast(cls.bodyStart))
            if ("Column(" !in body && "Mapped[" !in body) continue
            val list = result.getOrPut(cls.name) { mutableListOf() }
            for (line in body.lines()) {
                val match = mappedAttr.find(line) ?: continue
                val name = match.groupValues[1]
                if (!name.startsWith('_') && name !in list) list.add(name)
            }
        }
        return result
    }

    fun completeModelAttributes(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        val line =
            document
                .getLine(
                    position.line,
                ).take(position.column.coerceIn(0, document.getLine(position.line).length))
        val match = receiverDot.find(line) ?: return null
        val receiver = match.groupValues[1]
        val prefix = match.groupValues.getOrElse(2) { "" }
        val attrs = modelAttributes(document.getText())[receiver] ?: return null
        val filtered = attrs.filter { it.startsWith(prefix) && it != prefix }
        if (filtered.isEmpty()) return null
        return CompletionList(
            filtered.map {
                CompletionItem(
                    label = it,
                    kind = CompletionItemKind.Property,
                    detail = "SQLAlchemy attribute of $receiver",
                )
            },
        )
    }
}
