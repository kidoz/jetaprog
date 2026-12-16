package su.kidoz.jetaprog.plugins.java

import com.sun.source.tree.CompilationUnitTree
import com.sun.source.tree.IdentifierTree
import com.sun.source.tree.MemberReferenceTree
import com.sun.source.tree.MemberSelectTree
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
 * Both passes use only the proposed file and JDK symbols. Never run processors or emit classes.
 */
public suspend fun inspectJavaApis(
    content: String,
    level: LanguageLevel,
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
        val source =
            object : SimpleJavaFileObject(URI.create("string:///Source.java"), JavaFileObject.Kind.SOURCE) {
                override fun getCharContent(ignoreEncodingErrors: Boolean): CharSequence = content
            }
        try {
            val candidates =
                compiler.analyzeSource(source, listOf("--release", api.release.toString())) { _, _, errors ->
                    errors.filter { it.isResolutionError() }.mapNotNull { it.offsets() }.toSet()
                }
            ensureActive()
            if (candidates.isEmpty()) return@withContext JavaApiReport()
            compiler.analyzeSource(source, emptyList()) { task, unit, errors ->
                val unresolved = errors.mapNotNull { it.offsets() }.toSet()
                val scanner = PlatformScanner(task, unit, candidates - unresolved)
                scanner.scan(unit, Unit)
                JavaApiReport(scanner.issues)
            }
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

private fun <T> JavaCompiler.analyzeSource(
    source: JavaFileObject,
    options: List<String>,
    result: (JavacTask, CompilationUnitTree, List<Diagnostic<out JavaFileObject>>) -> T,
): T {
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
        issues.add(JavaApiIssue(OffsetRange(offset, end), symbol))
    }
}
