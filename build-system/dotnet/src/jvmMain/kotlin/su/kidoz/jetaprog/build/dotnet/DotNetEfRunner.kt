package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor

/** Parsed EF Core migration summary. */
public data class EfMigrationEntry(
    val name: String,
    val applied: Boolean,
)

/** Result of a non-interactive EF Core CLI command. */
public data class EfCommandResult(
    val output: String,
    val exitCode: Int,
) {
    /** True when EF exited with code 0. */
    public val isSuccess: Boolean get() = exitCode == 0
}

/** Runs `dotnet ef` commands for EF workbench panels, serialized to avoid concurrent builds of one target. */
public class DotNetEfRunner(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain,
) {
    private val lock = Mutex()

    /** List DbContext classes in the selected project. */
    public suspend fun contexts(
        projectPath: String,
        framework: String? = null,
    ): EfCommandResult = run(projectPath, listOf("dbcontext", "list"), framework)

    /** List migrations (parsed into name and applied status). */
    public suspend fun migrations(
        projectPath: String,
        framework: String? = null,
    ): Pair<EfCommandResult, List<EfMigrationEntry>> {
        val result = run(projectPath, listOf("migrations", "list"), framework)
        val parsed = if (result.isSuccess) parseMigrationList(result.output) else emptyList()
        return result to parsed
    }

    /** Add a new migration with the given name. */
    public suspend fun addMigration(
        projectPath: String,
        name: String,
        framework: String? = null,
    ): EfCommandResult {
        require(
            Regex("""^[A-Za-z_][A-Za-z0-9_]*$""").matches(name.trim()),
        ) { "Migration name must be a valid C# identifier" }
        return run(projectPath, listOf("migrations", "add", name.trim()), framework)
    }

    /** Remove the latest migration. */
    public suspend fun removeMigration(
        projectPath: String,
        framework: String? = null,
    ): EfCommandResult = run(projectPath, listOf("migrations", "remove"), framework)

    /** Apply migrations to the database (up to [targetMigration] when specified). */
    public suspend fun updateDatabase(
        projectPath: String,
        targetMigration: String? = null,
        framework: String? = null,
    ): EfCommandResult =
        run(
            projectPath,
            listOf("database", "update") +
                (targetMigration?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()),
            framework,
        )

    /** Generate idempotent or plain SQL migration script between optional from/to migrations. */
    public suspend fun migrationScript(
        projectPath: String,
        fromMigration: String? = null,
        toMigration: String? = null,
        idempotent: Boolean = false,
        framework: String? = null,
    ): EfCommandResult {
        val args =
            buildList {
                addAll(listOf("migrations", "script"))
                if (!fromMigration.isNullOrBlank()) add(fromMigration)
                if (!toMigration.isNullOrBlank()) add(toMigration)
                if (idempotent) add("--idempotent")
            }
        return run(projectPath, args, framework, timeoutMs = SCRIPT_TIMEOUT_MS)
    }

    /** Scaffold a DbContext from a database connection string and provider package. */
    public suspend fun scaffold(
        projectPath: String,
        connection: String,
        provider: String,
        outputDirectory: String = "Models",
        contextName: String? = null,
        framework: String? = null,
    ): EfCommandResult {
        require(connection.isNotBlank() && provider.isNotBlank()) { "Connection string and provider are required" }
        val args =
            buildList {
                addAll(
                    listOf(
                        "dbcontext",
                        "scaffold",
                        connection,
                        provider,
                        "--output-dir",
                        outputDirectory,
                        "--force",
                        "--no-onconfiguring",
                    ),
                )
                contextName?.takeIf { it.isNotBlank() }?.let { addAll(listOf("--context", it)) }
            }
        return run(projectPath, args, framework, timeoutMs = SCRIPT_TIMEOUT_MS)
    }

    private suspend fun run(
        projectPath: String,
        args: List<String>,
        framework: String?,
        timeoutMs: Long = EF_TIMEOUT_MS,
    ): EfCommandResult =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val dir =
                    java.io
                        .File(
                            projectPath,
                        ).let { if (it.isDirectory) it else it.parentFile ?: java.io.File(".") }
                val command =
                    buildList {
                        addAll(tools.cli.split(" ").filter { it.isNotBlank() })
                        add("ef")
                        addAll(args)
                        addAll(listOf("--project", projectPath))
                        framework?.let { addAll(listOf("--framework", it)) }
                        add("--no-color")
                    }
                val config =
                    ProcessConfig(
                        command = command,
                        workingDirectory = dir.path,
                        environment =
                            tools.environment +
                                mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
                        timeoutMillis = timeoutMs,
                    )
                val result =
                    processes.executeRaw(config).getOrElse { failure ->
                        return@withContext EfCommandResult(failure.message ?: "dotnet ef failed", -1)
                    }
                EfCommandResult((result.stdout + result.stderr).trim(), result.exitCode)
            }
        }

    private companion object {
        const val EF_TIMEOUT_MS = 300_000L
        const val SCRIPT_TIMEOUT_MS = 300_000L
    }
}

internal fun parseMigrationList(output: String): List<EfMigrationEntry> =
    output
        .lineSequence()
        .map { it.trim() }
        .filter {
            it.isNotEmpty() && !it.startsWith("Build") && !it.startsWith("Microsoft") && !it.startsWith("info:") &&
                !it.startsWith("warn")
        }.filter {
            Regex(
                """^\d{14}_[A-Za-z0-9_]+""",
            ).containsMatchIn(it) || it.endsWith("(Pending)", ignoreCase = true)
        }.map { line ->
            val clean = line.removeSuffix("(Pending)").trim()
            EfMigrationEntry(name = clean, applied = !line.contains("(Pending)", ignoreCase = true))
        }.toList()
