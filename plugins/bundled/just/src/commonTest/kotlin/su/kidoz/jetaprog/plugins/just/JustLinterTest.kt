package su.kidoz.jetaprog.plugins.just

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JustLinterTest {
    @Test
    fun reportsADependencyOnARecipeThatIsNotDefined() =
        runTest {
            assertEquals(listOf("UNKNOWN_DEPENDENCY: recipe `a` has unknown dependency `b`"), issuesOf("a: b"))
            assertTrue(issuesOf("a: b\nb:\n  echo").isEmpty())
            // A name with a module path is reported whole.
            assertEquals(
                listOf("UNKNOWN_DEPENDENCY: recipe `a` has unknown dependency `tools::nope`"),
                issuesOf("mod tools\na: tools::nope", "/p/tools.just" to "build:\n  echo"),
            )
        }

    @Test
    fun resolvesRecipesThroughImportsAndSubmodules() =
        runTest {
            val files =
                arrayOf(
                    "/p/justfile" to "import 'common.just'\nmod tools\nall: lint deploy tools::build\n  echo",
                    "/p/common.just" to "import 'more/deep.just'\nlint:\n  echo",
                    "/p/more/deep.just" to "deploy:\n  echo",
                    "/p/tools.just" to "build:\n  echo",
                )

            assertTrue(issues(files, "/p/justfile").isEmpty())
        }

    @Test
    fun reportsImportedAndModuleFilesThatAreMissingUnlessTheyAreOptional() =
        runTest {
            assertEquals(
                listOf("MISSING_IMPORT: import file `nope.just` was not found"),
                issuesOf("import 'nope.just'"),
            )
            assertTrue(issuesOf("import? 'nope.just'").isEmpty())
            assertEquals(
                listOf("MISSING_MODULE: file of module `tools` was not found"),
                issuesOf("mod tools\na: tools::x"),
            )
            // A dependency on a missing optional module disables the recipe, which is not an error.
            assertTrue(issuesOf("mod? tools\na: tools::x").isEmpty())
        }

    @Test
    fun findsCircularRecipeDependencies() =
        runTest {
            assertEquals(
                listOf("CIRCULAR_RECIPE_DEPENDENCY: recipe `b` has circular dependency `a -> b -> a`"),
                issuesOf("a: b\nb: a"),
            )
            assertEquals(listOf("CIRCULAR_RECIPE_DEPENDENCY: recipe `a` depends on itself"), issuesOf("a: a"))
        }

    @Test
    fun countsTheArgumentsADependencyPasses() =
        runTest {
            assertEquals(
                listOf("DEPENDENCY_ARGUMENT_COUNT: dependency `build` got 0 arguments but takes 1 argument"),
                issuesOf("build target:\n  echo\ntest: build"),
            )
            assertEquals(
                listOf("DEPENDENCY_ARGUMENT_COUNT: dependency `build` got 3 arguments but takes at most 2 arguments"),
                issuesOf("build a b='x':\n  echo\ntest: (build '1' '2' '3')"),
            )
            // A `*name` parameter takes any number of arguments, and may follow one with a default.
            assertTrue(issuesOf("build a b='x' *rest:\n  echo\ntest: (build '1' '2' '3' '4')").isEmpty())
            // A `+name` parameter needs one, so `just` rejects it after a default.
            assertEquals(
                listOf("REQUIRED_PARAMETER_FOLLOWS_DEFAULT: non-default parameter `rest` follows default parameter"),
                issuesOf("build a b='x' +rest:\n  echo"),
            )
        }

    @Test
    fun reportsAnAliasWhoseTargetIsNotDefined() =
        runTest {
            assertEquals(
                listOf("UNKNOWN_ALIAS_TARGET: alias `t` has an unknown target `nope`"),
                issuesOf("alias t := nope"),
            )
            assertTrue(issuesOf("alias t := test\ntest:\n  echo").isEmpty())
            // An alias may invoke a module as a subcommand.
            assertTrue(issuesOf("mod tools\nalias t := tools", "/p/tools.just" to "build:\n  echo").isEmpty())
        }

    @Test
    fun reportsSettingsJustDoesNotKnowAndValuesOfTheWrongKind() =
        runTest {
            assertEquals(listOf("UNKNOWN_SETTING: unknown setting `nope`"), issuesOf("set nope"))
            assertEquals(
                listOf("SETTING_VALUE: expected keyword `true` or `false` but found identifier `yes`"),
                issuesOf("set quiet := yes"),
            )
            assertEquals(
                listOf("SETTING_VALUE: `dry-run` setting must be a plain string literal"),
                issuesOf("set dry-run := arch()"),
            )
            assertEquals(
                listOf("SETTING_VALUE: `dry-run` setting has invalid value `nope`"),
                issuesOf("set dry-run := 'nope'"),
            )
            assertEquals(
                listOf("SETTING_VALUE: `shell` setting must be a list, as ['sh', '-c']"),
                issuesOf("set shell := 'bash'"),
            )
            assertTrue(
                issuesOf(
                    "set shell := ['sh', '-c']\nset dry-run := 'recipes'\nset minimum-version := '1.59.0'\nset indentation := '  '",
                ).isEmpty(),
            )
        }

    @Test
    fun reportsASettingWrittenTwiceAndSettingsThatCannotBeCombined() =
        runTest {
            assertEquals(
                listOf("DUPLICATE_SET: setting `quiet` first set on line 1 is redefined on line 2"),
                issuesOf("set quiet\nset quiet"),
            )
            assertEquals(
                listOf("INCOMPATIBLE_SETTINGS: `dotenv-command` set on line 1 is incompatible with `dotenv-load`"),
                issuesOf("set dotenv-command := 'op inject'\nset dotenv-load"),
            )
            // A setting that is off conflicts with nothing.
            assertTrue(issuesOf("set dotenv-command := 'op inject'\nset dotenv-load := false").isEmpty())
        }

    @Test
    fun letsRecipesForDifferentSystemsShareAName() =
        runTest {
            val run = "[unix]\nrun:\n  echo\n[windows]\nrun:\n  echo"
            assertTrue(issues(arrayOf("/p/justfile" to run), "/p/justfile", platform = JustPlatform.MACOS).isEmpty())
            assertTrue(issues(arrayOf("/p/justfile" to run), "/p/justfile", platform = JustPlatform.WINDOWS).isEmpty())
            // A dependency on a recipe of another system is not reported: just runs elsewhere.
            assertTrue(
                issues(
                    arrayOf("/p/justfile" to "$run\nall: run"),
                    "/p/justfile",
                    platform = JustPlatform.LINUX,
                ).isEmpty(),
            )
            // On a system both are written for, the name is introduced twice.
            assertEquals(
                listOf("REDEFINITION: recipe `run` defined on line 2 is redefined on line 5"),
                issues(
                    arrayOf("/p/justfile" to "[unix]\nrun:\n  echo\n[linux]\nrun:\n  echo"),
                    "/p/justfile",
                    platform = JustPlatform.LINUX,
                ),
            )
        }

    @Test
    fun letsAFunctionOfTheJustfileReplaceABuiltInOfTheSameName() =
        runTest {
            assertTrue(
                issuesOf(
                    "set unstable\njoin(extension) := 'a.' + extension\ncreate:\n  touch {{ join('txt') }}",
                ).isEmpty(),
            )
        }

    @Test
    fun doesNotReportAMissingOptionalModuleTwiceWhenAnotherStatementFindsIt() =
        runTest {
            assertTrue(
                issuesOf(
                    "mod? tools 'missing.just'\nmod? tools 'present.just'",
                    "/p/present.just" to "build:\n  echo",
                ).isEmpty(),
            )
        }

    @Test
    fun reportsANameIntroducedTwiceUnlessDuplicatesAreAllowed() =
        runTest {
            assertEquals(
                listOf("REDEFINITION: recipe `a` defined on line 1 is redefined on line 3"),
                issuesOf("a:\n  echo\na:\n  echo"),
            )
            assertTrue(issuesOf("set allow-duplicate-recipes\na:\n  echo\na:\n  echo").isEmpty())
            assertEquals(
                listOf("REDEFINITION: recipe `foo` defined on line 1 is redefined as an alias on line 3"),
                issuesOf("foo:\n  echo\nalias foo := bar\nbar:\n  echo"),
            )
            assertEquals(
                listOf("DUPLICATE_VARIABLE: variable `a` has multiple definitions"),
                issuesOf("a := '1'\na := '2'"),
            )
            assertTrue(issuesOf("set allow-duplicate-variables\na := '1'\na := '2'").isEmpty())
            // A variable and a recipe may share a name.
            assertTrue(issuesOf("a := '1'\na:\n  echo").isEmpty())
        }

    @Test
    fun reportsANameThatAnImportedFileAlsoIntroducesInTheImportingFile() =
        runTest {
            val files = arrayOf("/p/justfile" to "import 'common.just'\nx:\n  echo", "/p/common.just" to "x:\n  echo")

            assertEquals(
                listOf("REDEFINITION: recipe `x`, which `common.just` defines, is redefined on line 2"),
                issues(files, "/p/justfile"),
            )
            assertTrue(issues(files, "/p/common.just").isEmpty())
        }

    @Test
    fun reportsParametersThatAreDuplicatedOrOutOfOrder() =
        runTest {
            assertEquals(listOf("DUPLICATE_PARAMETER: recipe `a` has duplicate parameter `b`"), issuesOf("a b b:"))
            assertEquals(
                listOf("REQUIRED_PARAMETER_FOLLOWS_DEFAULT: non-default parameter `y` follows default parameter"),
                issuesOf("a x='1' y:"),
            )
            assertEquals(
                listOf("PARAMETER_FOLLOWS_VARIADIC: parameter `y` follows variadic parameter"),
                issuesOf("a +xs y:"),
            )
            // A parameter passed as an option does not count.
            assertTrue(issuesOf("[arg('y', long)]\na x='1' y:\n  echo").isEmpty())
        }

    @Test
    fun reportsTwoDefaultRecipes() =
        runTest {
            assertEquals(
                listOf(
                    "DUPLICATE_DEFAULT: recipe `b` has duplicate `[default]` attribute, which may only appear once per module",
                ),
                issuesOf("[default]\na:\n  echo\n[default]\nb:\n  echo"),
            )
        }

    @Test
    fun findsVariablesAndFunctionsThatAreNotDefined() =
        runTest {
            assertEquals(listOf("UNDEFINED_VARIABLE: variable `foo` not defined"), issuesOf("a := foo"))
            assertEquals(listOf("UNDEFINED_VARIABLE: variable `nope` not defined"), issuesOf("x:\n  echo {{ nope }}"))
            assertEquals(listOf("UNDEFINED_VARIABLE: variable `nope` not defined"), issuesOf("a := f\"{{ nope }}\""))
            assertEquals(listOf("UNDEFINED_FUNCTION: call to undefined function `foo`"), issuesOf("a := foo()"))
            // A default that is a name, not a literal, is a variable.
            assertEquals(listOf("UNDEFINED_VARIABLE: variable `foo` not defined"), issuesOf("a f=foo:"))
            assertEquals(
                listOf("FUNCTION_ARGUMENT_COUNT: function `env_var` called with 0 arguments but takes 1 argument"),
                issuesOf("a := env_var()"),
            )
            // A format string, a shell-expanded string, and a keyword are not variables.
            val clean =
                issuesOf(
                    """
                    os_name := os()
                    home := env('HOME', '')
                    text := f"{{ os_name }}"
                    dirs := x'~/${'$'}HOME'
                    flag := if os_name == "macos" { true } else { false }
                    hello(name) := f"Hello, {{ uppercase(name) }}"
                    greeting := hello('just')
                    x dir='.':
                      echo {{ dir }} {{ greeting }}
                    """.trimIndent(),
                )

            assertEquals(emptyList(), clean)
        }

    @Test
    fun findsVariablesDefinedInTermsOfEachOther() =
        runTest {
            assertEquals(
                listOf("CIRCULAR_VARIABLE_DEPENDENCY: variable `a` is defined in terms of itself"),
                issuesOf("a := a + 'x'"),
            )
            assertEquals(
                listOf("CIRCULAR_VARIABLE_DEPENDENCY: variable `a` depends on its own value: `a -> b -> a`"),
                issuesOf("a := b\nb := a"),
            )
        }

    @Test
    fun reportsAttributesJustDoesNotKnowAndOnesWrittenAboveTheWrongItem() =
        runTest {
            assertEquals(listOf("UNKNOWN_ATTRIBUTE: unknown attribute `nope`"), issuesOf("[nope]\na:\n  echo"))
            assertEquals(
                listOf("INVALID_ATTRIBUTE: variable `a` has invalid attribute `group`"),
                issuesOf("[group: 'tools']\na := 'x'"),
            )
            // An item enabled on one system is an enabler, which any item may carry.
            assertTrue(issuesOf("[linux]\na := 'x'").isEmpty())
            assertEquals(
                listOf("ATTRIBUTE_ARGUMENT_COUNT: attribute `confirm` got 2 arguments but takes at most 1 argument"),
                issuesOf("[confirm('Are', 'you')]\na:\n  echo"),
            )
            // Both things are wrong with it: it has no argument, and it is written above a shell recipe.
            assertEquals(
                listOf(
                    "ATTRIBUTE_ARGUMENT_COUNT: attribute `extension` got 0 arguments but takes 1 argument",
                    "SCRIPT_ATTRIBUTE_ON_SHELL_RECIPE: shell recipe `a` has script recipe attribute `extension`",
                ),
                issuesOf("[extension]\na:\n  echo"),
            )
            assertEquals(
                listOf("UNKNOWN_ATTRIBUTE_KEY: unknown key `nope` for `arg` attribute"),
                issuesOf("[arg('x', nope)]\na x:\n  echo"),
            )
            assertEquals(
                listOf("ATTRIBUTE_KEY_VALUE: attribute key `pattern` requires value"),
                issuesOf("[arg('x', long, pattern)]\na x:\n  echo"),
            )
            assertEquals(
                listOf("DUPLICATE_ATTRIBUTE: attribute `private` first used on line 1 is duplicated on line 2"),
                issuesOf("[private]\n[private]\nbuild:\n  echo"),
            )
            // An item may be listed under several groups, though not under one of them twice.
            assertTrue(issuesOf("[group: 'a']\n[group('b')]\nbuild:\n  echo").isEmpty())
            assertEquals(
                listOf("DUPLICATE_ATTRIBUTE: `[group('a')]` attribute first used on line 1 is duplicated on line 2"),
                issuesOf("[group('a')]\n[group('a')]\nbuild:\n  echo"),
            )
        }

    @Test
    fun reportsArgAttributesThatDoNotFitTheirParameter() =
        runTest {
            assertEquals(
                listOf("UNDEFINED_ARG_ATTRIBUTE: argument attribute for undefined argument `nope`"),
                issuesOf("[arg('nope')]\na:\n  echo"),
            )
            assertEquals(
                listOf("ARG_ATTRIBUTE: flag parameter `x` may not have a default"),
                issuesOf("[arg('x', long, flag)]\na x='1':\n  echo"),
            )
            assertEquals(
                listOf("ARG_ATTRIBUTE: argument attribute `value` only valid with `long` or `short`"),
                issuesOf("[arg('x', value='1')]\na x:\n  echo"),
            )
            assertEquals(
                listOf("ARG_ATTRIBUTE: short option name for parameter `x` contains multiple characters"),
                issuesOf("[arg('x', short='ab')]\na x:\n  echo"),
            )
            assertTrue(issuesOf("[arg('x', long, multiple, min='1', max='3')]\na +x:\n  echo").isEmpty())
        }

    @Test
    fun reportsAttributesThatCannotBeCombined() =
        runTest {
            assertEquals(
                listOf("CONFLICTING_ATTRIBUTES: recipe `a` has both `[no-cd]` and `[working-directory]` attributes"),
                issuesOf("[no-cd]\n[working-directory: '.']\na:\n  echo"),
            )
            assertEquals(
                listOf("SCRIPT_ATTRIBUTE_ON_SHELL_RECIPE: shell recipe `a` has script recipe attribute `extension`"),
                issuesOf("[extension('sh')]\na:\n  echo"),
            )
            // A shebang, or `[script]`, makes the body a script, which an extension belongs to.
            assertTrue(issuesOf("[extension('sh')]\na:\n  #!/bin/sh\n  echo").isEmpty())
            assertTrue(issuesOf("[extension('sh')]\n[script]\na:\n  echo").isEmpty())
        }

    @Test
    fun reportsAttributesNoItemFollows() =
        runTest {
            assertEquals(listOf("EXTRANEOUS_ATTRIBUTES: extraneous attribute"), issuesOf("[private]\n\na:\n  echo"))
            // A comment between the attributes and the item is fine.
            assertTrue(issuesOf("[private]\n# helper\na:\n  echo").isEmpty())
        }

    @Test
    fun reportsRecipeLinesIndentedDeeperThanTheRecipe() =
        runTest {
            assertEquals(
                listOf("EXTRA_LEADING_WHITESPACE: recipe line has extra leading whitespace"),
                issuesOf("a:\n  echo one\n    echo two"),
            )
            // A continued line, and the lines of a script, may be indented freely.
            assertTrue(issuesOf("a:\n  echo one \\\n    echo two").isEmpty())
            assertTrue(issuesOf("a:\n  #!/bin/sh\n    echo two").isEmpty())
        }

    @Test
    fun checksAFileThatBelongsToNoProjectOnItsOwn() =
        runTest {
            val files = arrayOf("/p/justfile" to "helper:\n  echo", "/p/tools/foo.just" to "[nope]\na: helper")
            val found = issues(files, "/p/tools/foo.just")

            // `helper` may come from whichever file imports this one, so it is not reported.
            assertEquals(listOf("UNKNOWN_ATTRIBUTE: unknown attribute `nope`"), found)
            // A buffer that is not saved is checked the same way.
            assertEquals(listOf("UNKNOWN_SETTING: unknown setting `nope`"), issues(arrayOf(), null, "set nope"))
        }

    private suspend fun issuesOf(
        content: String,
        vararg others: Pair<String, String>,
    ): List<String> = issues(arrayOf("/p/justfile" to content, *others), "/p/justfile")

    /** What `JustLinter` reports in the file at [path], with every file as the file system holds it. */
    private suspend fun issues(
        files: Array<out Pair<String, String>>,
        path: String?,
        content: String? = null,
        platform: JustPlatform = JustPlatform.UNKNOWN,
    ): List<String> {
        val loader = JustProjectLoader(InMemoryFileSystem(files.toMap()))
        val issues = JustLinter.lint(loader, path, content ?: files.first { it.first == path }.second, platform)
        return issues.map { "${it.kind}: ${it.message}" }
    }
}
