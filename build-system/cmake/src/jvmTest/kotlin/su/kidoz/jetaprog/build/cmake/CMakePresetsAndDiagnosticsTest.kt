package su.kidoz.jetaprog.build.cmake

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CMakePresetsAndDiagnosticsTest {
    @Test
    fun presetsResolveInheritanceAndExpandBinaryDirMacros() {
        val json =
            """
            {
              "version": 6,
              "configurePresets": [
                {
                  "name": "base",
                  "hidden": true,
                  "generator": "Ninja",
                  "binaryDir": "${'$'}{sourceDir}/out/${'$'}{presetName}",
                  "cacheVariables": { "FOO": "base", "BOOL": true },
                  "environment": { "SDK_DIR": "C:/sdk" }
                },
                {
                  "name": "debug",
                  "inherits": "base",
                  "binaryDir": "${'$'}{sourceDir}/out/debug",
                  "cacheVariables": { "FOO": "child" }
                },
                {
                  "name": "disabled-host",
                  "condition": { "type": "equals", "lhs": "A", "rhs": "B" }
                }
              ],
              "buildPresets": [
                { "name": "debug", "configurePreset": "debug", "configuration": "Debug" }
              ]
            }
            """.trimIndent()
        val catalog = CMakePresets.parse(listOf(json), "/tmp/src")
        assertEquals(listOf("debug"), catalog.availableConfigurePresets.map { it.name })
        val debug = catalog.resolveConfigure("debug")!!
        assertEquals("Ninja", debug.generator)
        assertEquals(mapOf("FOO" to "child", "BOOL" to "true"), debug.cacheVariables)
        assertEquals(mapOf("SDK_DIR" to "C:/sdk"), debug.environment)
        assertNull(catalog.resolveConfigure("missing"))
        assertEquals("\${sourceDir}/out/debug", debug.binaryDir)
        assertTrue(catalog.configureBinaryDir(debug, "/tmp/src").replace('\\', '/').endsWith("/tmp/src/out/debug"))
    }

    @Test
    fun loaderMergesUserPresetsOverProjectPresets() {
        val dir = Files.createTempDirectory("presets-load").toFile()
        try {
            File(dir, "CMakePresets.json").writeText(
                """{"version":6,"configurePresets":[{"name":"dev","binaryDir":"${'$'}{sourceDir}/build/dev"}]}""",
            )
            File(dir, "CMakeUserPresets.json").writeText(
                """{"version":6,"configurePresets":[{"name":"mine","inherits":"dev","binaryDir":"${'$'}{sourceDir}/build/mine"}]}""",
            )
            val catalog = CMakePresetLoader.load(dir)
            assertEquals(setOf("dev", "mine"), catalog.availableConfigurePresets.map { it.name }.toSet())
            assertEquals("${'$'}{sourceDir}/build/mine", catalog.resolveConfigure("mine")?.binaryDir)
            assertTrue(CMakePresetLoader.hasPresets(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cyclicPresetInheritanceReturnsNullWithoutStackOverflow() {
        val json = """{"version":6,"configurePresets":[{"name":"a","inherits":"b"},{"name":"b","inherits":"a"}]}"""
        val catalog = CMakePresets.parse(listOf(json), "/tmp/src")
        assertNull(catalog.resolveConfigure("a"))
    }

    @Test
    fun generatorEnumIncludesVisualStudio2026() {
        assertEquals("Visual Studio 18 2026", CMakeGenerator.VISUAL_STUDIO_18.generatorName)
    }

    @Test
    fun parserHandlesMsvcAndWindowsClangDiagnostics() {
        val msvc =
            CMakeOutputParser.parseStderr(
                """C:\src\main.cpp(42,7): error C2065: undeclared identifier""",
            ) as CMakeOutput.Diagnostic
        assertEquals(DiagnosticSeverity.ERROR, msvc.severity)
        assertEquals("""C:\src\main.cpp""", msvc.file)
        assertEquals(42, msvc.line)
        assertEquals("undeclared identifier", msvc.message)

        val clang =
            CMakeOutputParser.parseStderr(
                """C:\src\main.cpp:9:2: fatal error: 'x.h' file not found""",
            ) as CMakeOutput.Diagnostic
        assertEquals(DiagnosticSeverity.ERROR, clang.severity)
        assertEquals(9, clang.line)
        assertEquals(2, clang.column)

        assertTrue(CMakeOutputParser.parseStderr("ninja: build stopped: subcommand failed.") is CMakeOutput.Stderr)
    }
}
