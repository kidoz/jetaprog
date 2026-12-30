package su.kidoz.jetaprog.plugins.kotlin.analysis

import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.analysis.api.standalone.buildStandaloneAnalysisAPISession
import org.jetbrains.kotlin.platform.jvm.JvmPlatforms
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtExpression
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
 * Syntax and declaration requests need no project classpath or semantic session.
 * The underlying IntelliJ core is not thread-safe, so all PSI access is
 * serialized.
 */
public class KotlinPsiAnalyzer : Disposable {
    private val parentDisposable = Disposer.newDisposable("KotlinPsiAnalyzer")
    private val lock = Any()

    private val psiFactory: KtPsiFactory by lazy {
        val session =
            buildStandaloneAnalysisAPISession(parentDisposable) {
                buildKtModuleProvider { platform = JvmPlatforms.defaultJvmPlatform }
            }
        KtPsiFactory(session.project, markGenerated = false)
    }

    /**
     * Parses [text] as a Kotlin source file or a [script] that accepts top-level statements.
     */
    public fun syntaxErrors(
        text: String,
        script: Boolean = false,
    ): List<KotlinSyntaxError> =
        synchronized(lock) {
            val source = KotlinSource(text)
            val file = psiFactory.createFile(if (script) "analysis.kts" else "analysis.kt", source.text)
            PsiTreeUtil.collectElementsOfType(file, PsiErrorElement::class.java).map { error ->
                val range = error.textRange
                KotlinSyntaxError(
                    message = error.errorDescription,
                    startOffset = source.originalOffset(range.startOffset),
                    endOffset = source.originalOffset(range.endOffset.coerceAtLeast(range.startOffset + 1)),
                )
            }
        }

    /**
     * Parses [text] and returns the named declarations it contains.
     */
    public fun declarations(text: String): List<KotlinDeclaration> =
        synchronized(lock) {
            val file = psiFactory.createFile("analysis.kt", KotlinSource(text).text)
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
