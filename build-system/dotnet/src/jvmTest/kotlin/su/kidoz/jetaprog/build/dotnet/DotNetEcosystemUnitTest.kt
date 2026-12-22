package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotNetEcosystemUnitTest {
    private class FakeExecutor(
        private val onRaw: (ProcessConfig) -> ProcessResult,
    ) : ProcessExecutor {
        val configs = mutableListOf<ProcessConfig>()

        override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
            configs += config
            return Result.success(onRaw(config))
        }

        override suspend fun execute(
            command: List<String>,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> = executeRaw(ProcessConfig(command, workingDirectory, environment, timeoutMillis))

        override suspend fun executeShell(
            command: String,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> = Result.failure(UnsupportedOperationException())

        override suspend fun start(config: ProcessConfig): Result<RunningProcess> =
            Result.failure(UnsupportedOperationException())
    }

    @Test
    fun launchSettingsProfilesMergeEnvironmentUrlsAndArguments() {
        val json =
            """
            {
              // Comment line
              "profiles": {
                "https": {
                  "commandName": "Project",
                  "applicationUrl": "https://localhost:7043;http://localhost:5043",
                  "launchBrowser": true,
                  "commandLineArgs": "--flag \"two words\" plain",
                  "environmentVariables": { "ASPNETCORE_ENVIRONMENT": "Development" }
                },
                "IIS": { "commandName": "IISExpress", "applicationUrl": "http://localhost:1234" }
              }
            }
            """.trimIndent()
        val profiles = DotNetLaunchSettings.parse(json)
        assertEquals(listOf("https", "IIS"), profiles.keys.toList())
        val https = profiles.getValue("https")
        assertTrue(https.runsViaProjectCommand)
        val env = DotNetLaunchSettings.environmentFor(https)
        assertEquals("Development", env["ASPNETCORE_ENVIRONMENT"])
        assertEquals("https://localhost:7043;http://localhost:5043", env["ASPNETCORE_URLS"])
        assertEquals(listOf("--flag", "two words", "plain"), DotNetLaunchSettings.argumentsFor(https, emptyList()))
        assertEquals(listOf("--override"), DotNetLaunchSettings.argumentsFor(https, listOf("--override")))
        assertFalse(profiles.getValue("IIS").runsViaProjectCommand)
    }

    @Test
    fun aspNetEndpointsExtractMinimalApisGroupsAndControllers() {
        val source =
            """
            var group = app.MapGroup("/api/v1");
            app.MapGet("/health", () => "ok");
            group.MapPost("/orders", CreateOrder);
            [Route("api/[controller]")]
            public class ProductsController : ControllerBase
            {
                [HttpGet("{id}")]
                public IActionResult Get(int id) => Ok();
            }
            """.trimIndent()
        val endpoints = AspNetEndpoints.parse(source, "/tmp/App/Program.cs")
        assertTrue(endpoints.any { it.method == "GET" && it.route == "/health" }, "$endpoints")
        assertTrue(endpoints.any { it.method == "POST" && it.route == "/api/v1/orders" }, "$endpoints")
        assertTrue(endpoints.any { it.method == "GET" && it.route == "/api/Products/{id}" }, "$endpoints")
        val post = endpoints.first { it.method == "POST" }
        val http = AspNetEndpoints.httpRequestFor(post, "https://localhost:7043/")
        assertTrue("POST https://localhost:7043/api/v1/orders" in http, http)
        assertTrue("Content-Type: application/json" in http)
    }

    @Test
    fun nuGetAuditParsersHandleBannersTransitiveAndAdvisories() {
        val outdatedJson =
            """
            Determining projects to restore...
            {"version":1,"parameters":"x","projects":[{"path":"/App.csproj","frameworks":[
              {"framework":"net10.0",
               "topLevelPackages":[{"id":"Serilog","requestedVersion":"3.0.0","resolvedVersion":"3.0.0","latestVersion":"3.1.1"}],
               "transitivePackages":[{"id":"Newtonsoft.Json","resolvedVersion":"12.0.1","latestVersion":"13.0.3"}]}
            ]}]}
            """.trimIndent()
        val outdated = parseNuGetAuditPackages(outdatedJson)
        assertEquals(2, outdated.size)
        assertEquals("Serilog", outdated.first { !it.transitive }.id)
        assertTrue(outdated.first { it.transitive }.transitive)

        val vulnJson =
            """
            {"version":1,"projects":[{"path":"/App.csproj","frameworks":[
              {"framework":"net10.0","topLevelPackages":[
                {"id":"Newtonsoft.Json","resolvedVersion":"11.0.1","vulnerabilities":[
                  {"severity":"High","advisoryurl":"https://github.com/advisories/GHSA-x"}
                ]}
              ]}
            ]}]}
            """.trimIndent()
        val vulns = parseNuGetAuditPackages(vulnJson)
        assertEquals(1, vulns.size)
        assertEquals(
            "High",
            vulns
                .single()
                .vulnerabilities
                .single()
                .severity,
        )
        assertTrue(
            vulns
                .single()
                .vulnerabilities
                .single()
                .advisoryUrl!!
                .endsWith("GHSA-x"),
        )
    }

    @Test
    fun coverageParsersHandleAttributeOrderJsonAndMerging() {
        val xml =
            """
            <coverage line-rate="0.5" branch-rate="0.4">
              <packages><package name="App"><classes>
                <class name="A" filename="src/A.cs" line-rate="0.5">
                  <lines><line hits="0" number="5"/><line number="6" hits="3"/></lines>
                </class>
                <class name="B" filename="src/A.cs" line-rate="1">
                  <lines><line number="5" hits="2"/></lines>
                </class>
              </classes></package></packages>
            </coverage>
            """.trimIndent()
        val report = parseCoberturaCoverage(xml)
        assertEquals(1, report.files.size)
        val file = report.files.single()
        assertEquals("src/A.cs", file.path)
        assertEquals(2, file.lineHits[5])
        assertEquals(3, file.lineHits[6])
        assertEquals(2.0 / 2.0, file.lineRate)

        val json = """{"src/A.cs":{"Ns.A":{"M()":{"Lines":{"10":0,"11":2}}}}}"""
        val jsonReport = parseCoverletJsonCoverage(json)
        assertEquals(1, jsonReport.coveredLines)
        assertEquals(2, jsonReport.totalLines)
    }

    @Test
    fun tarAndZipExtractionAndAssetNames() {
        assertEquals("netcoredbg-osx-arm64.zip", DotNetToolBootstrap.netCoreDbgAssetName("Mac OS X", "aarch64"))
        assertEquals("netcoredbg-linux-amd64.tar.gz", DotNetToolBootstrap.netCoreDbgAssetName("Linux", "amd64"))
        assertEquals("netcoredbg-win64.zip", DotNetToolBootstrap.netCoreDbgAssetName("Windows 11", "x86_64"))
        assertNull(DotNetToolBootstrap.netCoreDbgAssetName("Mac OS X", "x86_64"))

        val tarBytes = buildTarGz(listOf("netcoredbg/netcoredbg" to "bin-bytes".toByteArray()))
        val dir = Files.createTempDirectory("tar-test").toFile()
        try {
            DotNetToolBootstrap.extractTarGz(tarBytes, dir)
            assertEquals("bin-bytes", File(dir, "netcoredbg/netcoredbg").readText())
            assertTrue(File(dir, "netcoredbg/netcoredbg").canExecute())

            assertFailsWith<IllegalArgumentException> {
                DotNetToolBootstrap.extractTarGz(buildTarGz(listOf("../escape.txt" to "bad".toByteArray())), dir)
            }

            val zipBytes = ByteArrayOutputStream()
            ZipOutputStream(zipBytes).use { zip ->
                zip.putNextEntry(ZipEntry("nested/tool.txt"))
                zip.write("zip-content".toByteArray())
                zip.closeEntry()
            }
            ByteArrayOutputStream().also { sink ->
                val zipDir = Files.createTempDirectory("zip-test").toFile()
                zipDir.deleteOnExit()
                DotNetToolBootstrap.extractZip(
                    java.io.ByteArrayInputStream(zipBytes.toByteArray()),
                    zipDir,
                )
                assertEquals("zip-content", File(zipDir, "nested/tool.txt").readText())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun roslynInstallerChecksRuntimeAndInvokesToolInstallWithPrerelease() =
        runBlocking {
            val dir = Files.createTempDirectory("roslyn-bootstrap").toFile()
            try {
                val executor =
                    FakeExecutor { config ->
                        if (config.command.contains("--list-runtimes")) {
                            ProcessResult(0, "Microsoft.NETCore.App 10.0.7 [/sdk/shared]\n", "")
                        } else {
                            val targetIdx = config.command.indexOf("--tool-path") + 1
                            val bin = File(config.command[targetIdx], "roslyn-language-server")
                            bin.parentFile.mkdirs()
                            bin.createNewFile()
                            bin.setExecutable(true)
                            ProcessResult(0, "installed", "")
                        }
                    }
                val bootstrap = DotNetToolBootstrap(executor)
                val result = bootstrap.installRoslyn("/usr/bin/dotnet", toolsDir = dir)
                assertTrue(result.isSuccess, result.exceptionOrNull()?.message)
                assertTrue(File(result.getOrThrow().executablePath).isFile)
                assertTrue(executor.configs.any { config -> "--prerelease" in config.command })
                assertEquals(bootstrap.findManagedRoslyn(dir), result.getOrThrow().executablePath)

                val oldRuntime =
                    FakeExecutor { config ->
                        if (config.command.contains("--list-runtimes")) {
                            ProcessResult(0, "Microsoft.NETCore.App 8.0.0 [/sdk8]\n", "")
                        } else {
                            ProcessResult(1, "", "should not install")
                        }
                    }
                val failed = DotNetToolBootstrap(oldRuntime).installRoslyn("dotnet", toolsDir = dir)
                assertFalse(failed.isSuccess)
                assertTrue(failed.exceptionOrNull()!!.message!!.contains("10.0"))
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun efRunnerBuildsScriptArgumentsWithoutEmptyOutputFlag() =
        runBlocking {
            val executor = FakeExecutor { ProcessResult(0, "SELECT 1;", "") }
            val runner = DotNetEfRunner(executor, DotNetToolchain())
            val result =
                runner.migrationScript(
                    "/work/App/App.csproj",
                    fromMigration = "One",
                    toMigration = "Two",
                    idempotent = true,
                    framework = "net10.0",
                )
            assertTrue(result.isSuccess)
            val command = executor.configs.single().command
            assertTrue("migrations" in command && "script" in command && "--idempotent" in command)
            assertFalse("--output" in command)
            assertEquals("/work/App", executor.configs.single().workingDirectory)

            val parsed =
                parseMigrationList(
                    "Build succeeded.\n20260101010101_Initial\n20260202020202_AddUsers (Pending)\n",
                )
            assertEquals(
                listOf(
                    EfMigrationEntry("20260101010101_Initial", true),
                    EfMigrationEntry("20260202020202_AddUsers", false),
                ),
                parsed,
            )
        }

    @Test
    fun nuGetVersionIndexSortsNewestFirst() {
        val body = """{"versions":["1.0.0","1.1.0-beta.1","1.1.0"]}"""
        assertEquals(listOf("1.1.0", "1.0.0"), parseVersionIndex(body, prerelease = false))
        assertEquals(listOf("1.1.0", "1.1.0-beta.1", "1.0.0"), parseVersionIndex(body, prerelease = true))
        assertNotNull(parseVersionIndex(body, prerelease = false))
    }

    @Test
    fun nuGetSourcesUpsertDisableEnableAndRemoveRoundtrip() =
        runBlocking {
            val dir = Files.createTempDirectory("nuget-sources").toFile()
            try {
                File(dir, "NuGet.Config").writeText(
                    "<configuration><packageSources><add key=\"nuget.org\" value=\"https://api.nuget.org/v3/index.json\" /></packageSources></configuration>",
                )
                val tools = DotNetNuGetTools(FakeExecutor { ProcessResult(0, "", "") }, DotNetToolchain())
                tools.upsertSource(dir.path, "private", "https://packages.example.com/v3/index.json")
                var sources = tools.sources(dir.path).associateBy { it.name }
                assertEquals(2, sources.size)
                assertEquals(true, sources.getValue("nuget.org").enabled)

                tools.setSourceEnabled(sources.getValue("private"), false)
                sources = tools.sources(dir.path).associateBy { it.name }
                assertEquals(false, sources.getValue("private").enabled)

                tools.setSourceEnabled(sources.getValue("private"), true)
                sources = tools.sources(dir.path).associateBy { it.name }
                assertEquals(true, sources.getValue("private").enabled)

                tools.removeSource(sources.getValue("private"))
                sources = tools.sources(dir.path).associateBy { it.name }
                assertEquals(setOf("nuget.org"), sources.keys)
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun toolListJsonAndLocalManifestDiscovery() {
        val json =
            """{"version":1,"data":[{"packageId":"csharpier","version":"0.30.2","commands":["dotnet-csharpier"]}]}"""
        val parsed = parseToolList("banner\n$json\n")
        assertEquals(listOf(DotNetCliTool("csharpier", "0.30.2", listOf("dotnet-csharpier"))), parsed)
    }

    private fun buildTarGz(entries: List<Pair<String, ByteArray>>): ByteArray {
        val raw = ByteArrayOutputStream()
        for ((name, bytes) in entries) {
            val header = ByteArray(512)
            name.toByteArray(Charsets.UTF_8).copyInto(header, 0, 0, name.length)
            val sizeText = bytes.size.toString(8).padStart(11, '0') + "\u0000"
            sizeText.toByteArray(Charsets.US_ASCII).copyInto(header, 124)
            header[156] = '0'.code.toByte()
            header[257] = 'u'.code.toByte()
            header[258] = 's'.code.toByte()
            header[259] = 't'.code.toByte()
            header[260] = 'a'.code.toByte()
            header[261] = 'r'.code.toByte()
            // Checksum field: spaces during calculation
            for (i in 148..155) header[i] = ' '.code.toByte()
            val checksum = header.sumOf { it.toInt() and 0xFF }
            val chk = checksum.toString(8).padStart(6, '0') + "\u0000 "
            chk.toByteArray(Charsets.US_ASCII).copyInto(header, 148)
            raw.write(header)
            raw.write(bytes)
            val pad = (512 - bytes.size % 512) % 512
            if (pad > 0) raw.write(ByteArray(pad))
        }
        raw.write(ByteArray(1024))
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(raw.toByteArray()) }
        return gz.toByteArray()
    }
}
