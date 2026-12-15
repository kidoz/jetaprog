package su.kidoz.jetaprog.plugins.java

import com.sun.source.tree.ClassTree
import com.sun.source.tree.ImportTree
import com.sun.source.tree.InstanceOfTree
import com.sun.source.tree.NewClassTree
import com.sun.source.tree.ParameterizedTypeTree
import com.sun.source.tree.Tree
import com.sun.source.tree.TryTree
import com.sun.source.tree.VariableTree
import com.sun.source.util.JavacTask
import com.sun.source.util.TreeScanner
import com.sun.source.util.Trees
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import java.net.URI
import javax.lang.model.element.Modifier
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

/** Syntax-only fallback for workspaces where Eclipse JDT LS could not start. */
internal class JavaLevelLintProvider(
    build: BuildModelService,
) : AbstractLintProvider(id = "java", name = "Java language level", languages = listOf("java")) {
    init {
        registerRule(JavaLevelRule(build))
    }
}

private class JavaLevelRule(
    private val build: BuildModelService,
) : AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("java", "language-level"),
            name = "Java language level",
            description = "Syntax unavailable at the file's Java language level",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.WARNING,
            languages = listOf("java"),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        val path = context.uri.filePath()
        val level = build.languageLevel(path, "java") ?: return emptyList()
        val issues = unsupportedJavaFeatures(context.content, level, path.endsWith("module-info.java"))
        return issues.map { (offset, feature) ->
            createResult(
                message =
                    "${feature.title} · available since Java ${feature.since}. " +
                        "This file uses Java ${level.version} from ${level.origin}.",
                range = context.rangeFromOffsets(offset, offset + 1),
            )
        }
    }
}

/** Parse only. No symbol resolution, user classpath, annotation processing or code generation. */
internal fun unsupportedJavaFeatures(
    content: String,
    level: LanguageLevel,
    descriptor: Boolean = false,
): List<Pair<Int, JavaFeature>> {
    val version = level.version.toIntOrNull() ?: return emptyList()
    if (level.stale || version >= JavaFeature.entries.maxOf { it.since }) return emptyList()
    val compiler = ToolProvider.getSystemJavaCompiler() ?: return emptyList()
    val name = if (descriptor) "module-info.java" else "Source.java"
    val source =
        object : SimpleJavaFileObject(URI.create("string:///$name"), JavaFileObject.Kind.SOURCE) {
            override fun getCharContent(ignoreEncodingErrors: Boolean): CharSequence = content
        }
    val findings = mutableListOf<Pair<Int, JavaFeature>>()
    compiler.getStandardFileManager(null, null, null).use { files ->
        val task = compiler.getTask(null, files, {}, listOf("-proc:none"), null, listOf(source)) as JavacTask
        val positions = Trees.instance(task).sourcePositions
        for (unit in task.parse()) {
            val scanner =
                object : TreeScanner<Unit, Unit>() {
                    override fun scan(
                        node: Tree?,
                        data: Unit?,
                    ) {
                        if (node == null) return
                        val feature = node.feature()
                        if (feature != null && !feature.available(version, level.preview)) {
                            val offset = positions.getStartPosition(unit, node).toInt()
                            if (offset in content.indices && feature.matchesSource(content, offset)) {
                                findings.add(offset to feature)
                            }
                        }
                        super.scan(node, data)
                    }
                }
            scanner.scan(unit, Unit)
        }
    }
    return findings
}

private fun JavaFeature.matchesSource(
    content: String,
    offset: Int,
): Boolean = this != JavaFeature.TEXT_BLOCKS || content.startsWith("\"\"\"", offset)

private fun Tree.feature(): JavaFeature? =
    when (kind) {
        Tree.Kind.LAMBDA_EXPRESSION, Tree.Kind.MEMBER_REFERENCE -> JavaFeature.LAMBDAS
        Tree.Kind.MODULE -> JavaFeature.MODULES
        Tree.Kind.RECORD -> JavaFeature.RECORDS
        Tree.Kind.SWITCH_EXPRESSION -> JavaFeature.SWITCH
        Tree.Kind.PATTERN_CASE_LABEL -> JavaFeature.PATTERN_SWITCH
        Tree.Kind.DECONSTRUCTION_PATTERN -> JavaFeature.RECORD_PATTERNS
        Tree.Kind.ANY_PATTERN -> JavaFeature.UNNAMED
        Tree.Kind.STRING_LITERAL -> JavaFeature.TEXT_BLOCKS
        Tree.Kind.IMPORT -> JavaFeature.MODULE_IMPORTS.takeIf { (this as ImportTree).isModule }
        Tree.Kind.INSTANCE_OF -> JavaFeature.INSTANCEOF.takeIf { (this as InstanceOfTree).pattern != null }
        Tree.Kind.NEW_CLASS -> (this as NewClassTree).diamond()
        Tree.Kind.TRY -> JavaFeature.RESOURCES.takeIf { (this as TryTree).resources.isNotEmpty() }
        Tree.Kind.CLASS, Tree.Kind.INTERFACE -> (this as ClassTree).sealedFeature()
        Tree.Kind.VARIABLE -> (this as VariableTree).variableFeature()
        else -> null
    }

private fun ClassTree.sealedFeature(): JavaFeature? = JavaFeature.SEALED.takeIf { Modifier.SEALED in modifiers.flags }

private fun VariableTree.variableFeature(): JavaFeature? =
    when {
        name.isEmpty() -> JavaFeature.UNNAMED
        type == null && initializer != null -> JavaFeature.VAR
        else -> null
    }

private fun NewClassTree.diamond(): JavaFeature? {
    val type = identifier as? ParameterizedTypeTree ?: return null
    if (type.typeArguments.isNotEmpty()) return null
    return if (classBody == null) JavaFeature.DIAMOND else JavaFeature.ANONYMOUS_DIAMOND
}
