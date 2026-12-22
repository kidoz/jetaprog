package su.kidoz.jetaprog.plugins.python.frameworks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Pep723SupportTest {
    @Test
    fun completesKeysInsideScriptBlockOnly() {
        val code =
            """
            # /// script
            # requires-python = ">=3.11"
            # dep
            # ///

            print("outside")
            """.trimIndent()
        val doc = PytestDoc(code)
        val line = code.lines().indexOfFirst { it.contains("# dep") }
        val completion =
            Pep723Support.complete(
                doc,
                su.kidoz.jetaprog.common.text
                    .TextPosition(line, 6),
            )
        assertNotNull(completion)
        assertEquals(
            listOf("dependencies"),
            completion.items.map {
                it.label
            },
            "requires-python already present must not repeat",
        )

        val outsideLine = code.lines().lastIndex
        assertNull(
            Pep723Support.complete(
                doc,
                su.kidoz.jetaprog.common.text
                    .TextPosition(outsideLine, 4),
            ),
        )
    }

    @Test
    fun completesDependenciesAndPythonVersions() {
        val code =
            """
            # /// script
            # dependencies = [
            #     "requests",
            #     "py",
            # ]
            # requires-python = ">=3.1"
            # ///
            """.trimIndent()
        val doc = PytestDoc(code)
        val depLine = code.lines().indexOfFirst { it.contains("\"py\"") }
        val pyPrefixCol = code.lines()[depLine].indexOf("\"py\"") + 3
        val depCompletion =
            Pep723Support.complete(
                doc,
                su.kidoz.jetaprog.common.text
                    .TextPosition(depLine, pyPrefixCol),
            )
        assertNotNull(depCompletion)
        assertTrue(depCompletion.items.any { it.label == "pyyaml" })

        val reqLine = code.lines().indexOfFirst { it.contains("\"requests\"") }
        val reqCol = code.lines()[reqLine].indexOf("requests") + "requests".length
        val reqCompletion =
            Pep723Support.complete(
                doc,
                su.kidoz.jetaprog.common.text
                    .TextPosition(reqLine, reqCol),
            )
        assertNull(reqCompletion, "Already listed requests must not repeat")

        val verLine = code.lines().indexOfFirst { "requires-python" in it }
        val verCompletion =
            Pep723Support.complete(
                doc,
                su.kidoz.jetaprog.common.text.TextPosition(
                    verLine,
                    code.lines()[verLine].length - 1,
                ),
            )
        assertNotNull(verCompletion)
        assertEquals(listOf("3.10", "3.11", "3.12", "3.13"), verCompletion.items.map { it.label })
    }
}
