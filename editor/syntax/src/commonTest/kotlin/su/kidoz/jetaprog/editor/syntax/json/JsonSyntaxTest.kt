package su.kidoz.jetaprog.editor.syntax.json

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class JsonSyntaxTest {
    @Test
    fun acceptsAnySingleValueAndDoesNotConvertNumbers() {
        for (text in listOf(
            "null",
            "true",
            "false",
            "-0",
            "0.5",
            "-6.02e+23",
            "1E-9999",
            "1e9999",
            """"\"\\\/\b\f\n\r\t\u0aF0"""",
            """{"key": [1, {}, ["}"]], "key": null}""",
            "\t{\r\n  \"😀\"\n :\r [] }\n",
        )) {
            assertNull(JsonSyntax.validate(text), text)
        }
    }

    @Test
    fun rejectsInvalidTokensAndJsonExtensions() {
        for (text in listOf(
            "",
            "  ",
            "TRUE",
            "undefined",
            "NaN",
            "Infinity",
            "0x0",
            "+1",
            "01",
            "-01",
            "1.",
            ".2",
            "1e",
            "1e+",
            "1-2",
            "١",
            "\u00a0null",
            "/* comment */1",
            "true//comment",
            "'text'",
            "\"a\tb\"",
            "\"a\nb\"",
            "\"unfinished",
            "\"unfinished\\",
            """"\x20"""",
            """"\u123"""",
            """"\u1x23"""",
        )) {
            assertNotNull(JsonSyntax.validate(text), text)
        }
    }

    @Test
    fun rejectsBrokenStructureAndMultipleRoots() {
        for (text in listOf(
            "{",
            "[",
            "]",
            "}",
            "{]",
            "[}",
            "[1,]",
            "[,]",
            "[1,,2]",
            "[true false]",
            "[1",
            "[1,",
            "{a:1}",
            """{"a"}""",
            """{"a":}""",
            """{"a":1,}""",
            """{"a":1 "b":2}""",
            """{"a":[{}]}[]""",
            "1 2",
            """{"a":{"b":1}""",
        )) {
            assertNotNull(JsonSyntax.validate(text), text)
        }
    }

    @Test
    fun targetsTheFirstMistakeWithUtf16ColumnsAcrossCrLfAndBlankLines() {
        val escape = assertNotNull(JsonSyntax.validate("[\r\n\r\n\"😀\\q\",]"))
        assertEquals(TextRange(TextPosition(2, 3), TextPosition(2, 5)), escape.range)
        val comma = assertNotNull(JsonSyntax.validate("{\"a\":1,\n }"))
        assertEquals(TextRange(TextPosition(0, 6), TextPosition(0, 7)), comma.range)
        val missing = assertNotNull(JsonSyntax.validate("[1\n\n"))
        assertEquals(TextRange(TextPosition(0, 1), TextPosition(0, 2)), missing.range)
    }

    @Test
    fun validatesDeeplyNestedArraysWithoutRecursion() {
        val nested = "[".repeat(20000) + "]".repeat(20000)
        assertNull(JsonSyntax.validate(nested))
        assertNotNull(JsonSyntax.validate(nested.dropLast(1)))
    }
}
