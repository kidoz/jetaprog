package su.kidoz.jetaprog.plugins.kotlin.analysis

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.diagnostics.KaDiagnosticWithPsi
import org.jetbrains.kotlin.analysis.api.diagnostics.KaSeverity
import org.jetbrains.kotlin.analysis.api.diagnostics.diagnostics
import org.jetbrains.kotlin.analysis.api.expressions.expressionType
import org.jetbrains.kotlin.analysis.api.resolution.resolveSuccessfulSymbol
import org.jetbrains.kotlin.analysis.api.scopes.scope
import org.jetbrains.kotlin.analysis.api.session.analyze
import org.jetbrains.kotlin.analysis.api.signatures.KaCallableSignature
import org.jetbrains.kotlin.analysis.api.signatures.KaFunctionSignature
import org.jetbrains.kotlin.analysis.api.signatures.KaVariableSignature
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaNamedClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaNamedFunctionSymbol
import org.jetbrains.kotlin.analysis.api.symbols.directlyOverriddenSymbols
import org.jetbrains.kotlin.analysis.api.symbols.symbol
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaFlexibleType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.api.types.KaTypeParameterType
import org.jetbrains.kotlin.analysis.api.types.isMarkedNullable
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import su.kidoz.jetaprog.common.Disposable
import java.io.File

/** Severity of a semantic diagnostic. */
public enum class KotlinDiagnosticSeverity {
    ERROR,
    WARNING,
    INFO,
}

/** A resolved definition target within the analyzed source, by character offsets. */
public data class KotlinDefinitionLocation(
    /** Inclusive start offset of the target declaration's name. */
    val startOffset: Int,
    /** Exclusive end offset of the target declaration's name. */
    val endOffset: Int,
)

/** A resolved definition target that may live in a context file on disk. */
public data class KotlinCrossFileDefinition(
    /** Path of the file containing the declaration, or null for the analyzed text itself. */
    val filePath: String?,
    /** Inclusive start offset of the declaration's name within its file. */
    val startOffset: Int,
    /** Exclusive end offset of the declaration's name within its file. */
    val endOffset: Int,
)

/** Direct source relationships resolved in the same compiler session as the queried declaration. */
public data class KotlinHierarchy(
    val root: KotlinCrossFileDefinition,
    val parents: List<KotlinCrossFileDefinition>,
    val children: List<KotlinCrossFileDefinition>,
    val isType: Boolean,
)

/** A resolved reference to a symbol, by file and character offsets. */
public data class KotlinReference(
    /** Path of the file containing the reference, or null for the analyzed text itself. */
    val filePath: String?,
    /** Inclusive start offset of the reference within its file. */
    val startOffset: Int,
    /** Exclusive end offset of the reference within its file. */
    val endOffset: Int,
    /** True when this entry is the declaration itself rather than a use of it. */
    val isDeclaration: Boolean = false,
)

/** A semantic diagnostic produced by frontend analysis, with character offsets. */
public data class KotlinSemanticDiagnostic(
    /** The rendered diagnostic message. */
    val message: String,
    /** Inclusive start offset in the source text. */
    val startOffset: Int,
    /** Exclusive end offset in the source text. */
    val endOffset: Int,
    /** The diagnostic severity. */
    val severity: KotlinDiagnosticSeverity,
    /** The compiler's diagnostic factory name, e.g. `UNRESOLVED_REFERENCE`. */
    val factoryName: String = "",
)

/**
 * Resolves editor buffers with the standalone K2 Analysis API. Reuses module snapshots
 * across edits and keeps all PSI, symbols and types inside the serialized analysis boundary.
 */
@OptIn(KaExperimentalApi::class)
public class KotlinSemanticAnalyzer(
    private val classpathProvider: (String?) -> List<String> = { emptyList() },
) : Disposable,
    KotlinSemanticAnalyzerProvider {
    private val lock = Any()

    // A caller can retain a reference while it gathers context files on another dispatcher.
    @Volatile
    private var disposed = false

    private data class Source(
        val file: File,
        val modified: Long,
        val length: Long,
    )

    private data class Snapshot(
        val classpath: List<String>,
        val sources: List<Source>,
    )

    private val sessions =
        object : LinkedHashMap<Snapshot, KotlinAnalysisSession>(MAX_SESSIONS, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: Map.Entry<Snapshot, KotlinAnalysisSession>): Boolean {
                if (size <= MAX_SESSIONS) return false
                eldest.value.close()
                return true
            }
        }

    /**
     * Whether a classpath is available. Semantic analysis without a classpath
     * produces false "unresolved" errors, so callers should gate on this.
     */
    public fun isReady(filePath: String? = null): Boolean = !disposed && classpathProvider(filePath).isNotEmpty()

    override fun forFile(filePath: String): KotlinSemanticAnalyzer? = takeIf { isReady(filePath) }

    /**
     * Analyzes [text] and returns its semantic diagnostics.
     *
     * [contextFiles] are on-disk sources analyzed alongside [text] so references
     * into them resolve; only diagnostics located in [text] are returned.
     */
    public fun diagnostics(
        text: String,
        filePath: String? = null,
        contextFiles: List<String> = emptyList(),
    ): List<KotlinSemanticDiagnostic> =
        synchronized(lock) {
            val source = KotlinSource(text)
            withAnalysis(source.text, contextFiles, filePath) { file, _ ->
                file.diagnostics().map { it.toSemanticDiagnostic(source) }.toList()
            }.orEmpty()
        }

    /**
     * Returns member completions for the receiver expression preceding the `.`
     * at [offset], resolved against the classpath (for example members of
     * `String` for `"x".`).
     */
    public fun memberCompletions(
        text: String,
        offset: Int,
        filePath: String? = null,
    ): List<KotlinDeclaration> =
        synchronized(lock) {
            withAnalysis(text, filePath = filePath) { file, _ ->
                val scope = findReceiver(file, offset)?.expressionType?.scope ?: return@withAnalysis emptyList()
                val members = scope.getCallableSignatures().mapNotNull { it.toDeclaration() }
                val classifiers =
                    scope.getClassifierSymbols().filterIsInstance<KaNamedClassSymbol>().map {
                        val name = it.name.asString()
                        KotlinDeclaration(name, KotlinSymbolKind.CLASS, name)
                    }
                (members + classifiers).distinctBy { it.name to it.kind }.toList()
            }.orEmpty()
        }

    /**
     * Resolves the reference at [offset] to its declaration and returns the
     * declaration's name range when the target has source in the analyzed file.
     * Returns null for references into compiled/library code (no source).
     */
    public fun definition(
        text: String,
        offset: Int,
        filePath: String? = null,
    ): KotlinDefinitionLocation? =
        definitionInContext(text, offset, filePath = filePath)
            ?.takeIf { it.filePath == null }
            ?.let { KotlinDefinitionLocation(it.startOffset, it.endOffset) }

    /**
     * Resolves the reference at [offset] to its declaration, analyzing [text]
     * together with [contextFiles] (paths of on-disk sources that may contain
     * the target — typically nominated by the symbol index). Resolution picks
     * the correct declaration among same-named candidates by actual binding.
     *
     * Context files are read from disk; unsaved edits in them are not seen.
     * Returns null for references into compiled/library code (no source).
     */
    public fun definitionInContext(
        text: String,
        offset: Int,
        contextFiles: List<String> = emptyList(),
        filePath: String? = null,
    ): KotlinCrossFileDefinition? =
        synchronized(lock) {
            withAnalysis(text, contextFiles, filePath) { file, context ->
                val offsets = OriginalOffsets(file, text)
                val reference =
                    PsiTreeUtil.getParentOfType(
                        file.findElementAt(offset.coerceIn(0, maxOf(0, file.textLength - 1))),
                        KtNameReferenceExpression::class.java,
                        false,
                    ) ?: return@withAnalysis null
                val declaration = reference.resolveSuccessfulSymbol()?.psi ?: return@withAnalysis null
                if (declaration.containingFile != file &&
                    declaration.containingFile !in context
                ) {
                    return@withAnalysis null
                }
                val range = (declaration as? KtNamedDeclaration)?.nameIdentifier?.textRange ?: declaration.textRange
                if (declaration.containingFile == file) {
                    KotlinCrossFileDefinition(
                        null,
                        offsets.map(file, range.startOffset),
                        offsets.map(file, range.endOffset),
                    )
                } else {
                    val containingFile = declaration.containingFile ?: return@withAnalysis null
                    val virtualPath = containingFile.virtualFile?.path
                    val path = virtualPath?.let { File(it).path } ?: return@withAnalysis null
                    KotlinCrossFileDefinition(
                        path,
                        offsets.map(containingFile, range.startOffset),
                        offsets.map(containingFile, range.endOffset),
                    )
                }
            }
        }

    /**
     * Finds references to the symbol at [offset], resolved by binding rather
     * than by name.
     *
     * [text] and [contextFiles] are analyzed together in a single pass, so the
     * cost is one analysis over the supplied files regardless of how many
     * references are found. Callers should nominate context files that plausibly
     * mention the symbol (for example via a project-wide text search) and cap
     * that list — files outside it are not searched.
     *
     * The cursor may sit on either the declaration or any reference to it. The
     * result includes the declaration itself (marked with
     * [KotlinReference.isDeclaration]) when its source is among the analyzed
     * files. Occurrences in comments and string literals are excluded, as are
     * unrelated symbols that merely share the name.
     */
    public fun references(
        text: String,
        offset: Int,
        contextFiles: List<String> = emptyList(),
        filePath: String? = null,
    ): List<KotlinReference> =
        synchronized(lock) {
            withAnalysis(text, contextFiles, filePath, includeBuffer = true) { file, context ->
                val offsets = OriginalOffsets(file, text)
                val target = targetDeclarationAt(file, offset) ?: return@withAnalysis emptyList()
                if (target.containingFile != file && target.containingFile !in context) return@withAnalysis emptyList()
                val results = mutableListOf<KotlinReference>()

                val targetRange =
                    (target as? KtNamedDeclaration)?.nameIdentifier?.textRange ?: target.textRange
                results +=
                    KotlinReference(
                        filePath = target.containingFile.pathRelativeTo(file),
                        startOffset = offsets.map(target.containingFile ?: file, targetRange.startOffset),
                        endOffset = offsets.map(target.containingFile ?: file, targetRange.endOffset),
                        isDeclaration = true,
                    )

                for (analyzed in listOf(file) + context) {
                    PsiTreeUtil
                        .findChildrenOfType(analyzed, KtNameReferenceExpression::class.java)
                        .forEach { reference ->
                            val resolved = reference.resolveSuccessfulSymbol()?.psi ?: return@forEach
                            if (resolved != target && resolved.parent != target) return@forEach
                            val range = reference.textRange
                            results +=
                                KotlinReference(
                                    filePath = analyzed.pathRelativeTo(file),
                                    startOffset = offsets.map(analyzed, range.startOffset),
                                    endOffset = offsets.map(analyzed, range.endOffset),
                                )
                        }
                }
                results
            } ?: emptyList()
        }

    /** Only report declarations in the analyzed sources. Leave binary navigation to the provider. */
    public fun hierarchy(
        text: String,
        offset: Int,
        contextFiles: List<String> = emptyList(),
        filePath: String? = null,
    ): KotlinHierarchy? =
        synchronized(lock) {
            withAnalysis(text, contextFiles, filePath, includeBuffer = true) { file, context ->
                val offsets = OriginalOffsets(file, text)
                val root = targetDeclarationAt(file, offset) as? KtNamedDeclaration ?: return@withAnalysis null
                val sources = listOf(file) + context

                fun location(declaration: KtNamedDeclaration): KotlinCrossFileDefinition? {
                    if (declaration.containingFile !in sources) return null
                    val range = declaration.nameIdentifier?.textRange ?: return null
                    val containingFile = declaration.containingFile ?: return null
                    return KotlinCrossFileDefinition(
                        containingFile.pathRelativeTo(file),
                        offsets.map(containingFile, range.startOffset),
                        offsets.map(containingFile, range.endOffset),
                    )
                }

                fun parents(declaration: KtNamedDeclaration): List<KtNamedDeclaration> =
                    when (val symbol = declaration.symbol) {
                        is KaClassSymbol -> {
                            symbol.superTypes.mapNotNull {
                                (it as? KaClassType)?.symbol?.psi as? KtNamedDeclaration
                            }
                        }

                        is KaCallableSymbol -> {
                            symbol.directlyOverriddenSymbols
                                .mapNotNull { it.psi as? KtNamedDeclaration }
                                .toList()
                        }

                        else -> {
                            emptyList()
                        }
                    }
                val isType = root is KtClassOrObject
                if (!isType && root !is KtNamedFunction && root !is KtProperty) return@withAnalysis null
                val target = location(root) ?: return@withAnalysis null
                val children =
                    sources.flatMap { source ->
                        PsiTreeUtil.findChildrenOfType(source, KtNamedDeclaration::class.java).mapNotNull { candidate ->
                            if (candidate == root) return@mapNotNull null
                            if (isType && candidate !is KtClassOrObject) return@mapNotNull null
                            if (!isType && (candidate.name != root.name || candidate.javaClass != root.javaClass)) {
                                return@mapNotNull null
                            }
                            if (root in parents(candidate)) location(candidate) else null
                        }
                    }
                KotlinHierarchy(target, parents(root).mapNotNull(::location).distinct(), children.distinct(), isType)
            }
        }

    /**
     * Resolves what the cursor at [offset] designates: the declaration under the
     * caret when it sits on a declaration name, otherwise the declaration that
     * the reference under the caret binds to.
     */
    context(session: KaSession)
    private fun targetDeclarationAt(
        file: KtFile,
        offset: Int,
    ): PsiElement? {
        val anchor = offset.coerceIn(0, maxOf(0, file.textLength - 1))
        val element = file.findElementAt(anchor) ?: return null

        val declaration = PsiTreeUtil.getParentOfType(element, KtNamedDeclaration::class.java, false)
        if (declaration?.nameIdentifier?.textRange?.containsOffset(offset) == true) return declaration

        val reference =
            PsiTreeUtil.getParentOfType(element, KtNameReferenceExpression::class.java, false) ?: return null
        return reference.resolveSuccessfulSymbol()?.psi
    }

    /**
     * Path of this file, or null when it is [main] — the in-memory file backing
     * the analyzed text, whose virtual path is meaningless to callers.
     */
    private fun PsiFile?.pathRelativeTo(main: KtFile): String? =
        when {
            this == null || this == main -> null
            else -> virtualFile?.path?.let { File(it).path }
        }

    /**
     * Maps PSI offsets back to the original file text. Sources read from disk are
     * normalized to LF by the compiler, while the in-memory editor file keeps its
     * line endings.
     */
    private class OriginalOffsets(
        private val main: KtFile,
        private val mainText: String,
    ) {
        private val mainSource by lazy { KotlinSource(mainText) }
        private val contextSources = mutableMapOf<String, KotlinSource?>()

        fun map(
            file: PsiFile,
            offset: Int,
        ): Int {
            if (file == main) {
                return if (file.textLength == mainText.length) offset else mainSource.originalOffset(offset)
            }
            val path = file.virtualFile?.path ?: return offset
            val source =
                contextSources.getOrPut(path) {
                    val raw = File(path).takeIf { it.isFile }?.readText() ?: return@getOrPut null
                    if (file.textLength == raw.length) null else KotlinSource(raw)
                } ?: return offset
            return source.originalOffset(offset)
        }
    }

    private fun <R> withAnalysis(
        text: String,
        contextFiles: List<String> = emptyList(),
        filePath: String? = null,
        includeBuffer: Boolean = false,
        block: context(KaSession) (KtFile, List<KtFile>) -> R,
    ): R? {
        if (disposed) return null
        val classpath = classpathProvider(filePath).toList()
        val files =
            contextFiles
                .distinct()
                .filter { it != filePath }
                .map(::File)
                .filter(File::isFile)
        // Reverse references need siblings to see the unsaved buffer as part of the module.
        // Ordinary requests can reuse the same snapshot with a fresh in-memory editor file.
        if (includeBuffer && files.isNotEmpty()) {
            return KotlinAnalysisSession(classpath, files, text).use { session ->
                val file = session.editorFile(text)
                analyze(file) { block(file, session.files - file) }
            }
        }
        val snapshot = Snapshot(classpath, files.map { Source(it, it.lastModified(), it.length()) })
        val session = sessions.getOrPut(snapshot) { KotlinAnalysisSession(classpath, files) }
        val file = session.editorFile(text)
        return analyze(file) { block(file, session.files) }
    }

    private fun findReceiver(
        file: KtFile,
        offset: Int,
    ): KtExpression? {
        val anchor = (offset - 1).coerceIn(0, maxOf(0, file.textLength - 1))
        val element = file.findElementAt(anchor) ?: return null
        val qualified = PsiTreeUtil.getParentOfType(element, KtDotQualifiedExpression::class.java) ?: return null
        return qualified.receiverExpression
    }

    context(session: KaSession)
    private fun KaCallableSignature<*>.toDeclaration(): KotlinDeclaration? {
        val type = returnType.renderSimpleType()
        return when (this) {
            is KaFunctionSignature<*> -> {
                val name = (symbol as? KaNamedFunctionSymbol)?.name?.asString() ?: return null
                val signature =
                    valueParameters.joinToString(prefix = "(", postfix = ")") {
                        val param = it.name.asString()
                        it.returnType.renderSimpleType()?.let { typeName -> "$param: $typeName" } ?: param
                    }
                KotlinDeclaration(name, KotlinSymbolKind.FUNCTION, type, signature)
            }

            is KaVariableSignature<*> -> {
                KotlinDeclaration(name.asString(), KotlinSymbolKind.PROPERTY, type)
            }
        }
    }

    context(session: KaSession)
    private fun KaType.renderSimpleType(): String? {
        val name =
            when (this) {
                is KaClassType -> classId.shortClassName.asString()
                is KaTypeParameterType -> name.asString()
                is KaFlexibleType -> return lowerBound.renderSimpleType()
                else -> return null
            }
        val arguments =
            (this as? KaClassType)
                ?.typeArguments
                ?.takeIf { it.isNotEmpty() }
                ?.joinToString(prefix = "<", postfix = ">") {
                    it.type?.renderSimpleType() ?: "*"
                }.orEmpty()
        return name + arguments + if (isMarkedNullable) "?" else ""
    }

    private fun KaDiagnosticWithPsi<*>.toSemanticDiagnostic(source: KotlinSource): KotlinSemanticDiagnostic {
        val mappedSeverity =
            when (severity) {
                KaSeverity.ERROR -> KotlinDiagnosticSeverity.ERROR
                KaSeverity.WARNING -> KotlinDiagnosticSeverity.WARNING
                KaSeverity.INFO -> KotlinDiagnosticSeverity.INFO
            }
        val range = textRanges.firstOrNull() ?: psi.textRange
        val start = range.startOffset.coerceIn(0, source.text.length)
        val end = range.endOffset.coerceIn(start + 1, maxOf(start + 1, source.text.length))
        return KotlinSemanticDiagnostic(
            message = defaultMessage,
            startOffset = source.originalOffset(start),
            endOffset = source.originalOffset(end),
            severity = mappedSeverity,
            factoryName = factoryName,
        )
    }

    override fun dispose() {
        disposed = true
        clearCaches()
    }

    /** Release compiler environments on idle unload. A later navigation request can rebuild them. */
    public fun clearCaches() {
        synchronized(lock) {
            sessions.values.forEach { it.close() }
            sessions.clear()
        }
    }

    private companion object {
        private const val MAX_SESSIONS = 3
        private const val LOAD_FACTOR = 0.75f
    }
}
