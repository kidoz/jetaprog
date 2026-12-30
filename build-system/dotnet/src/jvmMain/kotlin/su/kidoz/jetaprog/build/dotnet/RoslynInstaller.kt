package su.kidoz.jetaprog.build.dotnet

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetToolBootstrap.Companion.ROSLYN_VERSION
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

private val logger = KotlinLogging.logger {}

internal class RoslynInstaller(
    private val download: (String, File) -> Unit,
    private val runCli: suspend (List<String>, Map<String, String>, File) -> Result<ProcessResult>,
    private val pins: Map<String, String> = roslynPins,
    private val audit: (String) -> Unit = { logger.info { it } },
) {
    suspend fun install(
        cli: String,
        environment: Map<String, String>,
        toolsDir: File,
    ): Result<DotNetToolInstallResult> =
        withContext(Dispatchers.IO) {
            val event = "Roslyn installation version=$ROSLYN_VERSION source=api.nuget.org"
            var stage = "runtime"
            audit("$event outcome=started")
            try {
                toolsDir.mkdirs()
                val info = runCli(listOf(cli, "--info"), environment, toolsDir).getOrThrow().stdout
                val rid = runtimeIdentifier(info)
                stage = "download"
                val work = Files.createTempDirectory(toolsDir.toPath(), ".roslyn-").toFile()
                try {
                    val feed = work.resolve("feed").apply { mkdir() }
                    val packages =
                        listOf("", rid).map { platform ->
                            val id = if (platform.isEmpty()) ROSLYN_PACKAGE else "$ROSLYN_PACKAGE.$platform"
                            val file = feed.resolve("$id.$ROSLYN_VERSION.nupkg")
                            download(id, file)
                            file to pins.getValue(platform)
                        }
                    stage = "verification"
                    packages.forEach { (file, hash) ->
                        check(file.inputStream().sha256() == hash) {
                            "Roslyn SHA-256 verification failed for ${file.name}"
                        }
                    }
                    audit("$event platform=$rid outcome=verified")
                    stage = "install"
                    val destination = toolsDir.resolve("roslyn/$ROSLYN_VERSION/$rid")
                    val staged = work.resolve("tool")
                    val existing = destination.exists()
                    if (!existing) installOffline(cli, environment, work, staged)
                    stage = "payload"
                    val root = if (existing) destination else staged
                    val executable = verifyPayload(root, rid, packages.last().first)
                    if (!existing) {
                        stage = "publish"
                        destination.parentFile.mkdirs()
                        Files.move(staged.toPath(), destination.toPath())
                    }
                    val path = destination.resolve(executable.relativeTo(root)).absolutePath
                    audit("$event platform=$rid outcome=success existing=$existing")
                    Result.success(DotNetToolInstallResult(path, "Roslyn $ROSLYN_VERSION verified and ready"))
                } finally {
                    if (!work.deleteRecursively()) {
                        logger.warn {
                            "Could not remove temporary Roslyn installation files"
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                audit("$event stage=$stage outcome=cancelled")
                throw cancelled
            } catch (failure: Exception) {
                audit("$event stage=$stage outcome=failed error=${failure.javaClass.simpleName}")
                Result.failure(failure)
            }
        }

    private fun runtimeIdentifier(info: String): String {
        check(
            Regex("""(?m)^\s*Microsoft\.NETCore\.App\s+(\d+)\.""").findAll(info).any {
                it.groupValues[1].toInt() >= 10
            },
        ) { "Roslyn language server requires a .NET 10.0 or later runtime." }
        val rid = Regex("""(?m)^\s*RID:\s*(\S+)""").find(info)?.groupValues?.get(1)
        check(!rid.isNullOrEmpty() && rid in pins) { "No verified Roslyn package for this .NET SDK platform." }
        return rid
    }

    private suspend fun installOffline(
        cli: String,
        environment: Map<String, String>,
        work: File,
        target: File,
    ) {
        val config = work.resolve("NuGet.Config")
        config.writeText(
            """<configuration><packageSources><clear/><add key="verified" value="feed"/>""" +
                "</packageSources></configuration>",
        )
        val command =
            listOf(
                cli,
                "tool",
                "install",
                ROSLYN_PACKAGE,
                "--version",
                "[$ROSLYN_VERSION]",
                "--tool-path",
                target.absolutePath,
                "--configfile",
                config.absolutePath,
                "--no-cache",
            )
        runCli(command, environment + ("NUGET_PACKAGES" to work.resolve("cache").absolutePath), work).onFailure {
            throw it
        }
    }

    // Only expose the platform executable after checking the installed tree against the pinned archive.
    private fun verifyPayload(
        root: File,
        rid: String,
        archive: File,
    ): File {
        val store = root.resolve(".store/$ROSLYN_PACKAGE/$ROSLYN_VERSION/$ROSLYN_PACKAGE.$rid/$ROSLYN_VERSION")
        val prefix = "tools/net10.0/$rid/"
        val payload = store.resolve(prefix)
        val expected = mutableSetOf<File>()
        ZipFile(archive).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory || !entry.name.startsWith(prefix)) continue
                val file = store.resolve(entry.name)
                check(file.isFile && !Files.isSymbolicLink(file.toPath()) && file.length() == entry.size) {
                    "Roslyn installation is missing or damaged: ${file.name}"
                }
                check(zip.getInputStream(entry).sha256() == file.inputStream().sha256()) {
                    "Roslyn file verification failed: ${file.name}"
                }
                expected += file
            }
        }
        check(payload.walkTopDown().all { !Files.isSymbolicLink(it.toPath()) && (it.isDirectory || it in expected) }) {
            "Unexpected files in the Roslyn installation"
        }
        val executable = payload.resolve(DotNetToolBootstrap.roslynExecutableName())
        check(executable in expected && executable.canExecute()) { "Roslyn executable unavailable after installation" }
        return executable
    }
}
