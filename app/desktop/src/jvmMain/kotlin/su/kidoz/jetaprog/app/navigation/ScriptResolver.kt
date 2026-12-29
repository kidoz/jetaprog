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
                resolve(symbol.filePath, entry.owner, name)?.takeIf { it.kind in types && it != symbol }
            }.distinct()
    }

    fun supers(symbol: IndexedSymbol): List<IndexedSymbol> {
        if (symbol.kind in types) return parents(symbol)
        val file = access(symbol.filePath) ?: return emptyList()
        val method = file.byOffset[symbol.offset]?.takeUnless { it.static } ?: return emptyList()
        val owner = file.byOffset[method.owner]?.symbol ?: return emptyList()
        return parents(owner).mapNotNull { base ->
            inherited(listOf(base), symbol.name)?.takeIf { it.kind == NavigationSymbolKind.METHOD }
        }
    }

    private fun member(
        type: IndexedSymbol,
        name: String,
    ): IndexedSymbol? =
        access(type.filePath)
            ?.byName
            ?.get(type.offset to name)
            ?.singleOrNull { !it.static }
            ?.symbol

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

    private fun receiverType(
        file: ScriptFile,
        scope: Int,
        name: String,
    ): String? {
        var owner = scope
        while (true) {
            val locals = file.byName[owner to name].orEmpty()
            if (locals.isNotEmpty()) return locals.singleOrNull()?.receiverTypes?.get(name)
            val enclosing = file.byOffset[owner] ?: return null
            if (name in enclosing.parameters) return enclosing.receiverTypes[name]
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
        val names = mutableSetOf(use.receiver ?: use.name)
        if (use.receiver in setOf("super", "this", "self", "cls")) {
            val method = file.byOffset[use.owner]
            file.byOffset[method?.owner]?.bases?.let { names.addAll(it) }
        }
        use.receiver?.let { receiverType(file, use.owner, it) }?.let { names.add(it) }
        if (use.calledReceiver && use.receiver != null) {
            val factory = resolve(path, use.owner, use.receiver)
            if (factory?.filePath == path) file.constructedResults[factory.offset]?.let { names.add(it) }
        }
        val missing = mutableSetOf<String>()
        val seen = mutableSetOf<Pair<String, ScriptImport>>()

        fun collect(
            source: String,
            edge: ScriptImport,
        ) {
            if (seen.size >= 64 || !seen.add(source to edge)) return
            val symbol = if (edge.original == "*") use.name else edge.original
            for (candidate in candidates(source, edge)) {
                val target = access(candidate)
                if (target == null) {
                    missing.add(candidate)
                } else {
                    val python = candidate.substringAfterLast('.').lowercase() in pythonSyntax.extensions
                    for (forward in target.imports.filter { (it.reexport || python) && it.local == symbol }) {
                        collect(candidate, forward)
                    }
                }
            }
        }
        for (binding in file.imports) {
            if (binding.local in names || (use.kind == UsageKind.IMPORT && binding.original in names)) {
                collect(path, binding)
            }
        }
        return missing.toList()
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
            val forward =
                file.imports.singleOrNull {
                    (python || it.reexport == edge.module.isNotEmpty()) && it.local == edge.original
                } ?: return null
            source = target ?: return null
            edge = forward
        }
        return null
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
        if (use.calledReceiver) {
            val callee = resolve(path, use.owner, receiver) ?: return null
            val instance =
                if (callee.kind == NavigationSymbolKind.CLASS) {
                    callee
                } else {
                    val constructor = access(callee.filePath)?.constructedResults?.get(callee.offset) ?: return null
                    resolve(callee.filePath, callee.offset, constructor)?.takeIf {
                        it.kind == NavigationSymbolKind.CLASS
                    }
                        ?: return null
                }
            return inherited(listOf(instance), use.name)
        }
        if (receiver !in setOf("self", "cls", "this", "super")) {
            val file = access(path) ?: return null
            val inferred = receiverType(file, use.owner, receiver)
            if (inferred != null) {
                val type = resolve(path, use.owner, inferred)?.takeIf { it.kind in types } ?: return null
                return inherited(listOf(type), use.name)
            }
            val module = file.imports.singleOrNull { it.local == receiver && it.original == "*" } ?: return null
            var owner = use.owner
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
            return imported(path, module.copy(original = use.name))
        }
        val method = access(path)?.byOffset?.get(use.owner) ?: return null
        val type = access(path)?.byOffset?.get(method.owner)?.symbol ?: return null
        if (method.static || type.kind !in types) return null
        if (receiver != "super") member(type, use.name)?.let { return it }
        return inherited(parents(type), use.name)
    }
}

internal fun ScriptFile.useAt(position: TextPosition): ScriptUse? =
    uses.firstOrNull {
        it.position.line == position.line &&
            position.column in it.position.column..(it.position.column + it.name.length)
    }
