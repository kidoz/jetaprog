package su.kidoz.jetaprog.configuration.discovery

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.python.PythonBuildTool
import su.kidoz.jetaprog.build.python.parsePythonManifest
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.PoetryCommand
import su.kidoz.jetaprog.configuration.UvCommand
import su.kidoz.jetaprog.configuration.pythonProblem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PythonDiscoveryTest {
    @Test
    fun metadataAndGroupsAreStructural() {
        val manifest =
            parsePythonManifest(
                """
                # [tool.uv]
                [project]
                dependencies = ["httpx[socks]>=0.20; python_version > '3.10'"]
                name = 'acme'
                [project.optional-dependencies]
                gui = ['qt']
                [dependency-groups]
                test = ['pytest']
                ci = [{include-group = 'test'}, 'coverage']
                [tool.poetry.group.lint.dependencies]
                ruff = '*'
                [project.scripts]
                "acme.cli" = "acme:main"
                """.trimIndent(),
            )
        assertEquals("acme", manifest.project.name)
        assertEquals(PythonBuildTool.POETRY, manifest.project.buildTool)
        assertEquals(
            "acme.cli",
            manifest.project.scripts
                .single()
                .name,
        )
        assertEquals(listOf("pytest", "coverage"), manifest.groups["ci"])
        assertEquals(listOf("ruff *"), manifest.groups["lint"])
        assertEquals(listOf("qt"), manifest.extras["gui"])
        assertTrue(manifest.requirements.single().contains("python_version"))
    }

    @Test
    fun invalidOrAmbiguousMetadataDoesNotSelectAManager() {
        assertTrue(parsePythonManifest("[project").errors.isNotEmpty())
        val repeated =
            (1..40).joinToString(
                "\n",
            ) { "g$it = [{include-group='g${it - 1}'}, {include-group='g${it - 1}'}]" }
        assertTrue(parsePythonManifest("[dependency-groups]\ng0 = ['a']\n$repeated").errors.isNotEmpty())
        assertFalse(parsePythonManifest("[tool.ruff]").isProject)
        assertTrue(parsePythonManifest("[dependency-groups]\na = [{include-group='a'}]").errors.isNotEmpty())
        val both = parsePythonManifest("", uvLock = true, poetryLock = true)
        assertEquals(PythonBuildTool.UNKNOWN, both.project.buildTool)
        assertNotNull(both.warning)
        assertNotNull(ConfigurationSettings.Poetry(PoetryCommand.RUN).pythonProblem)
        assertNotNull(ConfigurationSettings.Uv(UvCommand.RUN, listOf("--locked", "--package", "cli")).pythonProblem)
    }

    @Test
    fun workspaceRunsNamedScriptsOnlyInIncludedMembers() =
        runTest {
            val root = Files.createTempDirectory("python workspace").toFile()
            try {
                root.resolve("pyproject.toml").writeText(
                    "[tool.uv.workspace]\nmembers = ['packages/*']\nexclude = ['packages/skip']",
                )
                root.resolve("uv.lock").createNewFile()
                for (name in listOf("cli", "skip")) {
                    val member = root.resolve("packages/$name").apply { mkdirs() }
                    member
                        .resolve(
                            "pyproject.toml",
                        ).writeText("[project]\nname='$name'\n[project.scripts]\nserve='demo:run'")
                }
                val configs = ConfigurationDiscovery(ProjectDetector(JvmFileSystem())).pythonConfigurations(root.path)
                val runs =
                    configs
                        .map {
                            it.settings as ConfigurationSettings.Uv
                        }.filter { it.command == UvCommand.RUN }
                assertEquals(listOf("--locked", "--package", "cli", "serve"), runs.single().arguments)
                assertEquals(root.resolve("packages/cli").path, runs.single().workingDirectory)
                assertFalse(root.resolve(".venv").exists())
                assertTrue(configs.all { it.settings.pythonProblem == null })
            } finally {
                root.deleteRecursively()
            }
        }
}
