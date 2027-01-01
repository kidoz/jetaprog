package su.kidoz.jetaprog.plugins.cfamily

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.meson.MesonOptions
import su.kidoz.jetaprog.build.meson.MesonProject
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageService
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CFamilyPluginTest {
    @Test
    fun formatterTimesOutEvenWhenStdoutIsClosedEarly() {
        if (File.separatorChar != '/') return
        val root = createTempDirectory("clang-timeout").toFile()
        try {
            val tool = root.resolve("format")
            val formatter = ClangFormatFormatter(LanguageId.CPP, root.path, tool.path, timeoutMillis = 1000)
            for (redirect in listOf("", "exec 1>&-")) {
                root.resolve("pid").delete()
                tool.writeText("#!/bin/sh\necho \$\$ > pid\ncat >/dev/null\n$redirect\nexec sleep 10\n")
                assertTrue(tool.setExecutable(true))
                val start = System.nanoTime()
                val result = formatter.format("input", FormattingOptions())
                assertEquals("input", assertIs<FormattingResult.Success>(result).formattedText)
                assertTrue(System.nanoTime() - start < 3_000_000_000L)
                val pid =
                    root
                        .resolve("pid")
                        .readText()
                        .trim()
                        .toLong()
                assertTrue(ProcessHandle.of(pid).map { !it.isAlive }.orElse(true))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun formatterDrainsStderrAndUsesUtf8RangeOffsets() {
        if (File.separatorChar != '/') return
        val root = createTempDirectory("clang-format-test").toFile()
        try {
            val tool = root.resolve("format")
            tool.writeText(
                "#!/bin/sh\ncat >/dev/null\nhead -c 262144 /dev/zero >&2\nprintf '%s' \"\$*\"\n",
            )
            assertTrue(tool.setExecutable(true))
            val formatter = ClangFormatFormatter(LanguageId.CPP, root.path, tool.path)
            val range = TextRange(TextPosition(0, 1), TextPosition(0, 2))
            val formatted = formatter.formatRange("éλ", range, FormattingOptions())
            assertContains(assertIs<FormattingResult.Success>(formatted).formattedText, "--offset=2 --length=2")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun clangdIsSharedOnlyWithinOneProjectSession() =
        runTest {
            fun window(client: LanguageClient): PluginContext {
                val service = mockk<LanguageService>()
                coEvery { service.startLanguageServer(any()) } returns client
                return mockk { every { languages } returns service }
            }

            val first = mockk<LanguageClient>(relaxed = true)
            val second = mockk<LanguageClient>(relaxed = true)
            val a = window(first)
            val b = window(second)
            val options = ClangdOptions()
            assertTrue(ClangdCoordinator.acquire(a, "/shared", "c", options))
            assertTrue(ClangdCoordinator.acquire(a, "/shared", "cpp", options))
            assertTrue(ClangdCoordinator.acquire(b, "/shared", "c", options))
            val firstService = a.languages
            coVerify(exactly = 1) { firstService.startLanguageServer(any()) }
            ClangdCoordinator.release(a.languages, "c")
            ClangdCoordinator.release(b.languages, "c")
            coVerify(exactly = 0) { first.stop() }
            coVerify(exactly = 1) { second.stop() }
            ClangdCoordinator.release(a.languages, "cpp")
            coVerify(exactly = 1) { first.stop() }
        }

    @Test
    fun cPluginDeclaresTheCLanguageAndItsExtensions() {
        val manifest = CPlugin().manifest
        assertEquals("su.kidoz.jetaprog.c", manifest.id)

        val language = manifest.contributes.languages.single()
        assertEquals("c", language.id)
        assertContains(language.extensions, ".c")
        assertContains(language.extensions, ".h")
    }

    @Test
    fun cppPluginDeclaresTheCppLanguageIncludingModuleUnits() {
        val manifest = CppPlugin().manifest
        assertEquals("su.kidoz.jetaprog.cpp", manifest.id)

        val language = manifest.contributes.languages.single()
        assertEquals("cpp", language.id)
        assertContains(language.extensions, ".cpp")
        assertContains(language.extensions, ".hpp")
        // C++20 module interface units, as emitted by the major toolchains.
        assertContains(language.extensions, ".cppm")
        assertContains(language.extensions, ".ixx")
    }

    @Test
    fun theTwoPluginsClaimDisjointExtensions() {
        val cExtensions =
            CPlugin()
                .manifest.contributes.languages
                .single()
                .extensions
                .toSet()
        val cppExtensions =
            CppPlugin()
                .manifest.contributes.languages
                .single()
                .extensions
                .toSet()
        assertEquals(emptySet(), cExtensions intersect cppExtensions)
    }

    @Test
    fun buildMetadataDoesNotActivateEitherLanguage() {
        assertEquals(listOf("onLanguage:c"), CPlugin.descriptor().activationEvents)
        assertEquals(listOf("onLanguage:cpp"), CppPlugin.descriptor().activationEvents)
    }

    @Test
    fun subdirectoriesInheritTheDatabaseWhileNestedProjectsOwnTheirCommands() {
        val root = createTempDirectory("native projects").toFile()
        try {
            val nested = root.resolve("component").apply { mkdir() }
            val source = nested.resolve("include/header.hpp")
            val script = nested.resolve("CMakeLists.txt").apply { writeText("add_library(component lib.cpp)") }
            val outer = root.resolve("build").apply { mkdir() }
            outer.resolve("compile_commands.json").createNewFile()

            fun project() = CFamilyProject.resolve(root.path, source.path)
            assertEquals(CFamilyProject(root.path, outer.path), project())
            script.writeText("cmake_minimum_required(VERSION 3.20)\n PROJECT (standalone)")
            assertEquals(CFamilyProject(nested.path, null), project())
            val generated = nested.resolve("build").apply { mkdir() }
            val database = generated.resolve("compile_commands.json").apply { createNewFile() }
            assertEquals(CFamilyProject(nested.path, generated.path), project())
            assertEquals(project(), CFamilyProject.resolve(root.path, database.path))
            database.delete()
            assertEquals(CFamilyProject(nested.path, null), project())
            script.delete()
            assertEquals(CFamilyProject(root.path, outer.path), project())
            assertEquals(CFamilyProject(nested.path, null), CFamilyProject.resolve(nested.path, source.path))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun mesonPrefersItsOwnBuildDirectoryAndFallsBackToTheSourceTree() {
        val root = createTempDirectory("meson project").toFile()
        try {
            root.resolve("meson.build").writeText("project('app', 'c')")
            root.resolve("compile_commands.json").createNewFile()
            val source = root.resolve("src/app.c")

            fun project() = CFamilyProject.resolve(root.path, source.path)
            assertEquals(CFamilyProject(root.path, root.path), project())
            val build = root.resolve("builddir").apply { mkdir() }
            build.resolve("compile_commands.json").createNewFile()
            assertEquals(CFamilyProject(root.path, build.path), project())
            val outside = root.parentFile.resolve("outside.c")
            assertEquals(CFamilyProject(outside.parent, null), CFamilyProject.resolve(root.path, outside.path))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun commandsAreNamespacedPerLanguage() {
        val cCommands =
            CPlugin()
                .manifest.contributes.commands
                .map { it.command }
        val cppCommands =
            CppPlugin()
                .manifest.contributes.commands
                .map { it.command }

        assertTrue(cCommands.all { it.startsWith("c.") }, "unexpected C commands: $cCommands")
        assertTrue(cppCommands.all { it.startsWith("cpp.") }, "unexpected C++ commands: $cppCommands")
        assertEquals(emptySet(), cCommands.toSet() intersect cppCommands.toSet())
    }

    @Test
    fun defaultsTargetTheLatestStandards() {
        assertEquals(CStandard.C23, CStandard.LATEST)
        assertEquals(CppStandard.CPP26, CppStandard.LATEST)
        assertEquals("c23", CStandard.LATEST.flag)
        assertEquals("c++26", CppStandard.LATEST.flag)
        assertEquals("26", CppStandard.LATEST.cmakeValue)
    }

    @Test
    fun defaultBuildOptionsLeaveProjectStandardsUntouched() {
        assertEquals(emptyMap(), CFamilyBuildSupport.mesonOptions(CStandard.LATEST, CppStandard.LATEST))
        assertEquals(
            mapOf("CMAKE_EXPORT_COMPILE_COMMANDS" to "ON"),
            CFamilyBuildSupport.cmakeCacheEntries(CStandard.LATEST, CppStandard.LATEST),
        )
    }

    @Test
    fun optInBuildOverridesCarryConfiguredStandards() {
        val meson = CFamilyBuildSupport.mesonOptions(CStandard.LATEST, CppStandard.LATEST, overrideStandards = true)
        val cmake =
            CFamilyBuildSupport.cmakeCacheEntries(
                CStandard.LATEST,
                CppStandard.LATEST,
                overrideStandards = true,
            )

        assertEquals("c23", meson["c_std"])
        assertEquals("c++26", meson["cpp_std"])
        assertEquals("23", cmake["CMAKE_C_STANDARD"])
        assertEquals("26", cmake["CMAKE_CXX_STANDARD"])
        assertEquals(CppStandard.LATEST.flag, meson[MesonOptions.CPP_STD])
        assertTrue(meson.getValue(MesonOptions.CPP_STD) != cmake.getValue("CMAKE_CXX_STANDARD"))
    }

    @Test
    fun mesonSetupEmitsExplicitOverrideOptionsOnly() {
        val project =
            MesonProject(
                rootPath = "/tmp/project",
                options = CFamilyBuildSupport.mesonOptions(CStandard.C17, CppStandard.CPP17, overrideStandards = true),
            )
        val rendered = project.options.map { (key, value) -> "-D$key=$value" }
        assertContains(rendered, "-Dc_std=c17")
        assertContains(rendered, "-Dcpp_std=c++17")
    }

    @Test
    fun clangdRunsWithBackgroundIndexingAndClangTidy() {
        val command = ClangdOptions(compileCommandsDir = "/tmp/build").command()

        assertEquals("clangd", command.first())
        assertContains(command, "--background-index")
        assertContains(command, "--clang-tidy")
        assertContains(command, "--enable-config")
        // Apple's clangd logs an error for the bare form and wants an explicit value.
        assertContains(command, "--function-arg-placeholders=true")
        assertContains(command, "--compile-commands-dir=/tmp/build")
    }

    @Test
    fun clangdOmitsTheDatabaseFlagWhenThereIsNoDatabase() {
        val command = ClangdOptions(compileCommandsDir = null).command()
        assertTrue(command.none { it.startsWith("--compile-commands-dir") })
    }

    @Test
    fun clangdConfigDoesNotOverrideCompilationDatabaseStandards() {
        val config = renderClangdConfig(CStandard.LATEST, CppStandard.LATEST)

        val activeLines =
            config.lines().filter {
                it.trimStart().let { line ->
                    line.isNotEmpty() &&
                        !line.startsWith("#")
                }
            }
        assertTrue(activeLines.none { it.contains("CompileFlags") || it.contains("-std=") }, config)
        assertTrue(config.contains("CommentFormat: Doxygen"))
    }

    @Test
    fun writingTheClangdConfigCreatesItOnceAndThenLeavesItAlone() {
        val workspace = createTempDirectory("jetaprog-cfamily").toFile()
        try {
            val first = writeClangdConfig(workspace.absolutePath, CStandard.LATEST, CppStandard.LATEST)
            assertContains(first, "Wrote")

            val configFile = File(workspace, ".clangd")
            assertTrue(configFile.isFile)
            assertTrue(configFile.readText().contains("Doxygen"))

            val second = writeClangdConfig(workspace.absolutePath, CStandard.LATEST, CppStandard.LATEST)
            assertContains(second, "already exists")
        } finally {
            workspace.deleteRecursively()
        }
    }

    /**
     * Guards the argument construction. `--fallback-style` accepts only a named style,
     * so passing inline YAML there made clang-format exit 1 on every call and the
     * formatter silently returned the input untouched.
     */
    @Test
    fun formatterActuallyReformatsWhenClangFormatIsInstalled() {
        val workspace = createTempDirectory("jetaprog-cfamily-real").toFile()
        try {
            val formatter = ClangFormatFormatter(LanguageId.CPP, workspace.absolutePath)
            val result = formatter.format("int  main( ){int x=1;return   x;}", FormattingOptions())
            val formatted = assertIs<FormattingResult.Success>(result).formattedText

            if (formatted == "int  main( ){int x=1;return   x;}") {
                // clang-format is not installed on this machine; the missing-tool path
                // is covered by the test below.
                return
            }
            assertContains(formatted, "int main() {")
            assertTrue(formatted.none { it == '\t' })
        } finally {
            workspace.deleteRecursively()
        }
    }

    @Test
    fun formatterHonoursTheEditorIndentWidthWithoutAProjectStyle() {
        val workspace = createTempDirectory("jetaprog-cfamily-indent").toFile()
        try {
            val formatter = ClangFormatFormatter(LanguageId.CPP, workspace.absolutePath)
            val source = "int f() {\nif (true) {\nreturn 1;\n}\nreturn 0;\n}"
            val formatted =
                assertIs<FormattingResult.Success>(
                    formatter.format(source, FormattingOptions(tabSize = 8)),
                ).formattedText

            if (formatted == source) return // clang-format not installed
            assertContains(formatted, "\n        if (true)")
        } finally {
            workspace.deleteRecursively()
        }
    }

    @Test
    fun formatterLeavesContentUnchangedWhenClangFormatIsMissing() {
        val workspace = createTempDirectory("jetaprog-cfamily-fmt").toFile()
        try {
            val formatter =
                ClangFormatFormatter(
                    languageId = LanguageId.CPP,
                    workspacePath = workspace.absolutePath,
                    clangFormatPath = "jetaprog-clang-format-does-not-exist",
                )

            val source = "int  main( ){return 0;}"
            val result = assertIs<FormattingResult.Success>(formatter.format(source, FormattingOptions()))

            assertEquals(source, result.formattedText)
            assertEquals(emptyList(), result.edits)
        } finally {
            workspace.deleteRecursively()
        }
    }

    @Test
    fun `sysroot is passed to clangd as fallback flags`() {
        val options = ClangdOptions(sysroot = "/SDKs/MacOSX26.5.sdk", fileStatus = false)

        assertEquals(
            mapOf("fallbackFlags" to listOf("-isysroot", "/SDKs/MacOSX26.5.sdk")),
            options.initializationOptions(),
        )
    }

    @Test
    fun `no fallback flags without a sysroot`() {
        assertEquals(mapOf("clangdFileStatus" to true), ClangdOptions(sysroot = null).initializationOptions())
    }

    @Test
    fun clangdOptionsIncludeToolchainAndModuleFlags() {
        val command =
            ClangdOptions(
                queryDriver = "/opt/**/g++-*",
                modulesSupport = true,
                argumentPlaceholders = false,
                headerInsertion = "never",
            ).command()
        assertContains(command, "--query-driver=/opt/**/g++-*")
        assertContains(command, "--experimental-modules-support")
        assertContains(command, "--function-arg-placeholders=false")
        assertContains(command, "--header-insertion=never")
    }
}
