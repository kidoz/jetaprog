package su.kidoz.jetaprog.plugins.python

import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import kotlin.test.Test
import kotlin.test.assertIs

class PythonFormatterTest {
    @Test
    fun missingRuffCannotChangeIndentation() {
        val result = PythonFormatter("jetaprog-missing-ruff").format("if True:\n  print(42)\n", FormattingOptions())
        assertIs<FormattingResult.Failure>(result)
    }
}
