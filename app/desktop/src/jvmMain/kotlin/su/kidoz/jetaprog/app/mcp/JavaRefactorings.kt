package su.kidoz.jetaprog.app.mcp

import com.sun.source.tree.BinaryTree
import com.sun.source.tree.CompilationUnitTree
import com.sun.source.tree.IdentifierTree
import com.sun.source.tree.LiteralTree
import com.sun.source.tree.MemberReferenceTree
import com.sun.source.tree.MethodInvocationTree
import com.sun.source.tree.MethodTree
import com.sun.source.tree.ParenthesizedTree
import com.sun.source.tree.ReturnTree
import com.sun.source.tree.Tree
import com.sun.source.tree.VariableTree
import com.sun.source.util.JavacTask
import com.sun.source.util.TreePath
import com.sun.source.util.TreePathScanner
import com.sun.source.util.Trees
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit
import java.net.URI
import java.nio.file.Files
import javax.lang.model.element.ExecutableElement
import javax.lang.model.element.Modifier
import javax.tools.Diagnostic
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.ToolProvider

private class JavaInput(
    uri: String,
    val text: String,
) : SimpleJavaFileObject(URI.create(uri), JavaFileObject.Kind.SOURCE) {
    override fun getCharContent(ignoreEncodingErrors: Boolean): CharSequence = text
}

/** Use the build's language level, no project processors, and a private empty classpath and output directory. */
internal class JavaRefactorings(
    private val level: LanguageLevel?,
) {
    fun compile(sources: Map<String, String>): Boolean = run(sources, null) != null

    fun actions(
        documents: List<TextDocument>,
        selection: TextRange,
    ): List<CodeAction> =
        run(documents.associate { it.uri.value to it.getText() }) { task, units ->
            val trees = Trees.instance(task)
            val files =
                units.map { unit ->
                    val doc = documents.single { URI.create(it.uri.value) == unit.sourceFile.toUri() }
                    JavaUnit(doc, unit, trees)
                }
            val main = files.single { it.doc == documents.first() }
            val query = JavaSelection(main, selection, files)
            query.scan(main.unit, Unit)
            query.actions
        }.orEmpty()

    private fun run(
        sources: Map<String, String>,
        analyze: ((JavacTask, List<CompilationUnitTree>) -> List<CodeAction>)?,
    ): List<CodeAction>? {
        val compiler = ToolProvider.getSystemJavaCompiler() ?: return null
        if (level?.stale == true) return null
        val directory = Files.createTempDirectory("jetaprog-java-review").toFile()
        try {
            val diagnostics = DiagnosticCollector<JavaFileObject>()
            return compiler.getStandardFileManager(diagnostics, null, Charsets.UTF_8).use { manager ->
                val options =
                    buildList {
                        addAll(listOf("-proc:none", "-d", directory.path, "-classpath", directory.path))
                        addAll(listOf("--release", level?.version ?: "8"))
                        if (level?.preview == true) add("--enable-preview")
                    }
                val inputs = sources.map { JavaInput(it.key, it.value) }
                val task = compiler.getTask(null, manager, diagnostics, options, null, inputs) as JavacTask
                if (analyze == null) return if (task.call()) emptyList() else null
                val units = task.parse().toList()
                task.analyze()
                if (diagnostics.diagnostics.any { it.kind == Diagnostic.Kind.ERROR }) return null
                analyze(task, units)
            }
        } catch (_: IllegalArgumentException) {
            return null
        } finally {
            directory.deleteRecursively()
        }
    }
}

private class JavaUnit(
    val doc: TextDocument,
    val unit: CompilationUnitTree,
    val trees: Trees,
) {
    val text = doc.getText()
    val uri = doc.uri.value

    fun from(tree: Tree) = trees.sourcePositions.getStartPosition(unit, tree).toInt()

    fun to(tree: Tree) = trees.sourcePositions.getEndPosition(unit, tree).toInt()

    fun source(tree: Tree) = text.substring(from(tree), to(tree))

    fun symbol(tree: Tree) = trees.getElement(TreePath.getPath(unit, tree))

    fun edit(
        from: Int,
        to: Int,
        value: String = "",
    ) = TextEdit(TextRange(doc.positionAt(from), doc.positionAt(to)), value)
}

private fun Tree?.constantInteger(): Boolean =
    when (this) {
        is LiteralTree -> {
            value is Int
        }

        is ParenthesizedTree -> {
            expression.constantInteger()
        }

        is BinaryTree -> {
            kind in setOf(Tree.Kind.PLUS, Tree.Kind.MINUS, Tree.Kind.MULTIPLY) &&
                leftOperand.constantInteger() && rightOperand.constantInteger()
        }

        else -> {
            false
        }
    }

private class JavaSelection(
    val main: JavaUnit,
    selection: TextRange,
    val files: List<JavaUnit>,
) : TreePathScanner<Unit, Unit>() {
    val actions = mutableListOf<CodeAction>()
    private val start = main.doc.offsetAt(selection.start)
    private val end = main.doc.offsetAt(selection.end)

    private fun selected(
        from: Int,
        to: Int,
    ) = start in from until to && (end == start || (from == start && to == end))

    private fun offer(
        kind: CodeActionKind,
        title: String,
        vararg edits: TextEdit,
    ) {
        actions.add(CodeAction(title, kind, edit = WorkspaceEdit(mapOf(main.uri to edits.toList()))))
    }

    override fun visitMethod(
        node: MethodTree,
        data: Unit,
    ) {
        if (node.returnType?.toString() != "int" || start !in main.from(node) until main.to(node)) return
        val statements = node.body?.statements ?: return
        val result = statements.lastOrNull() as? ReturnTree ?: return
        val expr = result.expression ?: return
        if (statements.size == 2) {
            val local = statements.first() as? VariableTree ?: return
            if (local.type.toString() != "int" || !local.initializer.constantInteger()) return
            val direct = expr is IdentifierTree && main.symbol(expr) == main.symbol(local)
            val from = main.text.indexOf(local.name.toString(), main.to(local.type))
            if (!selected(from, from + local.name.length) &&
                !(direct && selected(main.from(expr), main.to(expr)))
            ) {
                return
            }
            if (main.text.substring(main.to(local), main.from(result)).isNotBlank()) return
            val remove = main.edit(main.from(local), main.from(result))
            if (direct) {
                val inline = main.edit(main.from(expr), main.to(expr), main.source(local.initializer))
                offer(CodeActionKind.InlineVariable, "Inline local ${local.name}", remove, inline)
            } else if (expr.constantInteger()) {
                offer(CodeActionKind.SafeDelete, "Delete unused local ${local.name}", remove)
            }
        } else if (statements.size == 1 && expr.constantInteger()) {
            if (node.parameters.isEmpty() && selected(main.from(expr), main.to(expr))) extract(node, result, expr)
            if (node.parameters.size == 1) signature(node)
        }
    }

    private fun extract(
        method: MethodTree,
        result: ReturnTree,
        expr: Tree,
    ) {
        val expression = main.source(expr)
        if ("extractedValue" !in main.text) {
            val local =
                main
                    .edit(
                        main.from(result),
                        main.to(expr),
                        "final int extractedValue = $expression; return extractedValue",
                    )
            offer(CodeActionKind.ExtractVariable, "Extract local extractedValue", local)
        }
        if ("extractedMethod" in main.text || currentPath.parentPath.leaf.kind != Tree.Kind.CLASS) return
        val at = main.to(method)
        val indent =
            main.text
                .substring(0, main.from(method))
                .substringAfterLast('\n')
                .takeWhile { it.isWhitespace() }
        val nl = if ("\r\n" in main.text) "\r\n" else "\n"
        val helper = main.edit(at, at, "$nl$nl${indent}private static int extractedMethod() { return $expression; }$nl")
        val call = main.edit(main.from(expr), main.to(expr), "extractedMethod()")
        offer(CodeActionKind.ExtractMethod, "Extract function extractedMethod", call, helper)
    }

    private fun signature(node: MethodTree) {
        val param = node.parameters.single()
        if (param.type.toString() != "int") return
        val flags = node.modifiers.flags
        if (Modifier.PRIVATE !in flags &&
            !(
                files.size > 1 && Modifier.STATIC in flags &&
                    Modifier.PUBLIC !in flags && Modifier.PROTECTED !in flags
            )
        ) {
            return
        }
        val name = node.name.toString()
        val from = main.text.indexOf(name, main.to(node.returnType))
        if (!selected(from, from + name.length) && !selected(main.to(param) - param.name.length, main.to(param))) return
        val symbol = main.symbol(node) as? ExecutableElement ?: return
        if (symbol.enclosingElement.enclosedElements.filterIsInstance<ExecutableElement>().any {
                it.simpleName == node.name && it.parameters.isEmpty()
            }
        ) {
            return
        }
        val edits = mutableMapOf(main.uri to mutableListOf(main.edit(main.from(param), main.to(param))))
        var valid = true
        var sites = 0
        for (file in files) {
            val visitor =
                object : TreePathScanner<Unit, Unit>() {
                    override fun visitMemberReference(
                        node: MemberReferenceTree,
                        data: Unit,
                    ) {
                        if (file.trees.getElement(currentPath) == symbol) valid = false
                        super.visitMemberReference(node, data)
                    }

                    override fun visitMethodInvocation(
                        node: MethodInvocationTree,
                        data: Unit,
                    ) {
                        if (file.trees.getElement(currentPath) == symbol) {
                            val arg = node.arguments.singleOrNull()
                            if (arg == null || !arg.constantInteger()) {
                                valid = false
                            } else {
                                sites++
                                edits
                                    .getOrPut(file.uri) { mutableListOf() }
                                    .add(file.edit(file.from(arg), file.to(arg)))
                            }
                        }
                        super.visitMethodInvocation(node, data)
                    }
                }
            visitor.scan(file.unit, Unit)
        }
        if (!valid || sites !in 1..100) return
        actions
            .add(
                CodeAction(
                    "Remove unused parameter ${param.name} from $name",
                    CodeActionKind.ChangeSignature,
                    edit = WorkspaceEdit(edits),
                ),
            )
    }
}
