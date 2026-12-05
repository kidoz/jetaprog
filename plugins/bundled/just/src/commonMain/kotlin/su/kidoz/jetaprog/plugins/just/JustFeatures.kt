package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange

/** Documentation the editor shows when the pointer rests on a name. */
public data class JustHover(
    /** The definition, shown as code. */
    public val code: String,
    /** The comment that documents the item, when it has one. */
    public val documentation: String?,
)

/** A line and a column of a justfile, both counted from zero. */
public data class JustPosition(
    public val line: Int,
    public val column: Int,
)

/** A place in a justfile: its path, and where the place begins and ends. */
public data class JustLocation(
    /** Path of the file, or null for a buffer that is not saved to disk. */
    public val path: String?,
    public val start: JustPosition,
    public val end: JustPosition,
)

/**
 * The editor features of a justfile: completion, hover, go to definition, and find references.
 *
 * Names are resolved the way `just` resolves them, within the project [loader] finds for a file.
 * A file that belongs to no project is read on its own.
 */
public class JustFeatures(
    private val loader: JustProjectLoader,
) {
    /** The completions offered at [offset] of the file at [path] with the text [content]. */
    public suspend fun completion(
        path: String?,
        content: String,
        offset: Int,
    ): List<CompletionItem> = JustCompletion(load(path, content), offset.coerceIn(0, content.length)).items()

    /** What is written at [offset], or null when it is nothing the plugin can explain. */
    public suspend fun hover(
        path: String?,
        content: String,
        offset: Int,
    ): JustHover? {
        val (at, context) = read(path, content, offset) ?: return null
        return at.hover(context)
    }

    /** Where the name written at [offset] is defined. */
    public suspend fun definitions(
        path: String?,
        content: String,
        offset: Int,
    ): List<JustLocation> {
        val (at, context) = read(path, content, offset) ?: return emptyList()
        return at.definitions(context)
    }

    /**
     * Where the name defined at [offset] is used, in the file and in every file of its project.
     * The definition itself is listed first unless [includeDeclaration] is false.
     */
    public suspend fun references(
        path: String?,
        content: String,
        offset: Int,
        includeDeclaration: Boolean = true,
    ): List<JustLocation> {
        val (at, context) = read(path, content, offset) ?: return emptyList()
        val uses = at.references(context)
        val declaration = context.source.locate(at.range)
        return if (includeDeclaration && at.isDefinition) listOf(declaration) + uses else uses
    }

    /** What is written at [offset] of the file, with the project the file belongs to. */
    private suspend fun read(
        path: String?,
        content: String,
        offset: Int,
    ): Pair<JustAt, JustContext>? {
        val context = load(path, content)
        return context.at(offset.coerceIn(0, content.length))?.let { it to context }
    }

    /**
     * The file at [path] with the text [content], in the project it belongs to. A file that is not
     * saved, or that no justfile is above, is its own project.
     */
    private suspend fun load(
        path: String?,
        content: String,
    ): JustContext {
        if (path == null) return alone(path, content)
        val project = loader.load(path, content)
        val scope = project?.scopesOf(path)?.firstOrNull() ?: return alone(path, content)
        // The project parsed the file with the text it was given, so its items are the file's.
        val justfile = scope.files.first { it.path == path }.justfile
        return JustContext(path, content, justfile, scope, project.modules, loader)
    }

    /** The file read on its own, as a buffer that is not saved, or a file no justfile is above. */
    private fun alone(
        path: String?,
        content: String,
    ): JustContext {
        val scope =
            JustModuleScope(JustSource(path, JustfileParser.parse(content)), emptyList(), emptyMap(), emptySet())
        return JustContext(path, content, scope.main.justfile, scope, listOf(scope), loader)
    }
}

/** The file an editor feature is asked about, with the project it belongs to. */
internal class JustContext(
    /** Path of the file, or null for a buffer that is not saved to disk. */
    val path: String?,
    /** The file's text. */
    val content: String,
    val justfile: Justfile,
    /** The module whose namespace resolves the names the file writes. */
    val scope: JustModuleScope,
    /** Every module of the project. Only [scope] when the file belongs to none. */
    val project: List<JustModuleScope>,
    val loader: JustProjectLoader,
) {
    val source = JustSource(path, justfile)

    /** Every attribute of the file, whether or not an item follows it. */
    val attributes: List<JustAttribute> = justfile.items.flatMap { it.attributes } + justfile.danglingAttributes

    /** Where the statement an attribute of [nameRange] belongs to ends. */
    fun statementEnd(nameRange: OffsetRange): Int = JustScanner.statementEnd(content, nameRange.startOffset)

    /** The range of [start] to [end] of the file, as positions. */
    fun range(
        start: Int,
        end: Int,
    ): TextRange = TextRange(position(start), position(end))

    private fun position(offset: Int): TextPosition = TextPosition(justfile.lineOf(offset), justfile.columnOf(offset))
}

/** What the word at the caret is part of, which decides what is offered. */
private sealed class JustPlace {
    /** The name of an attribute, as the `pri` of `[pri`. */
    object AttributeName : JustPlace()

    /** A keyword argument of [attribute], as the `long` of `[arg('f', long)`. */
    class AttributeKey(
        val attribute: JustAttribute,
    ) : JustPlace()

    /** The first word of a line, which introduces an item. */
    object Statement : JustPlace()

    /** The name of a setting. */
    object SettingName : JustPlace()

    /** The value of the setting [info]. */
    class SettingValue(
        val info: JustSettingInfo,
    ) : JustPlace()

    /** A variable of an imported file, which `unexport` removes. */
    object ImportedVariable : JustPlace()

    /** A recipe a dependency names, in [module] once the path written leads into one. */
    class Target(
        val module: JustModuleScope?,
        /** The recipe whose dependencies are being written, which is not offered to itself. */
        val owner: JustRecipe?,
    ) : JustPlace()

    /** An expression, which may name [parameters]. */
    class Expression(
        val parameters: Set<String>,
    ) : JustPlace()

    /** Nothing is offered: a name being defined, a comment, or the shell text of a recipe. */
    object None : JustPlace()
}

/** Offers what may be written at the caret. */
private class JustCompletion(
    private val context: JustContext,
    private val offset: Int,
) {
    private val content = context.content
    private val lineStart = content.lastIndexOf('\n', offset - 1) + 1

    /** The text of the line before the word being typed. */
    private val before = content.substring(lineStart, offset - typedLength(content, offset))

    /**
     * Where the text a completion replaces begins. In a path such as `tools::pa`, only the last
     * name is replaced, so that the path to the module is kept.
     */
    private val replacedStart: Int
        get() = maxOf(offset - typedLength(content, offset), content.lastIndexOf("::", offset - 1) + 2)

    fun items(): List<CompletionItem> =
        when (val where = place()) {
            JustPlace.None -> {
                emptyList()
            }

            JustPlace.AttributeName -> {
                JustAttributes.all.values.map { attribute(it) }
            }

            is JustPlace.AttributeKey -> {
                JustAttributes
                    .find(where.attribute.name)
                    ?.keys
                    .orEmpty()
                    .map { key(it) }
            }

            JustPlace.Statement -> {
                JustKeywords.statements.map { (keyword, example) ->
                    item(keyword, CompletionItemKind.Keyword, example, sort = "")
                }
            }

            JustPlace.SettingName -> {
                JustSettings.all.values.map { setting(it) }
            }

            is JustPlace.SettingValue -> {
                values(where.info)
            }

            JustPlace.ImportedVariable -> {
                context.scope.imported
                    .flatMap { source -> source.justfile.variables }
                    .map { variable(it, sort = "") }
            }

            is JustPlace.Target -> {
                targets(where)
            }

            is JustPlace.Expression -> {
                expression(where.parameters)
            }
        }
            // What is nearest to the file is listed first; the editor sorts further as it types.
            .sortedWith(compareBy({ it.sortText }, { it.label }))
            .map { it.copy(range = context.range(replacedStart, offset)) }

    private fun place(): JustPlace {
        val justfile = context.justfile
        // The lines of a recipe are shell text, in which only an interpolation is an expression.
        val recipe = justfile.recipeAt(offset)
        if (recipe != null && offset >= recipe.body.startOffset) {
            val parameters = recipe.parameters.map { it.name }.toSet()
            return if (opensInterpolation()) JustPlace.Expression(parameters) else JustPlace.None
        }
        // The lines of an attribute lie above the item it belongs to, so no item holds them.
        for (attribute in context.attributes) {
            val statement = OffsetRange(attribute.nameRange.startOffset, context.statementEnd(attribute.nameRange))
            // The caret may be at the end of the statement, as while its arguments are being typed.
            if (offset < statement.startOffset || offset > statement.endOffset) continue
            // The name may still be being typed, as the `pri` of `[priv`.
            if (offset - typedLength(content, offset) in attribute.nameRange) return JustPlace.AttributeName
            if (argumentsOf(attribute)?.let { offset >= it.startOffset && offset <= it.endOffset } == true) {
                return JustPlace.AttributeKey(attribute)
            }
        }
        // `[` or a comma may open an attribute whose name is not written yet.
        if (startsAttribute()) return JustPlace.AttributeName

        val tokens = JustScanner.scan(before, 0, before.length)
        // A leading `@` keeps a recipe's lines from being echoed; it is part of no keyword.
        val first = tokens.firstOrNull { it.text != "@" } ?: return JustPlace.Statement
        if (!first.isIdentifier) return JustPlace.None
        val last = tokens.last()
        val assigns = tokens.any { it.text == ":=" }
        // A colon ends a recipe's parameters and introduces its dependencies.
        val header = tokens.any { it.text == ":" }
        return when (first.text) {
            // `set foo:` is a recipe named `set`, not a setting.
            "set" -> {
                when {
                    assigns && !header -> settingAt(tokens)
                    header -> inHeader(tokens, last)
                    else -> JustPlace.SettingName
                }
            }

            "alias" -> {
                if (assigns) JustPlace.Target(typedModule(), null) else JustPlace.None
            }

            "unexport" -> {
                JustPlace.ImportedVariable
            }

            "export", "eager" -> {
                if (assigns) JustPlace.Expression(emptySet()) else JustPlace.None
            }

            "import", "mod" -> {
                JustPlace.None
            }

            else -> {
                when {
                    header -> inHeader(tokens, last)

                    assigns -> JustPlace.Expression(expressionParameters())

                    // The default of a parameter is an expression that names no parameter.
                    tokens.any { it.text == "=" } -> JustPlace.Expression(emptySet())

                    opensInterpolation() -> JustPlace.Expression(expressionParameters())

                    else -> JustPlace.None
                }
            }
        }
    }

    /** What follows the colon of a recipe header: another dependency, or an argument of one. */
    private fun inHeader(
        tokens: List<JustToken>,
        last: JustToken,
    ): JustPlace {
        val owner = context.justfile.recipeHeaderAt(offset)
        val parameters =
            owner
                ?.parameters
                ?.map { it.name }
                ?.toSet()
                .orEmpty()
        // Arguments written in parentheses are an expression of their own.
        var depth = 0
        for (token in tokens) {
            if (token.text in OPENING_BRACKETS) depth++
            if (token.text in CLOSING_BRACKETS) depth--
        }
        if (depth > 0) return JustPlace.Expression(parameters)
        // After a colon, `&&`, a path, or another dependency's name, a name is a dependency.
        val nameFollows = last.isIdentifier || last.text == ":" || last.text == "&&" || last.text == "::"
        return if (nameFollows) JustPlace.Target(typedModule(), owner) else JustPlace.Expression(parameters)
    }

    /** The setting whose value is being written. */
    private fun settingAt(tokens: List<JustToken>): JustPlace {
        val name = tokens.getOrNull(1)?.takeIf { it.isIdentifier }?.text
        val info = name?.let { JustSettings.find(it) } ?: return JustPlace.None
        return JustPlace.SettingValue(info)
    }

    /** The parameters an expression at the caret may name: those of the function it is the body of. */
    private fun expressionParameters(): Set<String> =
        (context.justfile.itemAt(offset) as? JustFunction)
            ?.parameters
            ?.map { it.name }
            ?.toSet()
            .orEmpty()

    /** The module the path being typed leads to, as the `foo` of `foo::ba`. */
    private fun typedModule(): JustModuleScope? {
        val typed = content.substring(offset - typedLength(content, offset), offset)
        val written = typed.substringBeforeLast("::", "")
        if (written.isEmpty()) return null
        return context.scope.moduleThrough(written.split("::"))
    }

    /** Whether an interpolation `{{` is open at the end of the line before the caret. */
    private fun opensInterpolation(): Boolean {
        val open = before.lastIndexOf("{{")
        // `{{{{` writes a literal `{{`.
        if (open < 0 || before.startsWith("{{{{", open)) return false
        return before.indexOf("}}", open + 2) < 0
    }

    /**
     * Whether the caret is where the name of an attribute begins: after its `[`, after a comma
     * inside it, or on the line below one that stays open.
     */
    private fun startsAttribute(): Boolean {
        val trimmed = before.trimEnd()
        val line = if (trimmed.isEmpty()) previousLine() else trimmed
        val opensName = line.endsWith("[") || line.endsWith(",")
        return opensName && line.trimStart().startsWith("[")
    }

    /** The text of the line above the one the caret is on. */
    private fun previousLine(): String {
        if (lineStart == 0) return ""
        val end = lineStart - 1
        val start = content.lastIndexOf('\n', end - 1) + 1
        return content.substring(start, end)
    }

    /** Where the arguments of [attribute] are written, past its `(` or `:`; null when it has none. */
    private fun argumentsOf(attribute: JustAttribute): OffsetRange? {
        var index = attribute.nameRange.endOffset
        while (index < content.length && content[index].isWhitespace()) index++
        if (index >= content.length || (content[index] != '(' && content[index] != ':')) return null
        return OffsetRange(index + 1, context.statementEnd(attribute.nameRange))
    }

    private fun attribute(info: JustAttributeInfo): CompletionItem =
        item(
            info.name,
            CompletionItemKind.Property,
            if (info.conditional) "conditional attribute" else "attribute",
            info.description,
            sort = if (info.conditional) "1" else "0",
        )

    private fun key(info: JustAttributeKeyInfo): CompletionItem =
        item(info.name, CompletionItemKind.Property, keyArity(info.arity), info.description, sort = "")

    private fun setting(info: JustSettingInfo): CompletionItem =
        item(
            info.name,
            CompletionItemKind.Property,
            when (info.kind) {
                JustSettingKind.FLAG -> "flag"
                JustSettingKind.VALUE -> "setting"
                JustSettingKind.INTERPRETER -> "interpreter"
            },
            info.description,
            sort = "",
            tags = listOfNotNull("unstable".takeIf { info.unstable }, "deprecated".takeIf { info.deprecated }),
        )

    private fun values(info: JustSettingInfo): List<CompletionItem> =
        when (info.kind) {
            JustSettingKind.FLAG -> {
                listOf(
                    item("true", CompletionItemKind.Keyword, "on", sort = ""),
                    item("false", CompletionItemKind.Keyword, "off", sort = ""),
                )
            }

            JustSettingKind.VALUE -> {
                info.values.map { item(it, CompletionItemKind.Value, sort = "") }
            }

            JustSettingKind.INTERPRETER -> {
                emptyList()
            }
        }

    /** The recipes a dependency may name, and the modules the file's module defines. */
    private fun targets(place: JustPlace.Target): List<CompletionItem> {
        val items = mutableListOf<CompletionItem>()
        val declared = context.scope.declared.filter { it.name in context.scope.modules }
        if (place.module != null) {
            // Inside a submodule, only its recipes are offered.
            return recipes(place.module, place.owner)
        }
        for (module in declared) {
            items +=
                item(
                    "${module.name}::",
                    CompletionItemKind.Module,
                    "module",
                    module.doc,
                    insertText = "${module.name}::",
                    sort = "1",
                )
        }
        items += recipes(context.scope, place.owner)
        return items
    }

    /** The recipes [scope] defines or imports, each once. */
    private fun recipes(
        scope: JustModuleScope,
        owner: JustRecipe?,
    ): List<CompletionItem> {
        val items = mutableListOf<CompletionItem>()
        val offered = mutableSetOf<String>()
        for (source in scope.files) {
            for (recipe in source.justfile.recipes) {
                // A private recipe is not offered, although depending on one is allowed, nor is a
                // recipe to itself.
                if (recipe.private || recipe === owner || !offered.add(recipe.name)) continue
                val foreign = source.path != null && source.path != context.path
                val parts = listOfNotNull(recipe.signature.ifEmpty { "recipe" }, "imported".takeIf { foreign })
                val detail = parts.joinToString(", ")
                items += item(recipe.name, CompletionItemKind.Function, detail, recipe.doc, sort = "0")
            }
        }
        return items
    }

    private fun expression(parameters: Set<String>): List<CompletionItem> {
        val items = mutableListOf<CompletionItem>()
        for (name in parameters) items += item(name, CompletionItemKind.Variable, "parameter", sort = "0")
        val offered = mutableSetOf<String>()
        for (source in context.scope.files) {
            for (defined in source.justfile.variables) {
                if (offered.add(defined.name)) items += variable(defined, sort = "1")
            }
        }
        for (source in context.scope.files) {
            for (function in source.justfile.functions) {
                // A function the justfile defines is used in place of a built-in of the same name.
                if (offered.add(function.name)) {
                    val names = function.parameters.joinToString(", ") { it.name }
                    items += item(function.name, CompletionItemKind.Function, "($names)", sort = "2")
                }
            }
        }
        for (constant in JustConstants.all.values) {
            val value = describe(constant.value)
            items += item(constant.name, CompletionItemKind.Constant, value, constant.description, sort = "3")
        }
        for (function in JustFunctions.all.values) {
            if (function.name !in offered) {
                items +=
                    item(
                        function.name,
                        CompletionItemKind.Function,
                        function.signature,
                        function.description,
                        sort = "4",
                    )
            }
        }
        for (keyword in JustKeywords.expressions) items += item(keyword, CompletionItemKind.Keyword, sort = "5")
        return items
    }

    private fun variable(
        variable: JustVariable,
        sort: String,
    ): CompletionItem {
        val modifiers = listOfNotNull("export".takeIf { variable.export }, "eager".takeIf { variable.eager })
        val detail = modifiers.joinToString(" ").ifEmpty { variable.value.text }
        return item(variable.name, CompletionItemKind.Variable, detail, sort = sort)
    }

    private fun item(
        label: String,
        kind: CompletionItemKind,
        detail: String? = null,
        documentation: String? = null,
        insertText: String = label,
        sort: String,
        tags: List<String> = emptyList(),
    ): CompletionItem =
        CompletionItem(
            label = label,
            kind = kind,
            detail = detail,
            documentation = documentation,
            insertText = insertText,
            sortText = sort + label,
            tags = tags,
        )

    private companion object {
        val OPENING_BRACKETS = setOf("(", "[", "{")
        val CLOSING_BRACKETS = setOf(")", "]", "}")

        /** How a keyword argument takes its value. */
        fun keyArity(arity: JustKeyArity): String =
            when (arity) {
                JustKeyArity.VALUE_REQUIRED -> "key=value"
                JustKeyArity.VALUE_OPTIONAL -> "key or key=value"
                JustKeyArity.NO_VALUE -> "flag"
            }

        /** A constant's value as it can be shown, with terminal escapes named. */
        fun describe(value: String): String = value.replace("\u001B", "ESC")
    }
}

/** How many characters before [offset] belong to the name being typed: a name may contain `-`. */
private fun typedLength(
    content: String,
    offset: Int,
): Int {
    var start = offset
    while (start > 0 && content[start - 1].let { it.isLetterOrDigit() || it == '_' || it == '-' || it == ':' }) start--
    return offset - start
}
