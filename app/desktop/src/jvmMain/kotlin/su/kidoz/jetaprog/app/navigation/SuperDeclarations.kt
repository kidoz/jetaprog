package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.StructureItem

private val typeKinds =
    setOf(
        NavigationSymbolKind.CLASS,
        NavigationSymbolKind.INTERFACE,
        NavigationSymbolKind.TRAIT,
        NavigationSymbolKind.STRUCT,
        NavigationSymbolKind.OBJECT,
        NavigationSymbolKind.ENUM,
    )

private val memberKinds =
    setOf(NavigationSymbolKind.FUNCTION, NavigationSymbolKind.METHOD, NavigationSymbolKind.PROPERTY)

/** Shared edge labels for the hierarchy popup and structured navigation queries. */
internal val HierarchyNode.typeRelation: String
    get() =
        when {
            isImplementation -> if (isSupertype) "interface" else "implementation"
            target.kind in memberKinds -> if (isSupertype) "super" else "override"
            isSupertype -> "supertype"
            else -> "subtype"
        }

/** Resolve a method through its declaring type. Never substitute an unrelated member in the same file. */
internal suspend fun NavigationService.directSuperDeclarations(
    path: String,
    caret: TextPosition,
    directParents: suspend (TextPosition) -> List<NavigationTarget>,
): List<NavigationTarget> {
    val structure = getFileStructure(path)
    val owner = structure.descendants().firstOrNull { it.target.kind in typeKinds && it.memberAt(caret) != null }
    val member = owner?.memberAt(caret)
    val parents = directParents(owner?.target?.position ?: caret)
    if (member == null) return parents.distinctBy { it.filePath to it.position }

    val matches = mutableListOf<NavigationTarget>()
    for ((file, types) in parents.groupBy { it.filePath }) {
        val outline = if (file == path) structure else getFileStructure(file)
        for (type in types) {
            val parent = outline.descendants().firstOrNull { it.target.position == type.position } ?: continue
            val candidates =
                parent.children.map { it.target }.filter {
                    it.kind in memberKinds && it.name.substringBefore('(') == member.name.substringBefore('(') &&
                        (it.kind == NavigationSymbolKind.PROPERTY) == (member.kind == NavigationSymbolKind.PROPERTY)
                }
            // Some servers put the signature in the symbol name. Keep overloads for the chooser
            // when the server only supplied simple names.
            val confirmed =
                if (path.endsWith(".cs", ignoreCase = true) && candidates.size in 2..6) {
                    withTimeoutOrNull(500) {
                        candidates.filter { candidate ->
                            getImplementations(candidate.filePath, candidate.position).any {
                                it.filePath == member.filePath && it.position == member.position
                            }
                        }
                    }.orEmpty()
                } else {
                    emptyList()
                }
            matches +=
                confirmed.ifEmpty {
                    candidates.filter { it.name == member.name }.ifEmpty {
                        candidates.filter { '(' !in it.name || '(' !in member.name }
                    }
                }
        }
    }
    return matches.distinctBy { it.filePath to it.position }
}

private fun List<StructureItem>.descendants(): Sequence<StructureItem> =
    sequence {
        for (item in this@descendants) {
            yield(item)
            yieldAll(item.children.descendants())
        }
    }

private fun StructureItem.memberAt(caret: TextPosition): NavigationTarget? =
    children
        .firstOrNull {
            val target = it.target
            target.kind in memberKinds && caret >= target.position &&
                caret <= (target.endPosition ?: target.position.offset(columnDelta = target.name.length))
        }?.target
