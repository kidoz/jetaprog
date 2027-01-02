package su.kidoz.jetaprog.app.navigation

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol
import java.io.File

/** A query records every file consulted, including missing and ambiguous module candidates. */
internal class ScriptResolver(
    private val root: String,
    private val files: Map<String, ScriptFile>,
    private val scriptPaths: ScriptPaths,
    private val reads: MutableSet<String>? = null,
) {
    private val types = setOf(NavigationSymbolKind.CLASS, NavigationSymbolKind.INTERFACE)

    private fun access(path: String?): ScriptFile? {
        if (path == null) return null
        reads?.add(path)
        return files[path]
    }

    private fun parents(symbol: IndexedSymbol): List<IndexedSymbol> {
        val entry = access(symbol.filePath)?.byOffset?.get(symbol.offset) ?: return emptyList()
        return entry.bases
            .mapNotNull { name ->
                val target =
                    if ('.' in name) {
                        val receiver = name.substringBefore('.')
                        namespaceMember(symbol.filePath, entry.owner, receiver, name.substringAfter('.'))
                    } else {
                        resolve(symbol.filePath, entry.owner, name)
                    }
                unalias(target)?.takeIf { it.kind in types && it != symbol }
            }.distinct()
    }

    fun supers(symbol: IndexedSymbol): List<IndexedSymbol> {
        if (symbol.kind in types) return parents(symbol)
        val file = access(symbol.filePath) ?: return emptyList()
        val method = file.byOffset[symbol.offset]?.takeUnless { it.static } ?: return emptyList()
        val owner = file.byOffset[method.owner]?.symbol ?: return emptyList()
        return parents(owner)
            .mapNotNull { base ->
                lookup(base, symbol.name)?.takeIf {
                    it.kind == NavigationSymbolKind.METHOD &&
                        access(it.filePath)?.byOffset?.get(it.offset)?.static == false
                }
            }.distinct()
    }

    private fun member(
        type: IndexedSymbol,
        name: String,
    ): IndexedSymbol? =
        access(type.filePath)
            ?.byName
            ?.get(type.offset to name)
            ?.singleOrNull {
                if (type.kind == NavigationSymbolKind.FUNCTION) {
                    it.symbol.kind == NavigationSymbolKind.METHOD
                } else {
                    !it.static || type.languageId == "python"
                }
            }?.symbol

    private fun lookup(
        type: IndexedSymbol,
        name: String,
        skipSelf: Boolean = false,
    ): IndexedSymbol? {
        if (!skipSelf) member(type, name)?.let { return it }
        if (type.languageId != "python") return inherited(parents(type), name)
        val order = pythonOrder(type) ?: return null
        return order.drop(1).firstNotNullOfOrNull { member(it, name) }
    }

    /** C3 merge. Refuse incomplete, cyclic or inconsistent multiple inheritance. */
    private fun pythonOrder(type: IndexedSymbol): List<IndexedSymbol>? {
        val orders = mutableMapOf<IndexedSymbol, List<IndexedSymbol>?>()

        fun order(current: IndexedSymbol): List<IndexedSymbol>? {
            if (current in orders) return orders[current]
            if (orders.size >= 64) return null
            orders[current] = null
            val bases = parents(current)
            val declaration = access(current.filePath)?.byOffset?.get(current.offset) ?: return null
            if (declaration.incompleteBases) return null
            val implicitObject = declaration.bases.lastOrNull() == "object" && bases.none { it.name == "object" }
            val expected = declaration.bases.size - if (implicitObject) 1 else 0
            if (bases.size != expected) return null
            val sequences = bases.map { ArrayDeque(order(it) ?: return null) } + listOf(ArrayDeque(bases))
            val result = mutableListOf(current)
            while (sequences.any { it.isNotEmpty() }) {
                val next =
                    sequences.firstNotNullOfOrNull { sequence ->
                        sequence.firstOrNull()?.takeIf { candidate ->
                            sequences.none { it.indexOf(candidate) > 0 }
                        }
                    } ?: return null
                for (sequence in sequences) if (sequence.firstOrNull() == next) sequence.removeFirst()
                result.add(next)
            }
            orders[current] = result
            return result
        }
        return order(type)
    }

    private fun inherited(
        bases: List<IndexedSymbol>,
        name: String,
    ): IndexedSymbol? {
        val pending = ArrayDeque(bases)
        val seen = mutableSetOf<IndexedSymbol>()
        val matches = mutableSetOf<IndexedSymbol>()
        while (pending.isNotEmpty()) {
            val type = pending.removeFirst()
            if (!seen.add(type)) continue
            val member = member(type, name)
            if (member == null) pending.addAll(parents(type)) else matches.add(member)
        }
        return matches.singleOrNull()
    }

    /** Resolve an initializer in its declaration scope, even when the caller shadows the constructor. */
    private fun receiverDeclaration(
        file: ScriptFile,
        scope: Int,
        name: String,
    ): ScriptDeclaration? {
        var owner = scope
        while (true) {
            val locals = file.byName[owner to name].orEmpty()
            if (locals.isNotEmpty()) return locals.singleOrNull()
            val enclosing = file.byOffset[owner] ?: return null
            if (name in enclosing.parameters) return enclosing
            owner = enclosing.owner
        }
    }

    private fun alias(symbol: IndexedSymbol): ScriptUse? {
        val file = access(symbol.filePath) ?: return null
        return file.uses[file.aliases[symbol.offset] ?: return null]
    }

    private fun unalias(
        target: IndexedSymbol?,
        members: Boolean = false,
    ): IndexedSymbol? {
        var current = target ?: return null
        repeat(32) {
            if (current.kind != NavigationSymbolKind.VARIABLE) return current
            val source = alias(current) ?: return current
            if (source.receiver != null && !members) return null
            current = bind(current.filePath, source) ?: return null
        }
        return null
    }

    fun callTarget(
        path: String,
        use: ScriptUse,
    ): IndexedSymbol? = unalias(bind(path, use), members = true)

    private fun instance(
        path: String,
        scope: Int,
        expression: String,
        constructor: Boolean,
    ): IndexedSymbol? {
        val type = unalias(resolve(path, scope, expression.substringBefore('.'))) ?: return null
        if ('.' !in expression) return resultOfCall(type, constructor)
        if (expression.substringAfter('.').startsWith("objects.")) {
            val file = access(type.filePath) ?: return null
            return type.takeIf { djangoModel(it) && (it.offset to "objects") !in file.byName }
        }
        val factory = classFactory(type, expression.substringAfter('.')) ?: return null
        val file = access(factory.filePath) ?: return null
        if (file.constructedResults[factory.offset] == "cls") return type
        return resultOfCall(factory, false)
    }

    private fun djangoModel(type: IndexedSymbol): Boolean {
        if (type.languageId != "python" || type.kind != NavigationSymbolKind.CLASS) return false
        val file = access(type.filePath) ?: return false
        val declaration = file.byOffset[type.offset] ?: return false
        if (declaration.incompleteBases || declaration.owner != -1) return false
        val base = declaration.bases.singleOrNull() ?: return false
        return base.substringAfterLast('.') == "Model" && file.imports.djangoName(base) &&
            (-1 to base.substringBefore('.')) !in file.byName
    }

    private fun relationType(field: IndexedSymbol): IndexedSymbol? {
        if (field.kind != NavigationSymbolKind.PROPERTY) return null
        val file = access(field.filePath) ?: return null
        val declaration = file.byOffset[field.offset] ?: return null
        val name = declaration.receiverTypes[field.name] ?: return null
        val model = file.byOffset[declaration.owner]?.symbol ?: return null
        if (!djangoModel(model)) return null
        if (name == "self") return model
        return resolve(field.filePath, -1, name)?.takeIf(::djangoModel)
    }

    private fun classFactory(
        type: IndexedSymbol,
        name: String,
    ): IndexedSymbol? {
        if (type.languageId != "python" || type.kind != NavigationSymbolKind.CLASS) return null
        val order = pythonOrder(type) ?: return null
        for (base in order) {
            val file = access(base.filePath) ?: return null
            val candidates = file.byName[base.offset to name] ?: continue
            val factory = candidates.singleOrNull()?.symbol ?: return null
            val result = file.constructedResults[factory.offset] ?: return null
            val decorator = if (result == "cls") "classmethod" else "staticmethod"
            if (file.imports.any { it.local == decorator } ||
                file.declarations.any { it.symbol.name == decorator }
            ) {
                return null
            }
            return factory
        }
        return null
    }

    private fun prototypeOwner(type: IndexedSymbol): Boolean =
        type.languageId == "javascript" && type.kind == NavigationSymbolKind.FUNCTION &&
            access(type.filePath)?.byOwner?.get(type.offset)?.any {
                it.symbol.kind == NavigationSymbolKind.METHOD
            } == true

    private fun resultOfCall(
        callee: IndexedSymbol,
        constructor: Boolean,
    ): IndexedSymbol? {
        if (callee.kind == NavigationSymbolKind.CLASS) {
            return callee.takeIf { constructor || it.languageId == "python" }
        }
        if (constructor) return callee.takeIf(::prototypeOwner)
        val name = access(callee.filePath)?.constructedResults?.get(callee.offset) ?: return null
        return unalias(resolve(callee.filePath, callee.offset, name))?.takeIf { it.kind == NavigationSymbolKind.CLASS }
    }

    private fun builtinGetattr(
        file: ScriptFile,
        scope: Int,
    ): Boolean {
        if (file.imports.any { it.local == "getattr" }) return false
        var owner = scope
        while (true) {
            if (file.byName.containsKey(owner to "getattr")) return false
            val enclosing = file.byOffset[owner] ?: return true
            if ("getattr" in enclosing.parameters) return false
            owner = enclosing.owner
        }
    }

    private fun resolve(
        path: String,
        scope: Int,
        name: String,
    ): IndexedSymbol? {
        val file = access(path) ?: return null
        return file.lexical(scope, name) {
            file.imports.singleOrNull { !it.reexport && it.local == name }?.let { imported(path, it) }
        }
    }

    /** Load explicit dependencies for a local query without walking unrelated directories. */
    fun dependencies(
        path: String,
        position: TextPosition,
    ): List<String> {
        val file = access(path) ?: return emptyList()
        val use = file.useAt(position) ?: return emptyList()
        // Replay the binding walk so local queries follow the same re-exports, factories and
        // inherited members as project queries. The caller loads missing candidates in rounds.
        val consulted = mutableSetOf<String>()
        ScriptResolver(root, files, scriptPaths, consulted).bind(path, use)
        return consulted.filterNot { it in files }
    }

    fun candidates(
        path: String,
        binding: ScriptImport,
    ): List<String> {
        if (binding.module.isEmpty()) return listOf(path)
        val directory = File(path).parentFile ?: return emptyList()
        if (path.substringAfterLast('.').lowercase() in pythonSyntax.extensions) {
            val dots = binding.module.takeWhile { it == '.' }.length
            var base = if (dots == 0) File(root) else directory
            repeat((dots - 1).coerceAtLeast(0)) { base = base.parentFile ?: return emptyList() }
            val stem = base.resolve(binding.module.drop(dots).replace('.', '/')).normalize()
            return listOf(
                "${stem.path}.pyi",
                "${stem.path}.py",
                stem.resolve("__init__.pyi").path,
                stem.resolve("__init__.py").path,
            )
        }
        val stem =
            if (binding.module.startsWith("./") || binding.module.startsWith("../")) {
                directory.resolve(binding.module).normalize()
            } else {
                scriptPaths.resolve(binding.module) ?: return emptyList()
            }
        if (stem.extension in webSyntax.extensions) return listOf(stem.path)
        return webSyntax.extensions.flatMap { listOf("${stem.path}.$it", stem.resolve("index.$it").path) }
    }

    private fun imported(
        path: String,
        binding: ScriptImport,
    ): IndexedSymbol? {
        val python = path.substringAfterLast('.').lowercase() in pythonSyntax.extensions
        var source = path
        var edge = binding
        repeat(32) {
            val candidates = candidates(source, edge)
            val target =
                if (python) {
                    candidates.firstOrNull {
                        access(it) != null
                    }
                } else {
                    candidates.singleOrNull { access(it) != null }
                }
            val file = access(target) ?: return null
            val declaration =
                file.byOwner[-1]?.singleOrNull {
                    when {
                        edge.module.isEmpty() -> it.symbol.name == edge.original
                        edge.original == "default" -> it.defaultExport
                        else -> it.exported && !it.defaultExport && it.symbol.name == edge.original
                    }
                }
            if (declaration != null) return declaration.symbol
            val explicit =
                file.imports.filter {
                    (python || it.reexport == edge.module.isNotEmpty()) && it.local == edge.original
                }
            val forward =
                if (explicit.isEmpty() && !python && edge.module.isNotEmpty() &&
                    edge.original != "default" && edge.original != "*"
                ) {
                    file.imports.singleOrNull { it.reexport && it.local == "*" }?.copy(original = edge.original)
                } else {
                    explicit.singleOrNull()
                } ?: return null
            source = target ?: return null
            edge = forward
        }
        return null
    }

    private fun namespaceMember(
        path: String,
        scope: Int,
        receiver: String,
        name: String,
    ): IndexedSymbol? {
        val file = access(path) ?: return null
        val module = file.imports.singleOrNull { it.local == receiver }?.takeIf { it.original == "*" } ?: return null
        var owner = scope
        while (true) {
            val locals = file.byName[owner to receiver]
            if (locals != null && (
                    module.namespaceOffset == null ||
                        locals.singleOrNull()?.symbol?.offset != module.namespaceOffset
                )
            ) {
                return null
            }
            val enclosing = file.byOffset[owner] ?: break
            if (receiver in enclosing.parameters) return null
            owner = enclosing.owner
        }
        return imported(path, module.copy(original = name))
    }

    fun bind(
        path: String,
        use: ScriptUse,
    ): IndexedSymbol? {
        if (use.localTarget >= 0) {
            return access(path)
                ?.byOffset
                ?.get(use.localTarget)
                ?.symbol
                ?.takeIf { it.name == use.name }
        }
        if (use.kind == UsageKind.IMPORT) {
            val binding =
                access(path)?.imports?.singleOrNull { it.local == use.name || it.original == use.name } ?: return null
            return imported(path, binding)
        }
        val receiver = use.receiver ?: return resolve(path, use.owner, use.name)
        val file = access(path) ?: return null
        if (use.kind == UsageKind.INHERITANCE || use.kind == UsageKind.IMPLEMENTATION) {
            return namespaceMember(path, use.owner, receiver, use.name)
        }
        if (use.form == ReceiverForm.FIELD) {
            val member =
                use.copy(
                    name = receiver.substringAfter('.'),
                    receiver = receiver.substringBefore('.'),
                    form = ReceiverForm.VALUE,
                    kind = UsageKind.READ,
                )
            val field = bind(path, member) ?: return null
            return lookup(relationType(field) ?: return null, use.name)
        }
        if (use.form == ReceiverForm.GETATTR && !builtinGetattr(file, use.owner)) return null
        if (use.form == ReceiverForm.NEW || use.form == ReceiverForm.CALL) {
            val instance = instance(path, use.owner, receiver, use.form == ReceiverForm.NEW) ?: return null
            return lookup(instance, use.name)
        }
        if (receiver !in setOf("self", "cls", "this", "super")) {
            var scope = use.owner
            var variable = receiver
            for (step in 0 until 32) {
                val declaration = receiverDeclaration(file, scope, variable) ?: break
                val inferred = declaration.receiverTypes[variable]
                if (inferred != null) {
                    val type =
                        if (declaration.fromCall) {
                            instance(path, declaration.owner, inferred, false)
                        } else {
                            unalias(resolve(path, declaration.owner, inferred))?.takeIf {
                                it.kind in types || prototypeOwner(it)
                            }
                        }
                    return lookup(type ?: return null, use.name)
                }
                val source = alias(declaration.symbol) ?: break
                if (source.receiver != null) return null
                variable = source.name
                scope = source.owner
            }
            if (path.substringAfterLast('.') in pythonSyntax.extensions) {
                val type = resolve(path, scope, variable)
                if (type?.kind == NavigationSymbolKind.CLASS) return classFactory(type, use.name)
            }
            return namespaceMember(path, use.owner, receiver, use.name)
        }
        var method = file.byOffset[use.owner] ?: return null
        if (receiver == "self" || receiver == "cls") {
            // A nested Python function can capture its enclosing method's receiver.
            while (method.symbol.languageId == "python" && method.symbol.kind == NavigationSymbolKind.FUNCTION) {
                if (receiver in method.parameters || (method.symbol.offset to receiver) in file.byName) return null
                method = file.byOffset[method.owner] ?: return null
            }
        }
        val type = file.byOffset[method.owner]?.symbol ?: return null
        if (method.static || (type.kind !in types && !prototypeOwner(type))) return null
        if (type.languageId == "python" && receiver != "super") {
            if (method.parameters.keys.firstOrNull() != receiver || (method.symbol.offset to receiver) in file.byName) {
                return null
            }
        }
        return lookup(type, use.name, skipSelf = receiver == "super")
    }
}

internal fun ScriptFile.useAt(position: TextPosition): ScriptUse? =
    uses.firstOrNull {
        it.position.line == position.line &&
            position.column in it.position.column..(it.position.column + it.name.length)
    }
