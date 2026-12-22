package su.kidoz.jetaprog.lint.providers

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.makefile.MakefileSyntax
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.config.RuleOverride
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.engine.LintInput
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.LintProviderRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MakefileLintProviderTest {
    @Test
    fun flagsOnlyTheIndentationAndClearsAfterRepair() =
        runTest {
            val engine = DefaultLintEngine()
            LintProviderRegistry(engine).register(MakefileLintProvider())
            val input = LintInput("file:///Makefile", "makefile", "demo:\r\n    $(CC) -o $@ $<\r\n")
            val config = LintConfiguration()
            val issue = engine.lint(input, config).results.single()
            assertEquals("makefile/syntax", issue.ruleId.value)
            assertEquals(LintSeverity.ERROR, issue.severity)
            assertTrue(issue.message.contains("tab"))
            assertEquals(TextRange(TextPosition(1, 0), TextPosition(1, 4)), issue.range)
            val corrected = input.copy(content = input.content.replace("    ", "\t"))
            assertTrue(engine.lint(corrected, config).results.isEmpty())
            assertTrue(engine.lint(input.copy(languageId = "cmake"), config).results.isEmpty())
            val disabled = config.copy(ruleOverrides = listOf(RuleOverride(issue.ruleId, LintSeverity.OFF)))
            assertTrue(engine.lint(input, disabled).results.isEmpty())
        }

    @Test
    fun permitsNontrivialMakefilesWithoutEvaluation() {
        val lines =
            listOf(
                "\tCC ?= cc",
                "override define template",
                "define nested",
                "arbitrary text",
                "endef",
                "\tendef",
                "endef",
                "SRC := $(patsubst %.c,%.o,\\",
                "  $(wildcard src/*.c))",
                "export OPTS += -Wall",
                "X != echo hi",
                "-include missing.mk",
                "$(eval $(call template,main))",
                "$(info hi)",
                "all: foo \\",
                "  bar | out",
                "# note",
                "ifeq ($(MODE),debug)",
                "\t@echo \$\$HOME \\",
                "  && echo $@",
                "else ifdef VERBOSE",
                "\t@echo verbose",
                "else",
                "\t@echo \${SRC}",
                "endif",
                "foo: CFLAGS += -O2",
                "%.o: %.c ; $(CC) -o $@ $<",
                ".RECIPEPREFIX := >",
                "test:",
                ">echo # shell",
                ".RECIPEPREFIX :=",
                "clean:",
                "\t-rm *.o",
            )
        assertEquals(emptyList(), MakefileSyntax.validate(lines))
    }

    @Test
    fun reportsStructuralErrorsAtTheirSource() {
        val cases =
            mapOf(
                "\techo hi" to "preceding target",
                "all deps" to "separator",
                " = x" to "variable name",
                "endif" to "Unexpected endif",
                "else" to "Unexpected else",
                "endef" to "Unexpected endef",
                "ifeq wrong\nendif" to "two arguments",
                "ifneq (a)\nendif" to "two arguments",
                "all: X=3\n\t@echo hi" to "preceding target",
                "ifeq\nendif" to "Missing condition",
                "ifdef X\nelse\nelse\nendif" to "Duplicate else",
                "ifneq (a,b)" to "Missing endif",
                "override define NAME" to "Missing endef",
                "X := $(call f,$(a)" to "Unterminated",
                "X := \${foo" to "Unterminated",
                ".RECIPEPREFIX = >\nx:\n    echo hi" to "'>'",
            )
        for ((source, fragment) in cases) {
            val issue = MakefileSyntax.validate(source.lines()).single()
            assertTrue(fragment in issue.message, "$source -> $issue")
            assertTrue(issue.range.end.column <= source.lines()[issue.range.start.line].length)
        }
    }

    @Test
    fun anchorsWrappedReferenceAndRecoversOnTheNextStatement() {
        val issues = MakefileSyntax.validate(listOf("X := $(call \\", "  foo", "endif"))
        assertEquals(2, issues.size)
        assertEquals(TextRange(TextPosition(0, 5), TextPosition(0, 7)), issues.first().range)
        assertEquals(TextPosition(2, 0), issues.last().range.start)
    }
}
