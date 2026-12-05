package su.kidoz.jetaprog.plugins.just

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class JustfileParserTest {
    @Test
    fun readsARecipeWithItsParameters() {
        val justfile = parse("build target version=\"1.0\":\n    echo {{target}}")
        val recipe = assertNotNull(justfile.recipe("build"))

        assertEquals(listOf("target", "version"), recipe.parameters.map { it.name })
        assertEquals(JustParameterKind.SINGLE, recipe.parameters[0].kind)
        assertEquals("\"1.0\"", recipe.parameters[1].default?.text)
        assertEquals("target version=\"1.0\"", recipe.signature)
        assertTrue(recipe.dependencies.isEmpty())
        assertEquals(
            "    echo {{target}}",
            justfile.content.substring(recipe.body.startOffset, recipe.body.endOffset).trimEnd(),
        )
    }

    @Test
    fun readsVariadicAndExportedParameters() {
        val recipe = assertNotNull(parse("deploy ${'$'}env +args *rest:").recipe("deploy"))

        assertTrue(recipe.parameters[0].export)
        assertEquals(JustParameterKind.ONE_OR_MORE, recipe.parameters[1].kind)
        assertEquals(JustParameterKind.ZERO_OR_MORE, recipe.parameters[2].kind)
        assertTrue(recipe.parameters[1].variadic)
        assertTrue(recipe.parameters[2].optional)
        assertEquals(listOf("env", "args"), recipe.requiredParameters.map { it.name })
        assertEquals("${'$'}env +args *rest", recipe.signature)
    }

    @Test
    fun readsDependenciesWithArgumentsAndRecipesThatRunAfterwards() {
        val recipe =
            assertNotNull(parse("all: build (test \"debug\") deploy::lint && clean").recipe("all"))

        assertEquals(listOf("build", "test", "deploy::lint"), recipe.priors.map { it.recipe })
        assertEquals(listOf("clean"), recipe.subsequents.map { it.recipe })
        assertEquals(
            "\"debug\"",
            recipe.dependencies[1]
                .arguments
                .single()
                .text,
        )
        assertEquals(
            "debug",
            recipe.dependencies[1]
                .arguments
                .single()
                .value,
        )
        assertEquals("lint", recipe.dependencies[2].name)
        assertEquals(listOf("deploy"), recipe.dependencies[2].modulePath)
    }

    @Test
    fun joinsADependencyArgumentsValuesWithOperators() {
        val recipe = assertNotNull(parse("build: (setup arch() + \"-linux\")").recipe("build"))

        assertEquals(
            listOf("arch() + \"-linux\""),
            recipe.dependencies
                .single()
                .arguments
                .map { it.text },
        )
    }

    @Test
    fun readsTheDocCommentAboveARecipeUnlessAnAttributeReplacesIt() {
        val justfile =
            parse(
                """
                # Build the project
                build:
                    echo hi

                # A blank line drops the comment above it.

                test:
                    echo hi

                [doc('Pack the project')]
                pack:
                    echo hi

                [doc]
                # This comment is ignored.
                hidden:
                    echo hi
                """.trimIndent(),
            )

        assertEquals("Build the project", justfile.recipe("build")?.doc)
        assertNull(justfile.recipe("test")?.doc)
        assertEquals("Pack the project", justfile.recipe("pack")?.doc)
        assertNull(justfile.recipe("hidden")?.doc)
    }

    @Test
    fun keepsADocCommentWrittenBeforeTheAttributes() {
        val justfile = parse("[private]\n# Hidden helper\nhelper:\n    echo hi")

        assertEquals("Hidden helper", justfile.recipe("helper")?.doc)
        assertTrue(justfile.recipe("helper")?.private == true)
    }

    @Test
    fun readsAttributesWithShorthandArgumentsAndKeys() {
        val justfile =
            parse(
                """
                [private]
                [group: 'lint']
                [linux, macos]
                [env('KEY', 'value')]
                [arg('target', long, short='t', help='What to build')]
                check target:
                    echo
                """.trimIndent(),
            )
        val recipe = assertNotNull(justfile.recipe("check"))

        assertEquals(
            listOf("private", "group", "linux", "macos", "env", "arg"),
            recipe.attributes.map { it.name },
        )
        assertEquals("lint", recipe.group)
        assertEquals(listOf("KEY", "value"), recipe.attribute("env")?.arguments?.map { it.value })
        val arg = assertNotNull(recipe.attribute("arg"))
        assertEquals(listOf("long", "short", "help"), arg.keys.map { it.name })
        assertNull(arg.key("long"))
        assertEquals("'t'", arg.key("short")?.text)
        assertTrue(recipe.conditional)
        assertTrue(recipe.private)
        // A parameter with an `arg` attribute is passed as an option, not by position.
        assertTrue(recipe.positionalParameters.isEmpty())
        assertFalse(recipe.takesArguments)
    }

    @Test
    fun treatsAKeywordAsARecipeNameWhenItIntroducesNoItem() {
        val justfile =
            parse(
                """
                set foo:
                    echo
                alias:
                mod:
                import:
                unexport:
                """.trimIndent(),
            )

        assertEquals(listOf("set", "alias", "mod", "import", "unexport"), justfile.recipes.map { it.name })
        assertTrue(justfile.settings.isEmpty())
    }

    @Test
    fun readsSettingsWithAndWithoutValues() {
        val justfile =
            parse(
                """
                set quiet
                set shell := ["bash", "-c"]
                set dotenv-load := true
                set no-exit-message := false
                """.trimIndent(),
            )

        assertEquals(
            listOf("quiet", "shell", "dotenv-load", "no-exit-message"),
            justfile.settings.map { it.name },
        )
        assertNull(justfile.setting("quiet")?.value)
        assertEquals("[\"bash\", \"-c\"]", justfile.setting("shell")?.value?.text)
        assertTrue(justfile.setting("quiet")?.enabled == true)
        assertTrue(justfile.setting("dotenv-load")?.enabled == true)
        assertFalse(justfile.setting("no-exit-message")?.enabled == true)
    }

    @Test
    fun readsVariablesAliasesImportsAndModules() {
        val justfile =
            parse(
                """
                export CC := "clang"
                eager version := `git describe`
                flags := "-Wall"
                alias b := build
                alias d := deploy::all
                import? 'shared.just'
                mod tools
                mod? docs 'docs/recipes.just'
                """.trimIndent(),
            )

        assertEquals(listOf("CC", "version", "flags"), justfile.variables.map { it.name })
        assertTrue(justfile.variable("CC")?.export == true)
        assertTrue(justfile.variable("version")?.eager == true)
        assertEquals("`git describe`", justfile.variable("version")?.value?.text)
        assertEquals("-Wall", justfile.variable("flags")?.value?.value)

        assertEquals("build", justfile.alias("b")?.target)
        assertEquals("deploy::all", justfile.alias("d")?.target)

        assertEquals("shared.just", justfile.imports.single().path)
        assertTrue(justfile.imports.single().optional)

        assertEquals("tools", justfile.modules[0].name)
        assertNull(justfile.modules[0].path)
        assertEquals("docs/recipes.just", justfile.modules[1].path)
        assertTrue(justfile.modules[1].optional)
    }

    @Test
    fun readsUserDefinedFunctions() {
        val function = assertNotNull(parse("hello(name) := f\"Hello, {{ name }}!\"").function("hello"))

        assertEquals(listOf("name"), function.parameters.map { it.name })
        assertEquals("f\"Hello, {{ name }}!\"", function.value.text)
    }

    @Test
    fun readsQuietPrivateAndShebangRecipes() {
        val justfile =
            parse(
                """
                @silent:
                    echo hi
                _helper:
                    echo hi
                script:
                    #!/usr/bin/env bash
                    echo hi
                plain:
                    echo hi
                """.trimIndent(),
            )

        assertTrue(justfile.recipe("silent")?.quiet == true)
        assertTrue(justfile.recipe("silent")?.private == false)
        assertTrue(justfile.recipe("_helper")?.private == true)
        assertTrue(justfile.recipe("script")?.shebang == true)
        assertFalse(justfile.recipe("plain")?.shebang == true)
    }

    @Test
    fun resolvesEscapesOfCookedStringsOnly() {
        val justfile = parse("text := \"a\\tb\\n\\\"q\\\" \\u{e9} \\u{1F600}\"\nraw := 'a\\tb'")

        assertEquals("a\tb\n\"q\" é 😀", justfile.variable("text")?.value?.value)
        assertEquals("a\\tb", justfile.variable("raw")?.value?.value)
    }

    @Test
    fun keepsAnEscapeThatDoesNotParseAsWritten() {
        val justfile = parse("text := \"a\\xb\\u{zz}\"")

        assertEquals("a\\xb\\u{zz}", justfile.variable("text")?.value?.value)
    }

    @Test
    fun readsStringsThatRunOverSeveralLines() {
        val justfile =
            parse(
                """
                usage := '
                First line.

                Second line.
                '
                command := `echo one
                echo two`
                build:
                    echo done
                """.trimIndent(),
            )

        assertEquals("\nFirst line.\n\nSecond line.\n", justfile.variable("usage")?.value?.value)
        assertEquals(
            "echo one\necho two",
            justfile
                .variable("command")
                ?.value
                ?.text
                ?.trim('`'),
        )
        assertNotNull(justfile.recipe("build"))
    }

    @Test
    fun readsStatementsThatSpanLines() {
        val justfile =
            parse(
                """
                shell := [
                  "bash",
                  "-c",
                ]
                long := "a" + \
                  "b"
                check:
                    echo
                """.trimIndent(),
            )

        assertEquals(
            "[\"bash\",\"-c\",]",
            justfile
                .variable("shell")
                ?.value
                ?.text
                ?.replace(WHITESPACE, ""),
        )
        assertEquals(
            "\"a\"+\\\"b\"",
            justfile
                .variable("long")
                ?.value
                ?.text
                ?.replace(WHITESPACE, ""),
        )
        // The lines after the statement are items of their own.
        assertNotNull(justfile.recipe("check"))
    }

    @Test
    fun leavesTrailingBlankLinesOutOfARecipe() {
        val justfile = parse("build:\n    echo hi\n\n\n\ntest:\n    echo bye")
        val build = assertNotNull(justfile.recipe("build"))
        val echoEnd = justfile.content.indexOf("echo hi") + "echo hi\n".length

        assertEquals(echoEnd, build.endOffset)
        assertNull(justfile.recipeAt(echoEnd + 1))
        assertEquals("test", justfile.recipeAt(justfile.content.indexOf("test"))?.name)
    }

    @Test
    fun keepsAttributesThatNoItemFollows() {
        val justfile = parse("[private]\n\nbuild:\n    echo hi")

        assertEquals(listOf("private"), justfile.danglingAttributes.map { it.name })
        assertTrue(justfile.recipe("build")?.attributes?.isEmpty() == true)
    }

    @Test
    fun skipsTheShebangLikeFirstLineAndUnexportLines() {
        val justfile =
            parse(
                """
                #!/usr/bin/env just --justfile

                foo := "x"
                unexport foo
                bar:
                    echo
                """.trimIndent(),
            )

        assertEquals(listOf("foo"), justfile.variables.map { it.name })
        assertNull(justfile.recipe("bar")?.doc)
        assertEquals(2, justfile.items.size)
    }

    @Test
    fun findsItemsByOffset() {
        val justfile = parse("build target=\"x\":\n    echo")
        val recipe = assertNotNull(justfile.recipe("build"))
        val target = justfile.content.indexOf("target")

        assertSame(recipe, justfile.itemAt(0))
        assertSame(recipe, justfile.recipeAt(justfile.content.indexOf("echo")))
        assertEquals("target", justfile.parameterAt(recipe, target + 2)?.name)
        assertNull(justfile.parameterAt(recipe, justfile.content.indexOf("echo")))
        assertEquals(0, justfile.lineOf(target))
        assertEquals(6, justfile.columnOf(target))
        assertEquals(1, justfile.lineOf(justfile.content.indexOf("echo")))
    }

    @Test
    fun readsFilesWithWindowsLineBreaks() {
        val justfile = parse("build:\r\n    echo hi\r\n\r\ntest:\r\n")

        assertEquals(listOf("build", "test"), justfile.recipes.map { it.name })
        assertEquals("build:", justfile.content.substring(0, justfile.lineEnd(0)))
    }

    @Test
    fun readsAnEmptyFile() {
        val justfile = parse("")

        assertTrue(justfile.items.isEmpty())
        assertEquals(1, justfile.lineCount)
    }

    @Test
    fun parsesArbitraryTextWithoutFailing() {
        // The parser runs on every keystroke, so half-typed text must never throw or hang it.
        val random = Random(20261204)
        repeat(2_000) {
            val text =
                buildString {
                    repeat(random.nextInt(0, 60)) { append(FRAGMENTS[random.nextInt(FRAGMENTS.size)]) }
                }
            val justfile = JustfileParser.parse(text)

            justfile.items.zipWithNext().forEach { (first, second) ->
                assertTrue(first.offset <= first.endOffset, "an item ends before it begins in: $text")
                assertTrue(first.endOffset <= second.offset, "items overlap in: $text")
            }
            justfile.items.lastOrNull()?.let {
                assertTrue(
                    it.endOffset <= text.length,
                    "an item ends past the file in: $text",
                )
            }
        }
    }

    private fun parse(text: String): Justfile = JustfileParser.parse(text)

    private companion object {
        val WHITESPACE = Regex("\\s+")

        val FRAGMENTS =
            listOf(
                "recipe",
                ":=",
                ":",
                "(",
                ")",
                "[",
                "]",
                "'",
                "\"",
                "`",
                "\\",
                "\n",
                "\n\n",
                " ",
                "#",
                "{{",
                "}}",
                "+",
                "*",
                "$",
                "&&",
                "::",
                "import",
                "mod",
                "set",
                "alias",
                "export",
                "eager",
                "unexport",
                "@",
                "'''",
                "\"\"\"",
                "=",
                ",",
                "-",
                "_",
                "just",
                "\r\n",
                "\t",
                "?",
                "!",
                "|",
                "/",
                "{",
                "}",
                "f\"",
                "x'",
                "é",
                "😀",
                "build-linux",
                "doc",
                "private",
                "arg",
                "  echo hi",
            )
    }
}
