package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.build.dotnet.DotNetToolBootstrap.Companion.ROSLYN_VERSION
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoslynInstallerTest {
    private val rid = "win-x64"
    private val name = DotNetToolBootstrap.roslynExecutableName()
    private val entry = "tools/net10.0/$rid/$name"
    private val archive =
        ByteArrayOutputStream()
            .also { bytes ->
                ZipOutputStream(bytes).use {
                    it.putNextEntry(ZipEntry(entry))
                    it.write("tool".toByteArray())
                    it.closeEntry()
                }
            }.toByteArray()
    private val events = mutableListOf<String>()
    private var installs = 0

    private fun fixture(
        rejected: String? = null,
        payload: String = "tool",
        fail: Boolean = false,
    ): RoslynInstaller {
        val hash = archive.inputStream().sha256()
        return RoslynInstaller(
            download = { id, file ->
                if (id == rejected) file.writeText("modified") else file.writeBytes(archive)
            },
            runCli = { args, env, work ->
                if ("--info" in args) {
                    Result.success(ProcessResult(0, "RID: $rid\n  Microsoft.NETCore.App 10.0.1 [/runtime]", ""))
                } else {
                    installs++
                    assertEquals(listOf("dotnet", "tool", "install", ROSLYN_PACKAGE), args.take(4))
                    assertEquals("[$ROSLYN_VERSION]", args[args.indexOf("--version") + 1])
                    assertFalse("--prerelease" in args)
                    assertTrue(File(args[args.indexOf("--configfile") + 1]).readText().contains("<clear/>"))
                    assertEquals(work.resolve("cache").absolutePath, env["NUGET_PACKAGES"])
                    val target = File(args[args.indexOf("--tool-path") + 1])
                    val store = ".store/$ROSLYN_PACKAGE/$ROSLYN_VERSION/$ROSLYN_PACKAGE.$rid/$ROSLYN_VERSION"
                    val bin = target.resolve("$store/$entry")
                    bin.parentFile.mkdirs()
                    bin.writeText(payload)
                    bin.setExecutable(true)
                    if (fail) {
                        Result.failure(IllegalStateException("private cli output"))
                    } else {
                        Result
                            .success(ProcessResult(0, "", ""))
                    }
                }
            },
            pins = mapOf("" to hash, rid to hash),
            audit = { events += it },
        )
    }

    private fun inToolsDir(test: suspend (File) -> Unit) =
        runBlocking {
            val root = Files.createTempDirectory("roslyn test ").toFile()
            try {
                test(root)
                assertFalse(root.listFiles().orEmpty().any { it.name.startsWith(".roslyn-") })
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun verifiesBeforeInstallingAndRechecksExistingFiles() =
        inToolsDir { root ->
            val installer = fixture()
            val path = installer.install("dotnet", emptyMap(), root).getOrThrow().executablePath
            assertEquals(path, installer.install("dotnet", emptyMap(), root).getOrThrow().executablePath)
            assertEquals(1, installs)
            assertTrue(events.last().contains("outcome=success"))
            assertTrue(events.all { it.contains(ROSLYN_VERSION) })
            File(path).writeText("oops")
            assertTrue(installer.install("dotnet", emptyMap(), root).isFailure)
            assertTrue(events.last().contains("stage=payload outcome=failed"))
        }

    @Test
    fun refusesEitherModifiedPackageBeforeRunningToolInstall() =
        inToolsDir { root ->
            for (id in listOf(ROSLYN_PACKAGE, "$ROSLYN_PACKAGE.$rid")) {
                assertTrue(fixture(rejected = id).install("dotnet", emptyMap(), root).isFailure)
                assertTrue(events.last().contains("stage=verification outcome=failed"))
            }
            assertEquals(0, installs)
            assertFalse(root.resolve("roslyn").exists())
        }

    @Test
    fun failedOrCorruptInstallPreservesPreviousVersionAndOmitsPrivateOutput() =
        inToolsDir { root ->
            val old = root.resolve("roslyn/old")
            old.parentFile.mkdirs()
            old.writeText("existing")
            assertTrue(fixture(fail = true).install("dotnet", emptyMap(), root).isFailure)
            assertTrue(events.last().contains("stage=install outcome=failed"))
            assertTrue(fixture(payload = "oops").install("dotnet", emptyMap(), root).isFailure)
            assertFalse(root.resolve("roslyn/$ROSLYN_VERSION").exists())
            assertEquals("existing", old.readText())
            assertTrue(events.none { it.contains("private") || it.contains(root.path) })
        }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_TEST_ROSLYN_INSTALL", matches = "1")
    fun installsRealPackagesIntoIsolatedDirectory() =
        inToolsDir { root ->
            val bootstrap = DotNetToolBootstrap(JvmProcessExecutor())
            val env = mapOf("DOTNET_CLI_HOME" to root.path, "DOTNET_CLI_TELEMETRY_OPTOUT" to "1")
            val result = bootstrap.installRoslyn("dotnet", env, root).getOrThrow()
            assertTrue(File(result.executablePath).canExecute())
            assertEquals(result.executablePath, bootstrap.findManagedRoslyn(root))
        }
}
