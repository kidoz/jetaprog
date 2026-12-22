package su.kidoz.jetaprog.app.dotnet

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies Visual Basic and F# console projects build and run through the selected .NET CLI. */
class DotNetVbFsRunTest {
    @Test
    fun visualBasicAndFSharpProjectsRunViaDotNetCli() =
        runBlocking<Unit> {
            val dotnet =
                sequenceOf(
                    File("/opt/homebrew/bin/dotnet"),
                    File("/usr/local/bin/dotnet"),
                    File(System.getProperty("user.home"), ".dotnet/dotnet"),
                ).firstOrNull { it.isFile && it.canExecute() } ?: return@runBlocking assumeTrue(false)
            assumeTrue(dotnet.isFile)
            val root = Files.createTempDirectory("vb-fs-run").toRealPath().toFile()
            try {
                val vbDir = File(root, "vbapp").apply { mkdirs() }
                vbDir.resolve("VbApp.vbproj").writeText(
                    """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>""",
                )
                vbDir
                    .resolve(
                        "Program.vb",
                    ).writeText(
                        "Module Program\n    Sub Main()\n        System.Console.WriteLine(\"VB_OK\")\n    End Sub\nEnd Module\n",
                    )

                val fsDir = File(root, "fsapp").apply { mkdirs() }
                fsDir.resolve("FsApp.fsproj").writeText(
                    """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net10.0</TargetFramework></PropertyGroup><ItemGroup><Compile Include="Program.fs" /></ItemGroup></Project>""",
                )
                fsDir
                    .resolve(
                        "Program.fs",
                    ).writeText("module Program\n\n[<EntryPoint>]\nlet main _ =\n    printfn \"FS_OK\"\n    0\n")

                val processes = JvmProcessExecutor()
                val vbBuild =
                    processes
                        .execute(
                            listOf(dotnet.path, "build", vbDir.resolve("VbApp.vbproj").path, "-v:q"),
                            root.path,
                            emptyMap(),
                            180_000,
                        ).getOrThrow()
                assertTrue(vbBuild.isSuccess, vbBuild.stdout + vbBuild.stderr)
                val vbRun =
                    processes
                        .execute(
                            listOf(dotnet.path, "run", "--no-build", "--project", vbDir.resolve("VbApp.vbproj").path),
                            root.path,
                            emptyMap(),
                            120_000,
                        ).getOrThrow()
                assertTrue(vbRun.isSuccess && "VB_OK" in vbRun.stdout, vbRun.stdout + vbRun.stderr)

                val fsBuild =
                    processes
                        .execute(
                            listOf(dotnet.path, "build", fsDir.resolve("FsApp.fsproj").path, "-v:q"),
                            root.path,
                            emptyMap(),
                            180_000,
                        ).getOrThrow()
                assertTrue(fsBuild.isSuccess, fsBuild.stdout + fsBuild.stderr)
                val fsRun =
                    processes
                        .execute(
                            listOf(dotnet.path, "run", "--no-build", "--project", fsDir.resolve("FsApp.fsproj").path),
                            root.path,
                            emptyMap(),
                            120_000,
                        ).getOrThrow()
                assertEquals(0, fsRun.exitCode, fsRun.stdout + fsRun.stderr)
                assertTrue("FS_OK" in fsRun.stdout, fsRun.stdout + fsRun.stderr)
            } finally {
                root.deleteRecursively()
            }
        }
}
