package su.kidoz.jetaprog.lint.providers

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.XMLReader
import org.xml.sax.ext.DefaultHandler2
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory

/** Offline well-formedness and namespace checks for XML documents. */
public class XmlLintProvider :
    AbstractLintProvider(
        id = LanguageId.XML.value,
        name = "XML",
        languages = listOf(LanguageId.XML.value),
    ) {
    init {
        registerRule(XmlSyntaxRule())
    }
}

private const val MAX_XML_LENGTH = 1_000_000

private class XmlSyntaxRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of(LanguageId.XML.value, "syntax"),
            name = "XML syntax",
            description = "Checks XML well-formedness and namespace bindings without loading external resources",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.ERROR,
            languages = listOf(LanguageId.XML.value),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        // SVG, XSD and stylesheets also use the XML language ID.
        if (!context.uri.filePath().endsWith(".xml", ignoreCase = true)) return emptyList()
        val text = context.content
        if (text.length > MAX_XML_LENGTH) return incomplete("document exceeds $MAX_XML_LENGTH characters")

        val jobContext = currentCoroutineContext()
        jobContext.ensureActive()
        val input =
            object : StringReader(text.removePrefix("\uFEFF")) {
                override fun read(
                    buffer: CharArray,
                    offset: Int,
                    length: Int,
                ): Int {
                    jobContext.ensureActive()
                    return super.read(buffer, offset, length)
                }
            }
        val handler = XmlHandler()
        try {
            offlineReader(handler).parse(InputSource(input))
        } catch (error: SAXParseException) {
            val message = error.message ?: "Malformed XML"
            val range = errorRange(context, error)
            if (message.startsWith("JAXP000100")) return incomplete("parser resource limit reached", range)
            return listOf(createResult(message, range))
        } catch (_: ParserConfigurationException) {
            return incomplete("secure XML parser unavailable")
        } catch (_: SAXException) {
            return incomplete("offline parsing unavailable")
        }
        jobContext.ensureActive()
        if (handler.skippedExternal) return incomplete("external declarations or entities were skipped")
        return emptyList()
    }

    private fun incomplete(
        reason: String,
        range: TextRange = TextRange.Empty,
    ): List<LintResult> = listOf(createResult("XML check incomplete: $reason", range, LintSeverity.INFO))
}

// Never supply a base URI or fall back to a reader with weaker restrictions.
private fun offlineReader(handler: XmlHandler): XMLReader {
    val factory = SAXParserFactory.newDefaultNSInstance()
    factory.isValidating = false
    factory.isXIncludeAware = false
    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
    factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    return factory.newSAXParser().xmlReader.apply {
        setFeature(XMLConstants.USE_CATALOG, false)
        setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        setProperty("jdk.xml.maxElementDepth", "256")
        setProperty("jdk.xml.entityExpansionLimit", "1024")
        setProperty("jdk.xml.totalEntitySizeLimit", "65536")
        setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        setEntityResolver { _, _ -> throw SAXException("External XML resolution is disabled") }
        contentHandler = handler
        errorHandler = handler
    }
}

private class XmlHandler : DefaultHandler2() {
    var skippedExternal = false
        private set

    override fun startDTD(
        name: String,
        publicId: String?,
        systemId: String?,
    ) {
        if (systemId != null) skippedExternal = true
    }

    override fun skippedEntity(name: String) {
        skippedExternal = true
    }

    override fun error(exception: SAXParseException): Nothing = throw exception
}

// SAX reports a one-based cursor, sometimes just past the last character.
// Work on the actual line so CRLF and a stripped initial BOM preserve editor coordinates.
private fun errorRange(
    context: LintContext,
    error: SAXParseException,
): TextRange {
    val row = (error.lineNumber - 1).coerceIn(context.lines.indices)
    val line = context.lines[row]
    if (line.isEmpty()) return TextRange.at(TextPosition(row, 0))
    val bom = if (row == 0 && line.startsWith('\uFEFF')) 1 else 0
    val column = (error.columnNumber - 1 + bom).coerceIn(0, line.lastIndex)
    val opening = line.lastIndexOf('<', column)
    if (opening >= 0 && line.startsWith("</", opening)) {
        val start = opening + 2
        var end = start
        while (end < line.length && !line[end].isWhitespace() && line[end] !in "<>/") end++
        if (start < end && column in opening..end) return TextRange(TextPosition(row, start), TextPosition(row, end))
    }
    val start = if (column > 0 && line.hasSurrogatePairAt(column - 1)) column - 1 else column
    val end = start + if (line.hasSurrogatePairAt(start)) 2 else 1
    return TextRange(TextPosition(row, start), TextPosition(row, end))
}
