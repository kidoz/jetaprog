package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PytestReportParserTest {
    @Test
    fun parsesCollectResultErrorAndDoneLines() {
        val collect =
            PytestReportParser.parse(
                """{"type":"collect","nodeid":"tests/test_a.py::test_ok[1]","name":"test_ok[1]","file":"tests/test_a.py","line":2}""",
                "/tmp/proj",
            )
        assertTrue(collect is PytestRunnerEvent.Collected)
        assertEquals("tests/test_a.py::test_ok[1]", collect.case.nodeId)
        assertEquals("/tmp/proj/tests/test_a.py", collect.case.filePath)
        assertEquals(2, collect.case.line)

        val result =
            PytestReportParser.parse(
                """{"type":"result","nodeid":"n","outcome":"skipped","duration_ms":12,"message":"skip reason"}""",
                "/tmp/proj",
            )
        assertTrue(result is PytestRunnerEvent.Result)
        assertEquals(PytestOutcome.SKIPPED, result.result.outcome)
        assertEquals(12L, result.result.durationMs)

        assertEquals(null, PytestReportParser.parse("not json", "/tmp/proj"))
        assertTrue(
            PytestReportParser.parse("""{"type":"done","exitstatus":1}""", "/tmp/proj") is PytestRunnerEvent.Done,
        )
    }

    @Test
    fun buildsGroupedRowsWithFailedOnlyAndCollapsedFiles() {
        val caseA = PytestTestCase("tests/a.py::test_one", "test_one", "/tmp/proj/tests/a.py", 1)
        val caseB = PytestTestCase("tests/b.py::test_two", "test_two", "/tmp/proj/tests/b.py", 5)
        val base = PytestTestsState(root = "/tmp/proj", cases = listOf(caseA, caseB))
        assertEquals(4, buildPytestRows(base).size)

        val failedOnly =
            base.copy(
                failedOnly = true,
                results =
                    mapOf(
                        "tests/b.py::test_two" to
                            PytestCaseResult(
                                "tests/b.py::test_two",
                                PytestOutcome.FAILED,
                                3,
                                "boom",
                                "tb",
                            ),
                    ),
            )
        val rows = buildPytestRows(failedOnly)
        assertEquals(2, rows.size)
        assertTrue(rows[0] is PytestTreeRow.FileHeader && (rows[0] as PytestTreeRow.FileHeader).path.endsWith("b.py"))
    }
}

class PytestRunnerLiveTest {
    @Test
    fun discoversAndRunsParametrizedUnittestAndFailedTests() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON to run live pytest bridge test")
        val rootDir = Files.createTempDirectory("jp-pytest-bridge").toRealPath().toFile()
        try {
            File(rootDir, "test_math.py").writeText(
                """
                import pytest
                import unittest

                @pytest.fixture
                def factor():
                    return 2

                @pytest.mark.parametrize("n, expected", [(1, 2), (2, 5)])
                def test_double(n, expected, factor):
                    assert n * factor == expected

                def test_skipped():
                    pytest.skip("demo skip")

                class TestCalc(unittest.TestCase):
                    def test_ok(self):
                        self.assertEqual(1 + 1, 2)
                """.trimIndent(),
            )
            val runner = PytestRunner(JvmProcessExecutor())
            runBlocking {
                val discovery = runner.discover(python, rootDir.path)
                assertEquals(0, discovery.exitCode, "Discovery failed: ${discovery.output}\n${discovery.errors}")
                assertEquals(
                    4,
                    discovery.cases.size,
                    "Expected 2 parametrized + 1 skip + 1 unittest method: $discovery",
                )
                assertTrue(
                    discovery.cases.any {
                        it.nodeId.contains("[1-2]")
                    },
                    "Expected parametrized node id: ${discovery.cases.map { it.nodeId }}",
                )
                assertTrue(discovery.cases.any { "::TestCalc::test_ok" in it.nodeId })

                val results = linkedMapOf<String, PytestCaseResult>()
                val events = mutableListOf<PytestRunnerEvent>()
                val exitCode =
                    runner.run(
                        python = python,
                        root = rootDir.path,
                        args = listOf("--tb=short", "-q"),
                        onEvent = { event ->
                            events.add(event)
                            if (event is PytestRunnerEvent.Result) results[event.result.nodeId] = event.result
                        },
                        onLog = {},
                    )
                assertTrue(events.any { it is PytestRunnerEvent.Done }, "Expected terminal done event")
                assertEquals(1, results.count { it.value.outcome == PytestOutcome.FAILED })
                assertEquals(2, results.count { it.value.outcome == PytestOutcome.PASSED })
                assertEquals(1, results.count { it.value.outcome == PytestOutcome.SKIPPED })
                assertTrue(exitCode != 0, "One failing test must produce non-zero pytest exit code")

                // Rerun only failed node ID through pytest CLI selection.
                val failedId = results.entries.first { it.value.outcome == PytestOutcome.FAILED }.key
                val failedResults = linkedMapOf<String, PytestCaseResult>()
                runner.run(python, rootDir.path, listOf(failedId, "--tb=short"), onEvent = { event ->
                    if (event is PytestRunnerEvent.Result) failedResults[event.result.nodeId] = event.result
                }, onLog = {})
                assertEquals(
                    setOf(failedId),
                    failedResults.keys,
                    "Rerunning a single node ID must execute only that case",
                )
            }
        } finally {
            rootDir.deleteRecursively()
        }
    }
}
