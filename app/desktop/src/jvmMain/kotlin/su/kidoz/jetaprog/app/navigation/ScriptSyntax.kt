package su.kidoz.jetaprog.app.navigation

import kotlinx.serialization.Serializable
import org.treesitter.TSInputEncoding
import org.treesitter.TSLanguage
import org.treesitter.TSNode
import org.treesitter.TSParser
import org.treesitter.TreeSitterJavascript
import org.treesitter.TreeSitterPython
import org.treesitter.TreeSitterTsx
import org.treesitter.TreeSitterTypescript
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

@Serializable
internal data class ScriptDeclaration(
    val symbol: IndexedSymbol,
    val owner: Int,
    val bases: List<String> = emptyList(),
    val parameters: List<String> = emptyList(),
    val exported: Boolean = false,
    val defaultExport: Boolean = false,
    val static: Boolean = false,
)

@Serializable
internal data class ScriptImport(
    val module: String,
    val original: String,
    val local: String,
)

@Serializable
internal data class ScriptUse(
    val name: String,
    val position: TextPosition,
    val owner: Int,
    val kind: UsageKind,
    val receiver: String? = null,
)

@Serializable
internal data class ScriptFile(
    val declarations: List<ScriptDeclaration>,
    val imports: List<ScriptImport>,
    val uses: List<ScriptUse>,
) {
    // Reuse the unchanged files' lookup tables when a later session snapshot replaces one file.
    val byOwner by lazy { declarations.groupBy { it.owner } }
    val byOffset by lazy { declarations.associateBy { it.symbol.offset } }
    val byName by lazy { declarations.groupBy { it.owner to it.symbol.name } }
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
    ): ScriptFile? {
        if (System.getProperty("jetaprog.index.treeSitter") == "false") return null
        return try {
            val extension = path.substringAfterLast('.').lowercase()
            val language: TSLanguage =
                when {
                    python -> TreeSitterPython()
                    extension == "tsx" -> TreeSitterTsx()
                    extension in setOf("ts", "mts", "cts") -> TreeSitterTypescript()
                    else -> TreeSitterJavascript()
                }
            language.use { grammar ->
                TSParser().use { parser ->
                    if (!parser.setLanguage(grammar)) return null
                    // Explicit bytes avoid JNI modified UTF-8. Kotlin offsets and LSP columns use UTF-16 units.
                    val bytes = text.toByteArray(Charsets.UTF_16LE)
                    val tree =
                        parser.parse(ByteArray(8192), null, { buffer, offset, _ ->
                            val size = minOf(buffer.size, bytes.size - offset)
                            bytes.copyInto(buffer, 0, offset, offset + size)
                            size
                        }, TSInputEncoding.TSInputEncodingUTF16LE) ?: return null
                    tree.use { SyntaxVisitor(path, text, python).collect(it.rootNode) }
                }
            }
        } catch (_: LinkageError) {
            null
        } catch (_: org.treesitter.TSException) {
            null
        }
    }
}

private fun TSNode.field(name: String): TSNode? = getChildByFieldName(name)?.takeUnless { it.isNull }

private fun TSNode.children(): List<TSNode> = List(namedChildCount) { getNamedChild(it) }

private fun TSNode.position() = startPoint.let { TextPosition(it.row, it.column / 2) }

/** Owners are declaration offsets within this revision. Native nodes never leave the parser's lifetime. */
private class SyntaxVisitor(
    private val path: String,
    private val text: String,
    private val python: Boolean,
) {
    private val declarations = mutableListOf<ScriptDeclaration>()
    private val imports = mutableListOf<ScriptImport>()
    private val uses = mutableListOf<ScriptUse>()
    private val language =
        when {
            python -> "python"
            path.substringAfterLast('.').lowercase() in setOf("js", "mjs", "cjs", "jsx") -> "javascript"
            else -> "typescript"
        }

    private fun TSNode.value() = text.substring(startByte / 2, endByte / 2)

    fun collect(root: TSNode): ScriptFile {
        visit(root, null, 0)
        return ScriptFile(declarations, imports, uses)
    }

    private fun visit(
        node: TSNode,
        owner: IndexedSymbol?,
        depth: Int,
        role: UsageKind = UsageKind.READ,
    ) {
        if (depth > 128 || node.isMissing || node.isError) return
        val type = node.type
        when (type) {
            "comment", "string_fragment", "string_content", "regex", "jsx_text" -> {
                return
            }

            "import_statement", "import_from_statement" -> {
                if (owner == null) readImports(node)
                return
            }

            "identifier", "type_identifier", "shorthand_property_identifier" -> {
                uses.add(ScriptUse(node.value(), node.position(), owner?.offset ?: -1, role))
                return
            }

            "member_expression", "attribute" -> {
                val receiver = node.field("object") ?: return
                val name = node.field(if (python) "attribute" else "property") ?: return
                val base =
                    when {
                        python && receiver.type == "call" && receiver.value() == "super()" -> "super"
                        receiver.type in setOf("this", "identifier", "super") -> receiver.value()
                        else -> null
                    }
                if (base != null) uses.add(ScriptUse(name.value(), name.position(), owner?.offset ?: -1, role, base))
                visit(receiver, owner, depth + 1)
                return
            }

            "call", "call_expression", "new_expression" -> {
                val target = node.field("function") ?: node.field("constructor")
                for (child in node.children()) {
                    visit(child, owner, depth + 1, if (child == target) UsageKind.CALL else UsageKind.READ)
                }
                return
            }

            "lambda", "function_expression", "arrow_function" -> {
                return
            }
        }
        val kind = kind(node, type, owner)
        val name = if (kind == null) null else node.field("name") ?: node.field("left")
        if (kind != null && name != null && name.type in names && !name.isMissing) {
            val value =
                when (type) {
                    "assignment" -> node.field("right")
                    "variable_declarator", "public_field_definition", "field_definition" -> node.field("value")
                    else -> null
                }
            val declaration = declare(node, name, kind, owner, value)
            val body = if (value == null) node.field("body") else value.field("body")
            if (body != null) {
                visit(body, declaration, depth + 1)
            } else if (value != null) {
                visit(value, owner, depth + 1)
            }
            return
        }
        for (i in 0 until node.namedChildCount) visit(node.getNamedChild(i), owner, depth + 1)
    }

    private fun kind(
        node: TSNode,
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

            "method_definition", "method_signature" -> {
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
                    node.field("value")?.type in functions -> NavigationSymbolKind.FUNCTION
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
        val parent = node.parent
        val export = if (parent.type in setOf("lexical_declaration", "variable_declaration")) parent.parent else parent
        val exported = export.type == "export_statement"
        val params = (value ?: node).field("parameters")
        val parameters =
            params?.children()?.mapNotNull { param ->
                (param.field("pattern") ?: param.field("name") ?: param).takeIf { it.type == "identifier" }?.value()
            } ?: listOfNotNull(value?.field("parameter")?.value())
        val bases =
            if (kind == NavigationSymbolKind.CLASS ||
                kind == NavigationSymbolKind.INTERFACE
            ) {
                bases(node, owner?.offset ?: -1)
            } else {
                emptyList()
            }
        declarations.add(
            ScriptDeclaration(
                symbol,
                owner?.offset ?: -1,
                bases,
                parameters,
                python || exported,
                exported && export.childCount > 1 && export.getChild(1).type == "default",
                kind == NavigationSymbolKind.METHOD && node.childrenBefore(name).contains("static"),
            ),
        )
        return symbol
    }

    private fun TSNode.childrenBefore(name: TSNode): List<String> =
        (0 until childCount).map { getChild(it) }.takeWhile { it.startByte < name.startByte }.map { it.type }

    private fun bases(
        node: TSNode,
        owner: Int,
    ): List<String> {
        val heritage =
            node.field("superclasses") ?: node.children().firstOrNull {
                it.type == "class_heritage" || it.type == "extends_type_clause"
            } ?: return emptyList()
        val bases = mutableListOf<String>()
        for (clause in heritage.children()) {
            val implements = clause.type == "implements_clause"
            val kind = if (implements) UsageKind.IMPLEMENTATION else UsageKind.INHERITANCE
            val targets = if (implements || clause.type == "extends_clause") clause.children() else listOf(clause)
            for (target in targets) {
                if (target.type !in names) continue
                val name = target.value()
                uses.add(ScriptUse(name, target.position(), owner, kind))
                bases.add(name)
            }
        }
        return bases
    }

    private fun readImports(node: TSNode) {
        if (python && node.type == "import_statement") {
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
                when (part.type) {
                    "aliased_import" -> part.field("name")?.let { record(it, part.field("alias")) }
                    "dotted_name" -> record(part, null)
                }
            }
        } else {
            val clause = node.children().firstOrNull { it.type == "import_clause" } ?: return
            for (part in clause.children()) {
                if (part.type == "identifier") record(part, null, "default")
                if (part.type == "namespace_import") {
                    part.children().singleOrNull()?.let { imports.add(ScriptImport(module, "*", it.value())) }
                }
                if (part.type == "named_imports") {
                    for (spec in part.children()) spec.field("name")?.let { record(it, spec.field("alias")) }
                }
            }
        }
    }

    private companion object {
        val functions = setOf("arrow_function", "function_expression")
        val names = setOf("identifier", "type_identifier", "property_identifier", "private_property_identifier")
    }
}
