package su.kidoz.jetaprog.plugins.infrastructure

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerraformTest {
    @Test
    fun siblingBuffersOverrideDiskAndChildOutputsRequireExplicitReferences() =
        runBlocking {
            val root = Files.createTempDirectory("tf module").toFile().canonicalFile
            try {
                val file = root.resolve("variables.tf")
                file.writeText("variable \"saved\" {}")
                root
                    .resolve(
                        "main.tf",
                    ).writeText("module \"web\" { source = \"./child\" }\nlocals { area = var.region }")
                root.resolve("one.tf.json").writeText("""{"variable":{"count":{"type":"number"}}}""")
                root.resolve("child").mkdir()
                root.resolve("child/main.tf").writeText("variable \"child\" {}\noutput \"url\" { value = 1 }")
                val reader = ModuleReader(root, mapOf(file.path to "variable \"region\" { type = string }"))
                val module = reader.load(root, "module.web.")
                assertEquals(mapOf("region" to "string", "count" to "number"), module.variables)
                assertTrue("local.area" in module.references)
                assertTrue("module.web.url" in module.references)
                val item = cursor("value = var.re").complete(module)!!.items.single()
                assertEquals("var.region", item.insertText)
                assertEquals(TextPosition(0, 8), item.range?.start)
                val assignments = cursor("count = 1\nre", true).complete(module)!!.items
                assertEquals("region = \"\$1\"", assignments.single().insertText)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun snippetsAndDiagnosticsIgnoreCommentsAndHeredocBrackets() {
        val module = TerraformModule()
        module.add("# variable \"ignored\" {}\nresource \"test\" \"one\" {}\ndata \"test\" \"two\" {}")
        assertTrue(module.variables.isEmpty())
        assertEquals(setOf("test.one", "data.test.two"), module.references)
        assertTrue(cursor("res").complete(module)!!.items.any { it.label == "resource" && it.insertTextIsSnippet })
        assertNull(cursor("# res").complete(module))
        assertNull(hclProblem("locals {\n  x = <<-END\n   {[(\n  END\n}"))
        assertNull(hclProblem("locals { x = \"\${join(\",\",var.items)}\" }"))
        assertNotNull(hclProblem("resource \"a\" \"b\" {\n x = \n}"))
        assertNotNull(hclProblem("locals { x = [1 }"))
        assertNotNull(hclProblem("x = <<EOF\nvalue"))
        assertNotNull(hclProblem("/* example"))
    }

    @Test
    fun serverEditsPreserveRightHandSideAndComments() {
        val line = "  inpt = \"hello\" # keep"
        val item =
            CompletionItem("input", insertText = "input = ", range = TextRange(TextPosition(1, 2), TextPosition(1, 16)))
        val fixed = preserveTerraformValue(item, line, TextPosition(1, 4))
        val range = assertNotNull(fixed.range)
        assertEquals(
            "  input = \"hello\" # keep",
            line.replaceRange(range.start.column, range.end.column, fixed.insertText),
        )
        assertEquals(item, preserveTerraformValue(item, "  inp", TextPosition(1, 5)))
    }

    @Test
    fun cliUsesByteOffsetsAndDoesNotRequireRanges() {
        val report = """
            {"valid":false,"diagnostics":[
              {"summary":"Unsupported argument","range":{"filename":"main.tf","start":{"byte":6},"end":{"byte":9}}},
              {"summary":"Missing provider"}
            ]}
        """
        val result = assertNotNull(validation(report, File("."), mapOf("main.tf" to "😀  bad")))
        assertFalse(result.valid)
        assertEquals(2, result.messages.size)
        assertEquals(
            TextPosition(0, 4),
            result.diagnostics.values
                .single()
                .single()
                .range.start,
        )
        assertNull(validation("error", File("."), emptyMap()))
    }

    private fun cursor(
        text: String,
        variables: Boolean = false,
    ) = TerraformCursor(
        text,
        text.length,
        TextPosition(
            text.count {
                it == '\n'
            },
            text.substringAfterLast('\n').length,
        ),
        variables,
    )
}
