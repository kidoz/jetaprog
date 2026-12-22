package su.kidoz.jetaprog.app.python

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PytestTestsUiTest {
    @Test
    fun darkPanelRendersCountsRowsAndDispatchesRunIntent() =
        runComposeUiTest {
            val dispatched = mutableListOf<PytestTestsIntent>()
            val case = PytestTestCase("tests/test_a.py::test_ok", "test_ok", "/tmp/tests/test_a.py", 3)
            val state =
                PytestTestsState(
                    root = "/tmp",
                    cases = listOf(case),
                    results =
                        mapOf(
                            "tests/test_a.py::test_ok" to
                                PytestCaseResult(
                                    case.nodeId,
                                    PytestOutcome.PASSED,
                                    5,
                                    "",
                                    "",
                                ),
                        ),
                )
            setContent {
                JetaProgTheme {
                    PytestTestsContent(state, { intent -> dispatched.add(intent) })
                }
            }
            onNodeWithText("Run all").assertIsDisplayed().performClick()
            assertTrue(PytestTestsIntent.RunAll in dispatched)
            onNodeWithText("test_ok", substring = true).assertIsDisplayed()
            onNodeWithText("1 collected", substring = true).assertIsDisplayed()
        }

    @Test
    fun lightPanelRendersFailedCaseMessage() =
        runComposeUiTest {
            val case = PytestTestCase("tests/test_a.py::test_bad", "test_bad", "/tmp/tests/test_a.py", 10)
            val state =
                PytestTestsState(
                    root = "/tmp",
                    cases = listOf(case),
                    results =
                        mapOf(
                            "tests/test_a.py::test_bad" to
                                PytestCaseResult(case.nodeId, PytestOutcome.FAILED, 2, "AssertionError: bad", "tb"),
                        ),
                    selectedNodeId = case.nodeId,
                )
            setContent {
                JetaProgTheme(darkTheme = false) {
                    PytestTestsContent(state, {})
                }
            }
            onNodeWithText("AssertionError: bad", substring = true).assertIsDisplayed()
            onNodeWithText("tb").assertIsDisplayed()
        }
}
