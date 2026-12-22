package su.kidoz.jetaprog.app.python

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PythonQualityPureTest {
    @Test
    fun parsesCoverageProfileDockerDevcontainerAndAuditFormats() {
        val covJson =
            """
            {"meta": {}, "totals": {"covered_lines": 3, "num_statements": 5, "percent_covered": 60.0},
             "files": {"/p/b.py": {"missing_lines": [4,5], "summary": {"covered_lines": 1, "num_statements": 4, "percent_covered": 25.0}},
                       "/p/a.py": {"missing_lines": [], "summary": {"covered_lines": 2, "num_statements": 1, "percent_covered": 100.0}}}}
            """.trimIndent()
        val cov = parseCoverageJson(covJson)
        assertNotNull(cov)
        assertEquals(60.0, cov.percent)
        assertEquals(2, cov.files.size)
        assertEquals(listOf("/p/a.py", "/p/b.py"), cov.files.map { it.path })
        assertEquals(listOf(4, 5), cov.files[1].missingLines)

        val rows =
            parseProfileJson(
                """[{"file":"/tmp/a.py","line":3,"func":"fib","calls":10,"total_ms":1.5,"cumulative_ms":9.25}]""",
            )
        assertEquals(1, rows.size)
        assertEquals("fib", rows[0].functionName)
        assertEquals(9.25, rows[0].cumulativeMs)

        val containers =
            parseDockerPsJsonLines(
                """
                {"ID":"abc123","Names":"web","Image":"python:3.12","Status":"Up 2 hours"}
                not-json
                """.trimIndent(),
            )
        assertEquals(1, containers.size)
        assertEquals("web", containers[0].name)

        val dc =
            parseDevcontainerJsonc(
                """
                { // comment
                 "name": "py-dev", "image": "python:3.12", "workspaceFolder": "/workspaces/app", }
                """.trimIndent(),
            )
        assertNotNull(dc)
        assertEquals("py-dev", dc.name)
        assertEquals("/workspaces/app", dc.workspaceFolder)

        val cleanAudit = parsePipAuditJson("""{"dependencies":[{"name":"httpx","version":"0.28","vulns":[]}]}""")
        assertNotNull(cleanAudit)
        assertTrue(cleanAudit.isEmpty())
        val vulnAudit =
            parsePipAuditJson(
                """{"dependencies":[{"name":"oldpkg","version":"1.0","vulns":[{"id":"GHSA-1","fix_versions":["1.2"]}]}]}""",
            )
        assertNotNull(vulnAudit)
        assertEquals(listOf("1.2"), vulnAudit[0].fixVersions)
    }

    @Test
    fun wrapsCommandsForDockerAndSshTargetsWithQuotingAndSplitsCommandLines() {
        val base = listOf("python", "-m", "pytest", "-q")
        assertEquals(base, PythonExecTarget.Local.wrapCommand(base))
        assertEquals(
            listOf("docker", "exec", "-w", "/app", "c123") + base,
            PythonExecTarget.DockerExec("c123", "/app").wrapCommand(base),
        )
        val ssh = PythonExecTarget.SshRemote("example.com", user = "alice", port = 2222, workdir = "/srv/app")
        val wrapped = ssh.wrapCommand(listOf("python", "-c", "print('a b')"))
        assertEquals(listOf("ssh", "-o", "BatchMode=yes", "-p", "2222", "alice@example.com"), wrapped.take(6))
        assertTrue("cd '/srv/app' &&" in wrapped[6])
        assertEquals("'a'\\''b'", shellQuoteSingle("a'b"))

        val tokens = splitCommandLine("python -c \"print('a b')\" -q")
        assertEquals(listOf("python", "-c", "print('a b')", "-q"), tokens)
    }
}

class PythonQualityLiveTest {
    @Test
    fun coverageProfileAndLocalTargetRunAgainstRealVenv() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val root = Files.createTempDirectory("jp-quality-live").toRealPath().toFile()
        try {
            File(root, "branchmod.py").writeText(
                """
                def classify(n):
                    if n > 10:
                        return "big"
                    return "small"
                """.trimIndent(),
            )
            File(root, "test_branch.py").writeText(
                """
                from branchmod import classify
                def test_big():
                    assert classify(20) == "big"
                """.trimIndent(),
            )
            File(root, "cpu_script.py").writeText(
                """
                def fib(n):
                    return n if n < 2 else fib(n - 1) + fib(n - 2)

                if __name__ == "__main__":
                    print("FIB", fib(18))
                """.trimIndent(),
            )

            val runner = PythonQualityRunner(JvmProcessExecutor())
            runBlocking {
                val cov = runner.runCoverage(python, root.path, ".", listOf("test_branch.py"))
                assertEquals(0, cov.testExitCode, cov.testOutput)
                val summary = cov.summary
                assertNotNull(summary, cov.testOutput)
                assertTrue(summary.percent in 40.0..99.0, "Expected partial coverage, got ${summary.percent}")
                val modEntry = summary.files.firstOrNull { it.path.endsWith("branchmod.py") }
                assertNotNull(modEntry)
                assertTrue(4 in modEntry.missingLines, "Line 4 ('small' return) must be uncovered: $modEntry")

                val prof = runner.runProfile(python, File(root, "cpu_script.py").path, emptyList(), root.path)
                assertEquals(0, prof.scriptExitCode, prof.scriptOutput)
                assertTrue("FIB" in prof.scriptOutput, prof.scriptOutput)
                assertTrue(
                    prof.rows.any { it.functionName == "fib" },
                    "Expected fib in profile rows: ${prof.rows.take(5)}",
                )
                assertTrue(prof.rows.zipWithNext().all { (a, b) -> a.cumulativeMs >= b.cumulativeMs })

                val local =
                    runner.runTargetCommand(
                        PythonExecTarget.Local,
                        listOf(python, "-c", "print('LOCAL_TARGET_OK')"),
                        root.path,
                    )
                assertEquals(0, local.exitCode)
                assertTrue("LOCAL_TARGET_OK" in local.stdout)

                // Docker run against missing container exits non-zero cleanly without throwing.
                val dockerMiss =
                    runner.runTargetCommand(
                        PythonExecTarget.DockerExec("jp-no-such-container-000"),
                        listOf("echo", "hi"),
                        root.path,
                        timeoutSeconds = 20,
                    )
                assertTrue(dockerMiss.exitCode != 0)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class PythonQualityUiTest {
    @Test
    fun rendersCoverageAndDispatchesRunAndTargetSwitch() =
        runComposeUiTest {
            val intents = mutableListOf<PythonQualityIntent>()
            val state =
                PythonQualityState(
                    coverage =
                        CoverageSummary(
                            75.0,
                            3,
                            4,
                            listOf(CoverageFileEntry("/tmp/m.py", 75.0, 3, 4, listOf(4))),
                        ),
                )
            setContent {
                JetaProgTheme {
                    PythonQualityContent(state, { intents.add(it) })
                }
            }
            onNodeWithText("Total coverage", substring = true).assertIsDisplayed()
            onNodeWithText("Run coverage").performClick()
            assertTrue(PythonQualityIntent.RunCoverage in intents)
            onNodeWithText("DOCKER").performClick()
            assertTrue(PythonQualityIntent.TargetKindChange("docker") in intents)
        }
}
