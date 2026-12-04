package su.kidoz.jetaprog.plugins.kotlin.analysis

import org.jetbrains.kotlin.CoreEnvironmentDeprecation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.create
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import su.kidoz.jetaprog.common.Disposable

/** The kind of a Kotlin declaration surfaced by the analyzer. */
public enum class KotlinSymbolKind {
    FUNCTION,
    CLASS,
    INTERFACE,
    OBJECT,
    PROPERTY,
    PARAMETER,
    OTHER,
}

/** A named declaration discovered in a source file. */
public data class KotlinDeclaration(
    /** The declaration's simple name. */
    val name: String,
    /** The declaration kind. */
    val kind: KotlinSymbolKind,
    /** Declared or trivially inferred type name (e.g. `Int`, `String?`), or null when unknown. */
    val typeName: String? = null,
    /** Parameter list for functions (e.g. `(a: Int, b: Int)`), or null for non-functions. */
    val signature: String? = null,
)

/** A syntax error reported by the Kotlin parser, with character offsets. */
public data class KotlinSyntaxError(
    /** The parser's error description. */
    val message: String,
    /** Inclusive start offset in the source text. */
    val startOffset: Int,
    /** Exclusive end offset in the source text. */
    val endOffset: Int,
)

/**
 * In-process Kotlin source analysis backed by the embedded Kotlin compiler's PSI.
 *
 * This is the parser-level foundation (Phase 1): it builds a [KtFile] from source
 * text and exposes syntax errors and in-file declarations without semantic
 * resolution. Classpath-aware, type-aware analysis is layered on top later via
 * the Kotlin Analysis API.
 *
 * The underlying IntelliJ core is not thread-safe, so all PSI access is
 * serialized.
 */
public class KotlinPsiAnalyzer : Disposable {
    private val parentDisposable = Disposer.newDisposable("KotlinPsiAnalyzer")
    private val lock = Any()

    // KotlinCoreEnvironment remains the PSI entry point until the K2 Analysis API is wired in.
    @OptIn(CoreEnvironmentDeprecation::class)
    private val environment: KotlinCoreEnvironment by lazy {
        val configuration =
            CompilerConfiguration.create(messageCollector = MessageCollector.NONE).apply {
                put(CommonConfigurationKeys.MODULE_NAME, "jetaprog-kotlin-analysis")
            }
        KotlinCoreEnvironment.createForProduction(
            parentDisposable,
            configuration,
            EnvironmentConfigFiles.JVM_CONFIG_FILES,
        )
    }

    private val psiFactory: KtPsiFactory by lazy { KtPsiFactory(environment.project, markGenerated = false) }

    /**
     * Parses [text] and returns any syntax errors found by the parser.
     */
    public fun syntaxErrors(text: String): List<KotlinSyntaxError> =
        synchronized(lock) {
            val file = parse(text)
            PsiTreeUtil.collectElementsOfType(file, PsiErrorElement::class.java).map { error ->
                val range = error.textRange
                KotlinSyntaxError(
                    message = error.errorDescription,
                    startOffset = range.startOffset,
                    endOffset = range.endOffset.coerceAtLeast(range.startOffset + 1),
                )
            }
        }

    /**
     * Parses [text] and returns the named declarations it contains.
     */
    public fun declarations(text: String): List<KotlinDeclaration> =
        synchronized(lock) {
            val file = parse(text)
            PsiTreeUtil
                .collectElementsOfType(file, KtNamedDeclaration::class.java)
                .mapNotNull { declaration ->
                    val name = declaration.name ?: return@mapNotNull null
                    KotlinDeclaration(
                        name = name,
                        kind = declaration.symbolKind(),
                        typeName = declaration.declaredTypeName(),
                        signature = (declaration as? KtNamedFunction)?.valueParameterList?.text?.trim(),
                    )
                }.distinctBy { it.name to it.kind }
        }

    private fun parse(text: String): KtFile = psiFactory.createFile("analysis.kt", text)

    private fun KtNamedDeclaration.declaredTypeName(): String? =
        when (this) {
            is KtProperty -> {
                typeReference?.text?.trim() ?: initializer?.inferLiteralType()
            }

            is KtParameter -> {
                typeReference?.text?.trim()
            }

            is KtNamedFunction -> {
                typeReference?.text?.trim()
                    ?: if (!hasBlockBody()) bodyExpression?.inferLiteralType() else null
            }

            is KtObjectDeclaration -> {
                name
            }

            else -> {
                null
            }
        }

    private fun KtExpression.inferLiteralType(): String? =
        when (this) {
            is KtStringTemplateExpression -> "String"
            is KtConstantExpression -> inferConstantLiteralType(text.trim())
            else -> null
        }

    private fun inferConstantLiteralType(literal: String): String? =
        when {
            literal == "true" || literal == "false" -> "Boolean"
            literal.startsWith('\'') && literal.endsWith('\'') -> "Char"
            literal.endsWith('L') || literal.endsWith('l') -> "Long"
            literal.endsWith('F') || literal.endsWith('f') -> "Float"
            literal.contains('.') && literal.replace("_", "").toDoubleOrNull() != null -> "Double"
            literal.replace("_", "").toIntOrNull() != null -> "Int"
            else -> null
        }

    private fun KtNamedDeclaration.symbolKind(): KotlinSymbolKind =
        when (this) {
            is KtNamedFunction -> KotlinSymbolKind.FUNCTION
            is KtClass -> if (isInterface()) KotlinSymbolKind.INTERFACE else KotlinSymbolKind.CLASS
            is KtObjectDeclaration -> KotlinSymbolKind.OBJECT
            is KtParameter -> KotlinSymbolKind.PARAMETER
            is KtProperty -> KotlinSymbolKind.PROPERTY
            else -> KotlinSymbolKind.OTHER
        }

    override fun dispose() {
        Disposer.dispose(parentDisposable)
    }
}
