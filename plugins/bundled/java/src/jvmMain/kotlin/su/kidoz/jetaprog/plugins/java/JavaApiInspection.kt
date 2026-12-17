package su.kidoz.jetaprog.plugins.java

import com.sun.source.tree.CompilationUnitTree
import com.sun.source.tree.IdentifierTree
import com.sun.source.tree.MemberReferenceTree
import com.sun.source.tree.MemberSelectTree
import com.sun.source.tree.MethodInvocationTree
import com.sun.source.tree.NewClassTree
import com.sun.source.tree.Tree
import com.sun.source.util.JavacTask
import com.sun.source.util.TreePathScanner
import com.sun.source.util.Trees
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.quickfix.applyReplacements
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import java.io.IOException
import java.net.URI
import javax.lang.model.element.ElementKind
import javax.lang.model.element.TypeElement
import javax.lang.model.type.TypeKind
import javax.tools.Diagnostic
import javax.tools.DiagnosticCollector
import javax.tools.JavaCompiler
import javax.tools.JavaFileObject
import javax.tools.SimpleJavaFileObject
import javax.tools.StandardLocation
import javax.tools.ToolProvider

private val apiDispatcher = Dispatchers.Default.limitedParallelism(2)
private const val MAX_SOURCE_LENGTH = 512 * 1024

/** A platform symbol resolved by this JDK but unavailable to javac at the requested release. */
public data class JavaApiIssue(
    /** UTF-16 offsets of the reference in the source buffer. */
    val range: OffsetRange,
    /** Fully qualified platform symbol, without source arguments. */
    val symbol: String,
    /** Local replacement verified against the requested release when the editor asks for one. */
    val fix: QuickFix? = null,
    /** Complete source reference or call, independent of the member name used for fixes. */
    val highlightRange: OffsetRange = range,
)

/** An unavailable check is distinct from a check with no confirmed incompatibilities. */
public data class JavaApiReport(
    /** References to unavailable platform APIs. */
    val issues: List<JavaApiIssue> = emptyList(),
    /** Why no comparison could be performed, if applicable. */
    val uncheckedReason: String? = null,
)

/**
 * Compare release-specific resolution failures with real platform symbols in the running JDK.
 * Pass [fixOffset] to request a checked replacement at the caret. Analysis uses only
 * the proposed file and JDK symbols, without running processors or emitting classes.
 */
public suspend fun inspectJavaApis(
    content: String,
    level: LanguageLevel,
    fixOffset: Int? = null,
): JavaApiReport {
    val api = level.platformApi
    if (level.stale || api == null) return JavaApiReport(uncheckedReason = "No current API baseline.")
    if (content.length > MAX_SOURCE_LENGTH) return JavaApiReport(uncheckedReason = "File too large.")
    if (api.release >= Runtime.version().feature()) {
        return JavaApiReport(uncheckedReason = "No newer JDK available for comparison.")
    }
    return withContext(apiDispatcher) {
        val compiler =
            ToolProvider.getSystemJavaCompiler()
                ?: return@withContext JavaApiReport(uncheckedReason = "JDK compiler unavailable.")
        try {
            val release = listOf("--release", api.release.toString())
            val errors = compiler.analyzeSource(content, release) { _, _, diagnostics -> diagnostics }
            val candidates = errors.filter { it.isResolutionError() }.mapNotNull { it.offsets() }.toSet()
            ensureActive()
            if (candidates.isEmpty()) return@withContext JavaApiReport()
            val issues =
                compiler.analyzeSource(content, emptyList()) { task, unit, diagnostics ->
                    val unresolved = diagnostics.mapNotNull { it.offsets() }.toSet()
                    val scanner = PlatformScanner(task, unit, candidates - unresolved, content, fixOffset)
                    scanner.scan(unit, Unit)
                    scanner.issues
                }
            ensureActive()
            if (fixOffset == null) return@withContext JavaApiReport(issues)
            val checked =
                issues.map { issue ->
                    val fix = issue.fix ?: return@map issue
                    if (compiler.removesError(content, release, errors, fix)) issue else issue.copy(fix = null)
                }
            JavaApiReport(checked)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalArgumentException) {
            JavaApiReport(uncheckedReason = "JDK could not check release ${api.release}.")
        } catch (_: IOException) {
            JavaApiReport(uncheckedReason = "JDK symbols unavailable.")
        } catch (_: RuntimeException) {
            JavaApiReport(uncheckedReason = "JDK analysis failed.")
        }
    }
}

/**
 * Check a local syntax rewrite against the target release before offering it to an agent.
 * Existing unrelated errors may remain. No project classpath or processors are loaded.
 */
public suspend fun verifiedJavaSyntaxFix(
    content: String,
    level: LanguageLevel,
    issue: JavaLevelIssue,
): QuickFix? {
    val fix = issue.fix ?: return null
    val version = level.version.toIntOrNull() ?: return null
    if (level.stale || content.length > MAX_SOURCE_LENGTH) return null
    if (issue.feature.available(version, level.preview)) return null
    return withContext(apiDispatcher) {
        val compiler = ToolProvider.getSystemJavaCompiler() ?: return@withContext null
        val release = listOf("--release", version.toString())
        try {
            val errors = compiler.analyzeSource(content, release) { _, _, diagnostics -> diagnostics }
            ensureActive()
            fix.takeIf { compiler.removesError(content, release, errors, it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}

private fun JavaCompiler.removesError(
    content: String,
    release: List<String>,
    errors: List<Diagnostic<out JavaFileObject>>,
    fix: QuickFix,
): Boolean {
    if (errors.isEmpty()) return false
    val updated = applyReplacements(content, fix.edits)
    if (updated.length > MAX_SOURCE_LENGTH) return false
    val expected = errors.map { it.code to fix.translatePosition(it.position) }.toSet()
    return analyzeSource(updated, release) { _, _, remaining ->
        remaining.size < errors.size && remaining.all { (it.code to it.position) in expected }
    }
}

// A file may already contain unrelated errors. Match them by code and adjusted source position.
private fun QuickFix.translatePosition(position: Long): Long =
    position + edits.filter { it.endOffset <= position }.sumOf { it.newText.length - (it.endOffset - it.startOffset) }

private fun <T> JavaCompiler.analyzeSource(
    content: String,
    options: List<String>,
    result: (JavacTask, CompilationUnitTree, List<Diagnostic<out JavaFileObject>>) -> T,
): T {
    val source =
        object : SimpleJavaFileObject(URI.create("string:///Source.java"), JavaFileObject.Kind.SOURCE) {
            override fun getCharContent(ignoreEncodingErrors: Boolean): CharSequence = content
        }
    val diagnostics = DiagnosticCollector<JavaFileObject>()
    return getStandardFileManager(diagnostics, null, null).use { files ->
        files.setLocation(StandardLocation.CLASS_PATH, emptyList())
        files.setLocation(StandardLocation.SOURCE_PATH, emptyList())
        val flags = options + listOf("-proc:none", "-implicit:none")
        val task = getTask(null, files, diagnostics, flags, null, listOf(source)) as JavacTask
        val unit = task.parse().single()
        task.analyze()
        result(task, unit, diagnostics.diagnostics.filter { it.kind == Diagnostic.Kind.ERROR })
    }
}

// Use javac codes and exact tree spans so unrelated project and dependency errors are ignored.
private fun Diagnostic<*>.isResolutionError(): Boolean =
    code.startsWith("compiler.err.cant.resolve") || code.startsWith("compiler.err.cant.apply.symbol") ||
        code == "compiler.err.doesnt.exist" || code == "compiler.err.invalid.mref"

private fun Diagnostic<*>.offsets(): OffsetRange? =
    if (startPosition >= 0 &&
        endPosition > startPosition
    ) {
        OffsetRange(startPosition.toInt(), endPosition.toInt())
    } else {
        null
    }

private class PlatformScanner(
    private val task: JavacTask,
    private val unit: CompilationUnitTree,
    private val candidates: Set<OffsetRange>,
    private val content: String,
    private val fixOffset: Int?,
) : TreePathScanner<Unit, Unit>() {
    val issues = mutableListOf<JavaApiIssue>()
    private val trees = Trees.instance(task)
    private val positions = trees.sourcePositions

    override fun visitIdentifier(
        node: IdentifierTree,
        data: Unit,
    ) {
        report(node, node.name.length)
        super.visitIdentifier(node, data)
    }

    override fun visitMemberSelect(
        node: MemberSelectTree,
        data: Unit,
    ) {
        report(node, node.identifier.length)
        super.visitMemberSelect(node, data)
    }

    override fun visitMemberReference(
        node: MemberReferenceTree,
        data: Unit,
    ) {
        report(node, node.name.length)
        super.visitMemberReference(node, data)
    }

    override fun visitNewClass(
        node: NewClassTree,
        data: Unit,
    ) {
        report(node, null)
        super.visitNewClass(node, data)
    }

    private fun report(
        node: Tree,
        nameLength: Int?,
    ) {
        val start = positions.getStartPosition(unit, node).toInt()
        val end = positions.getEndPosition(unit, node).toInt()
        if (start < 0 || end <= start || OffsetRange(start, end) !in candidates) return
        val element = trees.getElement(currentPath) ?: return
        if (element.asType().kind == TypeKind.ERROR) return
        val owner = element as? TypeElement ?: element.enclosingElement as? TypeElement ?: return
        val module = task.elements.getModuleOf(owner) ?: return
        if (!module.qualifiedName.startsWith("java.")) return
        val symbol =
            when {
                element is TypeElement -> owner.qualifiedName.toString()
                element.kind == ElementKind.CONSTRUCTOR -> "${owner.qualifiedName}()"
                else -> "${owner.qualifiedName}.${element.simpleName}"
            }
        val offset = if (nameLength == null) start else maxOf(start, end - nameLength)
        val call = currentPath.parentPath?.leaf as? MethodInvocationTree
        val callEnd = if (call?.methodSelect === node) positions.getEndPosition(unit, call).toInt() else end
        val highlight = OffsetRange(start, callEnd.takeIf { it in end..content.length } ?: end)
        val issue = JavaApiIssue(OffsetRange(offset, end), symbol, highlightRange = highlight)
        val fix =
            if (fixOffset != null && fixOffset in offset..end) {
                javaApiEdit(content, currentPath, trees, issue)
            } else {
                null
            }
        issues.add(if (fix == null) issue else issue.copy(fix = fix))
    }
}
