package su.kidoz.jetaprog.plugins.just

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JustLintProviderTest {
    @Test
    fun contributesOneRulePerKindOfProblem() {
        val provider = JustLintProvider(JustProjectLoader(InMemoryFileSystem(emptyMap())))
        val rules = provider.getRules()

        assertEquals(listOf(LanguageId.JUST.value), provider.languages)
        assertEquals(JustIssueKind.entries.size, rules.size)
        assertEquals(
            JustIssueKind.entries.map {
                LintRuleId.of("just", it.name.lowercase().replace('_', '-'))
            },
            rules.map { it.descriptor.id },
        )
        val unknown = rules.first { it.descriptor.id.value == "just/unknown-dependency" }
        assertEquals("Unknown dependency", unknown.descriptor.name)
        assertEquals(LintSeverity.ERROR, unknown.descriptor.defaultSeverity)
        // Every rule is switched off and on with the language alone.
        assertTrue(rules.all { it.descriptor.languages == listOf("just") })
    }

    @Test
    fun eachRuleReportsOnlyItsOwnKindOfProblem() =
        runTest {
            val files = arrayOf("/p/justfile" to "a: nope\nset nope")
            val analysis = JustLintAnalysis(JustProjectLoader(InMemoryFileSystem(files.toMap())))
            val context = DefaultLintContext("file:///p/justfile", "just", files[0].second, LintConfiguration())

            val dependency = JustIssueRule(JustIssueKind.UNKNOWN_DEPENDENCY, analysis).check(context)
            val setting = JustIssueRule(JustIssueKind.UNKNOWN_SETTING, analysis).check(context)
            assertEquals(listOf("recipe `a` has unknown dependency `nope`"), dependency.map { it.message })
            assertEquals(listOf("unknown setting `nope`"), setting.map { it.message })
            // Where each problem is: `nope` on line 1 is column 3, and on line 2 column 4.
            assertEquals(TextPosition(0, 3), dependency.single().range.start)
            assertEquals(TextPosition(1, 4), setting.single().range.start)
            assertTrue(JustIssueRule(JustIssueKind.MISSING_IMPORT, analysis).check(context).isEmpty())
        }

    @Test
    fun checksAFileThatIsNoFileOnItsOwn() =
        runTest {
            val analysis = JustLintAnalysis(JustProjectLoader(InMemoryFileSystem(emptyMap())))
            val issues = analysis.issues("untitled:Untitled-1", "set nope\nalias t := nope")
            // What a file on its own cannot know, as whether an alias has a target, is not reported.
            assertEquals(listOf(JustIssueKind.UNKNOWN_SETTING), issues.map { it.kind })
        }
}
