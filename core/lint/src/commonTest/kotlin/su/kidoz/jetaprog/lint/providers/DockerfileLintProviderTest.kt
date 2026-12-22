package su.kidoz.jetaprog.lint.providers

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.dockerfile.DockerfileSyntax
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.config.RuleOverride
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.engine.LintInput
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.LintProviderRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DockerfileLintProviderTest {
    @Test
    fun scopesDiagnosticsToDockerfilesAndHonorsRuleOverrides() =
        runTest {
            val engine = DefaultLintEngine()
            LintProviderRegistry(engine).register(DockerfileLintProvider())
            val input = LintInput("file:///Dockerfile", "dockerfile", "FROM scratch\r\n  COPI a /b\r\n")
            val config = LintConfiguration()
            val issue = engine.lint(input, config).results.single()
            assertEquals("dockerfile/syntax", issue.ruleId.value)
            assertEquals(LintSeverity.ERROR, issue.severity)
            assertEquals(TextRange(TextPosition(1, 2), TextPosition(1, 6)), issue.range)
            assertTrue(engine.lint(input.copy(languageId = "yaml"), config).results.isEmpty())
            val disabled = config.copy(ruleOverrides = listOf(RuleOverride(issue.ruleId, LintSeverity.OFF)))
            assertTrue(engine.lint(input, disabled).results.isEmpty())
        }

    @Test
    fun acceptsBuildKitParserExamplesIncludingShellFallbackAndExternalStages() {
        val examples =
            listOf(
                "ARG TAG=3\nfrom alpine:\$TAG as base\nFROM scratch\nCOPY --from=base /etc /etc",
                "FROM scratch\nRUN echo hello \\\n# comment\nworld",
                "# escape=`\r\nFROM scratch\r\nRUN echo hello `\r\nworld",
                "FROM scratch\nCOPY <<'EOF' /demo\nFROOOM xx\n#text\nEOF",
                "FROM scratch\nRUN <<A <<-B\none\nA\ntwo\n\tB",
                "FROM scratch\nCOPY --from=nginx:latest /etc /etc",
                "FROM scratch\nRUN [ -f /tmp/foo ] && echo ok",
                "FROM scratch\nCMD [\"echo\",]",
                "FROM scratch\nRUN",
                "FROM scratch\nRUN echo x \\",
                "ARG BASE=alpine",
                "FROM scratch\nRUN echo hi # literal",
                "FROM scratch AS app\nFROM scratch AS app",
                "FROM scratch\nENV NAME value with spaces",
                "FROM scratch\nCMD [\"echo\", \"ok\"]",
                "FROM scratch\nHEALTHCHECK NONE",
                "FROM scratch\nRUN --mount=type=cache,target=/tmp echo hi",
                "FROM scratch\nADD <<E /file\nFROM not-a-stage\nE",
                "FROM scratch\nONBUILD COPY <<E /file\nCOPI\nE",
                "FROM scratch\nRUN echo '<<E'",
                "FROM scratch\nCOPY [\"my file\", \"/my file\"]",
            )
        for (source in examples) assertEquals(emptyList(), DockerfileSyntax.validate(source.lines()), source)
    }

    @Test
    fun rejectsBuildKitParserErrorsAtTheOffendingToken() {
        val examples =
            mapOf(
                "FROM scratch\nSHELL [\"sh\",]" to ",",
                "FROM scratch\nRUN [\"echo\", 42]" to "42",
                "RUN echo hi\nFROM scratch" to "RUN",
                "FROM scratch AS" to "AS",
                "FROM scratch\nCOPI . /app" to "COPI",
                "FROM scratch\nCOPY file" to "file",
                "FROM scratch\nADD file" to "file",
                "FROM scratch\nONBUILD FROM scratch" to "FROM",
                "FROM scratch\nRUN <<E\necho yes" to "<<E",
                "# escape=!\nFROM scratch" to "!",
                "# escape=\\\n# escape=`\nFROM scratch" to "escape",
                "# comment\n# escape=`\nFROM scratch\nRUN echo hello `\nworld" to "world",
                "FROM scratch\nSHELL sh -c" to "sh",
                "FROM scratch\nSHELL []" to "[]",
                "FROM scratch\nHEALTHCHECK NONE extra" to "extra",
            )
        for ((source, fragment) in examples) {
            val lines = source.lines()
            val issue = DockerfileSyntax.validate(lines).single()
            val (start, end) = issue.range
            assertEquals(fragment, lines[start.line].substring(start.column, end.column), source)
        }
    }

    @Test
    fun preservesPhysicalColumnsAndRecoversAfterWrappedArguments() {
        val lines =
            listOf("FROM scratch", "SHELL [\"sh\", \\", "  # comment", "   \"🚀\", 42]", "COPY --from=app \\", "  src")
        val issues = DockerfileSyntax.validate(lines)
        assertEquals(2, issues.size)
        assertEquals(TextRange(TextPosition(3, 9), TextPosition(3, 11)), issues[0].range)
        assertEquals(TextRange(TextPosition(5, 2), TextPosition(5, 5)), issues[1].range)
    }

    @Test
    fun acceptsBomAndSpacedDelimitersAndRejectsTrailingTextOnTerminators() {
        val lines = listOf("\uFEFFFROM scratch", "RUN echo << EOF", "not an instruction", "EOF")
        assertTrue(DockerfileSyntax.validate(lines).isEmpty())
        val issue = DockerfileSyntax.validate(lines.dropLast(1) + "EOF  ").single()
        assertEquals(TextRange(TextPosition(1, 9), TextPosition(1, 15)), issue.range)
    }

    @Test
    fun validatesRequiredArgumentsAndRecoversOnEachLine() {
        val source =
            listOf(
                "FROM scratch AS 1bad",
                "ARG =value",
                "ENV X=1 bare",
                "LABEL name",
                "HEALTHCHECK CMD []",
                "COPY --from=stage file",
                "ADD [\"one\"]",
                "VOLUME []",
                "ONBUILD ONBUILD RUN echo",
                "USER",
            )
        assertEquals(source.indices.toList(), DockerfileSyntax.validate(source).map { it.range.start.line })
        val valid = listOf("FROM scratch", "ENV X=1 Y=\"two words\"", "ENTRYPOINT []", "WORKDIR /a b")
        assertTrue(DockerfileSyntax.validate(valid).isEmpty())
    }

    @Test
    fun limitsChecksToTheStandardFrontendAndActiveDirectives() {
        val custom = "# syntax=example.org/frontend:2\nCUSTOM syntax\nRUN <<E"
        assertTrue(DockerfileSyntax.validate(custom.lines()).isEmpty())
        val standard = "# syntax=docker/dockerfile:1\n\n# escape=!\nFROM scratch\nCUSTOM syntax"
        assertEquals(
            4,
            DockerfileSyntax
                .validate(standard.lines())
                .single()
                .range.start.line,
        )
    }
}
