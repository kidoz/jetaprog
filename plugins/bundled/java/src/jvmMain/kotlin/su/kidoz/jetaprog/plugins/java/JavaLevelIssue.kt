package su.kidoz.jetaprog.plugins.java

import com.sun.source.tree.CaseTree
import com.sun.source.tree.ClassTree
import com.sun.source.tree.CompilationUnitTree
import com.sun.source.tree.ImportTree
import com.sun.source.tree.InstanceOfTree
import com.sun.source.tree.NewClassTree
import com.sun.source.tree.ParameterizedTypeTree
import com.sun.source.tree.SwitchTree
import com.sun.source.tree.Tree
import com.sun.source.tree.TryTree
import com.sun.source.tree.VariableTree
import com.sun.source.util.JavacTask
import com.sun.source.util.SourcePositions
import com.sun.source.util.TreeScanner
import com.sun.source.util.Trees
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.syntax.java.JavaLexer
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import java.net.URI
import javax.lang.model.element.Modifier
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

/** An unsupported syntax token and a compatible edit when syntax alone proves the replacement. */
public data class JavaLevelIssue(
    /** UTF-16 offsets in the inspected buffer. */
    public val range: OffsetRange,
    /** Feature unavailable at the requested level. */
    public val feature: JavaFeature,
    /** Optional local rewrite for the editor undo stack. */
    public val fix: QuickFix? = null,
    /** Complete expression to highlight, or the feature token for declarations and operators. */
    public val highlightRange: OffsetRange = range,
)

/** Parse only. No symbol resolution, user classpath, annotation processing or code generation. */
public fun unsupportedJavaFeatures(
    content: String,
    level: LanguageLevel,
    descriptor: Boolean = false,
): List<JavaLevelIssue> {
    val version = level.version.toIntOrNull() ?: return emptyList()
    if (level.stale || version <= 0 || version >= JavaFeature.entries.maxOf { it.since }) return emptyList()
    val compiler = ToolProvider.getSystemJavaCompiler() ?: return emptyList()
    val name = if (descriptor) "module-info.java" else "Source.java"
    val source =
        object : SimpleJavaFileObject(URI.create("string:///$name"), JavaFileObject.Kind.SOURCE) {
            override fun getCharContent(ignoreEncodingErrors: Boolean): CharSequence = content
        }
    val findings = mutableListOf<JavaLevelIssue>()
    compiler.getStandardFileManager(null, null, null).use { files ->
        val task = compiler.getTask(null, files, {}, listOf("-proc:none"), null, listOf(source)) as JavacTask
        val positions = Trees.instance(task).sourcePositions
        for (unit in task.parse()) {
            LevelScanner(content, positions, unit, version, level.preview, findings).scan(unit, null)
        }
    }
    return findings
}

private class LevelScanner(
    private val source: String,
    private val positions: SourcePositions,
    private val unit: CompilationUnitTree,
    private val version: Int,
    private val preview: Boolean,
    private val findings: MutableList<JavaLevelIssue>,
) : TreeScanner<Unit, Tree>() {
    private val tokens by lazy { JavaLexer().tokenize(source) }

    fun start(node: Tree): Int = positions.getStartPosition(unit, node).toInt()

    fun end(node: Tree): Int = positions.getEndPosition(unit, node).toInt()

    override fun scan(
        node: Tree?,
        parent: Tree?,
    ) {
        if (node == null) return
        val feature = node.feature(parent)
        if (feature != null && !feature.available(version, preview)) {
            val range = tokenRange(node, feature)
            if (range != null) {
                val fix = compatibleEdit(source, range, node, parent, feature, ::start, ::end)
                val highlight =
                    when (node.kind) {
                        Tree.Kind.LAMBDA_EXPRESSION, Tree.Kind.MEMBER_REFERENCE, Tree.Kind.STRING_LITERAL,
                        Tree.Kind.SWITCH_EXPRESSION, Tree.Kind.INSTANCE_OF,
                        -> OffsetRange(start(node), end(node))

                        else -> range
                    }
                findings.add(JavaLevelIssue(range, feature, fix, highlight))
            }
        }
        super.scan(node, node)
    }

    private fun tokenRange(
        node: Tree,
        feature: JavaFeature,
    ): OffsetRange? {
        val start = start(node)
        val end = end(node)
        if (start !in source.indices || end !in start + 1..source.length) return null
        if (feature == JavaFeature.TEXT_BLOCKS) {
            return if (source.startsWith("\"\"\"", start)) OffsetRange(start, start + 3) else null
        }
        if (node is NewClassTree) {
            val close = end(node.identifier)
            val rawType = (node.identifier as ParameterizedTypeTree).type
            val open = source.indexOf('<', end(rawType))
            if (open in start until close && close <= end && source[close - 1] == '>') return OffsetRange(open, close)
        }
        val text =
            when (feature) {
                JavaFeature.RECORDS -> "record"
                JavaFeature.SEALED -> "sealed"
                JavaFeature.LAMBDAS -> if (node.kind == Tree.Kind.MEMBER_REFERENCE) "::" else "->"
                JavaFeature.VAR, JavaFeature.LAMBDA_VAR -> "var"
                JavaFeature.INSTANCEOF -> "instanceof"
                JavaFeature.UNNAMED -> "_"
                JavaFeature.MODULES, JavaFeature.MODULE_IMPORTS -> "module"
                else -> null
            }
        val index = tokens.binarySearchBy(start) { it.start }.let { if (it < 0) -it - 1 else it }
        for (i in index until tokens.size) {
            val token = tokens[i]
            if (token.start >= end) break
            if (text == null || source.substring(token.start, token.end) == text) {
                return OffsetRange(token.start, token.end)
            }
        }
        return null
    }
}

private fun Tree.feature(parent: Tree?): JavaFeature? =
    when (kind) {
        Tree.Kind.LAMBDA_EXPRESSION, Tree.Kind.MEMBER_REFERENCE -> JavaFeature.LAMBDAS
        Tree.Kind.MODULE -> JavaFeature.MODULES
        Tree.Kind.RECORD -> JavaFeature.RECORDS
        Tree.Kind.SWITCH -> (this as SwitchTree).ruleFeature()
        Tree.Kind.SWITCH_EXPRESSION -> JavaFeature.SWITCH
        Tree.Kind.PATTERN_CASE_LABEL -> JavaFeature.PATTERN_SWITCH
        Tree.Kind.DECONSTRUCTION_PATTERN -> JavaFeature.RECORD_PATTERNS
        Tree.Kind.ANY_PATTERN -> JavaFeature.UNNAMED
        Tree.Kind.STRING_LITERAL -> JavaFeature.TEXT_BLOCKS
        Tree.Kind.IMPORT -> JavaFeature.MODULE_IMPORTS.takeIf { (this as ImportTree).isModule }
        Tree.Kind.INSTANCE_OF -> JavaFeature.INSTANCEOF.takeIf { (this as InstanceOfTree).pattern != null }
        Tree.Kind.NEW_CLASS -> (this as NewClassTree).diamond()
        Tree.Kind.TRY -> (this as TryTree).resourceFeature()
        Tree.Kind.CLASS, Tree.Kind.INTERFACE -> (this as ClassTree).sealedFeature()
        Tree.Kind.VARIABLE -> (this as VariableTree).variableFeature(parent)
        else -> null
    }

private fun SwitchTree.ruleFeature(): JavaFeature? =
    JavaFeature.SWITCH.takeIf { cases.any { it.caseKind == CaseTree.CaseKind.RULE || it.labels.size > 1 } }

private fun ClassTree.sealedFeature(): JavaFeature? =
    JavaFeature.SEALED.takeIf { Modifier.SEALED in modifiers.flags || Modifier.NON_SEALED in modifiers.flags }

private fun TryTree.resourceFeature(): JavaFeature? =
    when {
        resources.isEmpty() -> null
        resources.any { it !is VariableTree } -> JavaFeature.EXISTING_RESOURCE
        else -> JavaFeature.RESOURCES
    }

private fun VariableTree.variableFeature(parent: Tree?): JavaFeature? =
    when {
        name.isEmpty() -> {
            JavaFeature.UNNAMED
        }

        type == null && parent?.kind == Tree.Kind.LAMBDA_EXPRESSION && !name.contentEquals("var") -> {
            JavaFeature.LAMBDA_VAR
        }

        type == null && (initializer != null || parent?.kind == Tree.Kind.ENHANCED_FOR_LOOP) -> {
            JavaFeature.VAR
        }

        else -> {
            null
        }
    }

private fun NewClassTree.diamond(): JavaFeature? {
    val type = identifier as? ParameterizedTypeTree ?: return null
    if (type.typeArguments.isNotEmpty()) return null
    return if (classBody == null) JavaFeature.DIAMOND else JavaFeature.ANONYMOUS_DIAMOND
}
