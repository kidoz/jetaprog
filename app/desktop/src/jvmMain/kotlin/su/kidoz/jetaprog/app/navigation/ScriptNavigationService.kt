package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.navigation.index.FileContentProvider
import su.kidoz.jetaprog.editor.navigation.index.toNavigationTarget

internal interface ModuleNavigation {
    suspend fun modules(
        path: String,
        reverse: Boolean,
    ): HierarchyNode?
}

/** Semantic providers have priority. Never substitute a same-spelled declaration from another module. */
internal class ScriptNavigationService(
    private val indexed: NavigationService,
    private val providers: NavigationService,
    private val graph: suspend (String?) -> ScriptGraph,
    private val eligible: suspend (String) -> Boolean,
    private val openPaths: () -> List<String>,
    private val content: FileContentProvider,
) : NavigationService by indexed,
    ModuleNavigation {
    override suspend fun modules(
        path: String,
        reverse: Boolean,
    ): HierarchyNode? = withContext(Dispatchers.Default) { graph(null).modules(path, reverse) }

    private fun supports(path: String): Boolean {
        val ext = path.substringAfterLast('.').lowercase()
        return ext in pythonSyntax.extensions || ext in webSyntax.extensions
    }

    private suspend fun localGraph(
        path: String,
        position: TextPosition,
    ): ScriptGraph =
        withContext(Dispatchers.IO) {
            var snapshot = graph(path)
            val checked = mutableSetOf<String>()
            repeat(32) {
                var loaded = false
                for (dependency in snapshot.dependencies(path, position)) {
                    if (checked.add(dependency) && eligible(dependency)) {
                        snapshot = graph(dependency)
                        loaded = true
                    }
                }
                if (!loaded) return@withContext snapshot
            }
            snapshot
        }

    override suspend fun getDefinition(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? =
        if (supports(filePath)) {
            getDefinitions(filePath, position).firstOrNull()
        } else {
            indexed
                .getDefinition(filePath, position)
        }

    override suspend fun getDefinitions(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> {
        if (!supports(filePath)) return indexed.getDefinitions(filePath, position)
        val answers = providers.getDefinitions(filePath, position)
        if (answers.isNotEmpty()) return answers
        val local = localGraph(filePath, position)
        if (!local.contains(filePath)) return indexed.getDefinitions(filePath, position)
        return withContext(Dispatchers.Default) {
            listOfNotNull(local.definition(filePath, position)?.toNavigationTarget()?.copy(approximate = true))
        }
    }

    override suspend fun findUsages(
        filePath: String,
        position: TextPosition,
        scope: SearchScope,
    ): FindUsagesResult? {
        if (!supports(filePath)) return indexed.findUsages(filePath, position, scope)
        val paths =
            when (scope) {
                SearchScope.FILE -> setOf(filePath)
                SearchScope.OPEN_FILES -> openPaths().toSet() + filePath
                else -> null
            }
        providers.findUsages(filePath, position, scope)?.let { result ->
            val groups = result.groups.filter { paths == null || it.filePath in paths }
            return result.copy(groups = groups, totalCount = groups.sumOf { it.usages.size })
        }
        if (scope == SearchScope.OPEN_FILES) {
            for (path in paths.orEmpty().filter(::supports)) {
                val _ = graph(path)
            }
        }
        val snapshot =
            if (scope == SearchScope.FILE || scope == SearchScope.OPEN_FILES) {
                localGraph(filePath, position)
            } else {
                graph(null)
            }
        if (!snapshot.contains(filePath)) return indexed.findUsages(filePath, position, scope)?.copy(approximate = true)
        val symbol = snapshot.definition(filePath, position) ?: return null
        return withContext(Dispatchers.IO) { snapshot.usages(symbol, content, paths) }
    }

    override suspend fun getCallHierarchy(
        filePath: String,
        position: TextPosition,
        incoming: Boolean,
    ): HierarchyNode? {
        indexed.getCallHierarchy(filePath, position, incoming)?.let { return it }
        if (!supports(filePath)) return null
        val snapshot = graph(null)
        return withContext(Dispatchers.Default) {
            snapshot.calls(filePath, position, incoming)
        }
    }

    override suspend fun getTypeHierarchy(
        filePath: String,
        position: TextPosition,
    ): HierarchyNode? {
        indexed.getTypeHierarchy(filePath, position)?.let { return it }
        if (!supports(filePath)) return null
        val snapshot = graph(null)
        return withContext(Dispatchers.Default) {
            snapshot.definition(filePath, position)?.let(snapshot::hierarchy)
        }
    }

    override suspend fun getSuperSymbol(
        filePath: String,
        position: TextPosition,
    ): NavigationTarget? = getSuperSymbols(filePath, position).singleOrNull()

    override suspend fun getSuperSymbols(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> {
        val answers = indexed.getSuperSymbols(filePath, position)
        if (answers.isNotEmpty() || !supports(filePath)) return answers
        return withContext(Dispatchers.Default) {
            val snapshot = graph(null)
            val symbol = snapshot.definition(filePath, position) ?: return@withContext emptyList()
            snapshot.supers(symbol).map { it.toNavigationTarget().copy(approximate = true) }
        }
    }

    override suspend fun getImplementations(
        filePath: String,
        position: TextPosition,
    ): List<NavigationTarget> {
        val answers = indexed.getImplementations(filePath, position)
        if (answers.isNotEmpty() || !supports(filePath)) return answers
        return withContext(Dispatchers.Default) {
            val snapshot = graph(null)
            val symbol = snapshot.definition(filePath, position) ?: return@withContext emptyList()
            snapshot.implementations(symbol).map { it.toNavigationTarget().copy(approximate = true) }
        }
    }
}
