package su.kidoz.jetaprog.plugins.kotlin.analysis

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.analysis.api.diagnostics.KaSeverity
import org.jetbrains.kotlin.analysis.api.diagnostics.diagnostics
import org.jetbrains.kotlin.analysis.api.resolution.resolveSuccessfulSymbol
import org.jetbrains.kotlin.analysis.api.session.analyze
import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtPrefixExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtReturnExpression
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit
import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Files

private val standardLibrary get() =
    File(
        Unit::class.java.protectionDomain.codeSource.location
            .toURI(),
    ).path

/** Compile only the proposed, self-contained Kotlin sources. No project scripts or compiler plugins run. */
public fun compileKotlinPreview(sources: Map<String, String>): Boolean {
    val root = Files.createTempDirectory("jetaprog-kotlin-review").toFile()
    try {
        val inputs =
            sources.entries.mapIndexed { index, (name, text) ->
                val file = root.resolve(index.toString()).resolve(File(name).name)
                require(file.extension == "kt")
                file.parentFile.mkdirs()
                file.writeText(text)
                file.absolutePath
            }
        val options = listOf("-no-stdlib", "-no-reflect", "-classpath", standardLibrary, "-d", root.resolve("out").path)
        return PrintStream(OutputStream.nullOutputStream()).use {
            K2JVMCompiler().exec(it, *(options + inputs).toTypedArray()) == ExitCode.OK
        }
    } finally {
        root.deleteRecursively()
    }
}

/** Resolve the selected integer function and its call sites together in a fresh, in-memory K2 module. */
@OptIn(org.jetbrains.kotlin.analysis.api.KaExperimentalApi::class)
public fun kotlinIntegerActions(
    documents: List<TextDocument>,
    selection: TextRange,
): List<CodeAction> = kotlinIntegerActions(documents, selection, false)

/** Offer a move to the second document only when it was explicitly chosen as the destination. */
@OptIn(org.jetbrains.kotlin.analysis.api.KaExperimentalApi::class)
public fun kotlinIntegerActions(
    documents: List<TextDocument>,
    selection: TextRange,
    move: Boolean,
): List<CodeAction> {
    val buffers = documents.mapIndexed { i, document -> "Source$i.kt" to Buffer(document) }.toMap()
    return KotlinAnalysisSession(
        listOf(standardLibrary),
        emptyList(),
        buffers = buffers.mapValues { it.value.source.text },
    ).use { session ->
        val files = session.files
        val main = files.single { it.name == "Source0.kt" }
        val input = buffers.getValue(main.name)
        val start = input.source.normalizedOffset(input.document.offsetAt(selection.start))
        val end = input.source.normalizedOffset(input.document.offsetAt(selection.end))
        val leaf = main.findElementAt(start) ?: return emptyList()
        val method = PsiTreeUtil.getParentOfType(leaf, KtNamedFunction::class.java) ?: return emptyList()
        if (method.typeReference?.text != "Int") return emptyList()
        val body = method.bodyBlockExpression ?: return emptyList()
        val returned = body.statements.lastOrNull() as? KtReturnExpression ?: return emptyList()
        val expression = returned.returnedExpression ?: return emptyList()
        val references = mutableMapOf<KtNameReferenceExpression, PsiElement?>()
        for (file in files) {
            val valid =
                analyze(file) {
                    for (ref in PsiTreeUtil.findChildrenOfType(file, KtNameReferenceExpression::class.java)) {
                        references[ref] = ref.resolveSuccessfulSymbol()?.psi
                    }
                    file.diagnostics().none { it.severity == KaSeverity.ERROR }
                }
            if (!valid) return emptyList()
        }
        val query = KotlinSelection(input, start, end, method, returned, references)
        when {
            body.statements.size == 2 -> {
                query.local(body.statements.first() as? KtProperty, expression)
            }

            body.statements.size != 1 -> {
                emptyList()
            }

            else -> {
                query
                    .function(expression, buffers, if (move) files.singleOrNull { it.name == "Source1.kt" } else null)
            }
        }
    }
}

private class Buffer(
    val document: TextDocument,
) {
    val source = KotlinSource(document.getText())

    fun edit(
        from: Int,
        to: Int,
        text: String,
    ): TextEdit {
        val start = document.positionAt(source.originalOffset(from))
        val end = document.positionAt(source.originalOffset(to))
        val replacement = if ("\r\n" in document.getText()) text.replace("\n", "\r\n") else text
        return TextEdit(TextRange(start, end), replacement)
    }
}

// Moving only closed integer arithmetic preserves evaluation order and cannot discard a side effect.
private fun KtExpression?.constant(parameters: Set<String> = emptySet()): Boolean =
    when (this) {
        is KtNameReferenceExpression -> {
            text in parameters
        }

        is KtPrefixExpression -> {
            operationToken in setOf(KtTokens.PLUS, KtTokens.MINUS) && baseExpression.constant(parameters)
        }

        is KtConstantExpression -> {
            text.toIntOrNull() != null
        }

        is KtParenthesizedExpression -> {
            expression.constant(parameters)
        }

        is KtBinaryExpression -> {
            operationToken in setOf(KtTokens.PLUS, KtTokens.MINUS, KtTokens.MUL) && left.constant(parameters) &&
                right.constant(parameters)
        }

        else -> {
            false
        }
    }

private class KotlinSelection(
    val input: Buffer,
    val start: Int,
    val end: Int,
    val method: KtNamedFunction,
    val returned: KtReturnExpression,
    val references: Map<KtNameReferenceExpression, PsiElement?>,
) {
    private val uri = input.document.uri.value

    private fun selected(node: PsiElement?): Boolean {
        val range = node?.textRange ?: return false
        return start in range.startOffset until range.endOffset &&
            (start == end || (start == range.startOffset && end == range.endOffset))
    }

    private fun action(
        title: String,
        kind: CodeActionKind,
        vararg edits: TextEdit,
    ): CodeAction = CodeAction(title, kind, edit = WorkspaceEdit(mapOf(uri to edits.toList())))

    fun local(
        property: KtProperty?,
        value: KtExpression,
    ): List<CodeAction> {
        val initial = property?.initializer ?: return emptyList()
        if (property.isVar || !initial.constant() ||
            property.typeReference?.text?.let { it != "Int" } == true
        ) {
            return emptyList()
        }
        val direct = value is KtNameReferenceExpression && references[value] == property
        if (!selected(property.nameIdentifier) && !(direct && selected(value))) return emptyList()
        val gap = input.source.text.substring(property.textRange.endOffset, returned.textRange.startOffset)
        if (gap.any { !it.isWhitespace() && it != ';' }) return emptyList()
        val remove = input.edit(property.textRange.startOffset, returned.textRange.startOffset, "")
        if (direct) {
            val inline = input.edit(value.textRange.startOffset, value.textRange.endOffset, initial.text)
            return listOf(action("Inline local ${property.name}", CodeActionKind.InlineVariable, remove, inline))
        }
        if (!value.constant() || property in references.values) return emptyList()
        return listOf(action("Delete unused local ${property.name}", CodeActionKind.SafeDelete, remove))
    }

    fun function(
        value: KtExpression,
        buffers: Map<String, Buffer>,
        destination: KtFile?,
    ): List<CodeAction> =
        buildList {
            val params = method.valueParameters
            if (params.any { it.typeReference?.text != "Int" || it.isVarArg } ||
                !value.constant(params.mapNotNull { it.nameIdentifier?.text }.toSet())
            ) {
                return@buildList
            }
            addAll(extract(value))
            if (params.size == 1 && value.constant()) addAll(signature(buffers))
            if (!selected(method.nameIdentifier) || method.receiverTypeReference != null ||
                method.typeParameters.isNotEmpty() || method.annotationEntries.isNotEmpty()
            ) {
                return@buildList
            }
            contract()?.let(::add)
            if (params.isNotEmpty()) return@buildList
            introduce(value, buffers)?.let(::add)
            if (destination != null) relocate(destination, buffers.getValue(destination.name))?.let(::add)
        }

    private fun contract(): CodeAction? {
        val owner = method.parent.parent as? KtClass ?: return null
        val name = owner.nameIdentifier?.text ?: return null
        val body = owner.body ?: return null
        if (owner.parent !is KtFile || owner.isInterface() || owner.isEnum() || owner.isAnnotation() ||
            owner.superTypeListEntries.isNotEmpty() || owner.typeParameters.isNotEmpty() ||
            method.modifierList != null || "${name}Contract" in input.source.text || '`' in name
        ) {
            return null
        }
        val args = method.valueParameters.joinToString { "${it.nameIdentifier?.text}: Int" }
        val at = body.textRange.startOffset
        val end = owner.textRange.endOffset
        val start = method.textRange.startOffset
        val api = "\n\ninterface ${name}Contract { fun ${method.nameIdentifier?.text}($args): Int }\n"
        return action(
            "Extract interface ${name}Contract",
            CodeActionKind.ExtractInterface,
            input.edit(at, at, ": ${name}Contract "),
            input.edit(start, start, "override "),
            input.edit(end, end, api),
        )
    }

    private fun relocate(
        destination: KtFile,
        target: Buffer,
    ): CodeAction? {
        val original = method.containingKtFile
        if (method.parent !is KtFile || !method.hasModifier(KtTokens.INTERNAL_KEYWORD) ||
            original.packageFqName != destination.packageFqName ||
            listOf(original, destination).any { file ->
                file.fileAnnotationList != null || file.declarations.any { it !is KtNamedFunction }
            } || destination.declarations.any { it.name == method.name } ||
            method.docComment != null || method.modifierList?.text != "internal"
        ) {
            return null
        }
        val remove = input.edit(method.textRange.startOffset, method.textRange.endOffset, "")
        val at = target.source.text.length
        val insert = target.edit(at, at, "\n\n${method.text}\n")
        val edits = mapOf(uri to listOf(remove), target.document.uri.value to listOf(insert))
        return CodeAction(
            "Move ${method.name} to ${target.document.uri.value.substringAfterLast('/')}",
            CodeActionKind.MoveSymbol,
            edit = WorkspaceEdit(edits),
        )
    }

    private fun introduce(
        expression: KtExpression,
        buffers: Map<String, Buffer>,
    ): CodeAction? {
        val params = method.valueParameterList ?: return null
        if (!method.hasModifier(KtTokens.PRIVATE_KEYWORD) &&
            !(buffers.size > 1 && method.hasModifier(KtTokens.INTERNAL_KEYWORD) && method.parent is KtFile)
        ) {
            return null
        }
        if (method.parent.children
                .filterIsInstance<KtNamedFunction>()
                .count { it.name == method.name } !=
            1
        ) {
            return null
        }
        val at = params.textRange.endOffset - 1
        val changes =
            mutableMapOf(
                uri to
                    mutableListOf(
                        input.edit(at, at, "value: Int"),
                        input.edit(expression.textRange.startOffset, expression.textRange.endOffset, "value"),
                    ),
            )
        val sites = references.filterValues { it == method }.keys
        if (sites.size !in 1..100) return null
        for (ref in sites) {
            val call = ref.parent as? KtCallExpression ?: return null
            val args = call.valueArgumentList ?: return null
            if (call.calleeExpression != ref || call.valueArguments.isNotEmpty()) return null
            val file = buffers.getValue(ref.containingFile.name)
            val end = args.textRange.endOffset - 1
            changes.getOrPut(file.document.uri.value) { mutableListOf() }.add(file.edit(end, end, expression.text))
        }
        return CodeAction("Introduce parameter value", CodeActionKind.IntroduceParameter, edit = WorkspaceEdit(changes))
    }

    private fun extract(value: KtExpression): List<CodeAction> =
        buildList {
            if (!selected(value)) return@buildList
            val text = input.source.text
            val from = value.textRange.startOffset
            val to = value.textRange.endOffset
            if ("extractedValue" !in text) {
                val local =
                    input
                        .edit(
                            returned.textRange.startOffset,
                            to,
                            "val extractedValue = ${value.text}; return extractedValue",
                        )
                add(action("Extract local extractedValue", CodeActionKind.ExtractVariable, local))
            }
            if ("extractedMethod" in text || method.parent !is KtClassBody ||
                method.hasModifier(KtTokens.INLINE_KEYWORD)
            ) {
                return@buildList
            }
            val offset = method.textRange.endOffset
            val indent =
                text.substring(0, method.textRange.startOffset).substringAfterLast('\n').takeWhile { it.isWhitespace() }
            val params = method.valueParameters.joinToString { "${it.nameIdentifier?.text}: Int" }
            val args = method.valueParameters.joinToString { it.nameIdentifier!!.text }
            val helper =
                input.edit(offset, offset, "\n\n${indent}private fun extractedMethod($params): Int = ${value.text}\n")
            add(
                action(
                    "Extract function extractedMethod",
                    CodeActionKind.ExtractMethod,
                    input.edit(from, to, "extractedMethod($args)"),
                    helper,
                ),
            )
        }

    fun signature(buffers: Map<String, Buffer>): List<CodeAction> {
        val param = method.valueParameters.singleOrNull() ?: return emptyList()
        if (!selected(param.nameIdentifier) && !selected(method.nameIdentifier)) return emptyList()
        if (!method.hasModifier(KtTokens.PRIVATE_KEYWORD) &&
            !(buffers.size > 1 && method.hasModifier(KtTokens.INTERNAL_KEYWORD) && method.parent is KtFile)
        ) {
            return emptyList()
        }
        if (param.typeReference?.text != "Int" || param.hasDefaultValue() || param.isVarArg ||
            method.receiverTypeReference != null
        ) {
            return emptyList()
        }
        val name = method.name ?: return emptyList()
        if (name.startsWith("get") || name.startsWith("is") ||
            name in setOf("hashCode", "toString", "wait", "notify", "notifyAll", "getClass", "clone", "finalize")
        ) {
            return emptyList()
        }
        if (method.parent.children
                .filterIsInstance<KtNamedFunction>()
                .any { it.name == name && it.valueParameters.isEmpty() }
        ) {
            return emptyList()
        }
        val changes =
            mutableMapOf(uri to mutableListOf(input.edit(param.textRange.startOffset, param.textRange.endOffset, "")))
        val sites = references.filterValues { it == method }.keys
        if (sites.size !in 1..100) return emptyList()
        for (ref in sites) {
            val call = ref.parent as? KtCallExpression ?: return emptyList()
            val arg = call.valueArguments.singleOrNull() ?: return emptyList()
            if (call.calleeExpression != ref || !arg.getArgumentExpression().constant()) return emptyList()
            val file = buffers.getValue(ref.containingFile.name)
            val span = arg.asElement().textRange
            changes
                .getOrPut(file.document.uri.value) { mutableListOf() }
                .add(file.edit(span.startOffset, span.endOffset, ""))
        }
        return listOf(
            CodeAction(
                "Remove unused parameter ${param.name} from $name",
                CodeActionKind.ChangeSignature,
                edit = WorkspaceEdit(changes),
            ),
        )
    }
}
