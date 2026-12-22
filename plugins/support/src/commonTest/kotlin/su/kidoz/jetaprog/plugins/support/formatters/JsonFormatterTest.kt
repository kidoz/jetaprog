package su.kidoz.jetaprog.plugins.support.formatters

import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class JsonFormatterTest {
    @Test
    fun rejectsMissingSeparatorsInsteadOfJoiningValues() {
        val result = JsonFormatter().format("[1 2]", FormattingOptions())
        assertIs<FormattingResult.Failure>(result)
        assertEquals("Expected ',' or ']' after array element at 1:4", result.error)
    }

    @Test
    fun preservesValidStringsAndNumberSpelling() {
        val result = JsonFormatter().format("""["a b",1.20e+4]""", FormattingOptions(tabSize = 2))
        assertIs<FormattingResult.Success>(result)
        assertEquals("[\n  \"a b\",\n  1.20e+4\n]\n", result.formattedText)
    }
}
