package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** A Django `path()` or `re_path()` URL entry. */
internal data class DjangoRoute(
    val path: String,
    val view: String,
    val name: String?,
    val line: Int,
    val offset: Int,
    val filePath: String,
)

/** One Django model or DRF serializer field. */
internal data class DjangoModelField(
    val model: String,
    val fieldName: String,
    val fieldType: String,
    val isRelation: Boolean,
)

/** Pure Django and DRF URL, ORM query, and template assistance. */
internal object DjangoSupport {
    private val fieldAssign = Regex("""^\s+([A-Za-z_]\w*)\s*=\s*([A-Za-z_.]+)\s*\(""")
    private val relationTypes = setOf("ForeignKey", "OneToOneField", "ManyToManyField")
    private val urlTagPrefix = Regex("""\{%\s*url\s+['"]([^'"]*)$""")

    private val templateTags =
        listOf(
            "block" to "Define a named template block that child templates can override.",
            "endblock" to "Close a {% block %} tag.",
            "extends" to "Extend a base template layout.",
            "include" to "Render and embed another template.",
            "for" to "Loop over an iterable (closes with {% endfor %}).",
            "endfor" to "Close a {% for %} loop.",
            "if" to "Conditional branch (supports {% elif %} and {% else %}, closes with {% endif %}).",
            "elif" to "Additional branch inside an {% if %} block.",
            "else" to "Fallback branch inside {% if %} or {% for %}.",
            "endif" to "Close an {% if %} block.",
            "url" to "Render a URL by named URL pattern and optional arguments.",
            "static" to "Resolve a static asset URL (requires {% load static %}).",
            "load" to "Load template tags from a template library, e.g. {% load static %}.",
            "csrf_token" to "Insert CSRF token hidden input in POST forms.",
            "with" to "Bind context variables for a template block.",
            "comment" to "Ignore template block content (closes with {% endcomment %}).",
            "verbatim" to "Disable template parsing inside this block.",
            "autoescape" to "Control auto-escaping for a block.",
            "filter" to "Apply template filters to block output.",
        )

    private val templateFilters =
        listOf(
            "length" to "Return length of string or list.",
            "upper" to "Convert string to uppercase.",
            "lower" to "Convert string to lowercase.",
            "title" to "Title-case string.",
            "default" to "Fallback value if value is falsy.",
            "date" to "Format date/datetime value.",
            "join" to "Join list items with a separator.",
            "safe" to "Mark string as safe HTML.",
            "escape" to "Escape HTML characters.",
            "truncatechars" to "Truncate string to given character count.",
            "slice" to "Slice list/string like Python slicing.",
            "first" to "Return first item of a sequence.",
            "last" to "Return last item of a sequence.",
            "add" to "Add value to number/string.",
        )

    fun routes(
        text: String,
        filePath: String,
    ): List<DjangoRoute> {
        if ("path(" !in text.replace(" ", "") && "re_path(" !in text.replace(" ", "") &&
            "urlpatterns" !in text
        ) {
            return emptyList()
        }
        val index = PythonSourceIndex(text)
        return index.calls.mapNotNull { call ->
            val short = call.shortName
            if (short != "path" && short != "re_path") return@mapNotNull null
            val pathArg = call.arguments.firstOrNull() ?: return@mapNotNull null
            val routePath = pathArg.stringLiteral?.value ?: return@mapNotNull null
            val view =
                call.arguments
                    .getOrNull(1)
                    ?.valueText
                    ?.trim()
                    .orEmpty()
            val name =
                call.arguments
                    .firstOrNull { it.name == "name" }
                    ?.stringLiteral
                    ?.value
            val line = lineOf(text, call.start)
            DjangoRoute(routePath, view, name, line, call.start, filePath)
        }
    }

    fun completeReverseUrls(
        document: TextDocument,
        position: TextPosition,
        routes: List<DjangoRoute>,
    ): CompletionList? {
        val text = document.getText()
        val offset = document.offsetAt(position)
        val before = text.take(offset.coerceIn(0, text.length))
        val index = PythonSourceIndex(text)
        val stringToken = index.strings.firstOrNull { offset in it.contentStart..it.contentEnd }

        var prefix: String? = null
        if (stringToken != null) {
            val call = index.enclosingCall(offset) { it.shortName == "reverse" || it.shortName == "redirect" }
            if (call != null) {
                prefix = text.substring(stringToken.contentStart, offset).takeWhile { it != '"' && it != '\'' }
            }
        }
        if (prefix == null) {
            val match = urlTagPrefix.find(before) ?: return null
            prefix = match.groupValues[1]
        }
        val named = routes.filter { it.name != null }.distinctBy { it.name }
        val items =
            named
                .filter { it.name!!.startsWith(prefix) }
                .map {
                    CompletionItem(
                        label = it.name!!,
                        kind = CompletionItemKind.Value,
                        detail = "Django URL → /" + it.path.trimStart('/') + " (${it.view})",
                    )
                }
        return if (items.isEmpty()) null else CompletionList(items)
    }

    fun reverseDefinition(
        document: TextDocument,
        position: TextPosition,
        routes: List<DjangoRoute>,
    ): List<Location> {
        val text = document.getText()
        val offset = document.offsetAt(position)
        val index = PythonSourceIndex(text)
        val stringToken = index.strings.firstOrNull { offset in it.contentStart..it.contentEnd } ?: return emptyList()
        val call =
            index.enclosingCall(offset) { it.shortName == "reverse" || it.shortName == "redirect" }
                ?: return emptyList()
        val name = stringToken.value ?: return emptyList()
        if (name.isBlank()) return emptyList()
        val match =
            routes.firstOrNull { it.name == name }
                ?: routes.firstOrNull { it.name == name.substringAfterLast(':') }
                ?: return emptyList()
        val pos = TextPosition(match.line, 0)
        return listOf(Location(fileUri(match.filePath), TextRange(pos, pos)))
    }

    fun modelFields(text: String): List<DjangoModelField> {
        val index = PythonSourceIndex(text)
        val result = mutableListOf<DjangoModelField>()
        for (cls in index.classes) {
            val isDjangoModel = cls.bases.any { it.substringBefore('[').substringAfterLast('.') == "Model" }
            val isSerializer = cls.bases.any { "Serializer" in it }
            if (!isDjangoModel && !isSerializer) continue
            val lines = text.substring(cls.bodyStart, cls.bodyEnd.coerceAtLeast(cls.bodyStart)).lines()
            for (line in lines) {
                val match = fieldAssign.find(line) ?: continue
                val fieldName = match.groupValues[1]
                val typeShort = match.groupValues[2].substringAfterLast('.')
                if (typeShort in
                    setOf(
                        "CharField",
                        "TextField",
                        "IntegerField",
                        "FloatField",
                        "DecimalField",
                        "BooleanField",
                        "DateField",
                        "DateTimeField",
                        "EmailField",
                        "URLField",
                        "UUIDField",
                        "JSONField",
                        "SlugField",
                        "ForeignKey",
                        "OneToOneField",
                        "ManyToManyField",
                    ) || isSerializer
                ) {
                    result.add(
                        DjangoModelField(
                            model = cls.name,
                            fieldName = fieldName,
                            fieldType = typeShort,
                            isRelation = typeShort in relationTypes,
                        ),
                    )
                }
            }
        }
        return result
    }

    fun completeOrmKwargs(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        val text = document.getText()
        val offset = document.offsetAt(position)
        val index = PythonSourceIndex(text)
        val call =
            index.enclosingCall(offset) {
                it.shortName in setOf("filter", "exclude", "get", "create", "update", "get_or_create")
            } ?: return null
        val segmentStart = (text.lastIndexOf(',', offset - 1).let { it + 1 }).coerceAtLeast(call.openParen + 1)
        if (segmentStart >= text.length || offset > text.length) return null
        val segment = text.substring(segmentStart.coerceAtMost(offset), offset)
        if ('=' in segment || '\n' in segment) return null
        val prefix = Regex("""[A-Za-z_]\w*$""").find(segment)?.value.orEmpty()

        val fields = modelFields(text)
        val modelName =
            call.callee
                .substringBefore(".objects")
                .takeIf { ".objects" in call.callee }
                ?.substringAfterLast('.')
        val relevant =
            (modelName?.let { m -> fields.filter { it.model == m } }?.takeIf { it.isNotEmpty() } ?: fields)
                .distinctBy { it.fieldName }
        if (relevant.isEmpty()) return null

        val items = linkedMapOf<String, CompletionItem>()
        val lookupsForString = listOf("__icontains", "__istartswith", "__iendswith", "__in")
        val lookupsOther = listOf("__in", "__gte", "__lte")
        for (field in relevant) {
            val fieldItem =
                CompletionItem(
                    label = field.fieldName,
                    kind = CompletionItemKind.Property,
                    detail = "Django model field (${field.fieldType})",
                )
            if (field.fieldName.startsWith(prefix)) items[field.fieldName] = fieldItem
            if (field.isRelation) {
                val label = field.fieldName + "__in"
                if (label.startsWith(prefix)) {
                    items[label] =
                        CompletionItem(
                            label = label,
                            kind = CompletionItemKind.Property,
                            detail = "Relation pk__in lookup on ${field.fieldType}",
                        )
                }
                continue
            }
            val lookups =
                if (field.fieldType in
                    setOf("CharField", "TextField", "EmailField", "SlugField", "URLField")
                ) {
                    lookupsForString
                } else {
                    lookupsOther
                }
            for (suffix in lookups) {
                val label = field.fieldName + suffix
                if (label.startsWith(prefix) && items.size < 80) {
                    items[label] =
                        CompletionItem(
                            label = label,
                            kind = CompletionItemKind.Property,
                            detail = "Django ORM lookup on ${field.fieldType}",
                        )
                }
            }
            if (items.size >= 80) break
        }
        for (field in relevant) {
            val label = field.fieldName + "__isnull"
            if (label.startsWith(prefix) && items.size < 80) {
                items.putIfAbsent(
                    label,
                    CompletionItem(label = label, kind = CompletionItemKind.Property, detail = "Boolean isnull lookup"),
                )
            }
        }
        val sorted = items.values.sortedBy { it.label }.take(80)
        return if (sorted.isEmpty()) null else CompletionList(sorted)
    }

    fun completeTemplates(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        if (!document.fileName.endsWith(".html", ignoreCase = true) &&
            !document.uri.value.endsWith(".html", ignoreCase = true)
        ) {
            return null
        }
        val line = document.getLine(position.line)
        val before = line.take(position.column.coerceIn(0, line.length))

        val openTag = before.lastIndexOf("{%")
        val closeTag = before.lastIndexOf("%}")
        if (openTag >= 0 && openTag > closeTag) {
            val inside = before.substring(openTag + 2)
            val parts = inside.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val isTagNamePosition = inside.isBlank() || (parts.size == 1 && !inside.endsWith(' ') && '\t' !in inside)
            if (!isTagNamePosition) return null
            val prefix = parts.firstOrNull().orEmpty()
            val items =
                templateTags
                    .filter { it.first.startsWith(prefix) }
                    .map { (name, doc) ->
                        CompletionItem(label = name, kind = CompletionItemKind.Keyword, detail = doc)
                    }
            return if (items.isEmpty()) null else CompletionList(items)
        }

        val pipeIdx = before.lastIndexOf('|')
        val openVar = before.lastIndexOf("{{")
        val closeVar = before.lastIndexOf("}}")
        if (openVar >= 0 && openVar > closeVar && pipeIdx > openVar) {
            val filterPrefix = before.substring(pipeIdx + 1).trimStart()
            if (!filterPrefix.all { it.isLetterOrDigit() || it == '_' }) return null
            val items =
                templateFilters
                    .filter { it.first.startsWith(filterPrefix) }
                    .map { (name, doc) ->
                        CompletionItem(label = name, kind = CompletionItemKind.Function, detail = doc)
                    }
            return if (items.isEmpty()) null else CompletionList(items)
        }
        return null
    }

    private fun lineOf(
        text: String,
        offset: Int,
    ): Int = text.take(offset.coerceIn(0, text.length)).count { it == '\n' }
}
