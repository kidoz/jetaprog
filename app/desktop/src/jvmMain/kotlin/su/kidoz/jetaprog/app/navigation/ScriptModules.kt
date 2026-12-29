package su.kidoz.jetaprog.app.navigation

/** Track candidate stems as well as resolved paths. New siblings can make an import ambiguous. */
internal class ScriptModules {
    private val forward = mutableMapOf<String, Set<String>>()
    private val reverse = mutableMapOf<String, MutableSet<String>>()
    private val watched = mutableMapOf<String, Set<String>>()
    private val importers = mutableMapOf<String, MutableSet<String>>()
    private val changed = mutableSetOf<String>()
    private var initialized = false

    fun changed(
        path: String,
        membership: Boolean,
    ) {
        changed.add(path)
        if (membership) changed.addAll(importers[stem(path)].orEmpty())
    }

    private fun stem(path: String) = path.substringBeforeLast('.')

    fun neighbors(
        files: Map<String, ScriptFile>,
        resolver: ScriptResolver,
        path: String,
        dependents: Boolean,
    ): List<String> {
        if (!initialized) {
            for ((file, syntax) in files) {
                if (syntax.imports.isNotEmpty()) changed.add(file)
            }
            initialized = true
        }
        for (file in changed) {
            replace(file, files, resolver)
        }
        changed.clear()
        return (if (dependents) reverse[path] else forward[path]).orEmpty().toList()
    }

    private fun replace(
        path: String,
        files: Map<String, ScriptFile>,
        resolver: ScriptResolver,
    ) {
        fun unlink(
            table: MutableMap<String, MutableSet<String>>,
            previous: Set<String>?,
        ) {
            for (key in previous.orEmpty()) {
                val bucket = table[key] ?: continue
                bucket.remove(path)
                if (bucket.isEmpty()) table.remove(key)
            }
        }
        unlink(reverse, forward.remove(path))
        unlink(importers, watched.remove(path))
        val imports = files[path]?.imports?.takeIf { it.isNotEmpty() } ?: return
        val python = path.substringAfterLast('.').lowercase() in pythonSyntax.extensions
        val stems = mutableSetOf<String>()
        val matches = mutableSetOf<String>()
        for (binding in imports.distinctBy { it.module }) {
            if (binding.module.isEmpty()) continue
            val candidates = resolver.candidates(path, binding)
            candidates.mapTo(stems, ::stem)
            val match = if (python) candidates.firstOrNull { it in files } else candidates.singleOrNull { it in files }
            if (match != null) matches.add(match)
        }
        watched[path] = stems
        forward[path] = matches
        for (target in matches) reverse.getOrPut(target) { mutableSetOf() }.add(path)
        for (candidate in stems) importers.getOrPut(candidate) { mutableSetOf() }.add(path)
    }
}
