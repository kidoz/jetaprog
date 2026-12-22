package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.python.RuffBatchMode
import su.kidoz.jetaprog.plugins.python.RuffBatchRunner
import su.kidoz.jetaprog.plugins.python.minimalRuffEdit
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PythonInterpreterPureTest {
    @Test
    fun parsesCondaAndPackageJsonSafely() {
        assertEquals(
            listOf("/opt/conda", "/opt/conda/envs/ml"),
            parseCondaEnvPaths("""{"envs": ["/opt/conda", "/opt/conda/envs/ml"]}"""),
        )
        assertEquals(emptyList(), parseCondaEnvPaths("not json"))
        val packages =
            parsePackageListJson("""[{"name":"pydantic","version":"2.12.0"},{"name":"fastapi","version":"0.124.0"}]""")
        assertEquals(2, packages.size)
        assertEquals("pydantic", packages[0].name)
    }

    @Test
    fun packageSpecValidationBlocksFlagsAndExtractsCleanNames() {
        assertTrue(isSafePackageSpec("requests"))
        assertTrue(isSafePackageSpec("requests[security]==2.32.0"))
        assertTrue(!isSafePackageSpec("--index-url=http://evil.example"))
        assertTrue(!isSafePackageSpec("-r requirements.txt"))
        assertEquals("requests", packageNameOnly("requests[security]==2.32.0"))
        assertEquals("uvicorn", packageNameOnly("uvicorn>0.30"))
    }

    @Test
    fun minimalEditProducesExactTargetWhenApplied() {
        val target = "line0\nNEW\nline2\n"
        val original = "line0\nline2\n"

        fun applyEdit(text: String): String {
            val edit = minimalRuffEdit(text, target) ?: return text
            val doc = RuffDoc(text)
            val s = doc.offsetAt(edit.range.start)
            val e = doc.offsetAt(edit.range.end)
            return text.substring(0, s) + edit.newText + text.substring(e)
        }
        assertEquals(target, applyEdit(original))
        assertNull(minimalRuffEdit(original, original))
    }

    @Test
    fun pythonExecutablePathMatchesPlatform() {
        val base = pythonExecutableIn(File("/proj/.venv"), windows = false)
        assertEquals("/proj/.venv/bin/python", base.path)
    }

    private class RuffDoc(
        private val text: String,
    ) {
        private val lines = text.lines()

        fun offsetAt(pos: TextPosition): Int {
            var off = 0
            for (i in 0 until pos.line.coerceAtMost(lines.size)) off += lines[i].length + 1
            return (off + pos.column).coerceIn(0, text.length)
        }
    }
}

class RuffBatchRunnerLiveTest {
    @Test
    fun organizesImportsAndAppliesSafeFixesWithRealRuff() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val venvBin = File(python).parentFile
        val ruff = listOf(File(venvBin, "ruff"), File("/tmp/jp-pyfw-venv/bin/ruff")).firstOrNull { it.canExecute() }
        assumeTrue(ruff != null, "ruff binary required")

        val dir = Files.createTempDirectory("jp-ruff-batch").toRealPath().toFile()
        try {
            val file = File(dir, "sample.py").apply { writeText("import sys\nimport os\n\nvalue = 1\n") }
            val runner = RuffBatchRunner(ruffPath = ruff!!.absolutePath)
            runBlocking {
                val organized = runner.apply(file.readText(), file.path, RuffBatchMode.OrganizeImports)
                assertTrue(organized.ok, organized.summary)
                assertTrue(organized.source.startsWith("import os\nimport sys\n"), organized.source)
                assertNotNull(minimalRuffEdit(file.readText(), organized.source))

                val unusedFile = File(dir, "unused.py").apply { writeText("import os\n\nprint('ok')\n") }
                val fixed = runner.apply(unusedFile.readText(), unusedFile.path, RuffBatchMode.FixAllSafe)
                assertTrue(fixed.ok, fixed.summary)
                assertTrue("import os" !in fixed.source, "F401 unused import must be fixed: ${fixed.source}")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}

class PythonInterpreterCatalogLiveTest {
    @Test
    fun createsVenvInsideProjectAndDiscoversIt() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val root = Files.createTempDirectory("jp-venv-create").toRealPath().toFile()
        try {
            val catalog = PythonInterpreterCatalog(JvmProcessExecutor())
            runBlocking {
                val outside = catalog.createVenv(root.path, python, useUv = true, folderName = "../escape-venv")
                assertTrue(outside.isFailure, "Must refuse to create venv outside project root")

                val created = catalog.createVenv(root.path, python, useUv = true, folderName = ".venv-created")
                assertTrue(created.isSuccess, created.exceptionOrNull()?.message)
                val exe = created.getOrThrow()
                assertTrue(File(exe).isFile)
                assertTrue(File(root, ".venv-created/pyvenv.cfg").isFile)

                val packages = catalog.listPackages(exe)
                assertTrue(packages.isEmpty() || packages.none { it.name.isBlank() })

                val candidates = catalog.discover(root.path, currentOverride = exe, versionRequest = null)
                assertTrue(
                    candidates.any {
                        File(it.path).canonicalPath == File(exe).canonicalPath
                    },
                    "Created venv must be discoverable",
                )
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
