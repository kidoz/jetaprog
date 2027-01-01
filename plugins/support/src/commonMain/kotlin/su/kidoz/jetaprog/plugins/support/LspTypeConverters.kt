package su.kidoz.jetaprog.plugins.support

import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.common.completion.CompletionTypeExtractor
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.lsp.protocol.LspCodeAction
import su.kidoz.jetaprog.lsp.protocol.LspCompletionItem
import su.kidoz.jetaprog.lsp.protocol.LspCompletionItemKind
import su.kidoz.jetaprog.lsp.protocol.LspCompletionList
import su.kidoz.jetaprog.lsp.protocol.LspDiagnostic
import su.kidoz.jetaprog.lsp.protocol.LspDiagnosticSeverity
import su.kidoz.jetaprog.lsp.protocol.LspHover
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspParameterInformation
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspSignatureHelp
import su.kidoz.jetaprog.lsp.protocol.LspSignatureInformation
import su.kidoz.jetaprog.lsp.protocol.LspSymbolKind
import su.kidoz.jetaprog.lsp.protocol.LspTextEdit
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.plugins.api.language.CompletionItem
import su.kidoz.jetaprog.plugins.api.language.CompletionItemKind
import su.kidoz.jetaprog.plugins.api.language.CompletionList
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.language.ParameterInformation
import su.kidoz.jetaprog.plugins.api.language.SignatureHelp
import su.kidoz.jetaprog.plugins.api.language.SignatureInformation
import su.kidoz.jetaprog.plugins.api.language.TextEditData
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.LanguageDiagnostic
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit

/**
 * Convert LSP Position to JetaProg TextPosition. Both are zero-based, so the
 * line and character carry over unchanged.
 */
public fun LspPosition.toTextPosition(): TextPosition = TextPosition(line, character)

/**
 * Convert JetaProg TextPosition to LSP Position. Both are zero-based, so the
 * line and column carry over unchanged.
 */
public fun TextPosition.toLspPosition(): LspPosition = LspPosition(line, column)

/**
 * Convert LSP Range to JetaProg TextRange.
 */
public fun LspRange.toTextRange(): TextRange =
    TextRange(
        start.toTextPosition(),
        end.toTextPosition(),
    )

/**
 * Convert JetaProg TextRange to LSP Range.
 */
public fun TextRange.toLspRange(): LspRange =
    LspRange(
        start.toLspPosition(),
        end.toLspPosition(),
    )

/**
 * Convert LSP Location to JetaProg Location.
 */
public fun LspLocation.toLocation(): Location =
    Location(
        uri = uri,
        range = range.toTextRange(),
        containerName = containerName,
    )

/**
 * Convert JetaProg Location to LSP Location.
 */
public fun Location.toLspLocation(): LspLocation =
    LspLocation(
        uri = uri,
        range = range.toLspRange(),
    )

/**
 * Convert LSP Completion Item Kind to JetaProg CompletionItemKind.
 */
public fun LspCompletionItemKind.toCompletionItemKind(): CompletionItemKind =
    when (this) {
        LspCompletionItemKind.Text -> CompletionItemKind.Text
        LspCompletionItemKind.Method -> CompletionItemKind.Method
        LspCompletionItemKind.Function -> CompletionItemKind.Function
        LspCompletionItemKind.Constructor -> CompletionItemKind.Constructor
        LspCompletionItemKind.Field -> CompletionItemKind.Field
        LspCompletionItemKind.Variable -> CompletionItemKind.Variable
        LspCompletionItemKind.Class -> CompletionItemKind.Class
        LspCompletionItemKind.Interface -> CompletionItemKind.Interface
        LspCompletionItemKind.Module -> CompletionItemKind.Module
        LspCompletionItemKind.Property -> CompletionItemKind.Property
        LspCompletionItemKind.Unit -> CompletionItemKind.Unit
        LspCompletionItemKind.Value -> CompletionItemKind.Value
        LspCompletionItemKind.Enum -> CompletionItemKind.Enum
        LspCompletionItemKind.Keyword -> CompletionItemKind.Keyword
        LspCompletionItemKind.Snippet -> CompletionItemKind.Snippet
        LspCompletionItemKind.Color -> CompletionItemKind.Color
        LspCompletionItemKind.File -> CompletionItemKind.File
        LspCompletionItemKind.Reference -> CompletionItemKind.Reference
        LspCompletionItemKind.Folder -> CompletionItemKind.Folder
        LspCompletionItemKind.EnumMember -> CompletionItemKind.EnumMember
        LspCompletionItemKind.Constant -> CompletionItemKind.Constant
        LspCompletionItemKind.Struct -> CompletionItemKind.Struct
        LspCompletionItemKind.Event -> CompletionItemKind.Event
        LspCompletionItemKind.Operator -> CompletionItemKind.Operator
        LspCompletionItemKind.TypeParameter -> CompletionItemKind.TypeParameter
    }

/**
 * Convert JetaProg CompletionItemKind to LSP Completion Item Kind.
 */
public fun CompletionItemKind.toLspCompletionItemKind(): LspCompletionItemKind =
    when (this) {
        CompletionItemKind.Text -> LspCompletionItemKind.Text
        CompletionItemKind.Method -> LspCompletionItemKind.Method
        CompletionItemKind.Function -> LspCompletionItemKind.Function
        CompletionItemKind.Constructor -> LspCompletionItemKind.Constructor
        CompletionItemKind.Field -> LspCompletionItemKind.Field
        CompletionItemKind.Variable -> LspCompletionItemKind.Variable
        CompletionItemKind.Class -> LspCompletionItemKind.Class
        CompletionItemKind.Interface -> LspCompletionItemKind.Interface
        CompletionItemKind.Module -> LspCompletionItemKind.Module
        CompletionItemKind.Property -> LspCompletionItemKind.Property
        CompletionItemKind.Unit -> LspCompletionItemKind.Unit
        CompletionItemKind.Value -> LspCompletionItemKind.Value
        CompletionItemKind.Enum -> LspCompletionItemKind.Enum
        CompletionItemKind.Keyword -> LspCompletionItemKind.Keyword
        CompletionItemKind.Snippet -> LspCompletionItemKind.Snippet
        CompletionItemKind.Color -> LspCompletionItemKind.Color
        CompletionItemKind.File -> LspCompletionItemKind.File
        CompletionItemKind.Reference -> LspCompletionItemKind.Reference
        CompletionItemKind.Folder -> LspCompletionItemKind.Folder
        CompletionItemKind.EnumMember -> LspCompletionItemKind.EnumMember
        CompletionItemKind.Constant -> LspCompletionItemKind.Constant
        CompletionItemKind.Struct -> LspCompletionItemKind.Struct
        CompletionItemKind.Event -> LspCompletionItemKind.Event
        CompletionItemKind.Operator -> LspCompletionItemKind.Operator
        CompletionItemKind.TypeParameter -> LspCompletionItemKind.TypeParameter
    }

/** Serializes items for `completionItem/resolve`, which must receive the item as sent. */
private val resolveJson =
    Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }

/**
 * Convert LSP Completion Item to JetaProg CompletionItem.
 *
 * @param providerId name of the server that can resolve the item lazily, when it can.
 */
public fun LspCompletionItem.toCompletionItem(providerId: String? = null): CompletionItem {
    // Servers spell an item's type into `detail` in language-specific shapes; read it
    // once here so smart completion can filter by the expected type.
    val typeName = CompletionTypeExtractor.extractFromDetail(detail)
    return CompletionItem(
        label = label,
        kind = kind?.toCompletionItemKind() ?: CompletionItemKind.Text,
        detail = detail,
        documentation = documentation?.value,
        // The edit's text is authoritative: servers use it for qualified names and
        // re-exports, where insertText or the label would put the wrong thing in.
        insertText = textEdit?.newText ?: insertText ?: label,
        insertTextIsSnippet = insertTextFormat == 2,
        filterText = filterText ?: label,
        sortText = sortText,
        preselect = preselect ?: false,
        // Ranking sinks deprecated items, and a server announces them with this flag.
        tags = listOfNotNull("deprecated".takeIf { deprecated == true }),
        range = textEdit?.insert?.toTextRange(),
        replaceRange = textEdit?.replace?.toTextRange(),
        additionalTextEdits = additionalTextEdits?.map { it.toTextEditData() } ?: emptyList(),
        tailText = labelDetails?.detail?.takeIf { it.isNotBlank() },
        containerTypeName =
            labelDetails?.description?.trim()?.takeIf {
                providerId == "roslyn-language-server" &&
                    it.isNotEmpty()
            },
        returnTypeName = typeName,
        providerId = providerId,
        resolveData = providerId?.let { resolveJson.encodeToString(LspCompletionItem.serializer(), this) },
    )
}

/** Restores the item a server sent, for `completionItem/resolve`. */
public fun CompletionItem.toLspCompletionItem(): LspCompletionItem? =
    resolveData?.let { data ->
        runCatching { resolveJson.decodeFromString(LspCompletionItem.serializer(), data) }.getOrNull()
    }

/**
 * Convert LSP Text Edit to JetaProg TextEditData.
 */
public fun LspTextEdit.toTextEditData(): TextEditData =
    TextEditData(
        range = range.toTextRange(),
        newText = newText,
    )

/**
 * Convert LSP Completion List to JetaProg CompletionList.
 */
public fun LspCompletionList.toCompletionList(providerId: String? = null): CompletionList =
    CompletionList(
        items = items.map { it.toCompletionItem(providerId) },
        isIncomplete = isIncomplete,
    )

/**
 * Convert LSP Hover to JetaProg Hover.
 */
public fun LspHover.toHover(): Hover =
    Hover(
        contents =
            listOf(
                when (contents.kind) {
                    "markdown" -> MarkedString.Markdown(contents.value)
                    else -> MarkedString.Code(language = "text", value = contents.value)
                },
            ),
        range = range?.toTextRange(),
    )

// ============================================================================
// Signature Help Converters
// ============================================================================

/**
 * Convert LSP Signature Help to JetaProg SignatureHelp.
 */
public fun LspSignatureHelp.toSignatureHelp(): SignatureHelp =
    SignatureHelp(
        signatures = signatures.map { it.toSignatureInformation() },
        activeSignature = activeSignature ?: 0,
        activeParameter = signatures.getOrNull(activeSignature ?: 0)?.activeParameter ?: activeParameter ?: 0,
    )

/**
 * Convert LSP Signature Information to JetaProg SignatureInformation.
 */
public fun LspSignatureInformation.toSignatureInformation(): SignatureInformation =
    SignatureInformation(
        label = label,
        documentation = documentation?.value,
        parameters = parameters?.map { it.toParameterInformation(label) } ?: emptyList(),
    )

/**
 * Convert LSP Parameter Information to JetaProg ParameterInformation.
 *
 * @param signatureLabel the enclosing signature's label, which offset-pair parameter
 * labels address.
 */
public fun LspParameterInformation.toParameterInformation(signatureLabel: String): ParameterInformation =
    ParameterInformation(
        label = label.resolve(signatureLabel),
        documentation = documentation?.value,
    )

/**
 * Convert LSP Text Edit to JetaProg TextEdit.
 */
public fun LspTextEdit.toTextEdit(): TextEdit =
    TextEdit(
        range = range.toTextRange(),
        newText = newText,
    )

/**
 * Convert JetaProg TextEdit to LSP Text Edit.
 */
public fun TextEdit.toLspTextEdit(): LspTextEdit =
    LspTextEdit(
        range = range.toLspRange(),
        newText = newText,
    )

/**
 * Convert LSP Diagnostic Severity to JetaProg DiagnosticSeverity.
 */
public fun LspDiagnosticSeverity.toDiagnosticSeverity(): DiagnosticSeverity =
    when (this) {
        LspDiagnosticSeverity.Error -> DiagnosticSeverity.ERROR
        LspDiagnosticSeverity.Warning -> DiagnosticSeverity.WARNING
        LspDiagnosticSeverity.Information -> DiagnosticSeverity.INFORMATION
        LspDiagnosticSeverity.Hint -> DiagnosticSeverity.HINT
    }

/**
 * Convert LSP Diagnostic to JetaProg LanguageDiagnostic.
 */
public fun LspDiagnostic.toLanguageDiagnostic(): LanguageDiagnostic =
    LanguageDiagnostic(
        range = range.toTextRange(),
        message = message,
        severity = severity?.toDiagnosticSeverity() ?: DiagnosticSeverity.ERROR,
        code = code,
        source = source,
    )

/** Keep all text edits and their preconditions when converting a server action. */
internal fun LspWorkspaceEdit.toWorkspaceEdit(): WorkspaceEdit {
    val result = mutableMapOf<String, List<TextEdit>>()
    val versions = mutableMapOf<String, Int>()
    for ((uri, edits) in changes.orEmpty()) {
        result[uri] = edits.map { it.toTextEdit() }
    }
    for (change in documentChanges.orEmpty()) {
        val document = change.textDocument
        require(document.uri !in result) { "Ambiguous edits for ${document.uri}" }
        result[document.uri] = change.edits.map { it.toTextEdit() }
        document.version?.let { versions[document.uri] = it }
    }
    return WorkspaceEdit(result, versions)
}

// Some servers specialize a kind further, for example refactor.extract.function.local.
// Preserve specific types before considering broad kinds and localized titles.
private val actionKinds =
    mapOf(
        "refactor" to CodeActionKind.Refactor,
        "refactor.extract" to CodeActionKind.RefactorExtract,
        "refactor.inline" to CodeActionKind.RefactorInline,
        "refactor.rewrite" to CodeActionKind.RefactorRewrite,
        "refactor.extract.function" to CodeActionKind.ExtractMethod,
        "refactor.extract.method" to CodeActionKind.ExtractMethod,
        "refactor.extract.variable" to CodeActionKind.ExtractVariable,
        "refactor.extract.local" to CodeActionKind.ExtractVariable,
        "refactor.inline.variable" to CodeActionKind.InlineVariable,
        "refactor.inline.local" to CodeActionKind.InlineVariable,
        "refactor.changeSignature" to CodeActionKind.ChangeSignature,
        "refactor.rewrite.changeSignature" to CodeActionKind.ChangeSignature,
        "refactor.extractInterface" to CodeActionKind.ExtractInterface,
        "refactor.moveSymbol" to CodeActionKind.MoveSymbol,
        "refactor.introduceParameter" to CodeActionKind.IntroduceParameter,
        "refactor.safeDelete" to CodeActionKind.SafeDelete,
        "refactor.rewrite.safeDelete" to CodeActionKind.SafeDelete,
        "source" to CodeActionKind.Source,
        "source.organizeImports" to CodeActionKind.SourceOrganizeImports,
        "source.fixAll" to CodeActionKind.SourceFixAll,
    )

private fun String?.actionKind(): CodeActionKind {
    actionKinds[this]?.let { return it }
    if (this == null || !startsWith("refactor.")) return CodeActionKind.QuickFix
    return actionKinds.entries
        .filter { startsWith(it.key + ".") }
        .maxByOrNull { it.key.length }
        ?.value ?: CodeActionKind.Refactor
}

/** Convert the provider kind and preserve the original localized title. */
public fun LspCodeAction.toCodeAction(): CodeAction =
    CodeAction(
        title = title,
        kind = kind.actionKind(),
        diagnostics = diagnostics?.map { it.toLanguageDiagnostic() } ?: emptyList(),
        edit = edit?.toWorkspaceEdit(),
        isPreferred = isPreferred ?: false,
    )

/**
 * Convert LSP Symbol Kind to string for display.
 */
public fun LspSymbolKind.toDisplayName(): String =
    when (this) {
        LspSymbolKind.File -> "File"
        LspSymbolKind.Module -> "Module"
        LspSymbolKind.Namespace -> "Namespace"
        LspSymbolKind.Package -> "Package"
        LspSymbolKind.Class -> "Class"
        LspSymbolKind.Method -> "Method"
        LspSymbolKind.Property -> "Property"
        LspSymbolKind.Field -> "Field"
        LspSymbolKind.Constructor -> "Constructor"
        LspSymbolKind.Enum -> "Enum"
        LspSymbolKind.Interface -> "Interface"
        LspSymbolKind.Function -> "Function"
        LspSymbolKind.Variable -> "Variable"
        LspSymbolKind.Constant -> "Constant"
        LspSymbolKind.String -> "String"
        LspSymbolKind.Number -> "Number"
        LspSymbolKind.Boolean -> "Boolean"
        LspSymbolKind.Array -> "Array"
        LspSymbolKind.Object -> "Object"
        LspSymbolKind.Key -> "Key"
        LspSymbolKind.Null -> "Null"
        LspSymbolKind.EnumMember -> "Enum Member"
        LspSymbolKind.Struct -> "Struct"
        LspSymbolKind.Event -> "Event"
        LspSymbolKind.Operator -> "Operator"
        LspSymbolKind.TypeParameter -> "Type Parameter"
    }
