package su.kidoz.jetaprog.lint.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.config.RuleOverride
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.engine.LintInput
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.LintProviderRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class XmlLintProviderTest {
    private val engine = DefaultLintEngine()
    private val provider = XmlLintProvider()
    private val config = LintConfiguration()
    private val input = LintInput("file:///p/pom.xml", "xml", "<project><name></project>")

    init {
        LintProviderRegistry(engine).register(provider)
    }

    private suspend fun checkXml(text: String) = engine.lint(input.copy(content = text), config).results

    @Test
    fun reportsOnlyOneErrorForMalformedOrNamespaceInvalidDocuments() =
        runTest {
            for (text in listOf(
                "",
                "<r>",
                "<r a='1' a='2'/>",
                "<r/> <second/>",
                "<p:r/>",
                "<r a=unquoted/>",
                "<r>&</r>",
                "<r>&#xZZ;</r>",
                "<r>&unknown;</r>",
                "<r><!--",
                "<r><a></b></c>",
                "<r xmlns:a='urn:n' xmlns:b='urn:n' a:x='1' b:x='2'/>",
            )) {
                val issue = checkXml(text).single()
                assertEquals("xml/syntax", issue.ruleId.value)
                assertEquals(LintSeverity.ERROR, issue.severity, text)
                assertTrue(issue.message.isNotBlank())
                val lines = text.lines()
                for (pos in listOf(issue.range.start, issue.range.end)) {
                    assertTrue(pos.column in 0..lines[pos.line].length)
                }
            }
        }

    @Test
    fun acceptsUtf8BomNamespacesInternalDeclarationsAndLiteralMarkup() =
        runTest {
            val text =
                """
                <?xml version="1.0"?>
                <!DOCTYPE r [<!ENTITY café "text">]>
                <r xmlns="urn:default" xmlns:p="urn:p" p:a="a > b">
                  <!-- <broken> --><?pi test?>
                  <p:child><![CDATA[</other>]]>&café;&amp;&#65;&#x41;</p:child>
                </r>
                """.trimIndent()
            assertTrue(checkXml("\uFEFF$text").isEmpty())
            assertTrue(checkXml("<r xml:lang='en'/>").isEmpty())
        }

    @Test
    fun highlightsWrongClosingNameWithOriginalUtf16Columns() =
        runTest {
            for (prefix in listOf("\uFEFF<root>", "<root>\r\n", "<root>\n", "<root>\r")) {
                val text = "$prefix😀</wrong>"
                val line = text.lines().lastIndex
                val start = text.lines().last().indexOf("wrong")
                val expected = TextRange(TextPosition(line, start), TextPosition(line, start + 5))
                assertEquals(expected, checkXml(text).single().range)
            }
            assertEquals(TextRange.Empty, checkXml("").single().range)
            assertEquals(TextRange.at(TextPosition(1, 0)), checkXml("<r>\n").single().range)
        }

    @Test
    fun scopesDiagnosticsToXmlFilesAndHonorsLintSettings() =
        runTest {
            val uppercase = input.copy(uri = "file:///p/a%20b.XML")
            val issue = engine.lint(uppercase, config).results.single()
            for (ext in listOf("svg", "xsl", "xslt", "xsd", "pom", "slnx", "csproj")) {
                assertTrue(engine.lint(input.copy(uri = "file:///p/test.$ext"), config).results.isEmpty())
            }
            assertTrue(engine.lint(input.copy(languageId = "msbuild"), config).results.isEmpty())
            assertTrue(engine.lint(input, config.copy(enabled = false)).results.isEmpty())
            val disabled = config.copy(ruleOverrides = listOf(RuleOverride(issue.ruleId, LintSeverity.OFF)))
            assertTrue(engine.lint(input, disabled).results.isEmpty())
        }

    @Test
    fun skipsExternalResourcesAndStillChecksTheDocument() =
        runTest {
            val external = "<!DOCTYPE r SYSTEM 'urn:offline'>"
            val entity = "<!DOCTYPE r [<!ENTITY e SYSTEM 'file:///unavailable.xml'>]>"
            for (text in listOf("$external<r/>", "$external<r>&e;</r>", "$entity<r>&e;</r>")) {
                val issue = checkXml(text).single()
                assertEquals(LintSeverity.INFO, issue.severity)
                assertTrue(issue.message.contains("skipped"), issue.message)
            }
            assertEquals(LintSeverity.ERROR, checkXml("$external<r></wrong>").single().severity)
            val schema =
                "<r xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='urn:test'/>"
            assertTrue(checkXml(schema).isEmpty())
            val include = "<xi:include xmlns:xi='http://www.w3.org/2001/XInclude' href='urn:test'/>"
            assertTrue(checkXml(include).isEmpty())
        }

    @Test
    fun distinguishesParserAndDocumentLimitsFromSyntaxErrors() =
        runTest {
            val deep = "<r>".repeat(257) + "</r>".repeat(257)
            val large = "<r>" + "x".repeat(1_000_000) + "</r>"
            val entities = "<!DOCTYPE r [<!ENTITY x 'test'>]><r>" + "&x;".repeat(1025) + "</r>"
            for (text in listOf(deep, large, entities)) {
                val issue = checkXml(text).single()
                assertEquals(LintSeverity.INFO, issue.severity, issue.message)
                assertTrue(issue.message.contains("incomplete"))
            }
        }

    @Test
    fun cancellationPropagatesOutOfTheRule() =
        runTest {
            val context = DefaultLintContext(input.uri, input.languageId, input.content, config)
            launch {
                cancel()
                assertFailsWith<CancellationException> { provider.getRules().single().check(context) }
            }.join()
        }
}
