package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NuGetClientTest {
    @Test
    fun keepsPartialResultsAndFeedErrors() {
        val result =
            parseNuGetResults(
                """SDK notices
                {"version":2,"problems":[],"searchResult":[
                {"sourceName":"private","problems":[{"text":"Sign in"}],"packages":[]},
                {"sourceName":"local","packages":[{"id":"Lib","latestVersion":"1.0.0"}]}]}""",
            )
        assertEquals(listOf(NuGetHit("Lib", "1.0.0", "local")), result.packages)
        assertEquals(listOf("private · Sign in"), result.problems)
    }

    @Test
    fun reviewProtectsAmbiguousAndSharedDeclarations() {
        val policy = NuGetPolicy(true, "/shared/Directory.Packages.props", mapOf("lib" to "1.0.0"))
        val app =
            DotNetTarget(
                "/App.csproj",
                "net10.0",
                false,
                false,
                "App",
                "14.0",
                packages = listOf(PackageReference("Lib", "1.0.0")),
                nuGet = policy,
            )

        fun model(other: DotNetTarget) =
            DotNetWorkspace(entry = "/Demo.sln", targets = listOf(app, other), evaluated = true)
        val workspace = model(app.copy(path = "/Test.csproj"))
        val change = workspace.nuGetChange(app.path, "lib", "2.0.0")
        assertEquals(listOf(app.path, "/Test.csproj"), change.consumers)
        assertEquals(listOf(app.path, policy.centralFile), change.files)
        assertEquals(listOf(app.path), workspace.nuGetChange(app.path, "Lib", null).files)
        assertFailsWith<IllegalArgumentException> { workspace.nuGetChange(app.path, "--source", "1.0") }
        assertFailsWith<IllegalArgumentException> { workspace.nuGetChange(app.path, "Lib", "1.*") }
        assertFailsWith<IllegalArgumentException> {
            workspace
                .copy(
                    problem = "stale",
                ).nuGetChange(app.path, "Lib", null)
        }
        val conditional = model(app.copy(framework = "net11.0", packages = emptyList()))
        assertFailsWith<IllegalArgumentException> { conditional.nuGetChange(app.path, "Lib", "3.0") }
        val imported = model(app.copy(framework = "net11.0", nuGet = policy.copy(readOnly = setOf("lib"))))
        assertFailsWith<IllegalArgumentException> { imported.nuGetChange(app.path, "Lib", null) }
    }

    @Test
    fun installedSdksManageInlineAndCentralVersionsAgainstIsolatedLocalFeed() =
        runBlocking {
            val root = Files.createTempDirectory("NuGet fixture ").toRealPath().toFile()
            try {
                val executor = JvmProcessExecutor()
                val sdks =
                    executor
                        .execute(listOf("dotnet", "--list-sdks"), workingDirectory = root.path)
                        .getOrNull()
                        ?.stdout
                        .orEmpty()
                        .lines()
                        .map { it.substringBefore(' ') }
                val feed = root.resolve("feed").apply { mkdir() }
                listOf("1.0.0", "1.2.0", "2.0.0-rc.1").forEach { makePackage(feed, it) }
                val tools =
                    DotNetToolchain(
                        environment =
                            mapOf(
                                "DOTNET_CLI_HOME" to root.resolve("home").path,
                                "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
                                "NUGET_PACKAGES" to root.resolve("cache").path,
                            ),
                    )
                for (major in listOf("10", "11")) {
                    val sdk = sdks.lastOrNull { it.startsWith("$major.") && '-' !in it } ?: continue
                    for (central in listOf(false, true)) {
                        val folder = root.resolve("$sdk-$central").apply { mkdir() }
                        folder
                            .resolve(
                                "global.json",
                            ).writeText("""{"sdk":{"version":"$sdk","rollForward":"disable"}}""")
                        exercise(
                            folder,
                            "net$major.0",
                            central,
                            NuGetClient(executor, tools),
                            MsBuildEvaluator(executor, tools),
                        )
                    }
                }
            } finally {
                root.deleteRecursively()
            }
        }

    private suspend fun exercise(
        root: File,
        framework: String,
        central: Boolean,
        client: NuGetClient,
        evaluator: MsBuildEvaluator,
    ) {
        root.resolve("NuGet.Config").writeText(
            """<configuration><packageSources><clear/><add key="Local" value="../feed"/></packageSources></configuration>""",
        )
        val project = root.resolve("Sample App.csproj")
        project.writeText(
            """<Project Sdk="Microsoft.NET.Sdk">
            <PropertyGroup><TargetFramework>$framework</TargetFramework></PropertyGroup></Project>""",
        )
        val props = root.resolve("Directory.Packages.props")
        if (central) {
            props.writeText(
                """<Project><PropertyGroup><ManagePackageVersionsCentrally>true</ManagePackageVersionsCentrally>
                </PropertyGroup></Project>""",
            )
        }
        val id = "Demo.TestWidget"
        val hit = client.search(project.path, "TestWidget", prerelease = false).packages.single()
        assertEquals("1.2.0", hit.version)
        val versions = client.search(project.path, id, prerelease = true, exact = true).packages.map { it.version }
        assertTrue("2.0.0-rc.1" in versions)

        suspend fun read() = evaluator.evaluate(DotNetWorkspace(entry = project.path))
        var workspace = read()
        for (version in listOf("1.0.0", "1.2.0")) {
            client.apply(workspace.nuGetChange(project.path, id, version))
            workspace = read()
            val target = workspace.targets.single()
            assertEquals(framework, target.framework)
            assertEquals(PackageReference(id, version, version), target.packages.single())
            assertEquals(central, target.nuGet.central)
            if (central) {
                assertTrue(props.readText().contains(version))
                assertFalse(project.readText().contains(version))
            } else {
                assertTrue(project.readText().contains(version))
            }
        }
        client.apply(workspace.nuGetChange(project.path, id, null))
        assertTrue(
            read()
                .targets
                .single()
                .packages
                .isEmpty(),
        )
        if (central) assertTrue(props.readText().contains("1.2.0"))
    }

    private fun makePackage(
        feed: File,
        version: String,
    ) {
        val id = "Demo.TestWidget"
        ZipOutputStream(feed.resolve("$id.$version.nupkg").outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("$id.nuspec"))
            val spec = """<package><metadata><id>$id</id><version>$version</version>
              <authors>Tests</authors><description>Local test</description></metadata></package>"""
            zip.write(spec.toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("lib/net10.0/_._"))
            zip.closeEntry()
        }
    }
}
