package su.kidoz.jetaprog.build.gradle

import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import kotlin.test.Test
import kotlin.test.assertEquals

class GradleDiagnosticsTest {
    @Test
    fun scriptErrorsRetainPathsAndZeroBasedLocations() {
        val uri = fileUri("work/a b/build.gradle.kts")
        val lines =
            listOf(
                "e: $uri:1:15: Syntax error: Expecting an argument.",
                "Settings file 'C:\\my project\\settings.gradle' line: 2",
                "> startup failed:",
                "  settings file 'C:\\my project\\settings.gradle': 2: Unexpected input: '{' @ line 2, column 9.",
                "  settings file 'C:\\my project\\settings.gradle': 2: Unexpected input: '{' @ line 2, column 9.",
                "w: /src/Foo.kt:10:4 Unused",
            )
        val errors = GradleDiagnosticsParser.parseOutput(lines)
        assertEquals(3, errors.size)
        assertEquals(uri.filePath(), errors.first().filePath)
        assertEquals(TextPosition(0, 14), errors.first().position)
        assertEquals("C:\\my project\\settings.gradle", errors[1].filePath)
        assertEquals(TextPosition(1, 8), errors[1].position)
        assertEquals("Unexpected input: '{'", errors[1].message)
        assertEquals(GradleDiagnosticSeverity.WARNING, errors.last().severity)
    }

    @Test
    fun headerSuppliesMissingFileForGroovyCompiler() {
        val errors =
            GradleDiagnosticsParser
                .parseOutput(listOf("Build file '/app/build.gradle' line: 3", "Bad syntax @ line 3, column 2."))
        assertEquals("/app/build.gradle", errors.single().filePath)
        assertEquals(TextPosition(2, 1), errors.single().position)
    }
}
