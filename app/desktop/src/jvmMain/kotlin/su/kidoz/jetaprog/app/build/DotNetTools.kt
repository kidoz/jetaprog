package su.kidoz.jetaprog.app.build

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.settings.model.DotNetToolSettings
import java.io.File
import java.io.IOException

internal data class DotNetInspection(
    val tools: DotNetToolchain,
    val sdks: List<String>,
    val problem: String?,
    val hasRoslyn: Boolean = executable(tools.roslyn),
    val hasDebugger: Boolean = executable(tools.debugger),
)

private fun executable(path: String): Boolean = File(path).let { it.isAbsolute && it.isFile && it.canExecute() }

internal fun DotNetToolSettings.validPaths(): Boolean =
    listOf(cli, roslyn, debugger).all { it.isBlank() || File(it.trim()).isAbsolute }

/** Search the host environment only. Relative PATH entries could point into an open project. */
internal class DotNetTools(
    private val environment: Map<String, String> = System.getenv(),
    private val home: File = File(System.getProperty("user.home")),
    private val windows: Boolean = File.separatorChar == '\\',
) {
    private val path = environment["PATH"].orEmpty()
    private val directories =
        buildList {
            addAll(path.split(File.pathSeparator))
            environment["DOTNET_ROOT"]?.let { add(it) }
            add(home.resolve(".dotnet").path)
            add(home.resolve(".dotnet/tools").path)
            if (windows) {
                environment["ProgramFiles"]?.let { add(File(it, "dotnet").path) }
            } else {
                addAll(listOf("/usr/local/share/dotnet", "/usr/share/dotnet", "/opt/homebrew/bin", "/usr/local/bin"))
            }
        }.map { File(it.trim('"')) }.filter { it.isAbsolute }.distinct()

    private fun find(
        override: String,
        name: String,
    ): String {
        if (override.isNotBlank()) {
            val file = File(override.trim())
            return if (file.isAbsolute) file.path else name
        }
        val executable = if (windows) "$name.exe" else name
        val candidates = directories.asSequence().map { it.resolve(executable) }
        return candidates.firstOrNull { it.isFile && it.canExecute() }?.path ?: name
    }

    fun resolve(settings: DotNetToolSettings): DotNetToolchain {
        val cli = find(settings.cli, "dotnet")
        return DotNetToolchain(
            cli = cli,
            roslyn = find(settings.roslyn, "roslyn-language-server"),
            debugger = find(settings.debugger, "netcoredbg"),
            environment = hostEnvironment(File(cli)),
        )
    }

    private fun hostEnvironment(cli: File): Map<String, String> {
        if (!cli.isAbsolute) return emptyMap()
        val root =
            try {
                cli.canonicalFile.parentFile
            } catch (_: IOException) {
                cli.parentFile
            } ?: return emptyMap()
        return buildMap {
            put("PATH", listOf(root.path, path).filter { it.isNotBlank() }.joinToString(File.pathSeparator))
            if (root.resolve("host/fxr").isDirectory) put("DOTNET_ROOT", root.path)
        }
    }

    suspend fun inspect(
        settings: DotNetToolSettings,
        executor: ProcessExecutor,
    ): DotNetInspection =
        withContext(Dispatchers.IO) {
            val tools = resolve(settings)
            if (!executable(tools.cli)) {
                return@withContext DotNetInspection(
                    tools,
                    emptyList(),
                    "Choose a dotnet executable or install the .NET SDK.",
                )
            }
            val config =
                ProcessConfig(
                    command = listOf(tools.cli, "--list-sdks"),
                    workingDirectory = home.path,
                    environment = tools.environment + mapOf("DOTNET_NOLOGO" to "1", "DOTNET_CLI_UI_LANGUAGE" to "en"),
                    timeoutMillis = TIMEOUT_MS,
                )
            val result =
                executor.executeRaw(config).getOrElse {
                    if (it is CancellationException) throw it
                    return@withContext DotNetInspection(tools, emptyList(), it.message ?: "Unable to run dotnet.")
                }
            val versions = result.stdout.lines().mapNotNull { sdkVersion(it) }
            val error = result.stderr.trim().take(ERROR_LIMIT)
            val problem =
                when {
                    !result.isSuccess -> error.ifBlank { "dotnet exited with code ${result.exitCode}." }
                    versions.isEmpty() -> "No SDKs found. Install an SDK to build projects."
                    else -> null
                }
            DotNetInspection(tools, versions, problem)
        }

    private fun sdkVersion(line: String): String? = SDK.matchEntire(line.trim())?.groupValues?.get(1)

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val ERROR_LIMIT = 180
        val SDK = Regex("""(\d+\.\d+\.\d+\S*)\s+\[.+]""")
    }
}
