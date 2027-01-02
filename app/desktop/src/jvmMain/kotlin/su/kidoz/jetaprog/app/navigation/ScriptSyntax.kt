package su.kidoz.jetaprog.app.navigation

import org.treesitter.TSNode
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractor
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractorDescriptor
import su.kidoz.jetaprog.editor.navigation.index.TypeScriptSymbolExtractor
import su.kidoz.jetaprog.editor.navigation.index.typeScriptSymbols

internal val pythonSyntax = SymbolExtractorDescriptor("python", setOf("py", "pyi", "pyw")) { ScriptExtractor(true) }
internal val webSyntax =
    SymbolExtractorDescriptor("typescript", typeScriptSymbols.extensions) { ScriptExtractor(false) }

internal data class ScriptParameter(
    val offset: Int,
    val position: TextPosition,
)

internal data class ScriptDeclaration(
    val symbol: IndexedSymbol,
    val owner: Int,
    val bases: List<String> = emptyList(),
    val parameters: Map<String, ScriptParameter> = emptyMap(),
    val exported: Boolean = false,
    val defaultExport: Boolean = false,
    val static: Boolean = false,
    val receiverTypes: Map<String, String> = emptyMap(),
    val fromCall: Boolean = false,
    val incompleteBases: Boolean = false,
) {
    fun parameter(name: String): IndexedSymbol? {
        val parameter = parameters[name] ?: return null
        return IndexedSymbol(
            name,
            "${symbol.qualifiedName}.$name",
            NavigationSymbolKind.PARAMETER,
            symbol.filePath,
            parameter.offset,
            line = parameter.position.line,
            column = parameter.position.column,
            containerName = symbol.name,
            languageId = symbol.languageId,
        )
    }
}

internal data class ScriptImport(
    val module: String,
    val original: String,
    val local: String,
    val reexport: Boolean = false,
    val namespaceOffset: Int? = null,
)

internal fun List<ScriptImport>.djangoName(name: String): Boolean {
    val binding = singleOrNull { it.local == name.substringBefore('.') } ?: return false
    return if ('.' in name) {
        binding.module == "django.db" && binding.original == "models"
    } else {
        binding.module == "django.db.models" && binding.original == name
    }
}

internal enum class ReceiverForm { VALUE, CALL, NEW, GETATTR, CAPTURED, FIELD }

internal data class ScriptUse(
    val name: String,
    val position: TextPosition,
    val owner: Int,
    val kind: UsageKind,
    val receiver: String? = null,
    /** Offset in this file, or -1 if the use needs binding against the project. */
    val localTarget: Int = -1,
    val form: ReceiverForm = ReceiverForm.VALUE,
)

internal data class ScriptFile(
    val declarations: List<ScriptDeclaration>,
    val imports: List<ScriptImport>,
    val uses: List<ScriptUse>,
    val constructedResults: Map<Int, String> = emptyMap(),
    /** Variable declaration offset to the use on the right side of a simple assignment. */
    val aliases: Map<Int, Int> = emptyMap(),
) {
    // Reuse the unchanged files' lookup tables when a later session snapshot replaces one file.
    // Most files never receive a query. Allocate tables on demand and publish only completed maps.
    @Volatile private var owners: Map<Int, List<ScriptDeclaration>>? = null

    @Volatile private var offsets: Map<Int, ScriptDeclaration>? = null

    @Volatile private var names: Map<Pair<Int, String>, List<ScriptDeclaration>>? = null

    val byOwner get() = owners ?: declarations.groupBy { it.owner }.also { owners = it }
    val byOffset get() = offsets ?: declarations.associateBy { it.symbol.offset }.also { offsets = it }
    val byName get() = names ?: declarations.groupBy { it.owner to it.symbol.name }.also { names = it }

    fun lexical(
        scope: Int,
        name: String,
        external: () -> IndexedSymbol?,
    ): IndexedSymbol? {
        var owner = scope
        while (true) {
            val small = declarations.size <= 8
            val enclosing =
                when {
                    owner == -1 -> null
                    small -> declarations.firstOrNull { it.symbol.offset == owner }
                    else -> byOffset[owner]
                }
            if (enclosing == null || enclosing.symbol.kind !in typeKinds) {
                if (small) {
                    var match: IndexedSymbol? = null
                    for (candidate in declarations) {
                        if (candidate.owner != owner || candidate.symbol.name != name) continue
                        if (match != null) return null
                        match = candidate.symbol
                    }
                    if (match != null) return match
                } else {
                    val matches = byName[owner to name].orEmpty()
                    if (matches.isNotEmpty()) return matches.singleOrNull()?.symbol
                }
            }
            if (enclosing == null) return external()
            if (name in enclosing.parameters) return enclosing.parameter(name)
            owner = enclosing.owner
        }
    }

    companion object {
        private val typeKinds = setOf(NavigationSymbolKind.CLASS, NavigationSymbolKind.INTERFACE)
    }
}

internal class ScriptExtractor(
    private val python: Boolean,
) : SymbolExtractor {
    override val languageId = if (python) "python" else "typescript"
    override val supportedExtensions = if (python) pythonSyntax.extensions else webSyntax.extensions
    private val fallback by lazy { TypeScriptSymbolExtractor() }

    override fun extractSymbols(
        content: String,
        filePath: String,
    ): List<IndexedSymbol> = parse(filePath, content)?.declarations?.map { it.symbol } ?: fallback(filePath, content)

    fun fallback(
        path: String,
        text: String,
    ): List<IndexedSymbol> = if (python) emptyList() else fallback.extractSymbols(text, path)

    fun parse(
        path: String,
        text: String,
        parsers: ScriptParsers? = null,
        retain: Boolean = false,
        sharedNames: ScriptNames? = null,
    ): ScriptFile? {
        if (System.getProperty("jetaprog.index.treeSitter") == "false") return null
        return try {
            if (parsers == null) return ScriptParsers().use { parse(path, text, it, sharedNames = sharedNames) }
            parsers.parse(path, text, python, retain) { root, grammar ->
                SyntaxVisitor(path, text, python, sharedNames, grammar).collect(root)
            }
        } catch (_: LinkageError) {
            null
        } catch (_: org.treesitter.TSException) {
            null
        }
    }
}

private fun TSNode.children(): List<TSNode> = List(namedChildCount) { getNamedChild(it) }

private fun TSNode.position() = startPoint.let { TextPosition(it.row, it.column / 2) }

/** Owners are declaration offsets within this revision. Native nodes never leave the parser's lifetime. */
private class SyntaxVisitor(
    private val path: String,
    private val text: String,
    private val python: Boolean,
    private val sharedNames: ScriptNames?,
    private val grammar: ScriptGrammar,
) {
    private val TSNode.kindName get() = grammar.symbols.getOrNull(symbol) ?: type

    private fun TSNode.field(name: String): TSNode? {
        val id = grammar.fields[name] ?: return null
        return getChildByFieldId(id)?.takeUnless { it.isNull }
    }

    private val aliases = mutableMapOf<Int, Int>()
    private val declarations = mutableListOf<ScriptDeclaration>()
    private val imports = mutableListOf<ScriptImport>()
    private val uses = mutableListOf<ScriptUse>()
    private val reassigned = mutableSetOf<String>()
    private val replacements = mutableMapOf<Int, MutableSet<Pair<String, String>>>()
    private val localGetattrImports = mutableSetOf<Int>()
    private val constructedResults = mutableMapOf<Int, String>()
    private val language =
        when {
            python -> "python"
            path.substringAfterLast('.').lowercase() in setOf("js", "mjs", "cjs", "jsx") -> "javascript"
            else -> "typescript"
        }

    private fun TSNode.value(): String {
        val value = text.substring(startByte / 2, endByte / 2)
        return sharedNames?.share(value) ?: value
    }

    fun collect(root: TSNode): ScriptFile {
        visit(root, null, 0)
        // Without flow analysis, a later write can invalidate even an earlier use inside a closure.
        if (reassigned.isNotEmpty()) {
            for ((i, declaration) in declarations.withIndex()) {
                if (declaration.symbol.name in reassigned) {
                    constructedResults.remove(declaration.symbol.offset)
                    aliases.remove(declaration.symbol.offset)
                }
                if (declaration.receiverTypes.keys.any { it in reassigned }) {
                    declarations[i] = declaration.copy(receiverTypes = declaration.receiverTypes - reassigned)
                }
            }
        }
        val file =
            ScriptFile(
                declarations.ifEmpty { emptyList() },
                imports.ifEmpty { emptyList() },
                uses.ifEmpty { emptyList() },
                constructedResults.ifEmpty { emptyMap() },
                aliases.ifEmpty { emptyMap() },
            )
        if (replacements.isNotEmpty() || localGetattrImports.isNotEmpty()) {
            val offsets = aliases.entries.associate { it.value to it.key }
            var next = 0
            var index = 0
            uses.removeAll { use ->
                val discard = replaced(file, use)
                offsets[index++]?.let { if (discard) aliases.remove(it) else aliases[it] = next }
                if (!discard) next++
                discard
            }
        }
        // Fill local edges before publication. Keep the existing list and its exact alias indices.
        if (declarations.isNotEmpty()) {
            for ((i, use) in uses.withIndex()) {
                if (use.receiver != null || use.kind == UsageKind.IMPORT) continue
                val target = file.lexical(use.owner, use.name) { null } ?: continue
                if (target.kind != NavigationSymbolKind.PARAMETER) uses[i] = use.copy(localTarget = target.offset)
            }
        }
        return file
    }

    private fun replaced(
        file: ScriptFile,
        use: ScriptUse,
    ): Boolean {
        val receiver = use.receiver ?: return false
        if (use.form == ReceiverForm.CALL || use.form == ReceiverForm.NEW || use.kind == UsageKind.WRITE) return false
        var owner = use.owner
        while (true) {
            if (use.form == ReceiverForm.GETATTR && owner in localGetattrImports) return true
            val writes = replacements[owner]
            if (use.form == ReceiverForm.FIELD && writes != null &&
                (receiver.substringBefore('.') to receiver.substringAfter('.')) in writes
            ) {
                return true
            }
            if (writes?.contains(receiver to use.name) == true) {
                // A write to a declared field changes its value, not its declaration.
                val type = file.byOffset[owner]?.owner
                val field = type?.let { file.byName[it to use.name]?.singleOrNull() }
                return use.kind != UsageKind.READ || (receiver != "self" && receiver != "this") ||
                    field?.symbol?.kind != NavigationSymbolKind.PROPERTY
            }
            owner = file.byOffset[owner]?.owner ?: return false
        }
    }

    private fun recordWrite(
        left: TSNode,
        owner: IndexedSymbol?,
    ) {
        if (left.kindName == "identifier") {
            if (!python) reassigned.add(left.value())
            return
        }
        val receiver = left.field("object") ?: return
        if (receiver.kindName != "identifier" && receiver.kindName != "this") return
        val name =
            when (left.kindName) {
                "subscript_expression" -> left.field("index")?.let(::literalName)
                "member_expression" -> left.field("property")?.value()
                "attribute" -> left.field("attribute")?.value()
                else -> null
            } ?: return
        replacements.getOrPut(owner?.offset ?: -1) { mutableSetOf() }.add(receiver.value() to name)
    }

    private enum class Export { LOCAL, NAMED, DEFAULT }

    private fun visit(
        node: TSNode,
        owner: IndexedSymbol?,
        depth: Int,
        role: UsageKind = UsageKind.READ,
        export: Export = Export.LOCAL,
    ) {
        if (depth > 128) return
        val type = node.kindName
        when (type) {
            "ERROR", "comment", "string_fragment", "string_content", "regex", "jsx_text" -> {
                return
            }

            "string" -> {
                // A Python f-string can contain executable interpolations.
                if (!python || node.isMissing || text[node.startByte / 2] in "'\"") return
            }

            "export_statement" -> {
                if (owner == null) {
                    val declaration = node.field("declaration")
                    if (declaration != null) {
                        val mode = if (node.getChild(1).kindName == "default") Export.DEFAULT else Export.NAMED
                        visit(declaration, owner, depth + 1, export = mode)
                        return
                    }
                    if (readExports(node)) return
                }
            }

            "assignment", "augmented_assignment", "assignment_expression", "augmented_assignment_expression",
            "update_expression",
            -> {
                val left = node.field(if (type == "update_expression") "argument" else "left")
                if (left != null) {
                    if (owner == null && type == "assignment_expression" && prototype(node, left, depth)) return
                    recordWrite(left, owner)
                    if (type != "assignment" || left.kindName == "attribute") {
                        visit(left, owner, depth + 1, UsageKind.WRITE)
                        node.field("right")?.let { visit(it, owner, depth + 1) }
                        if (owner == null && type == "assignment_expression") readCommonExports(node)
                        return
                    }
                }
            }

            "import_statement", "import_from_statement" -> {
                if (owner == null) readImports(node)
                if (python && shadowsGetattr(node, owner != null)) localGetattrImports.add(owner?.offset ?: -1)
                return
            }

            "identifier", "type_identifier", "shorthand_property_identifier" -> {
                if (node.isMissing) return
                uses.add(ScriptUse(node.value(), node.position(), owner?.offset ?: -1, role))
                return
            }

            "member_expression", "attribute", "subscript_expression" -> {
                val receiver = node.field("object") ?: return
                if (type == "subscript_expression") {
                    val key = node.field("index") ?: return
                    val literal = literalName(key)
                    if (literal == null) {
                        visit(key, owner, depth + 1)
                    } else {
                        member(receiver, literal, key.position().offset(columnDelta = 1), owner, role)
                    }
                } else {
                    val name = node.field(if (python) "attribute" else "property") ?: return
                    member(receiver, name.value(), name.position(), owner, role)
                }
                visit(receiver, owner, depth + 1)
                return
            }

            "call", "call_expression", "new_expression" -> {
                val target = node.field(if (type == "new_expression") "constructor" else "function")
                if (python && target?.kindName == "identifier" && target.endByte - target.startByte == 14 &&
                    text.startsWith("getattr", target.startByte / 2)
                ) {
                    readGetattr(node, owner, role)
                }
                if (target != null) visit(target, owner, depth + 1, UsageKind.CALL)
                if (language == "typescript") node.field("type_arguments")?.let { visit(it, owner, depth + 1) }
                node.field("arguments")?.let { visit(it, owner, depth + 1) }
                return
            }

            "lambda", "function_expression", "arrow_function" -> {
                if (python && owner != null && type == "lambda") capturedCalls(node, owner, depth)
                if (!python) {
                    if (type == "arrow_function" && owner?.kind == NavigationSymbolKind.METHOD) {
                        capturedCalls(node, owner, depth)
                    }
                    callbackClasses(node, depth)
                }
                return
            }
        }
        val value =
            when (type) {
                "assignment" -> node.field("right")
                "variable_declarator", "public_field_definition", "field_definition" -> node.field("value")
                else -> null
            }
        val valueType = value?.kindName
        val kind = kind(valueType, type, owner)
        val name = if (kind == null) null else node.field(if (type == "assignment") "left" else "name")
        if (owner == null && type == "variable_declarator" && valueType == "call_expression" &&
            name != null && readRequire(name, value)
        ) {
            return
        }
        if (kind != null && name != null && name.kindName in names && !name.isMissing) {
            val declaration = declare(node, name, kind, owner, value, export)
            val body =
                when {
                    value == null -> node.field("body")
                    valueType in functions || valueType == "class" -> value.field("body")
                    else -> null
                }
            if (body != null) {
                if (kind == NavigationSymbolKind.FUNCTION || (python && kind == NavigationSymbolKind.METHOD)) {
                    recordConstructor(value ?: node, body, declaration)
                }
                visit(body, declaration, depth + 1)
            } else if (value != null) {
                val index = uses.size
                visit(value, owner, depth + 1)
                if (kind == NavigationSymbolKind.VARIABLE && index < uses.size) {
                    val source = uses[index]
                    val direct =
                        when (valueType) {
                            "identifier" -> {
                                true
                            }

                            "attribute", "member_expression" -> {
                                source.position ==
                                    value.field(if (python) "attribute" else "property")?.position()
                            }

                            "subscript_expression" -> {
                                source.receiver != null &&
                                    source.position == value.field("index")?.position()?.offset(columnDelta = 1)
                            }

                            "call" -> {
                                source.form == ReceiverForm.GETATTR && source.kind == UsageKind.READ
                            }

                            else -> {
                                false
                            }
                        }
                    if (direct) aliases[declaration.offset] = index
                }
            }
            return
        }
        val childExport =
            when (type) {
                "lexical_declaration", "variable_declaration" -> export
                else -> Export.LOCAL
            }
        val count = node.namedChildCount
        if (count < 16) {
            for (i in 0 until count) visit(node.getNamedChild(i), owner, depth + 1, export = childExport)
        } else {
            // Indexed child lookup rescans preceding siblings in large blocks.
            var child = node.getNamedChild(0)
            repeat(count) { i ->
                visit(child, owner, depth + 1, export = childExport)
                if (i + 1 < count) child = child.nextNamedSibling
            }
        }
    }

    /** Only literal names whose source range exactly matches the property text are navigable. */
    private fun literalName(node: TSNode): String? {
        if (node.kindName != "string") return null
        val raw = node.value()
        if (raw.length < 3 || raw.first() !in "'\"" || raw.last() != raw.first()) return null
        val name = raw.substring(1, raw.lastIndex)
        return name.takeIf { it.all { c -> c.isLetterOrDigit() || c == '_' || c == '$' } }
    }

    private fun shadowsGetattr(
        node: TSNode,
        local: Boolean,
    ): Boolean =
        node.children().any { part ->
            part.kindName == "wildcard_import" || (local && (part.field("alias") ?: part).value() == "getattr")
        }

    private fun readGetattr(
        node: TSNode,
        owner: IndexedSymbol?,
        role: UsageKind,
    ) {
        val args = node.field("arguments") ?: return
        if (args.namedChildCount != 2) return
        val receiver = args.getNamedChild(0)
        if (receiver.kindName != "identifier") return
        val key = args.getNamedChild(1)
        val name = literalName(key) ?: return
        uses.add(
            ScriptUse(
                name,
                key.position().offset(columnDelta = 1),
                owner?.offset ?: -1,
                role,
                receiver.value(),
                form = ReceiverForm.GETATTR,
            ),
        )
    }

    private fun callee(node: TSNode): String? {
        if (node.kindName == "identifier") return node.value()
        if (!python || node.kindName != "attribute") return null
        val receiver = node.field("object") ?: return null
        if (receiver.kindName != "identifier") return modelQuery(node, receiver)
        return receiver.value() + "." + (node.field("attribute")?.value() ?: return null)
    }

    /** Keep only single-object terminals. A queryset itself is not a model instance. */
    private fun modelQuery(
        target: TSNode,
        base: TSNode,
    ): String? {
        var receiver = base
        if (receiver.kindName != "attribute" && receiver.kindName != "call") return null
        val terminal = target.field("attribute")?.value() ?: return null
        if (terminal !in modelTerminals) return null
        repeat(5) {
            if (receiver.kindName == "attribute") {
                if (receiver.field("attribute")?.value() != "objects") return null
                val type = receiver.field("object")?.takeIf { it.kindName == "identifier" } ?: return null
                return type.value() + ".objects." + terminal
            }
            if (receiver.kindName != "call" || terminal == "create") return null
            val call = receiver.field("function")?.takeIf { it.kindName == "attribute" } ?: return null
            if (call.field("attribute")?.value() !in querySteps) return null
            receiver = call.field("object") ?: return null
        }
        return null
    }

    private fun relation(value: TSNode): String? {
        val target = value.field("function")?.let(::callee) ?: return null
        if (target.substringAfterLast('.') !in relationFields || !imports.djangoName(target)) return null
        val args = value.field("arguments") ?: return null
        if (args.namedChildCount == 0) return null
        val model = args.getNamedChild(0)
        return if (model.kindName == "identifier") model.value() else literalName(model)
    }

    /** A callback-local class must never become a module export or a member of its caller. */
    private fun callbackClasses(
        node: TSNode,
        depth: Int,
    ) {
        val body = node.field("body") ?: return
        if (body.kindName != "statement_block") return
        for (i in 0 until body.namedChildCount) {
            val part = body.getNamedChild(i)
            if (part.kindName != "class_declaration") continue
            val scope =
                IndexedSymbol(
                    "<callback>",
                    "<callback>",
                    NavigationSymbolKind.FUNCTION,
                    path,
                    node.startByte / 2,
                    languageId = language,
                )
            visit(part, scope, depth + 1)
        }
    }

    /** Only an explicit, top-level constructor and a literal prototype method establish ownership. */
    private fun prototype(
        node: TSNode,
        left: TSNode,
        depth: Int,
    ): Boolean {
        if (language != "javascript" || left.kindName != "member_expression") return false
        val base = left.field("object") ?: return false
        if (base.kindName != "member_expression" || base.field("property")?.value() != "prototype") return false
        val target = base.field("object")?.takeIf { it.kindName == "identifier" } ?: return false
        val value = node.field("right")?.takeIf { it.kindName == "function_expression" } ?: return false
        val body = value.field("body") ?: return false
        val name = left.field("property") ?: return false
        val constructor = target.value()
        val type = declarations.singleOrNull { it.owner == -1 && it.symbol.name == constructor }?.symbol ?: return false
        if (type.kind != NavigationSymbolKind.FUNCTION || type.offset >= name.startByte / 2) return false
        visit(target, null, depth + 1)
        val method = declare(node, name, NavigationSymbolKind.METHOD, type, value, Export.LOCAL)
        visit(body, method, depth + 1)
        return true
    }

    /** Capture only direct receiver calls. A lambda's parameters and local assignments can hide self. */
    private fun capturedCalls(
        node: TSNode,
        owner: IndexedSymbol,
        depth: Int,
    ) {
        val params = node.field("parameters")
        if (python && params != null && params.children().any { it.kindName != "identifier" || it.value() == "self" }) {
            return
        }
        val body = node.field("body") ?: return
        val start = uses.size

        fun collectCalls(
            part: TSNode,
            level: Int,
        ): Boolean {
            if (level > 128) return false
            when (part.kindName) {
                "named_expression", "ERROR" -> {
                    return false
                }

                "function_expression", "function_declaration", "arrow_function", "class", "class_declaration",
                "method_definition", "lambda", "generator_expression", "list_comprehension", "dictionary_comprehension",
                "set_comprehension",
                -> {
                    return true
                }

                "call", "call_expression" -> {
                    val target = part.field("function")
                    val receiver = if (python) "self" else "this"
                    val member = if (python) "attribute" else "member_expression"
                    if (target?.kindName == member && target.field("object")?.value() == receiver) {
                        val name = target.field(if (python) "attribute" else "property") ?: return false
                        uses.add(
                            ScriptUse(
                                name.value(),
                                name.position(),
                                owner.offset,
                                UsageKind.CALL,
                                receiver,
                                form = ReceiverForm.CAPTURED,
                            ),
                        )
                    }
                }
            }
            for (i in 0 until part.namedChildCount) {
                if (!collectCalls(part.getNamedChild(i), level + 1)) return false
            }
            return true
        }

        if (!collectCalls(body, depth + 1)) uses.subList(start, uses.size).clear()
    }

    private fun isSuper(
        node: TSNode,
        owner: IndexedSymbol?,
    ): Boolean {
        if (node.field("function")?.value() != "super") return false
        val args = node.field("arguments") ?: return false
        if (args.namedChildCount == 0) return true
        if (args.namedChildCount != 2 || owner?.kind != NavigationSymbolKind.METHOD) return false
        val first = args.getNamedChild(0)
        val second = args.getNamedChild(1)
        return first.kindName == "identifier" && first.value() == owner.containerName &&
            second.kindName == "identifier" && second.value() == "self"
    }

    private fun member(
        receiver: TSNode,
        name: String,
        position: TextPosition,
        owner: IndexedSymbol?,
        role: UsageKind,
    ) {
        val kind = receiver.kindName
        val form =
            when {
                python && kind == "attribute" -> ReceiverForm.FIELD
                python && kind == "call" && isSuper(receiver, owner) -> ReceiverForm.VALUE
                kind == "call" || kind == "call_expression" -> ReceiverForm.CALL
                kind == "new_expression" -> ReceiverForm.NEW
                else -> ReceiverForm.VALUE
            }
        val base =
            when (form) {
                ReceiverForm.FIELD -> {
                    val variable = receiver.field("object")?.takeIf { it.kindName == "identifier" } ?: return
                    val field = receiver.field("attribute") ?: return
                    variable.value() + "." + field.value()
                }

                ReceiverForm.NEW -> {
                    receiver.field("constructor")?.takeIf { it.kindName == "identifier" }?.value()
                }

                ReceiverForm.CALL -> {
                    receiver.field("function")?.let(::callee)
                }

                else -> {
                    when (kind) {
                        "call" -> "super"
                        "identifier", "this", "super" -> receiver.value()
                        else -> null
                    }
                }
            } ?: return
        uses.add(ScriptUse(name, position, owner?.offset ?: -1, role, base, form = form))
    }

    /** Infer a receiver only from an unconditional, single constructor return. */
    private fun recordConstructor(
        function: TSNode,
        body: TSNode,
        owner: IndexedSymbol,
    ) {
        val result =
            if (body.kindName == "new_expression") {
                body
            } else {
                if (body.namedChildCount != 1) return
                val statement = body.getNamedChild(0)
                if (statement.kindName != "return_statement" || statement.namedChildCount != 1) return
                statement.getNamedChild(0)
            }
        if (result.kindName != (if (python) "call" else "new_expression")) return
        val constructor = result.field(if (python) "function" else "constructor") ?: return
        if (constructor.kindName != "identifier") return
        if (function.kindName !in factoryFunctions) return
        if (function.getChild(0).kindName == "async") return
        val name = constructor.value()
        if (python) {
            val parent = function.parent
            if (owner.kind == NavigationSymbolKind.METHOD) {
                if (parent.kindName != "decorated_definition" || parent.namedChildCount != 2) return
                when (parent.getNamedChild(0).value()) {
                    "@classmethod" -> {
                        if (name != "cls" ||
                            declarations
                                .last()
                                .parameters.keys
                                .firstOrNull() != "cls"
                        ) {
                            return
                        }
                    }

                    "@staticmethod" -> {
                        if (name == "cls") return
                    }

                    else -> {
                        return
                    }
                }
            } else if (parent.kindName == "decorated_definition") {
                return
            }
        }
        constructedResults[owner.offset] = name
    }

    private fun kind(
        valueType: String?,
        type: String,
        owner: IndexedSymbol?,
    ): NavigationSymbolKind? =
        when (type) {
            "class_definition", "class_declaration", "abstract_class_declaration" -> {
                NavigationSymbolKind.CLASS
            }

            "interface_declaration" -> {
                NavigationSymbolKind.INTERFACE
            }

            "type_alias_declaration" -> {
                NavigationSymbolKind.TYPE_ALIAS
            }

            "enum_declaration" -> {
                NavigationSymbolKind.ENUM
            }

            "internal_module" -> {
                NavigationSymbolKind.NAMESPACE
            }

            "method_definition", "method_signature", "abstract_method_signature" -> {
                NavigationSymbolKind.METHOD
            }

            "function_definition", "function_declaration", "generator_function_declaration" -> {
                if (owner?.kind == NavigationSymbolKind.CLASS) {
                    NavigationSymbolKind.METHOD
                } else {
                    NavigationSymbolKind.FUNCTION
                }
            }

            "variable_declarator", "assignment", "public_field_definition", "field_definition" -> {
                when {
                    valueType == "class" -> NavigationSymbolKind.CLASS
                    valueType in functions -> NavigationSymbolKind.FUNCTION
                    owner?.kind == NavigationSymbolKind.CLASS -> NavigationSymbolKind.PROPERTY
                    else -> NavigationSymbolKind.VARIABLE
                }
            }

            else -> {
                null
            }
        }

    private fun declare(
        node: TSNode,
        name: TSNode,
        kind: NavigationSymbolKind,
        owner: IndexedSymbol?,
        value: TSNode?,
        export: Export,
    ): IndexedSymbol {
        val simple = name.value()
        val point = name.position()
        val symbol =
            IndexedSymbol(
                simple,
                owner?.let { "${it.qualifiedName}.$simple" } ?: simple,
                kind,
                path,
                name.startByte / 2,
                line = point.line,
                column = point.column,
                containerName = owner?.name,
                languageId = language,
            )
        val callable = kind == NavigationSymbolKind.FUNCTION || kind == NavigationSymbolKind.METHOD
        val params = if (callable) (value ?: node).field("parameters") else null
        val receivers = mutableMapOf<String, String>()
        val parameters = mutableMapOf<String, ScriptParameter>()
        val arguments = params?.children() ?: if (callable) listOfNotNull(value?.field("parameter")) else emptyList()
        for (param in arguments) {
            val type = param.kindName
            val key =
                when (type) {
                    "identifier" -> param
                    "typed_parameter" -> param.children().firstOrNull()
                    else -> param.field("pattern") ?: param.field("name")
                } ?: continue
            if (type != "identifier" && key.kindName != "identifier") continue
            val offset = key.startByte / 2
            val label = key.value()
            if (type != "identifier") annotation(param)?.let { receivers[label] = it }
            parameters[label] = ScriptParameter(offset, key.position())
        }
        if (python && kind == NavigationSymbolKind.PROPERTY && value?.kindName == "call") {
            relation(value)?.let { receivers[simple] = it }
        }
        var fromCall = false
        if (kind == NavigationSymbolKind.VARIABLE) {
            val constructed =
                when (value?.kindName) {
                    "new_expression" -> value.field("constructor")
                    "call", "call_expression" -> value.field("function")
                    else -> null
                }
            val explicit = annotation(node)
            val initializer = constructed?.let(::callee)
            val inferred = explicit ?: initializer?.takeUnless { !python && it == "require" }
            fromCall = explicit == null && inferred != null && value?.kindName != "new_expression"
            if (inferred != null) receivers[simple] = inferred
        }
        val heritage =
            when {
                python && kind == NavigationSymbolKind.CLASS -> {
                    node.field("superclasses")
                }

                kind == NavigationSymbolKind.CLASS || kind == NavigationSymbolKind.INTERFACE -> {
                    (value ?: node).children().firstOrNull {
                        it.kindName == "class_heritage" || it.kindName == "extends_type_clause"
                    }
                }

                else -> {
                    null
                }
            }
        val bases = heritage?.let { bases(it, owner?.offset ?: -1) }.orEmpty()
        declarations.add(
            ScriptDeclaration(
                symbol,
                owner?.offset ?: -1,
                bases,
                parameters.ifEmpty { emptyMap() },
                python || export != Export.LOCAL,
                export == Export.DEFAULT,
                kind == NavigationSymbolKind.METHOD && isStatic(node, name),
                receivers.ifEmpty { emptyMap() },
                fromCall,
                incompleteBases = python && heritage != null && heritage.namedChildCount != bases.size,
            ),
        )
        return symbol
    }

    private fun isStatic(
        node: TSNode,
        name: TSNode,
    ): Boolean {
        if (!python) {
            val start = name.startByte
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child.startByte >= start) break
                if (child.kindName == "static") return true
            }
            return false
        }
        val parent = node.parent
        return parent.kindName == "decorated_definition" &&
            parent.children().any { it.kindName == "decorator" && it.value() == "@staticmethod" }
    }

    private fun annotation(node: TSNode): String? {
        val value = node.field("type")?.children()?.singleOrNull() ?: return null
        return simpleType(value)?.value()
    }

    private fun simpleType(node: TSNode): TSNode? =
        when (node.kindName) {
            "generic_type" -> node.field("name")
            "subscript" -> node.field("value")
            else -> node
        }?.takeIf { it.kindName in names }

    private fun bases(
        heritage: TSNode,
        owner: Int,
    ): List<String> {
        val bases = mutableListOf<String>()
        for (clause in heritage.children()) {
            val implements = clause.kindName == "implements_clause"
            val kind = if (implements) UsageKind.IMPLEMENTATION else UsageKind.INHERITANCE
            val targets = if (implements || clause.kindName == "extends_clause") clause.children() else listOf(clause)
            for (part in targets) {
                val base = if (part.kindName == "generic_type") part.field("name") ?: continue else part
                if (base.kindName in qualifiedTypes) {
                    val parts = base.children()
                    if (parts.size != 2 || parts.first().kindName != "identifier") continue
                    if (parts.last().kindName !in names) continue
                    val namespace = parts.first().value()
                    val member = parts.last()
                    uses.add(ScriptUse(member.value(), member.position(), owner, kind, namespace))
                    bases.add("$namespace.${member.value()}")
                } else {
                    val target = simpleType(base) ?: continue
                    val name = target.value()
                    uses.add(ScriptUse(name, target.position(), owner, kind))
                    bases.add(name)
                }
            }
        }
        return bases
    }

    private fun readExports(node: TSNode): Boolean {
        val clause = node.children().firstOrNull { it.kindName == "export_clause" }
        if (clause == null) {
            if (node.childCount < 2 || node.getChild(1).kindName != "*") return false
            val source = node.field("source")?.value() ?: return false
            imports.add(ScriptImport(source.drop(1).dropLast(1), "*", "*", reexport = true))
            return true
        }
        val module =
            node
                .field("source")
                ?.value()
                ?.drop(1)
                ?.dropLast(1)
                .orEmpty()
        for (spec in clause.children()) {
            val name = spec.field("name") ?: continue
            val alias = spec.field("alias")?.value() ?: name.value()
            imports.add(ScriptImport(module, name.value(), alias, reexport = true))
            uses.add(ScriptUse(name.value(), name.position(), -1, UsageKind.IMPORT))
        }
        return true
    }

    private fun readCommonExports(node: TSNode) {
        val left = node.field("left")?.value() ?: return
        val value = node.field("right") ?: return
        if (left == "module.exports" && value.kindName == "object") {
            for (item in value.children()) {
                val target =
                    if (item.kindName ==
                        "shorthand_property_identifier"
                    ) {
                        item
                    } else {
                        item.field("value") ?: continue
                    }
                if (target.kindName !in setOf("identifier", "shorthand_property_identifier")) continue
                val alias = item.field("key")?.value() ?: target.value()
                imports.add(ScriptImport("", target.value(), alias, reexport = true))
            }
        } else if (value.kindName == "identifier" &&
            (left.startsWith("exports.") || left.startsWith("module.exports."))
        ) {
            imports.add(ScriptImport("", value.value(), left.substringAfterLast('.'), reexport = true))
        }
    }

    private fun readRequire(
        name: TSNode,
        value: TSNode,
    ): Boolean {
        if (value.field("function")?.value() != "require") return false
        val arg = value.field("arguments")?.children()?.singleOrNull() ?: return false
        if (arg.kindName != "string") return false
        val module = arg.value().drop(1).dropLast(1)
        if (name.kindName == "identifier") {
            imports.add(ScriptImport(module, "*", name.value(), namespaceOffset = name.startByte / 2))
            return false
        } else if (name.kindName == "object_pattern") {
            for (item in name.children()) {
                if (item.kindName !in setOf("pair_pattern", "shorthand_property_identifier_pattern")) continue
                val key = item.field("key") ?: item
                val alias = item.field("value") ?: key
                imports.add(ScriptImport(module, key.value(), alias.value()))
                uses.add(ScriptUse(alias.value(), alias.position(), -1, UsageKind.IMPORT))
            }
        } else {
            return false
        }
        return true
    }

    private fun readImports(node: TSNode) {
        if (python && node.kindName == "import_statement") {
            for (part in node.children()) {
                val module = (part.field("name") ?: part).value()
                val alias = part.field("alias")?.value()
                if (alias != null || '.' !in module) imports.add(ScriptImport(module, "*", alias ?: module))
            }
            return
        }
        val source = node.field(if (python) "module_name" else "source") ?: return
        val module = if (python) source.value() else source.value().drop(1).dropLast(1)

        fun record(
            name: TSNode,
            alias: TSNode?,
            original: String = name.value(),
        ) {
            imports.add(ScriptImport(module, original, alias?.value() ?: name.value()))
            for (part in listOfNotNull(name, alias)) {
                uses
                    .add(ScriptUse(part.value(), part.position(), -1, UsageKind.IMPORT))
            }
        }
        if (python) {
            for (part in node.children()) {
                if (part.startByte == source.startByte) continue
                when (part.kindName) {
                    "aliased_import" -> part.field("name")?.let { record(it, part.field("alias")) }
                    "dotted_name" -> record(part, null)
                }
            }
        } else {
            val clause = node.children().firstOrNull { it.kindName == "import_clause" } ?: return
            for (part in clause.children()) {
                if (part.kindName == "identifier") record(part, null, "default")
                if (part.kindName == "namespace_import") {
                    part.children().singleOrNull()?.let { imports.add(ScriptImport(module, "*", it.value())) }
                }
                if (part.kindName == "named_imports") {
                    for (spec in part.children()) spec.field("name")?.let { record(it, spec.field("alias")) }
                }
            }
        }
    }

    private companion object {
        val relationFields = setOf("ForeignKey", "OneToOneField")
        val modelTerminals = setOf("first", "last", "get", "create", "earliest", "latest")
        val querySteps = setOf("filter", "exclude", "all", "order_by", "select_related", "prefetch_related")
        val qualifiedTypes = setOf("attribute", "member_expression", "nested_type_identifier")
        val functions = setOf("arrow_function", "function_expression")
        val factoryFunctions = functions + setOf("function_definition", "function_declaration")
        val names = setOf("identifier", "type_identifier", "property_identifier", "private_property_identifier")
    }
}
