package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal class PytestDoc(
    private val content: String,
) : TextDocument {
    private val lines = content.lines()
    override val uri: DocumentUri = DocumentUri.fromPath("/workspace/tests/test_sample.py")
    override val fileName: String = "test_sample.py"
    override val languageId: LanguageId = LanguageId.PYTHON
    override val version: Int = 1
    override val isDirty: Boolean = false
    override val isUntitled: Boolean = false
    override val lineCount: Int = lines.size

    override fun getText(): String = content

    override fun getText(range: TextRange): String = content.substring(offsetAt(range.start), offsetAt(range.end))

    override fun getLine(lineNumber: Int): String = lines.getOrElse(lineNumber) { "" }

    override fun offsetAt(position: TextPosition): Int {
        var off = 0
        for (i in 0 until position.line.coerceAtMost(lines.size)) off += lines[i].length + 1
        return (off + position.column).coerceIn(0, content.length)
    }

    override fun positionAt(offset: Int): TextPosition {
        val safe = offset.coerceIn(0, content.length)
        val before = content.take(safe)
        val line = before.count { it == '\n' }
        return TextPosition(line, safe - before.lastIndexOf('\n') - 1)
    }

    override suspend fun save(): Boolean = true
}

class PytestSupportTest {
    private val conftest =
        """
        import pytest

        @pytest.fixture
        def db_session():
            return 1

        @pytest.fixture(scope="session")
        def app_client(tmp_path):
            return tmp_path
        """.trimIndent()

    @Test
    fun discoversFixturesWithScopeAndLine() {
        val fixtures = PytestSupport.fixtures(conftest, "/workspace/tests/conftest.py")
        assertEquals(listOf("db_session", "app_client"), fixtures.map { it.name })
        assertEquals("function", fixtures[0].scope)
        assertEquals("session", fixtures[1].scope)
        assertEquals(3, fixtures[0].line)
        assertTrue("tmp_path" in fixtures[1].params)
    }

    @Test
    fun completesFixturesInsideTestParametersAndGetfixturevalue() {
        val code =
            """
            def test_uses(db_s, other):
                value = request.getfixturevalue("app_")
            """.trimIndent()
        val fixtures = PytestSupport.fixtures(conftest, "/workspace/tests/conftest.py")
        val doc = PytestDoc(code)
        val completion = PytestSupport.completeFixtures(doc, TextPosition(0, "def test_uses(db_s".length), fixtures)
        assertNotNull(completion)
        assertEquals(
            listOf("db_session"),
            completion.items.map { it.label },
            "Existing params (other) must not be duplicated",
        )

        val callColumn = code.lines()[1].indexOf("app_") + 3
        val stringCompletion =
            PytestSupport.completeFixtures(doc, TextPosition(1, callColumn), fixtures)
        assertNotNull(stringCompletion)
        assertTrue(
            stringCompletion.items.any { it.label == "app_client" },
            "Expected app_client from getfixturevalue string, got ${stringCompletion.items.map { it.label }}",
        )
    }

    @Test
    fun completesMarkersAndParametrizeNames() {
        val markerDoc = PytestDoc("@pytest.mark.pa")
        val markers = PytestSupport.completeMarkers(markerDoc, TextPosition(0, "@pytest.mark.pa".length))
        assertNotNull(markers)
        assertEquals(listOf("parametrize"), markers.items.map { it.label })

        val paramCode =
            """
            @pytest.mark.parametrize("count, ex", [(1, 2)])
            def test_math(count, expected, other):
                pass
            """.trimIndent()
        val paramDoc = PytestDoc(paramCode)
        val col = paramCode.lines()[0].indexOf("ex") + 2
        val params = PytestSupport.completeParametrizeNames(paramDoc, TextPosition(0, col))
        assertNotNull(params)
        assertEquals(listOf("expected"), params.items.map { it.label }, "Already listed count must be excluded")
    }

    @Test
    fun resolvesFixtureDefinitionOnlyInFixtureContexts() {
        val fixtures = PytestSupport.fixtures(conftest, "/workspace/tests/conftest.py")
        val code = "def test_x(db_session):\n    pass\n"
        val doc = PytestDoc(code)
        val location = PytestSupport.fixtureDefinition(doc, TextPosition(0, "def test_x(db_se".length), fixtures)
        assertEquals(1, location.size)
        assertTrue(location[0].uri.endsWith("conftest.py"))

        val plainDoc = PytestDoc("value = db_session\n")
        assertTrue(PytestSupport.fixtureDefinition(plainDoc, TextPosition(0, 10), fixtures).isEmpty())
    }
}
