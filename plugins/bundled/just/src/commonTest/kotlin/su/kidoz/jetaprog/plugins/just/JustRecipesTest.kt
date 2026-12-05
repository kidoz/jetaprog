package su.kidoz.jetaprog.plugins.just

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class JustRecipesTest {
    @Test
    fun offersTheRecipesOfAProjectByTheirPathIntoIt() =
        runTest {
            val files =
                arrayOf(
                    "/p/justfile" to
                        "import 'common.just'\nmod tools\nmod? missing\nbuild:\n  echo\n[private]\nsecret:\n  echo",
                    "/p/common.just" to "lint:\n  echo\n_hidden:\n  echo",
                    "/p/tools.just" to "package:\n  echo\nmod deep\n_hidden:\n  echo",
                    // A module's file is looked for next to the file that declares it.
                    "/p/deep.just" to "clean:\n  echo",
                )
            val project = JustProjectLoader(InMemoryFileSystem(files.toMap())).load("/p/justfile")!!

            assertEquals(
                listOf("build", "lint", "tools::package", "tools::deep::clean"),
                JustRecipes.offers(project).map {
                    it.invocation
                },
            )
        }

    @Test
    fun splitsArgumentsTheWayAShellDoes() {
        assertEquals(listOf("build", "a b", "c"), splitArguments("build 'a b' c"))
        assertEquals(listOf("x", "y z", "", "it's"), splitArguments("""x "y z" '' "it's" """))
        // Outside quotes, a backslash escapes the next character; inside single quotes it is a character.
        assertEquals(listOf("a b", "c"), splitArguments("a\\ b c"))
        assertEquals(listOf("a\\b"), splitArguments("'a\\b'"))
        assertEquals(emptyList(), splitArguments("   "))
        // A quote left open while typing still makes an argument of what follows it.
        assertEquals(listOf("open"), splitArguments("\"open"))
    }
}
