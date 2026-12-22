package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.InlayHintKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class InlayDoc(
    private val content: String,
) : TextDocument {
    private val lines = content.lines()
    override val uri: DocumentUri = DocumentUri.fromPath("/workspace/main.py")
    override val fileName: String = "main.py"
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

class PythonInlayHintsTest {
    @Test
    fun addsParameterHintsForLocalFunctionsAndClassesWithoutRedundantSelfNameHints() {
        val code =
            """
            class User:
                def __init__(self, name: str, age: int = 0):
                    self.name = name
                    self.age = age

            def greet(person: str, times: int = 1) -> str:
                return person * times

            greet("Alice", 3)
            greet(person="Bob")
            User("Carol", age=20)
            u = greet("Dan", times=2)
            print("skip me")
            """.trimIndent()
        val hints = PythonInlayHints.compute(InlayDoc(code))
        val paramLabels = hints.filter { it.kind == InlayHintKind.PARAMETER }.map { it.label }
        assertTrue("person" in paramLabels, "Expected person hint on positional arg, got $hints")
        assertTrue("times" in paramLabels, "Expected times hint on 3")
        assertEquals(
            2,
            paramLabels.count { it == "person" },
            "Only the two positional greet calls should get person hints",
        )
        val keywordLine = code.lines().indexOfFirst { it.contains("greet(person=") }
        assertTrue(
            hints.none { it.position.line == keywordLine && it.kind == InlayHintKind.PARAMETER },
            "Keyword-only call line must not get parameter hints: $hints",
        )
        assertTrue("name" in paramLabels, "Constructor call positional hint from __init__ expected")
        assertTrue(hints.none { it.label == "me" }, "print target must be ignored")

        val typeLabels = hints.filter { it.kind == InlayHintKind.TYPE }.map { it.label }
        assertTrue(": str" in typeLabels, "Expected inferred str return type for u, got $typeLabels")
    }

    @Test
    fun infersLiteralTypesAndSkipsConstantsAnnotationsAndKeywordDefaults() {
        val code =
            """
            count = 42
            ratio = 3.14
            title = "hello"
            flag = True
            items = [1, 2]
            CONFIG = {"a": 1}
            annotated: int = 10
            CONST_VALUE = 99
            obj.attr = 5

            def f(x: int = 7):
                pass
            """.trimIndent()
        val hints = PythonInlayHints.compute(InlayDoc(code)).filter { it.kind == InlayHintKind.TYPE }
        val rendered = hints.associate { it.position.line to it.label }
        assertEquals(": int", rendered[0])
        assertEquals(": float", rendered[1])
        assertEquals(": str", rendered[2])
        assertEquals(": bool", rendered[3])
        assertEquals(": list", rendered[4])
        assertEquals(
            5,
            hints.size,
            "Constants, annotations, attribute targets and default values must be skipped: $hints",
        )
    }

    @Test
    fun usesExternalSignaturesForCrossFileCallsAndRespectsRange() {
        val code = "result = compute_total(10, 20)\n"
        val ext = mapOf("compute_total" to PythonHintSignature(listOf("base", "extra"), "Decimal"))
        val hints = PythonInlayHints.compute(InlayDoc(code), ext)
        assertTrue(hints.any { it.label == "base" && it.kind == InlayHintKind.PARAMETER })
        assertTrue(hints.any { it.label == "extra" && it.kind == InlayHintKind.PARAMETER })
        assertTrue(hints.any { it.label == ": Decimal" })

        val firstCharOnly = PythonInlayHints.compute(InlayDoc(code), ext, rangeStart = 0, rangeEnd = 2)
        assertTrue(firstCharOnly.isEmpty(), "Hints outside requested range must not be returned")
    }
}
