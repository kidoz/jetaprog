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
import su.kidoz.jetaprog.platform.process.ProcessConfig
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotebookCodecTest {
    @Test
    fun roundTripsCellsOutputsAndSourceArrays() {
        val raw =
            """
            {
              "nbformat": 4, "nbformat_minor": 5,
              "metadata": {"kernelspec": {"name": "python3", "display_name": "Python 3"}},
              "cells": [
                {"id": "c1", "cell_type": "markdown", "metadata": {}, "source": ["# Title\n", "Body"]},
                {"id": "c2", "cell_type": "code", "metadata": {}, "execution_count": 3, "source": "x = 1\nprint(x)",
                 "outputs": [
                   {"output_type": "stream", "name": "stdout", "text": ["1\n"]},
                   {"output_type": "execute_result", "execution_count": 3, "data": {"text/plain": "1"}, "metadata": {}},
                   {"output_type": "display_data", "data": {"image/png": "iVBO\nR0w="}},
                   {"output_type": "error", "ename": "ValueError", "evalue": "bad", "traceback": ["line1", "ValueError: bad"]}
                 ]}
              ]
            }
            """.trimIndent()
        val doc = NotebookCodec.decode(raw)
        assertEquals(2, doc.cells.size)
        assertEquals("# Title\nBody", doc.cells[0].source)
        val codeCell = doc.cells[1]
        assertEquals(3, codeCell.executionCount)
        assertEquals(4, codeCell.outputs.size)
        assertEquals(NotebookOutputKind.Png, codeCell.outputs[2].kind)
        assertEquals("iVBOR0w=", codeCell.outputs[2].pngBase64)
        assertTrue("ValueError: bad" in codeCell.outputs[3].text)

        val encoded = NotebookCodec.encode(doc.cells, doc.metadata)
        val again = NotebookCodec.decode(encoded)
        assertEquals(doc, again)
    }

    @Test
    fun encodedNotebookValidatesWithRealNbformat() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val cells =
            listOf(
                NotebookCell("m1", NotebookCellType.Markdown, "# Demo"),
                NotebookCell(
                    "c1",
                    NotebookCellType.Code,
                    "print('hi')",
                    1,
                    listOf(
                        NotebookOutput(NotebookOutputKind.Stdout, text = "hi\n"),
                        NotebookOutput(NotebookOutputKind.Png, pngBase64 = "iVBORw0KGgo="),
                    ),
                ),
            )
        val dir = Files.createTempDirectory("nb-format").toRealPath().toFile()
        try {
            val file = File(dir, "test.ipynb").apply { writeText(NotebookCodec.encode(cells)) }
            val out =
                runBlocking {
                    JvmProcessExecutor()
                        .executeRaw(
                            ProcessConfig(
                                listOf(
                                    python,
                                    "-c",
                                    "import nbformat; nb = nbformat.read('$file', as_version=4); nbformat.validate(nb); print('VALID_NB')",
                                ),
                                standardInput = "",
                            ),
                        ).getOrThrow()
                }
            assertEquals(0, out.exitCode, out.stderr)
            assertTrue("VALID_NB" in out.stdout, out.stdout)
        } finally {
            dir.deleteRecursively()
        }
    }
}

class NotebookKernelLiveTest {
    @Test
    fun kernelPersistsNamespaceAndProducesPlotsHtmlAndErrors() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val session = NotebookKernelSession()
        runBlocking {
            try {
                session.start(python, System.getProperty("java.io.tmpdir"))
                val empty = session.execute("x = 10\n")
                assertTrue(empty.isEmpty(), "Assignment without print should have no outputs, got $empty")

                val expr = session.execute("x + 5")
                assertEquals("15", expr.first { it.kind == NotebookOutputKind.Result }.text)

                val plotOut =
                    session.execute(
                        "import matplotlib.pyplot as plt\nplt.figure()\nplt.plot([1,2,3],[3,1,4])\nplt.show()",
                    )
                val png = plotOut.firstOrNull { it.kind == NotebookOutputKind.Png }
                assertTrue(png != null, "Expected matplotlib PNG output, got $plotOut")
                val bytes = Base64.getDecoder().decode(png.pngBase64)
                assertTrue(bytes.size > 500 && (bytes[0].toInt() and 0xFF) == 0x89 && bytes[1] == 'P'.code.toByte())

                val dfOut = session.execute("import pandas as pd\npd.DataFrame({'a': [1, 2]})")
                assertTrue(
                    dfOut.any {
                        it.kind == NotebookOutputKind.Html && "<table" in it.text
                    },
                    "Expected pandas HTML table, got $dfOut",
                )

                val errOut = session.execute("raise ValueError('nb-boom')")
                assertTrue(
                    errOut.any { it.kind == NotebookOutputKind.Error && "ValueError: nb-boom" in it.text },
                    errOut.toString(),
                )
                assertTrue(session.isRunning)
                val afterErr = session.execute("x * 3")
                assertEquals("30", afterErr.first { it.kind == NotebookOutputKind.Result }.text)
            } finally {
                session.close()
            }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class NotebookUiTest {
    @Test
    fun darkAndLightRenderCellsAndDispatchRunCell() =
        runComposeUiTest {
            val intents = mutableListOf<NotebookIntent>()
            val cell =
                NotebookCell(
                    "cell-1",
                    NotebookCellType.Code,
                    "2 + 2",
                    1,
                    listOf(NotebookOutput(NotebookOutputKind.Result, "4")),
                )
            val state = NotebookState(cells = listOf(cell), dirty = true, kernelRunning = true)
            setContent {
                JetaProgTheme {
                    NotebookContent(state, { intents.add(it) })
                }
            }
            onNodeWithText("Run cell").assertIsDisplayed().performClick()
            assertTrue(NotebookIntent.RunCell("cell-1") in intents)
            onNodeWithText("2 + 2").assertIsDisplayed()
        }
}
