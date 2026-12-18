package su.kidoz.jetaprog.lint.engine

import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRule
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import kotlin.test.Test
import kotlin.test.assertEquals

class LintRuleSnapshotTest {
    @Test
    fun pluginChangesDuringSelectionApplyToTheNextPass() {
        val engine = DefaultLintEngine()
        val second = Rule("second")
        val third = Rule("third")
        var activate = false
        val first =
            Rule("first") {
                if (activate) {
                    activate = false
                    engine.unregisterRule(second.descriptor.id)
                    engine.registerRule(third)
                }
            }
        engine.registerRule(first)
        engine.registerRule(second)

        // Interleave a plugin change between reads without relying on thread scheduling.
        activate = true
        assertEquals(listOf<LintRule>(first, second), engine.getRulesForLanguage("kotlin"))
        assertEquals(listOf<LintRule>(first, third), engine.getRulesForLanguage("kotlin"))
    }

    private class Rule(
        name: String,
        val onRead: () -> Unit = {},
    ) : LintRule {
        private val metadata = LintRuleDescriptor(LintRuleId(name), name, name, LintCategory.CORRECTNESS)

        override val descriptor: LintRuleDescriptor
            get() {
                onRead()
                return metadata
            }

        override suspend fun check(context: LintContext): List<LintResult> = emptyList()
    }
}
