package su.kidoz.jetaprog.plugins.just

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.text.TextPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JustFeaturesTest {
    @Test
    fun offersRecipesAndModulesWhereADependencyIsWritten() =
        runTest {
            val features = features()
            // The recipe whose dependencies are being written is not offered to itself.
            assertEquals(listOf("build", "deep", "lint", "tools::"), labels(features, "release: build "))
            assertEquals(listOf("build", "deep", "lint", "release", "tools::"), labels(features, "alias ship := "))

            val items = completions(features, "release: build ")
            val build = items.first { it.label == "build" }
            assertEquals("target=\"all\"", build.detail)
            assertEquals("Builds the project.", build.documentation)
            assertEquals("recipe, imported", items.first { it.label == "lint" }.detail)

            // A private recipe is not offered, although depending on one is allowed.
            assertTrue("secret" !in labels(features, "release: build ", "$ROOT\n[private]\nsecret:\n  echo"))
        }

    @Test
    fun offersTheRecipesOfASubmoduleOnceItsPathNamesIt() =
        runTest {
            val features = features()
            assertEquals(listOf("package"), labels(features, "release: build lint && tools::"))
            assertEquals(
                listOf("package"),
                labels(features, "alias ship := tools::", ROOT.replace(":= release", ":= tools::")),
            )
            // A module whose file is missing has no recipes to offer.
            assertEquals(emptyList(), labels(features, "alias ship := ", "mod missing\nalias ship := "))
        }

    @Test
    fun offersNamesOfTheExpressionBeingWritten() =
        runTest {
            val features = features()
            // A variable, then a function of the justfile, then constants, built-ins, and keywords.
            val msg = completions(features, "msg := ")
            assertEquals(listOf("msg", "shared", "version", "greeting"), msg.map { it.label }.take(4))
            assertTrue(msg.any { it.label == "env" && it.detail == "env(key | key, default)" })
            assertTrue(msg.any { it.label == "HEX" && it.kind == CompletionItemKind.Constant })
            assertEquals(1, msg.count { it.label == "greeting" })

            // The parameters of the function whose body is being written come first.
            assertEquals("name", labels(features, "greeting(name) := ").first())
            assertEquals("name", labels(features, "greeting(name) := \"hello\" + ").first())
            // So do those a dependency's arguments may name: the parameters of the dependent.
            val passed = ROOT.replace("release: build", "release who=\"x\": (build ")
            assertEquals("who", labels(features, "release who=\"x\": (build ", passed).first())
            // And those a recipe's lines interpolate.
            assertEquals("target", labels(features, "  echo {{ ").first())
            val twice = ROOT.replace("  echo {{ target }}", "  echo {{ target }} {{ ")
            assertEquals("target", labels(features, "  echo {{ target }} {{ ", twice).first())
        }

    @Test
    fun offersNothingWhereANameIsBeingDefinedOrShellTextIsWritten() =
        runTest {
            val features = features()
            assertEquals(emptyList(), labels(features, "greeting("))
            assertEquals(emptyList(), labels(features, "import "))
            assertEquals(emptyList(), labels(features, "mod "))
            assertEquals(emptyList(), labels(features, "alias "))
            // A recipe's lines are shell text, which only interpolates `{{ … }}`.
            val body = "build:\n  echo {{ target }} ec"
            assertEquals(emptyList(), labels(features, "  ec", body))
            assertEquals(emptyList(), labels(features, "  echo {{ target }} ec", body))
            // A parameter's default is evaluated before any argument is bound, so it names none.
            val defaults =
                labels(features, "build target=os", ROOT.replace("build target=\"all\"", "build target=os mode"))
            assertTrue(defaults.contains("version"))
            assertTrue("mode" !in defaults)
        }

    @Test
    fun offersWhatIntroducesAStatement() =
        runTest {
            val features = features()
            assertEquals(
                listOf("alias", "eager", "export", "import", "mod", "set", "unexport"),
                labels(features, "set quiet\n", "set quiet\n"),
            )

            val settings = completions(features, "set ", "set ")
            assertTrue(settings.map { it.label }.containsAll(listOf("quiet", "shell", "allow-duplicate-recipes")))
            assertEquals("interpreter", settings.first { it.label == "shell" }.detail)
            assertEquals(listOf("unstable"), settings.first { it.label == "lists" }.tags)

            assertEquals(listOf("false", "true"), labels(features, "set quiet := ", "set quiet := "))
            assertEquals(listOf("all", "recipes"), labels(features, "set dry-run := ", "set dry-run := "))
            // `set foo:` is a recipe named `set`, whose dependencies follow the colon.
            assertEquals(listOf("bar"), labels(features, "set foo: ", "set foo: bar\nbar:\n  echo"))
            // `unexport` removes a variable that an import brought in.
            assertEquals(listOf("shared"), labels(features, "unexport ", "$ROOT\nunexport "))
        }

    @Test
    fun offersAttributesAndTheirKeywordArguments() =
        runTest {
            val features = features()
            val names = completions(features, "[priv", "[priv")
            assertTrue(names.map { it.label }.containsAll(listOf("private", "group", "linux", "arg")))
            assertEquals("conditional attribute", names.first { it.label == "linux" }.detail)

            // A name still to be written, on the line of the bracket or on the next one.
            assertTrue(labels(features, "[", "[").contains("private"))
            assertTrue(labels(features, "[group('a'),\n  ", "[group('a'),\n  ").contains("private"))

            assertEquals(
                listOf("flag", "help", "long", "max", "min", "multiple", "pattern", "short", "value"),
                labels(features, "[arg('target', ", "[arg('target', "),
            )
            // An attribute that takes no keyword argument offers none.
            assertEquals(emptyList(), labels(features, "[group('a')", "[group('a')"))
        }

    @Test
    fun replacesTheWordBeingTyped() =
        runTest {
            // The header is the last line, with no line break after it.
            val typed = "build:\n  echo\n\nrelease: bui"
            assertEquals(TextPosition(3, 9), completions(features(), "release: bui", typed).first().range?.start)
            assertEquals(TextPosition(3, 12), completions(features(), "release: bui", typed).first().range?.end)
            // In a path, only the last name is replaced, so that the path to the module is kept.
            val path = completions(features(), "release: tools::pa", "build:\n  echo\n\nrelease: tools::pa").first()
            assertEquals(TextPosition(3, 16), path.range?.start)
            assertEquals(TextPosition(3, 18), path.range?.end)
        }

    @Test
    fun hoversOverDefinitions() =
        runTest {
            val features = features()
            assertEquals(
                JustHover("build target=\"all\":", "Builds the project."),
                hover(features, "# Builds the project.\nbuild"),
            )
            assertEquals(JustHover("version := \"1.0\"", null), hover(features, "version"))
            assertEquals(JustHover("greeting(name) := \"hello\" + name", null), hover(features, "greeting"))
            assertEquals(
                JustHover("alias ship := release", "Alias of the recipe `release`."),
                hover(features, "alias ship"),
            )
            assertEquals(JustHover("export HOME := '/x'", null), hover(features, "export HOME", "export HOME := '/x'"))
            assertEquals(
                JustHover("set quiet", "Stop echoing recipe lines before running them."),
                hover(features, "set quiet", "set quiet"),
            )
            assertEquals(
                JustHover("[group('x')]", "List the item under a group.\n\nTakes 1 argument."),
                hover(features, "[group", "[group('x')]\nbuild:\n  echo"),
            )
        }

    @Test
    fun hoversOverUses() =
        runTest {
            val features = features()
            // A recipe of an imported file, and one of a submodule.
            assertEquals(JustHover("lint:", "Defined in `common.just`."), hover(features, "build lint"))
            assertEquals(JustHover("mod tools", "File `/p/tools.just`."), hover(features, "&& tools"))
            assertEquals(JustHover("package:", "Defined in `tools.just`."), hover(features, "tools::package"))

            // Variables and functions, of the justfile and of `just` itself.
            assertEquals(JustHover("version := \"1.0\"", null), hover(features, "greeting(version"))
            assertEquals(JustHover("greeting(name) := \"hello\" + name", null), hover(features, "msg := greeting"))
            assertEquals(
                JustHover("home_directory()", "The user's home directory."),
                hover(features, "home_directory", "home := home_directory()"),
            )
            assertEquals(
                JustHover("target=\"all\"", "Parameter of recipe `build`, taking one argument."),
                hover(features, "  echo {{ target"),
            )
            assertEquals(JustHover("/p/common.just", null), hover(features, "import 'common.just'"))
            // The shell text of a recipe is nothing to explain.
            assertNull(hover(features, "  echo"))
        }

    @Test
    fun findsWhereNamesAreDefined() =
        runTest {
            val features = features()
            assertEquals(listOf("/p/common.just:3:0"), definitions(features, "build lint").places())
            assertEquals(listOf("/p/common.just:0:0"), definitions(features, "import 'common.just'").places())
            assertEquals(listOf("/p/tools.just:0:0"), definitions(features, "&& tools").places())
            assertEquals(listOf("/p/justfile:9:0"), definitions(features, "greeting(version").places())
            assertEquals(listOf("/p/justfile:10:0"), definitions(features, "msg := greeting").places())
            assertEquals(listOf("/p/justfile:7:0"), definitions(features, "alias ship").places())
            assertEquals(emptyList(), definitions(features, "  echo"))
        }

    @Test
    fun findsWhereDefinitionsAreUsed() =
        runTest {
            val features = features()
            // Recipes: in dependencies, across the files of the project.
            assertEquals(
                listOf("/p/justfile:4:0", "/p/justfile:7:9"),
                references(features, "# Builds the project.\nbuild").places(),
            )
            assertEquals(
                listOf("/p/justfile:7:9"),
                references(features, "# Builds the project.\nbuild", false).places(),
            )
            // The definition is listed first, then the use in the other file.
            val common = project[1].second
            assertEquals(
                listOf("/p/common.just:3:0", "/p/justfile:7:15"),
                features.references("/p/common.just", common, on("lint", common)).places(),
            )

            // Variables, functions, and a parameter within its recipe.
            assertEquals(listOf("/p/justfile:9:0", "/p/justfile:11:16"), references(features, "version").places())
            assertEquals(listOf("/p/justfile:10:0", "/p/justfile:11:7"), references(features, "greeting").places())
            assertEquals(listOf("/p/justfile:10:9", "/p/justfile:10:28"), references(features, "greeting(n").places())
            assertEquals(listOf("/p/justfile:4:6", "/p/justfile:5:10"), references(features, "build target").places())
            // A module, in the paths that lead into it.
            assertEquals(listOf("/p/justfile:1:4", "/p/justfile:7:23"), references(features, "mod tools").places())
            // An alias is invoked from the command line only.
            assertEquals(emptyList(), references(features, "alias ship"))
        }

    @Test
    fun keepsAParameterApartFromAVariableOfTheSameName() =
        runTest {
            val content = "target := \"x\"\nshow target:\n  echo {{ target }}\nother:\n  echo {{ target }}"
            val features = features("/p/justfile" to content)
            val places = features.references("/p/justfile", content, on("target", content), false).places()
            assertEquals(listOf("/p/justfile:4:10"), places)
        }

    @Test
    fun readsAFileOnItsOwnWhenNoJustfileIsAboveIt() =
        runTest {
            // A buffer that is not saved.
            val buffer = "x := 1\ny := x"
            assertEquals(JustHover("x := 1", null), features().hover(null, buffer, on("y := x", buffer)))
            // A file in a directory of the project that no justfile imports.
            val orphan = "a: b\nb:\n  echo"
            assertEquals(JustHover("b:", null), features().hover("/p/tools/extra.just", orphan, on("a: b", orphan)))
        }

    private fun features(vararg files: Pair<String, String>): JustFeatures =
        JustFeatures(JustProjectLoader(InMemoryFileSystem((project + files).toMap())))

    /** The caret on the last character of the first [marker] of [content]. */
    private fun on(
        marker: String,
        content: String = ROOT,
    ): Int = content.indexOf(marker) + marker.length - 1

    private suspend fun completions(
        features: JustFeatures,
        marker: String,
        content: String = ROOT,
    ): List<CompletionItem> = features.completion("/p/justfile", content, content.indexOf(marker) + marker.length)

    private suspend fun labels(
        features: JustFeatures,
        marker: String,
        content: String = ROOT,
    ): List<String> = completions(features, marker, content).map { it.label }

    private suspend fun hover(
        features: JustFeatures,
        marker: String,
        content: String = ROOT,
    ): JustHover? = features.hover("/p/justfile", content, on(marker, content))

    private suspend fun definitions(
        features: JustFeatures,
        marker: String,
    ): List<JustLocation> = features.definitions("/p/justfile", ROOT, on(marker))

    private suspend fun references(
        features: JustFeatures,
        marker: String,
        includeDeclaration: Boolean = true,
    ): List<JustLocation> = features.references("/p/justfile", ROOT, on(marker), includeDeclaration)

    /** Each place as `path:line:column`. */
    private fun List<JustLocation>.places(): List<String> = map { "${it.path}:${it.start.line}:${it.start.column}" }

    private companion object {
        val project =
            arrayOf(
                "/p/justfile" to ROOT,
                "/p/common.just" to "import 'deep.just'\nset shell := ['sh', '-c']\nshared := 'x'\nlint:\n  echo",
                "/p/deep.just" to "deep:\n  echo",
                "/p/tools.just" to "package:\n  echo",
            )
    }
}

/** A project with an import, a submodule, and a few things to resolve. */
private val ROOT =
    listOf(
        "import 'common.just'",
        "mod tools",
        "",
        "# Builds the project.",
        "build target=\"all\":",
        "  echo {{ target }}",
        "",
        "release: build lint && tools::package",
        "alias ship := release",
        "version := \"1.0\"",
        "greeting(name) := \"hello\" + name",
        "msg := greeting(version)",
    ).joinToString("\n")
