package su.kidoz.jetaprog.app.dotnet

import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.navigation.DefaultNavigationService
import su.kidoz.jetaprog.build.dotnet.DotNetFormatRunner
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.IlSpyDecompiler
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DotNetToolingLiveTest {
    private fun findTool(name: String): File? {
        val home = System.getProperty("user.home")
        val candidates =
            listOf(
                File(home, ".dotnet/tools/$name"),
                File("/opt/homebrew/bin/$name"),
                File("/usr/local/bin/$name"),
                File(home, ".dotnet/tools/$name.exe"),
            )
        val direct = candidates.firstOrNull { it.isFile && it.canExecute() }
        if (direct != null) return direct
        val pathDirs = System.getenv("PATH").orEmpty().split(File.pathSeparator)
        return pathDirs.asSequence().map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }
    }

    private fun coreLibAssembly(): File? {
        val root =
            System.getenv("DOTNET_ROOT")?.let(::File) ?: findTool("dotnet")?.canonicalFile?.parentFile ?: return null
        val sharedDir = File(File(root, "shared"), "Microsoft.NETCore.App")
        val runtimeDir = sharedDir.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name } ?: return null
        return File(runtimeDir, "System.Private.CoreLib.dll").takeIf { it.isFile }
    }

    @Test
    fun csharpierFormatsStdinThroughFormatRunner() =
        runBlocking<Unit> {
            val csharpier = findTool("dotnet-csharpier")
            assumeTrue(csharpier != null, "dotnet-csharpier not installed")
            val runner = DotNetFormatRunner(JvmProcessExecutor(), DotNetToolchain(csharpier = csharpier!!.absolutePath))
            val source =
                (
                    "using System;\n" +
                        "class   Sample{public  int  Value {get;set;}" +
                        " void M(){Console.WriteLine(1);}}\n"
                )
            val formatted = runner.formatCSharpier(File("/tmp/Sample.cs").absolutePath, source)
            assertTrue(formatted.isSuccess, formatted.exceptionOrNull()?.message)
            val text = formatted.getOrThrow()
            assertTrue("class Sample" in text, text)
            assertTrue("    public int Value { get; set; }" in text, text)
            assertFalse("class   Sample" in text)
        }

    @Test
    fun ilSpyListsFindsAndDecompilesBclTypeToReadOnlyCacheFile() =
        runBlocking<Unit> {
            val ilspy = findTool("ilspycmd")
            val coreLib = coreLibAssembly()
            assumeTrue(ilspy != null && coreLib != null, "ilspycmd or runtime CoreLib not available")
            val parent = File(System.getProperty("java.io.tmpdir"), "jetaprog-decompiled")
            val cache = Files.createTempDirectory(parent.apply { mkdirs() }.toPath(), "ilspy-test").toFile()
            try {
                val decompiler =
                    IlSpyDecompiler(
                        JvmProcessExecutor(),
                        DotNetToolchain(ilspy = ilspy!!.absolutePath),
                        cacheDir = cache,
                    )
                val types = decompiler.listTypes(coreLib!!.absolutePath)
                assertTrue(
                    "System.Guid" in types,
                    "expected System.Guid in ${types.size} types; sample=${types.take(5)}",
                )

                val found = decompiler.findType("Guid", listOf(coreLib.absolutePath))
                assertEquals("System.Guid", found?.first)

                val file = decompiler.decompileToCacheFile(coreLib.absolutePath, "System.Guid").getOrThrow()
                assertTrue(file.isFile)
                assertFalse(file.canWrite(), "decompiled reference cache file must be read-only")
                assertTrue("struct Guid" in file.readText())
                val registry = LanguageRegistry(LanguageServerManager(), mockk(relaxed = true))
                val library = LibraryDocument("ilspy", fileUri(file.path), "csharp")
                assertEquals(file.readText(), registry.libraryContent(library))
                assertEquals(null, registry.libraryContent(library.copy(uri = fileUri(coreLib.path))))
                registry.shutdown()
            } finally {
                cache.deleteRecursively()
            }
        }

    @Test
    fun navigationServiceUsesDecompileFallbackWhenLspReturnsNothing() =
        runBlocking<Unit> {
            val root = Files.createTempDirectory("nav-fallback").toFile()
            try {
                val target =
                    NavigationTarget(
                        name = "Guid",
                        qualifiedName = "System.Guid",
                        kind = NavigationSymbolKind.CLASS,
                        filePath = root.resolve("Guid.cs").absolutePath,
                        position = TextPosition(1, 0),
                        languageId = "csharp",
                    )
                val service =
                    DefaultNavigationService(
                        lspClient = null,
                        fileSystem = JvmFileSystem(),
                        workspacePath = root.path,
                        csharpDecompileFallback = { _, _ -> target },
                    )
                val results = service.getDefinitions(root.resolve("Caller.cs").absolutePath, TextPosition(0, 2))
                assertEquals(listOf(target), results)
            } finally {
                root.deleteRecursively()
            }
        }
}
