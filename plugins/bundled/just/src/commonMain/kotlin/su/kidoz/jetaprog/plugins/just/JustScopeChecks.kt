package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.plugins.just.JustIssueKind.CIRCULAR_RECIPE_DEPENDENCY
import su.kidoz.jetaprog.plugins.just.JustIssueKind.CIRCULAR_VARIABLE_DEPENDENCY
import su.kidoz.jetaprog.plugins.just.JustIssueKind.DEPENDENCY_ARGUMENT_COUNT
import su.kidoz.jetaprog.plugins.just.JustIssueKind.DUPLICATE_DEFAULT
import su.kidoz.jetaprog.plugins.just.JustIssueKind.DUPLICATE_SET
import su.kidoz.jetaprog.plugins.just.JustIssueKind.DUPLICATE_VARIABLE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.FUNCTION_ARGUMENT_COUNT
import su.kidoz.jetaprog.plugins.just.JustIssueKind.INCOMPATIBLE_SETTINGS
import su.kidoz.jetaprog.plugins.just.JustIssueKind.MISSING_IMPORT
import su.kidoz.jetaprog.plugins.just.JustIssueKind.MISSING_MODULE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.REDEFINITION
import su.kidoz.jetaprog.plugins.just.JustIssueKind.SCRIPT_ATTRIBUTE_ON_SHELL_RECIPE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.UNDEFINED_FUNCTION
import su.kidoz.jetaprog.plugins.just.JustIssueKind.UNDEFINED_VARIABLE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.UNKNOWN_ALIAS_TARGET
import su.kidoz.jetaprog.plugins.just.JustIssueKind.UNKNOWN_DEPENDENCY

/** Checks that need the names a whole module defines, which `just` resolves after reading it. */
internal class JustScopeChecks(
    private val scope: JustModuleScope,
    private val platform: JustPlatform = JustPlatform.UNKNOWN,
) {
    private val issues = mutableListOf<JustIssue>()

    /** Whether [item] is enabled on the system `just` runs on, which decides whether it is defined. */
    private fun enabled(item: JustItem): Boolean = platform.enables(item)

    private val recipes = items<JustRecipe>()
    private val aliases = items<JustAlias>()
    private val variables = items<JustVariable>()
    private val functions = items<JustFunction>()

    /** The names of the module's variables. */
    private val variableNames = variables.map { it.second.name }.toSet()

    /** The module's own functions, keyed by name. */
    private val definedFunctions = functions.associate { it.second.name to it.second }

    fun check(): List<JustIssue> {
        for (source in scope.files) JustItemChecks.check(source, issues, setting("default-script"))
        for ((source, item) in scope.missingImports) {
            add(source, MISSING_IMPORT, "import file `${item.path}` was not found", item.pathRange)
        }
        for ((source, item) in scope.missingModules) {
            add(source, MISSING_MODULE, "file of module `${item.name}` was not found", item.labelRange)
        }
        checkDefinitions()
        checkSettings()
        checkDependencies()
        checkAliases()
        checkDefaults()
        checkScriptAttributes()
        checkExpressions()
        return issues
    }

    private fun setting(name: String): Boolean = scope.settingEnabled(name)

    private inline fun <reified T : JustItem> items(): List<Pair<JustSource, T>> =
        scope.files.flatMap { source ->
            source.justfile.items
                .filterIsInstance<T>()
                .map { source to it }
        }

    private fun add(
        source: JustSource,
        kind: JustIssueKind,
        message: String,
        range: OffsetRange,
    ) {
        issues += JustIssue(kind, message, source, range)
    }

    // ---------------------------------------------------------------- name definitions

    /** Recipes, aliases, and modules share one namespace; a name may introduce one of them. */
    private fun checkDefinitions() {
        val definitions = mutableMapOf<String, Definition>()

        fun define(
            kind: String,
            article: String,
            item: Pair<JustSource, JustItem>,
            duplicatesAllowed: Boolean = false,
        ) {
            val named = item.second as JustNamedItem
            val current = Definition(kind, article, item)
            val first = definitions[named.name]
            if (first == null || (first.kind == kind && duplicatesAllowed)) {
                definitions[named.name] = current
                return
            }
            val firstIsEarlier = precedes(first.item, item)
            val earlier = if (firstIsEarlier) first else current
            val later = if (firstIsEarlier) current else first
            val asWhat = if (earlier.kind == later.kind) "" else " as ${later.article} ${later.kind}"
            val message =
                if (earlier.item.first === later.item.first) {
                    "${earlier.kind} `${named.name}` defined on line ${line(
                        earlier.item,
                    )} is redefined$asWhat on line ${line(later.item)}"
                } else {
                    "${earlier.kind} `${named.name}`, which ${fileLabel(
                        earlier.item.first,
                    )} defines, is redefined$asWhat on line ${line(later.item)}"
                }
            add(later.item.first, REDEFINITION, message, (later.item.second as JustNamedItem).nameRange)
            definitions[named.name] = current
        }
        // `just` reads aliases and modules before recipes, so a recipe is the one redefined.
        for (item in aliases.filter { enabled(it.second) }) define("alias", "an", item)
        // A module whose file is missing is not defined, and does not conflict with one that is.
        for (item in items<JustModule>().filter {
            it.second in scope.declared && enabled(it.second)
        }) {
            define("module", "a", item)
        }
        for (item in recipes.filter {
            enabled(it.second)
        }) {
            define("recipe", "a", item, setting(JustSettings.ALLOW_DUPLICATE_RECIPES))
        }

        val defined = mutableSetOf<String>()
        for ((source, variable) in variables.filter { enabled(it.second) }) {
            if (!defined.add(variable.name) && !setting(JustSettings.ALLOW_DUPLICATE_VARIABLES)) {
                add(
                    source,
                    DUPLICATE_VARIABLE,
                    "variable `${variable.name}` has multiple definitions",
                    variable.nameRange,
                )
            }
        }

        val firstFunctions = mutableMapOf<String, Pair<JustSource, JustFunction>>()
        for (item in functions.filter { enabled(it.second) }) {
            val first = firstFunctions.putIfAbsent(item.second.name, item) ?: continue
            add(
                item.first,
                REDEFINITION,
                "function `${item.second.name}` first defined on line ${line(
                    first,
                )} is redefined on line ${line(item)}",
                item.second.nameRange,
            )
        }
    }

    /**
     * Whether [first] comes before [second]. `just` orders two definitions of one name by their
     * line, whichever file they are in, and reports the one on the later line.
     */
    private fun precedes(
        first: Pair<JustSource, JustItem>,
        second: Pair<JustSource, JustItem>,
    ): Boolean = line(first) <= line(second)

    private fun line(item: Pair<JustSource, JustItem>): Int = item.first.justfile.lineOf(item.second.offset) + 1

    /** How a message names a file whose path the editor may not have given. */
    private fun fileLabel(source: JustSource): String =
        source.path?.let { "`${it.substringAfterLast('/')}`" } ?: "an imported file"

    private fun checkSettings() {
        val seen = mutableMapOf<String, Pair<JustSource, JustSetting>>()
        for (item in items<JustSetting>().filter { enabled(it.second) }) {
            val setting = item.second
            val first = seen[setting.name]
            if (first != null) {
                val again =
                    if (first.first === item.first) {
                        "setting `${setting.name}` first set on line ${line(first)} is redefined on line ${line(item)}"
                    } else {
                        "setting `${setting.name}`, which ${fileLabel(first.first)} sets, is redefined"
                    }
                add(item.first, DUPLICATE_SET, again, setting.nameRange)
                continue
            }
            seen[setting.name] = item
            // A setting that is off, as `set dotenv-load := false`, conflicts with nothing.
            if (!setting.enabled) continue
            val conflicts = JustSettings.find(setting.name)?.conflicts.orEmpty()
            for (name in conflicts) {
                val other = seen[name] ?: continue
                if (other.second.enabled && JustSettings.find(name)?.conflicts?.contains(setting.name) == true) {
                    add(
                        item.first,
                        INCOMPATIBLE_SETTINGS,
                        "`$name` set on line ${line(other)} is incompatible with `${setting.name}`",
                        setting.nameRange,
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------- recipes

    private fun checkDependencies() {
        for ((source, recipe) in recipes) {
            for (dependency in recipe.dependencies) {
                val path = dependency.recipe.split("::")
                if (!holdsRecipe(path)) {
                    add(
                        source,
                        UNKNOWN_DEPENDENCY,
                        "recipe `${recipe.name}` has unknown dependency `${dependency.recipe}`",
                        dependency.nameRange,
                    )
                    continue
                }
                // A recipe of a module whose file is missing has nothing to check against.
                val owner = moduleOf(path) ?: continue
                val target = owner.recipe(path.last()) ?: continue
                val found = dependency.arguments.size
                val min = target.minArguments
                val max = target.maxArguments(owner.settingEnabled("lists"))
                if (found in min..max) continue
                val takes =
                    when {
                        min == max -> counted("argument", min)
                        found < min -> "at least ${counted("argument", min)}"
                        else -> "at most ${counted("argument", max)}"
                    }
                add(
                    source,
                    DEPENDENCY_ARGUMENT_COUNT,
                    "dependency `${dependency.recipe}` got ${counted("argument", found)} but takes $takes",
                    dependency.range,
                )
            }
        }
        checkRecipeCycles()
    }

    /** The module that [path] leads through, or null when a module along it is missing. */
    private fun moduleOf(path: List<String>): JustModuleScope? {
        var module = scope
        for (component in path.dropLast(1)) {
            module = module.modules[component] ?: return null
        }
        return module
    }

    /** Whether [path] names a recipe, as [modulesOnly] names a module. A missing optional module counts. */
    private fun holds(
        path: List<String>,
        modulesOnly: Boolean,
    ): Boolean {
        var module = scope
        for (component in path.dropLast(1)) {
            module = module.modules[component] ?: return component in module.absentModules
        }
        val last = path.last()
        return if (modulesOnly) last in module.modules || last in module.absentModules else module.recipe(last) != null
    }

    private fun holdsRecipe(path: List<String>): Boolean = holds(path, modulesOnly = false)

    /**
     * Walks each recipe's dependencies the way `just` resolves them, with the recipes being
     * resolved on a stack, and reports the dependency that closes a circle.
     */
    private fun checkRecipeCycles() {
        val resolved = mutableSetOf<String>()
        val stack = mutableListOf<String>()

        fun resolve(item: Pair<JustSource, JustRecipe>) {
            val recipe = item.second
            stack += recipe.name
            for (dependency in recipe.dependencies) {
                val name = dependency.name
                // A recipe of another module cannot depend on one of this module.
                if (dependency.recipe.contains("::") || name in resolved || scope.recipe(name) == null) continue
                if (name in stack) {
                    val circle = stack.dropWhile { it != name } + name
                    val message =
                        if (circle.size == 2) {
                            "recipe `${recipe.name}` depends on itself"
                        } else {
                            "recipe `${recipe.name}` has circular dependency `${circle.joinToString(" -> ")}`"
                        }
                    add(item.first, CIRCULAR_RECIPE_DEPENDENCY, message, dependency.nameRange)
                } else {
                    resolve(recipes.first { it.second.name == name })
                }
            }
            stack.removeLast()
            resolved += recipe.name
        }
        for (item in recipes) {
            if (item.second.name !in resolved) resolve(item)
        }
    }

    private fun checkAliases() {
        for ((source, alias) in aliases) {
            // An alias invokes a module as a subcommand, or a recipe by its path.
            val path = alias.target.split("::")
            if (!holds(path, modulesOnly = true) && !holdsRecipe(path)) {
                add(
                    source,
                    UNKNOWN_ALIAS_TARGET,
                    "alias `${alias.name}` has an unknown target `${alias.target}`",
                    alias.nameRange,
                )
            }
        }
    }

    private fun checkDefaults() {
        var default: Pair<JustSource, JustRecipe>? = null
        for (item in recipes.filter { enabled(it.second) }) {
            if (!item.second.hasAttribute(JustAttributes.DEFAULT)) continue
            val first =
                default ?: run {
                    default = item
                    continue
                }
            // `just` reports the recipe that comes later.
            val later = if (line(first) > line(item)) first else item
            add(
                later.first,
                DUPLICATE_DEFAULT,
                "recipe `${later.second.name}` has duplicate `[default]` attribute, which may only appear once per module",
                later.second.nameRange,
            )
            default = item
        }
    }

    private fun checkScriptAttributes() {
        val defaultScript = setting("default-script")
        for ((source, recipe) in recipes) {
            if (recipe.isScript(defaultScript)) continue
            for (name in SCRIPT_ATTRIBUTES) {
                if (recipe.hasAttribute(name)) {
                    add(
                        source,
                        SCRIPT_ATTRIBUTE_ON_SHELL_RECIPE,
                        "shell recipe `${recipe.name}` has script recipe attribute `$name`",
                        recipe.nameRange,
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------- expressions

    /** Finds the variables and functions that expressions use but the module does not define. */
    private fun checkExpressions() {
        for (source in scope.files) {
            for (site in source.expressionSites()) {
                checkExpression(
                    source,
                    source.justfile.content,
                    site.range,
                    site.parameters,
                )
            }
        }
        checkVariableCycles()
    }

    private fun checkExpression(
        source: JustSource,
        text: String,
        range: OffsetRange,
        parameters: Set<String>,
    ) {
        val references = references(text, range)
        for (reference in references.variables) {
            val builtin = JustConstants.isBuiltin(reference.name)
            if (reference.name !in variableNames && reference.name !in parameters && !builtin) {
                add(source, UNDEFINED_VARIABLE, "variable `${reference.name}` not defined", reference.range)
            }
        }
        for (call in references.calls) {
            // A function the justfile defines is used in place of a built-in of the same name.
            val takes =
                definedFunctions[call.name]?.let { counted("argument", it.parameters.size) }
                    ?: JustFunctions.find(call.name)?.argumentCount
            if (takes == null) {
                add(source, UNDEFINED_FUNCTION, "call to undefined function `${call.name}`", call.range)
            } else if (call.arguments !in argumentRange(call.name)) {
                add(
                    source,
                    FUNCTION_ARGUMENT_COUNT,
                    "function `${call.name}` called with ${counted("argument", call.arguments)} but takes $takes",
                    call.range,
                )
            }
        }
    }

    /** The fewest and most arguments a call to [name] takes, as [checkExpression] counts them. */
    private fun argumentRange(name: String): IntRange {
        definedFunctions[name]?.let { return it.parameters.size..it.parameters.size }
        return JustFunctions.find(name)?.let { it.minArguments..it.maxArguments } ?: 0..0
    }

    /**
     * Walks each variable's value the way `just` evaluates it, and reports the reference that
     * closes a circle.
     */
    private fun checkVariableCycles() {
        val evaluated = mutableSetOf<String>()
        val stack = mutableListOf<String>()

        fun evaluate(item: Pair<JustSource, JustVariable>) {
            val variable = item.second
            stack += variable.name
            for (reference in references(item.first.justfile.content, variable.value.range).variables) {
                val name = reference.name
                if (name !in variableNames || name in evaluated) continue
                if (name in stack) {
                    val circle = stack.dropWhile { it != name } + name
                    val start = circle.first()
                    val message =
                        if (circle.size == 2) {
                            "variable `$start` is defined in terms of itself"
                        } else {
                            "variable `$start` depends on its own value: `${circle.joinToString(" -> ")}`"
                        }
                    add(item.first, CIRCULAR_VARIABLE_DEPENDENCY, message, reference.range)
                } else {
                    evaluate(variables.first { it.second.name == name })
                }
            }
            stack.removeLast()
            evaluated += variable.name
        }
        for (item in variables) {
            if (item.second.name !in evaluated) evaluate(item)
        }
    }

    private companion object {
        /** The attributes that only a script recipe may carry. */
        val SCRIPT_ATTRIBUTES = listOf("cache", "extension")
    }
}

/** An item that introduced a name, and the word `just` uses for its kind. */
private class Definition(
    val kind: String,
    val article: String,
    val item: Pair<JustSource, JustItem>,
)
