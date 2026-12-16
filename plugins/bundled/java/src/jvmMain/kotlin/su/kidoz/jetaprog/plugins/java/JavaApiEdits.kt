package su.kidoz.jetaprog.plugins.java

import com.sun.source.tree.LiteralTree
import com.sun.source.tree.MemberSelectTree
import com.sun.source.tree.MethodInvocationTree
import com.sun.source.tree.Tree
import com.sun.source.util.TreePath
import com.sun.source.util.Trees
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.quickfix.TextReplacement
import javax.lang.model.element.ElementKind
import javax.lang.model.element.ExecutableElement
import javax.lang.model.type.TypeKind

/** Only direct invocations of the confirmed platform method can be rewritten locally. */
internal fun javaApiEdit(
    source: String,
    path: TreePath,
    trees: Trees,
    issue: JavaApiIssue,
): QuickFix? {
    val select = path.leaf as? MemberSelectTree ?: return null
    val call = path.parentPath.leaf as? MethodInvocationTree ?: return null
    if (call.methodSelect !== select) return null
    val name = issue.range
    if (source.substring(name.startOffset, name.endOffset) != select.identifier.toString()) return null
    val unit = path.compilationUnit
    val positions = trees.sourcePositions
    val end = positions.getEndPosition(unit, call).toInt()
    if (end !in name.endOffset + 1..source.length || source[end - 1] != ')') return null
    val start = positions.getStartPosition(unit, select.expression).toInt()
    val stop = positions.getEndPosition(unit, select.expression).toInt()
    if (start < 0 || stop !in start..name.startOffset) return null

    return when (issue.symbol) {
        "java.lang.String.isBlank" -> {
            if (call.arguments.isNotEmpty() || call.typeArguments.isNotEmpty()) return null
            QuickFix(
                "Replace isBlank() with a Unicode whitespace check",
                listOf(
                    TextReplacement(name.startOffset, name.endOffset, "codePoints"),
                    TextReplacement(end, end, ".allMatch(java.lang.Character::isWhitespace)"),
                ),
            )
        }

        "java.util.stream.Stream.toList" -> {
            if (call.arguments.isNotEmpty() || call.typeArguments.isNotEmpty()) return null
            QuickFix(
                "Collect the stream into an unmodifiable list",
                listOf(
                    TextReplacement(start, start, "java.util.Collections.unmodifiableList("),
                    TextReplacement(name.startOffset, name.endOffset, "collect"),
                    TextReplacement(end - 1, end, "java.util.stream.Collectors.toList()))"),
                ),
            )
        }

        "java.lang.String.repeat" -> {
            val count = call.arguments.singleOrNull() ?: return null
            if (call.typeArguments.isNotEmpty()) return null
            // nCopies takes count first. Only move a literal or reorder independent local reads.
            val receiver = select.expression
            if (receiver !is LiteralTree && count !is LiteralTree) {
                if (!trees.safeToSkip(TreePath(path, receiver))) return null
                if (!trees.safeToSkip(TreePath(path.parentPath, count))) return null
            }
            if (source.substring(stop, name.startOffset).trim() != ".") return null
            val open = source.indexOf('(', name.endOffset)
            if (open !in name.endOffset until end || source.substring(name.endOffset, open).isNotBlank()) return null
            val argument = source.substring(open + 1, end - 1)
            val text = source.substring(start, stop)
            val value = if (receiver is LiteralTree) text else "java.util.Objects.requireNonNull($text)"
            val replacement = "java.lang.String.join(\"\", java.util.Collections.nCopies($argument, $value))"
            QuickFix("Replace repeat() with String.join and nCopies", listOf(TextReplacement(start, end, replacement)))
        }

        "java.util.List.of", "java.util.Set.of", "java.util.Map.of" -> {
            val method = trees.getElement(path) as? ExecutableElement ?: return null
            // A single reference array may be passed as the varargs array rather than as an element.
            if (method.isVarArgs && call.arguments.size == 1) return null
            val factory = issue.symbol.substringBeforeLast('.').substringAfterLast('.')
            if (source.substring(start, stop) !in listOf(factory, "java.util.$factory")) return null
            val plan = factoryReplacement(factory, call, source, start) ?: return null
            val edits =
                mutableListOf(
                    TextReplacement(start, stop, plan.owner),
                    TextReplacement(name.startOffset, name.endOffset, plan.method),
                    TextReplacement(end, end, plan.suffix),
                )
            val arguments =
                factoryArgumentEdits(path.parentPath, trees, name.endOffset, end, plan.entryPrefix) ?: return null
            QuickFix("Replace $factory.of() with an unmodifiable ${factory.lowercase()}", edits + arguments)
        }

        else -> {
            null
        }
    }
}

private fun factoryArgumentEdits(
    path: TreePath,
    trees: Trees,
    start: Int,
    end: Int,
    entryPrefix: String?,
): List<TextReplacement>? {
    val call = path.leaf as MethodInvocationTree
    val unit = path.compilationUnit
    val positions = trees.sourcePositions
    val edits = mutableListOf<TextReplacement>()
    // Factory calls evaluate every argument before checking for null. An earlier
    // requireNonNull must never skip a later side effect or exception.
    var guarded = false
    for ((index, argument) in call.arguments.withIndex()) {
        val first = positions.getStartPosition(unit, argument).toInt()
        val last = positions.getEndPosition(unit, argument).toInt()
        if (first < start || last !in first + 1 until end) return null
        if (entryPrefix != null) {
            if (index % 2 == 0) {
                edits.add(TextReplacement(first, first, entryPrefix))
            } else {
                edits.add(TextReplacement(last, last, ")"))
            }
        }
        if (argument is LiteralTree && argument.value != null) continue
        val argumentPath = TreePath(path, argument)
        if (guarded && !trees.safeToSkip(argumentPath)) return null
        val type = trees.getTypeMirror(argumentPath) ?: return null
        if (type.kind == TypeKind.ERROR) return null
        if (type.kind.isPrimitive || argument.kind == Tree.Kind.NEW_CLASS) continue
        guarded = true
        edits.add(TextReplacement(first, first, "java.util.Objects.requireNonNull("))
        edits.add(TextReplacement(last, last, ")"))
    }
    return edits
}

private data class FactoryReplacement(
    val owner: String,
    val method: String,
    val suffix: String = ")",
    val entryPrefix: String? = null,
)

private const val COLLECTIONS = "java.util.Collections"
private const val SET = "$COLLECTIONS.unmodifiableSet("
private const val MAP = "$COLLECTIONS.unmodifiableMap("

private fun factoryReplacement(
    factory: String,
    call: MethodInvocationTree,
    source: String,
    start: Int,
): FactoryReplacement? {
    val args = call.arguments
    if (factory == "List") return FactoryReplacement("$COLLECTIONS.unmodifiableList(java.util.Arrays", "asList")
    // HashSet silently merges duplicates and toMap throws a different exception.
    // Only use them when uniqueness and non-null keys are provable.
    if (factory == "Set") {
        if (args.isEmpty()) return FactoryReplacement("$SET$COLLECTIONS", "emptySet")
        if (args.size == 1) return FactoryReplacement("$SET$COLLECTIONS", "singleton")
        if (!distinctLiterals(args)) return null
        return FactoryReplacement("${SET}new java.util.HashSet<>(java.util.Arrays", "asList", "))")
    }
    if (factory != "Map") return null
    if (args.isEmpty()) return FactoryReplacement("$MAP$COLLECTIONS", "emptyMap")
    if (args.size == 2) return FactoryReplacement("$MAP$COLLECTIONS", "singletonMap")
    if (call.typeArguments.isNotEmpty() || !distinctLiterals(args.filterIndexed { index, _ -> index % 2 == 0 })) {
        return null
    }
    val lineStart = source.lastIndexOf('\n', start - 1) + 1
    val indent = source.substring(lineStart, start).takeWhile { it == ' ' || it == '\t' }
    val newline = if ("\r\n" in source) "\r\n" else "\n"
    val step = if ('\t' in indent) "\t" else "    "
    val continuation = newline + indent + step
    return FactoryReplacement(
        "$MAP${continuation}java.util.stream.Stream",
        "of",
        "$continuation.collect(java.util.stream.Collectors.toMap(" +
            "$continuation${step}java.util.Map.Entry::getKey, java.util.Map.Entry::getValue)))",
        entryPrefix = "$continuation${step}new java.util.AbstractMap.SimpleImmutableEntry<>(",
    )
}

private fun distinctLiterals(arguments: List<Tree>): Boolean {
    val values = mutableSetOf<Any>()
    for (argument in arguments) {
        val value = (argument as? LiteralTree)?.value ?: return false
        if (!values.add(value)) return false
    }
    return true
}

private fun Trees.safeToSkip(path: TreePath): Boolean {
    if (path.leaf is LiteralTree) return true
    if (path.leaf.kind != Tree.Kind.IDENTIFIER) return false
    return when (getElement(path)?.kind) {
        ElementKind.PARAMETER, ElementKind.LOCAL_VARIABLE -> true
        else -> false
    }
}
