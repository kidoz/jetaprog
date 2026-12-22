package su.kidoz.jetaprog.lint.providers

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.config.RuleOverride
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.engine.LintInput
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.LintProviderRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JsonLintProviderTest {
    @Test
    fun checksOnlyJsonAndRespectsSeverityOverrides() =
        runTest {
            val engine = DefaultLintEngine()
            LintProviderRegistry(engine).register(JsonLintProvider())
            val input = LintInput("file:///data.json", "json", "[01]")
            val config = LintConfiguration()
            val issue = engine.lint(input, config).results.single()
            assertEquals("json/syntax", issue.ruleId.value)
            assertEquals(LintSeverity.ERROR, issue.severity)
            assertEquals("Invalid JSON number", issue.message)
            assertTrue(engine.lint(input.copy(content = "[1]"), config).results.isEmpty())
            assertTrue(engine.lint(input.copy(languageId = "javascript"), config).results.isEmpty())
            val disabled = config.copy(ruleOverrides = listOf(RuleOverride(issue.ruleId, LintSeverity.OFF)))
            assertTrue(engine.lint(input, disabled).results.isEmpty())
        }
}
