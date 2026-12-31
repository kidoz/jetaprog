package su.kidoz.jetaprog.plugins.support

import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lsp.protocol.LspCompletionItem
import su.kidoz.jetaprog.lsp.protocol.LspCompletionItemKind
import su.kidoz.jetaprog.lsp.protocol.LspCompletionItemLabelDetails
import su.kidoz.jetaprog.lsp.protocol.LspDiagnostic
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspSignatureHelp
import su.kidoz.jetaprog.lsp.protocol.LspSignatureInformation
import kotlin.test.Test
import kotlin.test.assertEquals

class LspTypeConvertersTest {
    @Test
    fun selectedOverloadCanOverrideTheSharedParameterIndex() {
        val help =
            LspSignatureHelp(
                signatures =
                    listOf(
                        LspSignatureInformation("f(x)"),
                        LspSignatureInformation("f(x, y)", activeParameter = 1),
                    ),
                activeSignature = 1,
                activeParameter = 0,
            )
        assertEquals(1, help.toSignatureHelp().activeParameter)
        assertEquals(0, help.copy(activeSignature = 0).toSignatureHelp().activeParameter)
    }

    @Test
    fun lspPositionKeepsItsZeroBasedLineAndCharacter() {
        assertEquals(TextPosition(18, 9), LspPosition(line = 18, character = 9).toTextPosition())
    }

    @Test
    fun textPositionKeepsItsZeroBasedLineAndColumn() {
        assertEquals(LspPosition(line = 18, character = 9), TextPosition(18, 9).toLspPosition())
    }

    @Test
    fun documentStartConvertsInBothDirections() {
        assertEquals(TextPosition(0, 0), LspPosition(line = 0, character = 0).toTextPosition())
        assertEquals(LspPosition(line = 0, character = 0), TextPosition(0, 0).toLspPosition())
    }

    @Test
    fun rangeRoundTripsUnchanged() {
        val range = LspRange(LspPosition(line = 39, character = 35), LspPosition(line = 39, character = 46))

        assertEquals(TextRange(TextPosition(39, 35), TextPosition(39, 46)), range.toTextRange())
        assertEquals(range, range.toTextRange().toLspRange())
    }

    @Test
    fun diagnosticRangeLandsOnTheReportedText() {
        val diagnostic =
            LspDiagnostic(
                range = LspRange(LspPosition(line = 18, character = 9), LspPosition(line = 18, character = 13)),
                message = "Use of undeclared identifier 'core'",
            )

        val converted = diagnostic.toLanguageDiagnostic()

        assertEquals(TextPosition(18, 9), converted.range.start)
        assertEquals(TextPosition(18, 13), converted.range.end)
    }

    @Test
    fun completionItemCarriesItsTypeAndLabelDetails() {
        val lspItem =
            LspCompletionItem(
                label = "parse",
                labelDetails = LspCompletionItemLabelDetails(detail = "(input: String)", description = "Parser"),
                kind = LspCompletionItemKind.Method,
                detail = "fun parse(input: String): Int",
            )

        val converted = lspItem.toCompletionItem(providerId = "kotlin-ls")

        // The type comes from `detail`; `description` is the owning symbol and is not a type.
        assertEquals("Int", converted.returnTypeName)
        assertEquals("(input: String)", converted.tailText)
        assertEquals("kotlin-ls", converted.providerId)
    }

    @Test
    fun aDeprecatedCompletionItemCarriesTheTagThatSinksIt() {
        val deprecated =
            LspCompletionItem(
                label = "getInputStream",
                kind = LspCompletionItemKind.Method,
                deprecated = true,
            ).toCompletionItem()
        val current = LspCompletionItem(label = "readAllBytes", kind = LspCompletionItemKind.Method).toCompletionItem()

        assertEquals(listOf("deprecated"), deprecated.tags)
        assertEquals(emptyList(), current.tags)
    }

    @Test
    fun completionItemWithoutAParseableDetailHasNoType() {
        val converted =
            LspCompletionItem(
                label = "size",
                labelDetails = LspCompletionItemLabelDetails(detail = "()", description = "usize"),
                kind = LspCompletionItemKind.Method,
            ).toCompletionItem()

        assertEquals(null, converted.returnTypeName)
        assertEquals("()", converted.tailText)
    }

    @Test
    fun completionItemLabelDetailsSurviveTheResolveRoundTrip() {
        val lspItem =
            LspCompletionItem(
                label = "len",
                labelDetails = LspCompletionItemLabelDetails(detail = "()", description = "Foo"),
                kind = LspCompletionItemKind.Method,
                detail = "fn len(&self) -> usize",
                data = JsonPrimitive(7),
            )

        val roundTripped = lspItem.toCompletionItem(providerId = "rust-analyzer").toLspCompletionItem()

        assertEquals(lspItem, roundTripped)
    }
}
