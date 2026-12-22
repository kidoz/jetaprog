package su.kidoz.jetaprog.app.dotnet

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.build.dotnet.DotNetEfRunner
import su.kidoz.jetaprog.build.dotnet.DotNetNuGetTools
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/** Live EF Core migration lifecycle and local tool manifest restore. */
@EnabledIfEnvironmentVariable(named = "JETAPROG_DOTNET_NETWORK_TESTS", matches = "1")
class DotNetEfCoreLiveTest {
    @Test
    fun efMigrationsContextsSqlScriptAndLocalToolRestore() =
        runBlocking<Unit> {
            val dotnet =
                sequenceOf(
                    File("/opt/homebrew/bin/dotnet"),
                    File("/usr/local/bin/dotnet"),
                    File(System.getProperty("user.home"), ".dotnet/dotnet"),
                ).firstOrNull { it.isFile && it.canExecute() }
            assumeTrue(dotnet != null, "dotnet SDK not found")
            val root = Files.createTempDirectory("ef-live").toRealPath().toFile()
            try {
                root.resolve(".config").mkdirs()
                root.resolve(".config/dotnet-tools.json").writeText(
                    """{"version":1,"isRoot":true,"tools":{"dotnet-ef":{"version":"8.0.10","commands":["dotnet-ef"]}}}""",
                )
                val project = root.resolve("Shop.csproj")
                project.writeText(
                    """
                    <Project Sdk="Microsoft.NET.Sdk">
                      <PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net10.0</TargetFramework><Nullable>enable</Nullable></PropertyGroup>
                      <ItemGroup>
                        <PackageReference Include="Microsoft.EntityFrameworkCore.Sqlite" Version="8.0.10" />
                        <PackageReference Include="Microsoft.EntityFrameworkCore.Design" Version="8.0.10">
                          <PrivateAssets>all</PrivateAssets>
                        </PackageReference>
                      </ItemGroup>
                    </Project>
                    """.trimIndent(),
                )
                root.resolve("Program.cs").writeText(
                    """
                    using Microsoft.EntityFrameworkCore;
                    public class Program { public static void Main() { } }
                    public class ShopContext : DbContext
                    {
                        public DbSet<Order> Orders => Set<Order>();
                        protected override void OnConfiguring(DbContextOptionsBuilder optionsBuilder)
                            => optionsBuilder.UseSqlite("Data Source=shop.db");
                    }
                    public class Order { public int Id { get; set; } public string Title { get; set; } = ""; }
                    """.trimIndent(),
                )

                val processes = JvmProcessExecutor()
                val tools = DotNetToolchain(cli = dotnet!!.path)
                val nuGetTools = DotNetNuGetTools(processes, tools)
                val restoreOutput = nuGetTools.restoreTools(root.path)
                assertTrue(restoreOutput.isNotBlank(), restoreOutput)
                val localTools = nuGetTools.listTools(root.path, global = false)
                assertTrue(
                    localTools.any { it.packageId == "dotnet-ef" && it.version == "8.0.10" },
                    "local tools: $localTools",
                )

                val build =
                    processes
                        .execute(
                            listOf(dotnet.path, "build", project.path, "-v:q"),
                            root.path,
                            emptyMap(),
                            240_000,
                        ).getOrThrow()
                assertTrue(build.isSuccess, build.stdout + build.stderr)

                val ef = DotNetEfRunner(processes, tools)
                val contexts = ef.contexts(project.path, "net10.0")
                assertTrue(contexts.isSuccess && "ShopContext" in contexts.output, "contexts: ${contexts.output}")

                val added = ef.addMigration(project.path, "InitOrders", "net10.0")
                assertTrue(added.isSuccess, "addMigration failed: ${added.output}")

                val (migResult, migrations) = ef.migrations(project.path, "net10.0")
                assertTrue(migResult.isSuccess, "migrations list failed: ${migResult.output}")
                assertTrue(
                    migrations.any { "InitOrders" in it.name },
                    "parsed migrations: $migrations (raw: ${migResult.output})",
                )

                val script = ef.migrationScript(project.path, idempotent = false, framework = "net10.0")
                assertTrue(
                    script.isSuccess && "CREATE TABLE" in script.output,
                    "script failed: ${script.output.takeLast(2000)}",
                )

                val removed = ef.removeMigration(project.path, "net10.0")
                assertTrue(removed.isSuccess, "removeMigration failed: ${removed.output}")
            } finally {
                root.deleteRecursively()
            }
        }
}
