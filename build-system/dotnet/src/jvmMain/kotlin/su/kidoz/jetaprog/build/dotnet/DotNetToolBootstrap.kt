package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Result of a tool bootstrap step, suitable for settings UI display. */
public data class DotNetToolInstallResult(
    val executablePath: String,
    val message: String,
)

/** Installs or locates Roslyn LSP, netcoredbg and related binaries without touching global state. */
public class DotNetToolBootstrap(
    private val processes: ProcessExecutor,
    private val httpClient: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build(),
    private val osName: String = System.getProperty("os.name"),
    private val osArch: String = System.getProperty("os.arch"),
) {
    /** Locate a previously installed Roslyn server under the managed root (passive check only). */
    public fun findManagedRoslyn(toolsDir: File = defaultToolsDirectory()): String? =
        findExecutableUnder(File(toolsDir, "roslyn"), roslynExecutableName())

    /** Locate a previously downloaded netcoredbg executable under the managed root. */
    public fun findManagedNetCoreDbg(toolsDir: File = defaultToolsDirectory()): String? =
        findExecutableUnder(File(toolsDir, "netcoredbg"), debuggerExecutableName())

    /**
     * Install `roslyn-language-server` as a prerelease .NET tool into a managed tool directory.
     * Requires a .NET 10+ runtime installed on the host.
     */
    public suspend fun installRoslyn(
        cli: String,
        environment: Map<String, String> = emptyMap(),
        toolsDir: File = defaultToolsDirectory(),
    ): Result<DotNetToolInstallResult> {
        val runtimes = runCli(listOf(cli, "--list-runtimes"), environment, toolsDir)
        if (runtimes.isFailure) {
            return Result.failure(
                IllegalStateException(runtimes.exceptionOrNull()?.message ?: "Cannot run dotnet --list-runtimes"),
            )
        }
        val hasNet10 =
            runtimes.getOrThrow().stdout.lineSequence().any { line ->
                val parts = line.trim().split(Regex("\\s+"))
                parts.getOrNull(0) == "Microsoft.NETCore.App" &&
                    (parts.getOrNull(1)?.substringBefore('.')?.toIntOrNull() ?: 0) >= 10
            }
        if (!hasNet10) {
            return Result.failure(
                IllegalStateException(
                    "Roslyn language server requires a .NET 10.0 or later runtime. Install a newer SDK/runtime first.",
                ),
            )
        }

        val targetDir = File(toolsDir, "roslyn").apply { mkdirs() }
        val path = targetDir.absolutePath
        val install =
            runCli(
                listOf(cli, "tool", "install", "--tool-path", path, "roslyn-language-server", "--prerelease"),
                environment,
                targetDir,
            )
        val succeeded =
            if (install.isSuccess) {
                true
            } else {
                runCli(
                    listOf(cli, "tool", "update", "--tool-path", path, "roslyn-language-server", "--prerelease"),
                    environment,
                    targetDir,
                ).isSuccess
            }
        if (!succeeded) {
            return Result.failure(
                IllegalStateException(install.exceptionOrNull()?.message ?: "dotnet tool install failed"),
            )
        }
        val executable =
            findManagedRoslyn(toolsDir)
                ?: return Result.failure(
                    IllegalStateException("Roslyn installed, but executable was not found under $path"),
                )
        return Result.success(DotNetToolInstallResult(executable, "Roslyn language server installed in $targetDir"))
    }

    /** Download the matching netcoredbg release archive from GitHub into the managed tools directory. */
    public suspend fun downloadNetCoreDbg(
        toolsDir: File = defaultToolsDirectory(),
        version: String = DEFAULT_NETCOREDBG_VERSION,
        baseUrl: String = "https://github.com/Samsung/netcoredbg/releases/download",
    ): Result<DotNetToolInstallResult> {
        val asset =
            netCoreDbgAssetName(osName, osArch)
                ?: return Result.failure(
                    IllegalStateException(
                        "No official netcoredbg archive for $osName ($osArch). Set the debugger path manually.",
                    ),
                )
        val url = "$baseUrl/$version/$asset"
        val request =
            HttpRequest
                .newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(2))
                .GET()
                .build()
        val bytes =
            withContext(Dispatchers.IO) {
                runCatching {
                    val response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray())
                    check(response.statusCode() in 200..299) { "Download failed (HTTP ${response.statusCode()}): $url" }
                    response.body()
                }
            }.getOrElse { error ->
                return Result.failure(IllegalStateException("Could not download netcoredbg: ${error.message}", error))
            }

        return withContext(Dispatchers.IO) {
            runCatching {
                val parent = File(toolsDir, "netcoredbg").apply { mkdirs() }
                val destination = File(parent, version).absoluteFile
                val staging = Files.createTempDirectory(parent.toPath(), "staging-").toFile()
                try {
                    if (asset.endsWith(".zip")) {
                        ByteArrayInputStream(bytes).use { input -> extractZip(input, staging) }
                    } else {
                        extractTarGz(bytes, staging)
                    }
                    staging.walkTopDown().forEach { file -> if (file.isFile) file.setExecutable(true, false) }
                    val stagedExe =
                        staging.walkTopDown().firstOrNull { file ->
                            file.isFile && file.name == debuggerExecutableName() && !file.path.contains("__MACOSX")
                        } ?: error("Archive did not contain ${debuggerExecutableName()}")
                    val relativeExe = stagedExe.relativeTo(staging).path

                    if (destination.exists()) destination.deleteRecursively()
                    check(staging.renameTo(destination)) { "Could not finalize netcoredbg directory at $destination" }
                    val exe = File(destination, relativeExe).absolutePath
                    File(exe).setExecutable(true, false)
                    check(File(exe).isFile) { "netcoredbg executable missing after extraction" }
                    DotNetToolInstallResult(exe, "netcoredbg $version ready at $exe")
                } finally {
                    if (staging.exists()) staging.deleteRecursively()
                }
            }
        }
    }

    private suspend fun runCli(
        command: List<String>,
        environment: Map<String, String>,
        workingDir: File,
    ): Result<ProcessResult> {
        workingDir.mkdirs()
        val config =
            ProcessConfig(
                command = command,
                workingDirectory = workingDir.absolutePath,
                environment = environment + mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
                timeoutMillis = TOOL_INSTALL_TIMEOUT_MS,
            )
        return processes.executeRaw(config).mapCatching { result ->
            check(result.isSuccess) {
                (result.stderr + "\n" + result.stdout)
                    .trim()
                    .takeLast(
                        2000,
                    ).ifBlank { "dotnet exited with ${result.exitCode}" }
            }
            result
        }
    }

    public companion object {
        /** Latest verified netcoredbg release tag from Samsung/netcoredbg. */
        public const val DEFAULT_NETCOREDBG_VERSION: String = "3.2.0-1092"

        private const val TOOL_INSTALL_TIMEOUT_MS = 300_000L

        /** Root directory for JetaProg-managed .NET tools. Overridable via `jetaprog.dotnet.tools.dir`. */
        public fun defaultToolsDirectory(): File =
            System.getProperty("jetaprog.dotnet.tools.dir")?.let(::File)
                ?: File(System.getProperty("user.home"), ".jetaprog/tools")

        /** Command file name for the Roslyn server executable on this OS. */
        public fun roslynExecutableName(): String =
            if (File.separatorChar == '\\') "roslyn-language-server.exe" else "roslyn-language-server"

        /** Command file name for the netcoredbg executable on this OS. */
        public fun debuggerExecutableName(): String = if (File.separatorChar == '\\') "netcoredbg.exe" else "netcoredbg"

        /** Archive file name published by Samsung/netcoredbg releases for the given OS/arch. */
        public fun netCoreDbgAssetName(
            osName: String,
            osArch: String,
        ): String? {
            val os = osName.lowercase()
            val arch = osArch.lowercase()
            return when {
                "win" in os && arch in setOf("x86_64", "amd64") -> "netcoredbg-win64.zip"
                ("mac" in os || "darwin" in os) && arch in setOf("aarch64", "arm64") -> "netcoredbg-osx-arm64.zip"
                "linux" in os && arch in setOf("x86_64", "amd64") -> "netcoredbg-linux-amd64.tar.gz"
                "linux" in os && arch in setOf("aarch64", "arm64") -> "netcoredbg-linux-arm64.tar.gz"
                else -> null
            }
        }

        internal fun findExecutableUnder(
            directory: File,
            name: String,
        ): String? {
            if (!directory.isDirectory) return null
            val direct = directory.listFiles()?.firstOrNull { it.name == name && it.isFile && it.canExecute() }
            if (direct != null) return direct.absolutePath
            return directory
                .walkTopDown()
                .maxDepth(8)
                .firstOrNull {
                    it.isFile && it.name == name && it.canExecute()
                }?.absolutePath
        }

        internal fun extractZip(
            input: InputStream,
            targetDir: File,
        ) {
            val rootPath = targetDir.canonicalFile.toPath()
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val entryName = entry.name
                    if (!entryName.startsWith("__MACOSX") && !entryName.contains("/._")) {
                        val out = File(targetDir, entryName)
                        val normalized = out.canonicalFile.toPath()
                        require(normalized.startsWith(rootPath)) { "Unsafe archive entry $entryName" }
                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { output -> zip.copyTo(output) }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }

        internal fun extractTarGz(
            archive: ByteArray,
            targetDir: File,
        ) {
            val rootPath = targetDir.canonicalFile.toPath()
            GZIPInputStream(ByteArrayInputStream(archive)).use { input ->
                var longName: String? = null
                while (true) {
                    val header = ByteArray(512)
                    val read = readFully(input, header)
                    if (read == 0) break
                    check(read == 512) { "Truncated tar header" }
                    if (header.all { it.toInt() == 0 }) break

                    val size = parseOctal(header, 124, 12)
                    val typeFlag = header[156].toInt().toChar()
                    val name = longName ?: headerName(header)
                    longName = null
                    if (typeFlag == 'L') {
                        val data = readBlockData(input, size)
                        longName = data.toString(Charsets.UTF_8).trimEnd('\u0000', '\n')
                        continue
                    }

                    val entryName = name.trim()
                    if (entryName.isNotEmpty()) {
                        val out = File(targetDir, entryName)
                        val normalized = out.canonicalFile.toPath()
                        require(normalized.startsWith(rootPath)) { "Unsafe tar entry $entryName" }
                        if (typeFlag == '5' || entryName.endsWith('/')) {
                            out.mkdirs()
                            skipFully(input, size)
                            skipPadding(input, size)
                            continue
                        }
                        if (typeFlag == '0' || typeFlag == '\u0000') {
                            out.parentFile?.mkdirs()
                            var remaining = size
                            out.outputStream().use { output ->
                                val buffer = ByteArray(8192)
                                while (remaining > 0) {
                                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                    if (count < 0) throw IllegalStateException("Truncated tar entry $entryName")
                                    output.write(buffer, 0, count)
                                    remaining -= count
                                }
                            }
                            out.setExecutable(true, false)
                            skipPadding(input, size)
                            continue
                        }
                    }
                    skipFully(input, size)
                    skipPadding(input, size)
                }
            }
        }

        private fun headerName(header: ByteArray): String {
            fun field(
                from: Int,
                to: Int,
            ) = String(header, from, to - from, Charsets.UTF_8).substringBefore('\u0000').trim()
            val prefix = field(345, 500)
            val name = field(0, 100)
            return if (prefix.isNotEmpty()) "$prefix/$name" else name
        }

        private fun parseOctal(
            header: ByteArray,
            offset: Int,
            length: Int,
        ): Long {
            val text = String(header, offset, length, Charsets.UTF_8).substringBefore('\u0000').trim()
            return text.toLongOrNull(8) ?: 0L
        }

        private fun readFully(
            input: InputStream,
            buffer: ByteArray,
        ): Int {
            var total = 0
            while (total < buffer.size) {
                val count = input.read(buffer, total, buffer.size - total)
                if (count < 0) break
                total += count
            }
            return total
        }

        private fun readBlockData(
            input: InputStream,
            size: Long,
        ): ByteArray {
            val data = ByteArray(size.toInt())
            check(readFully(input, data) == data.size) { "Truncated tar data" }
            skipPadding(input, size)
            return data
        }

        private fun skipPadding(
            input: InputStream,
            size: Long,
        ) {
            val remainder = size % 512
            if (remainder > 0) skipFully(input, 512 - remainder)
        }

        private fun skipFully(
            input: InputStream,
            count: Long,
        ) {
            var remaining = count
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped <= 0) {
                    if (input.read() < 0) break
                    remaining--
                } else {
                    remaining -= skipped
                }
            }
        }
    }
}
