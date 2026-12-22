package su.kidoz.jetaprog.plugins.python.frameworks

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RequirementsSupportTest {
    private fun doc(
        name: String,
        content: String,
    ) = object : su.kidoz.jetaprog.plugins.api.services.TextDocument {
        override val uri =
            su.kidoz.jetaprog.editor.document.DocumentUri
                .fromPath("/proj/$name")
        override val fileName = name
        override val languageId = su.kidoz.jetaprog.editor.document.LanguageId.PLAIN_TEXT
        override val version = 1
        override val isDirty = false
        override val isUntitled = false
        override val lineCount = content.lines().size

        override fun getText() = content

        override fun getText(range: su.kidoz.jetaprog.common.text.TextRange): String = content

        override fun getLine(lineNumber: Int) = content.lines().getOrElse(lineNumber) { "" }

        override fun offsetAt(position: TextPosition): Int = position.column

        override fun positionAt(offset: Int) = TextPosition(0, offset)

        override suspend fun save() = true
    }

    @Test
    fun completesPackageNamesOnlyInRequirementsFiles() {
        val rDoc = doc("requirements-dev.txt", "pyd")
        val completion = RequirementsSupport.completeNames(rDoc, TextPosition(0, 3))
        assertNotNull(completion)
        assertTrue(completion.items.any { it.label == "pydantic" })

        assertNull(RequirementsSupport.completeNames(doc("notes.txt", "pyd"), TextPosition(0, 3)))
        assertNull(RequirementsSupport.completeNames(doc("requirements.txt", "-r base"), TextPosition(0, 9)))
    }

    @Test
    fun completesVersionsAfterDoubleEquals() {
        val line = "pydantic==2.1.0"
        val rDoc = doc("requirements.txt", line)
        val versions = listOf("2.12.0", "2.11.5", "2.1.0", "2.10.0")
        val completion = RequirementsSupport.completeVersions(rDoc, TextPosition(0, line.length), versions)
        assertNotNull(completion)
        assertEquals(listOf("2.1.0"), completion.items.map { it.label })
        assertEquals("pydantic", RequirementsSupport.packageBeforeEq(rDoc, TextPosition(0, line.length)))
    }

    @Test
    fun validatesSyntaxAndRunsLintOnlyOnRequirementsFiles() {
        assertNotNull(RequirementsSupport.validationErrorForLine("pydantic = 2.0"))
        assertNotNull(RequirementsSupport.validationErrorForLine("pydantic=="))
        assertNull(RequirementsSupport.validationErrorForLine("pydantic==2.12.0"))
        assertNull(RequirementsSupport.validationErrorForLine("-r base.txt"))

        val rule = RequirementsLintRule()
        runBlocking {
            val issues =
                rule.check(
                    DefaultLintContext(
                        "file:///p/requirements.txt",
                        "plaintext",
                        "pkg = 1\n",
                        LintConfiguration.DEFAULT,
                    ),
                )
            assertEquals(1, issues.size)
            assertTrue(
                rule
                    .check(
                        DefaultLintContext("file:///p/notes.txt", "plaintext", "pkg = 1\n", LintConfiguration.DEFAULT),
                    ).isEmpty(),
            )
        }
    }

    @Test
    fun findsHoverPackageNameUnderCursor() {
        val rDoc = doc("requirements.txt", "fastapi>=0.115")
        assertEquals("fastapi", RequirementsSupport.hoverPackageName(rDoc, TextPosition(0, 4)))
        assertNull(RequirementsSupport.hoverPackageName(rDoc, TextPosition(0, 12)))
    }
}

class PythonCodegenTest {
    @Test
    fun templatesConvertPurely() {
        assertEquals(
            "f\"{name} has {count} items\"",
            PythonCodegenSupport.percentTemplate("%s has %d items", listOf("name", "count"), emptyMap()),
        )
        assertEquals(
            "f\"Hello {user}\"",
            PythonCodegenSupport.formatTemplate(
                "Hello {name}",
                emptyList(),
                mapOf("name" to "user"),
            ),
        )
        assertEquals("f\"{{tag}} {v}\"", PythonCodegenSupport.formatTemplate("{{tag}} {}", listOf("v"), emptyMap()))
        assertNull(PythonCodegenSupport.percentTemplate("%.2f", listOf("x"), emptyMap()))
    }

    @Test
    fun fStringConversionsProduceIdenticalResultsInRealPython() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val cases =
            listOf(
                Triple(
                    "\"%s has %d items\" % (user, count)",
                    PythonCodegenSupport.percentTemplate("%s has %d items", listOf("user", "count"), emptyMap())!!,
                    "user = 'Bob'\ncount = 4\n",
                ),
                Triple(
                    "\"ratio %f\" % pi",
                    PythonCodegenSupport.percentTemplate("ratio %f", listOf("pi"), emptyMap())!!,
                    "pi = 3.14159265\n",
                ),
                Triple(
                    "\"Hello {} {}!\".format(first, last)",
                    PythonCodegenSupport.formatTemplate("Hello {} {}!", listOf("first", "last"), emptyMap())!!,
                    "first = 'Ada'\nlast = 'Lovelace'\n",
                ),
                Triple(
                    "\"{x} and {{literal}}\".format(x = val)",
                    PythonCodegenSupport.formatTemplate(
                        "{x} and {{literal}}",
                        emptyList(),
                        mapOf("x" to "val"),
                    )!!,
                    "val = 42\n",
                ),
            )
        val executor = JvmProcessExecutor()
        val dir = Files.createTempDirectory("jp-fstring-check").toRealPath().toFile()
        try {
            runBlocking {
                for ((original, converted, prelude) in cases) {
                    val script = "$prelude\nresult = eval(${pyQuote(original)})\nprint(repr(result))\n"
                    val script2 = "$prelude\nresult = eval(${pyQuote(converted)})\nprint(repr(result))\n"
                    val f1 = File(dir, "orig.py").apply { writeText(script) }
                    val f2 = File(dir, "conv.py").apply { writeText(script2) }
                    val r1 =
                        executor
                            .executeRaw(
                                ProcessConfig(listOf(python, f1.absolutePath), standardInput = ""),
                            ).getOrThrow()
                    val r2 =
                        executor
                            .executeRaw(
                                ProcessConfig(listOf(python, f2.absolutePath), standardInput = ""),
                            ).getOrThrow()
                    assertEquals(0, r1.exitCode, r1.stderr)
                    assertEquals(0, r2.exitCode, r2.stderr)
                    assertEquals(r1.stdout, r2.stdout, "Original '$original' vs converted '$converted'")
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun generatesInitSuperStubsAndGoogleDocstringWithValidPython() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val code =
            """
            class Animal:
                def speak(self):
                    return "sound"

            class Dog(Animal):
                name: str
                age: int = 0

            def fetch(url: str, timeout: int = 5) -> str:
                return url
            """.trimIndent()
        val uri = "file:///workspace/dog.py"
        val dogOffset = code.indexOf("name: str")
        val fetchOffset = code.indexOf("def fetch")

        val initActions =
            PythonCodegenSupport.codeActions(
                code,
                uri,
                dogOffset,
                dogOffset,
                workspaceClassMethods = mapOf("Animal" to listOf("speak")),
            )
        assertTrue(
            initActions.any { it.title.startsWith("Generate __init__") },
            initActions.map { it.title }.toString(),
        )
        assertTrue(
            initActions.any {
                it.title.startsWith("Implement 1 base class method")
            },
            initActions.map { it.title }.toString(),
        )

        val fetchActions = PythonCodegenSupport.codeActions(code, uri, fetchOffset, fetchOffset)
        assertTrue(
            fetchActions.any { it.title.contains("Google-style docstring") },
            fetchActions.map { it.title }.toString(),
        )

        // Apply selected non-conflicting insertions and verify Python runs the result cleanly.
        val chosenInit =
            initActions.filter { it.title.startsWith("Generate __init__") || it.title.startsWith("Implement ") }
        val allEdits =
            chosenInit.flatMap {
                it.edit!!
                    .changes.values
                    .first()
            } +
                fetchActions.flatMap {
                    it.edit!!
                        .changes.values
                        .first()
                }
        // Apply non-overlapping insertions in descending offset order.
        val lines = code.split('\n')

        fun off(pos: TextPosition): Int {
            var o = 0
            for (i in 0 until pos.line.coerceAtMost(lines.size)) o += lines[i].length + 1
            return (o + pos.column).coerceIn(0, code.length)
        }
        var combined = code
        for (edit in allEdits.sortedByDescending { off(it.range.start) }) {
            val s = off(edit.range.start)
            val e = off(edit.range.end)
            combined = combined.substring(0, s) + edit.newText + combined.substring(e)
        }

        val dir = Files.createTempDirectory("jp-codegen").toRealPath().toFile()
        try {
            val file = File(dir, "generated.py").apply { writeText(combined) }
            val checkCode =
                "\n\n_a = Dog(name='Rex', age=3)\nassert _a.name == 'Rex'\n_r = fetch('https://x', 2)\nassert 'Args:' in fetch.__doc__\nprint('OK')\n"
            file.appendText(checkCode)
            val result =
                runBlocking {
                    JvmProcessExecutor()
                        .executeRaw(
                            ProcessConfig(
                                listOf(python, file.absolutePath),
                                workingDirectory = dir.path,
                                standardInput = "",
                            ),
                        ).getOrThrow()
                }
            assertEquals(0, result.exitCode, "Generated code failed to run: ${result.stderr}\n$combined")
            assertTrue("OK" in result.stdout)
            assertFalse(combined.contains("placeholder"))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun pyQuote(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}
