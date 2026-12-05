package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.text.OffsetRange

/** A top-level item of a justfile: a recipe, variable, alias, module, import, setting, or function. */
public sealed interface JustItem {
    /** Offset where the item's first line begins. */
    public val offset: Int

    /** Offset just past the item's last line. A recipe's lines reach to the end of its body. */
    public val endOffset: Int

    /** The attributes written above the item, in source order. */
    public val attributes: List<JustAttribute>

    /** Whether [offset] lies within the item, from its first line through its last. */
    public operator fun contains(offset: Int): Boolean = offset in this.offset until endOffset

    /** The first attribute named [name], or null when the item has none. */
    public fun attribute(name: String): JustAttribute? = attributes.firstOrNull { it.name == name }

    /** Whether an attribute named [name] is written above the item. */
    public fun hasAttribute(name: String): Boolean = attributes.any { it.name == name }
}

/** An item that introduces a name. */
public sealed interface JustNamedItem : JustItem {
    /** The name, as written. */
    public val name: String

    /** Where the name is written. */
    public val nameRange: OffsetRange
}

/** An expression, as written: an attribute argument, a dependency argument, or a value. */
public data class JustExpression(
    /** The expression without surrounding whitespace. */
    val text: String,
    /** Where the expression is written. */
    val range: OffsetRange,
    /** Contents of the string literal when the expression is exactly one, else null. */
    val stringValue: String? = null,
) {
    /** The string literal's contents when the expression is one; its source text otherwise. */
    public val value: String get() = stringValue ?: text
}

/** A keyword argument of an attribute, as `pattern='…'` in `[arg('n', pattern='…')]`. */
public data class JustKeyArgument(
    /** The key's name. */
    val name: String,
    /** Where the key is written. */
    val nameRange: OffsetRange,
    /** The key's value; null when the key stands alone, as `long` in `[arg('file', long)]`. */
    val value: JustExpression?,
)

/**
 * An attribute, as `[private]`, `[group('lint')]`, or `[arg('n', pattern='…')]`.
 *
 * Attributes may be written one per line or comma-separated in one bracket, and several lines
 * of them all apply to the item that follows.
 */
public data class JustAttribute(
    /** The attribute's name. */
    val name: String,
    /** Where the name is written. */
    val nameRange: OffsetRange,
    /** The positional arguments. */
    val arguments: List<JustExpression> = emptyList(),
    /** The keyword arguments. */
    val keys: List<JustKeyArgument> = emptyList(),
) {
    /** The first positional argument, which is the only one most attributes take. */
    public val argument: JustExpression? get() = arguments.firstOrNull()

    /** The value of the keyword argument named [key]. */
    public fun key(key: String): JustExpression? = keys.firstOrNull { it.name == key }?.value

    /** The keyword argument named [key], with or without a value. */
    public fun keyArgument(key: String): JustKeyArgument? = keys.firstOrNull { it.name == key }

    /** Whether the attribute has a keyword argument named [key], with or without a value. */
    public fun hasKey(key: String): Boolean = keys.any { it.name == key }
}

/** How many arguments a recipe parameter takes. */
public enum class JustParameterKind {
    /** Exactly one argument. */
    SINGLE,

    /** One or more arguments, written `+name`. */
    ONE_OR_MORE,

    /** Zero or more arguments, written `*name`. */
    ZERO_OR_MORE,
}

/** A parameter of a recipe or of a user-defined function. */
public data class JustParameter(
    /** The parameter's name. */
    val name: String,
    /** Where the name is written. */
    val nameRange: OffsetRange,
    /** How many arguments the parameter takes. */
    val kind: JustParameterKind,
    /** Whether a leading `$` exports the argument to the shell as an environment variable. */
    val export: Boolean = false,
    /** The default value, when the parameter has one. */
    val default: JustExpression? = null,
) {
    /** Whether the parameter takes a varying number of arguments. */
    public val variadic: Boolean get() = kind != JustParameterKind.SINGLE

    /** Whether an invocation may leave the parameter out. */
    public val optional: Boolean get() = default != null || kind == JustParameterKind.ZERO_OR_MORE
}

/** A recipe that another recipe runs before or after its own lines. */
public data class JustDependency(
    /** The recipe's path, as written: `build`, or `foo::bar` for a submodule's recipe. */
    val recipe: String,
    /** Where the whole path is written. */
    val range: OffsetRange,
    /** Where the recipe's own name is written, without the submodule path. */
    val nameRange: OffsetRange,
    /** The expressions passed to the recipe. */
    val arguments: List<JustExpression>,
    /** Whether the recipe runs after the dependant, as `c` does in `b: a && c`. */
    val subsequent: Boolean,
) {
    /** The recipe's name, the last part of its path. */
    public val name: String get() = recipe.substringAfterLast("::")

    /** The path of the submodule the recipe lives in, empty for the dependant's own module. */
    public val modulePath: List<String> get() = recipe.split("::").dropLast(1)
}

/** A recipe: a name, optional parameters, the recipes it depends on, and its lines. */
public data class JustRecipe(
    override val offset: Int,
    override val endOffset: Int,
    override val attributes: List<JustAttribute>,
    override val name: String,
    override val nameRange: OffsetRange,
    /** Whether a leading `@` keeps `just` from echoing the recipe's lines. */
    val quiet: Boolean,
    /** The comment written right above the recipe, or the text of a `[doc(…)]` attribute. */
    val doc: String?,
    /** Whether `just --list` hides the recipe: its name starts with `_` or it has `[private]`. */
    val private: Boolean,
    val parameters: List<JustParameter>,
    val dependencies: List<JustDependency>,
    /** Whether the first line of the body names an interpreter with `#!`. */
    val shebang: Boolean,
    /** The lines of the recipe, from the first to the last. Empty when it has none. */
    val body: OffsetRange,
) : JustNamedItem {
    /** Whether `[script]` or `[script(…)]` has an interpreter run the body as a file. */
    public val script: Boolean get() = hasAttribute(JustAttributes.SCRIPT)

    /** The dependencies that run before the recipe. */
    public val priors: List<JustDependency> get() = dependencies.filterNot { it.subsequent }

    /** The dependencies that run after the recipe, written after `&&`. */
    public val subsequents: List<JustDependency> get() = dependencies.filter { it.subsequent }

    /** The `arg` attributes that turn a parameter into an option, keyed by the parameter's name. */
    public val optionAttributes: Map<String, JustAttribute>
        get() =
            attributes
                .filter {
                    it.name == JustAttributes.ARG &&
                        (it.hasKey(JustAttributes.KEY_LONG) || it.hasKey(JustAttributes.KEY_SHORT))
                }.associateBy { it.argument?.value.orEmpty() }

    /** The parameters passed by position, which are the ones a dependency's arguments fill. */
    public val positionalParameters: List<JustParameter> get() = parameters.filter { it.name !in optionAttributes }

    /** The parameters a dependency or the command line has to supply. */
    public val requiredParameters: List<JustParameter>
        get() = positionalParameters.filter { it.default == null && it.kind != JustParameterKind.ZERO_OR_MORE }

    /** Whether the recipe takes any positional argument. */
    public val takesArguments: Boolean get() = positionalParameters.isNotEmpty()

    /** The parameters as a signature, e.g. `target tests="all" +FILES`. */
    public val signature: String
        get() =
            parameters.joinToString(" ") { parameter ->
                listOfNotNull(
                    "$".takeIf { parameter.export },
                    when (parameter.kind) {
                        JustParameterKind.SINGLE -> null
                        JustParameterKind.ONE_OR_MORE -> "+"
                        JustParameterKind.ZERO_OR_MORE -> "*"
                    },
                    parameter.name,
                    parameter.default?.let { "=${it.text}" },
                ).joinToString("")
            }

    /** The group a `[group(…)]` attribute lists the recipe under. */
    public val group: String? get() = attribute(JustAttributes.GROUP)?.argument?.value

    /** Whether a conditional attribute, such as `[linux]`, is written above the recipe. */
    public val conditional: Boolean get() = attributes.any { it.name in JustAttributes.CONDITIONAL }

    /** Whether an invocation has to supply [parameter]: it has no default and is not a flag. */
    public fun requires(parameter: JustParameter): Boolean {
        val option = optionAttributes[parameter.name]
        val minimum = option?.key(JustAttributes.KEY_MIN)?.value?.toIntOrNull() ?: 0
        return parameter.default == null &&
            option?.hasKey(JustAttributes.KEY_FLAG) != true &&
            (parameter.kind != JustParameterKind.ZERO_OR_MORE || minimum > 0)
    }

    /** Fewest arguments an invocation may pass. */
    public val minArguments: Int get() = parameters.count { requires(it) }

    /**
     * Most arguments an invocation may pass, given whether `set lists` is on. A `+name` or `*name`
     * parameter takes any number of arguments when it is off.
     */
    public fun maxArguments(lists: Boolean): Int {
        val variadic = parameters.any { it.variadic }
        return if (!lists && variadic) Int.MAX_VALUE else parameters.size
    }

    /**
     * Whether an interpreter runs the whole body as a script, given whether `set default-script`
     * is on. Otherwise a shell runs the body line by line.
     */
    public fun isScript(defaultScript: Boolean): Boolean =
        !hasAttribute(JustAttributes.SHELL) && (shebang || script || defaultScript)
}

/** A variable, as `name := "value"`, with optional `export` and `eager`. */
public data class JustVariable(
    override val offset: Int,
    override val endOffset: Int,
    override val attributes: List<JustAttribute>,
    override val name: String,
    override val nameRange: OffsetRange,
    /** Whether `export` passes the variable to recipes as an environment variable. */
    val export: Boolean,
    /** Whether `eager` evaluates the variable even when it is unused. */
    val eager: Boolean,
    /** Whether `just --list` hides the variable: `[private]`, or a name starting with `_`. */
    val private: Boolean,
    /** The value. */
    val value: JustExpression,
) : JustNamedItem

/** An alias, as `alias b := build`, which lets another name invoke a recipe or a module. */
public data class JustAlias(
    override val offset: Int,
    override val endOffset: Int,
    override val attributes: List<JustAttribute>,
    override val name: String,
    override val nameRange: OffsetRange,
    /** The path of the recipe or module the alias invokes. */
    val target: String,
    /** Where the target is written. */
    val targetRange: OffsetRange,
    /** Whether `just --list` hides the alias. */
    val private: Boolean,
) : JustNamedItem

/** A module, as `mod deploy` or `mod deploy 'tools/deploy.just'`, which holds recipes of its own. */
public data class JustModule(
    override val offset: Int,
    override val endOffset: Int,
    override val attributes: List<JustAttribute>,
    override val name: String,
    override val nameRange: OffsetRange,
    /** The path written after the name, when the module file is not found by the name alone. */
    val path: String?,
    /** Where the path is written. */
    val pathRange: OffsetRange?,
    /** Whether a `?` lets the module file be missing. */
    val optional: Boolean,
    /** The comment written right above the module, or the text of a `[doc(…)]` attribute. */
    val doc: String?,
    /** Whether `just --list` hides the module's recipes. */
    val private: Boolean,
) : JustNamedItem

/** An import, as `import 'common.just'`, which adds another file's items to this file's. */
public data class JustImport(
    override val offset: Int,
    override val endOffset: Int,
    override val attributes: List<JustAttribute>,
    /** The imported file's path, relative to the importing file. */
    val path: String,
    /** Where the path is written. */
    val pathRange: OffsetRange,
    /** Whether a `?` lets the imported file be missing. */
    val optional: Boolean,
) : JustItem

/** A setting, as `set quiet` or `set shell := ["bash", "-c"]`. */
public data class JustSetting(
    override val offset: Int,
    override val endOffset: Int,
    override val attributes: List<JustAttribute>,
    override val name: String,
    override val nameRange: OffsetRange,
    /** The value; a setting written without one is `true`. */
    val value: JustExpression?,
) : JustNamedItem {
    /** Whether the setting is on: it has no value, or its value is not `false`. */
    public val enabled: Boolean get() = value?.text != "false"
}

/** A user-defined function, as `hello(name) := f"Hello, {{ name }}!"`. */
public data class JustFunction(
    override val offset: Int,
    override val endOffset: Int,
    override val attributes: List<JustAttribute>,
    override val name: String,
    override val nameRange: OffsetRange,
    val parameters: List<JustParameter>,
    /** The body, which is evaluated on each call. */
    val value: JustExpression,
) : JustNamedItem

/** Where each line of [content] begins. */
private fun lineStarts(content: String): List<Int> =
    buildList {
        add(0)
        content.forEachIndexed { index, char -> if (char == '\n') add(index + 1) }
    }

/**
 * A justfile and the items parsed from it.
 *
 * Lookups return the first match, so a name that is defined twice still resolves while the
 * duplicate is being reported.
 */
public class Justfile(
    /** The text the items were parsed from. */
    public val content: String,
    /** The items in source order. */
    public val items: List<JustItem>,
    /**
     * Attributes that no item follows, as when a blank line separates them from the item below or
     * the file ends with them. `just` refuses to run such a file.
     */
    public val danglingAttributes: List<JustAttribute> = emptyList(),
) {
    private val starts: List<Int> = lineStarts(content)

    /** The recipes, in source order. */
    public val recipes: List<JustRecipe> = items.filterIsInstance<JustRecipe>()

    /** The variables, in source order. */
    public val variables: List<JustVariable> = items.filterIsInstance<JustVariable>()

    /** The aliases, in source order. */
    public val aliases: List<JustAlias> = items.filterIsInstance<JustAlias>()

    /** The modules, in source order. */
    public val modules: List<JustModule> = items.filterIsInstance<JustModule>()

    /** The imports, in source order. */
    public val imports: List<JustImport> = items.filterIsInstance<JustImport>()

    /** The settings, in source order. */
    public val settings: List<JustSetting> = items.filterIsInstance<JustSetting>()

    /** The user-defined functions, in source order. */
    public val functions: List<JustFunction> = items.filterIsInstance<JustFunction>()

    /** The number of lines, counting an empty last line after a final newline. */
    public val lineCount: Int get() = starts.size

    /** The recipe named [name], or null. */
    public fun recipe(name: String): JustRecipe? = recipes.firstOrNull { it.name == name }

    /** The variable named [name], or null. */
    public fun variable(name: String): JustVariable? = variables.firstOrNull { it.name == name }

    /** The alias named [name], or null. */
    public fun alias(name: String): JustAlias? = aliases.firstOrNull { it.name == name }

    /** The module named [name], or null. */
    public fun module(name: String): JustModule? = modules.firstOrNull { it.name == name }

    /** The setting named [name], or null. */
    public fun setting(name: String): JustSetting? = settings.firstOrNull { it.name == name }

    /** The user-defined function named [name], or null. */
    public fun function(name: String): JustFunction? = functions.firstOrNull { it.name == name }

    /** The zero-based line that holds [offset]. */
    public fun lineOf(offset: Int): Int = starts.indexOfLast { it <= offset }.coerceAtLeast(0)

    /** The zero-based column of [offset] within its line. */
    public fun columnOf(offset: Int): Int = offset - starts[lineOf(offset)]

    /** Offset where the line holding [offset] begins. */
    public fun lineStart(offset: Int): Int = starts[lineOf(offset)]

    /** Offset of the end of the line holding [offset], before its line break. */
    public fun lineEnd(offset: Int): Int =
        content
            .indexOf('\n', offset)
            .let { if (it < 0) content.length else it }
            // Leave a Windows line break's `\r` out as well.
            .let { if (it > offset && content[it - 1] == '\r') it - 1 else it }

    /** The recipe whose header or lines hold [offset], or null. */
    public fun recipeAt(offset: Int): JustRecipe? = recipes.firstOrNull { offset in it }

    /**
     * The recipe whose header statement holds [offset]. A header that ends the file without a
     * line break ends its recipe, so the caret after the last character is within it.
     */
    public fun recipeHeaderAt(offset: Int): JustRecipe? =
        recipes.firstOrNull {
            offset >= it.offset &&
                offset <= JustScanner.statementEnd(content, it.offset)
        }

    /** The item whose lines hold [offset], or null. A recipe reaches to the end of its body. */
    public fun itemAt(offset: Int): JustItem? = items.firstOrNull { offset in it }

    /** The parameter of [recipe] whose name holds [offset], or null. */
    public fun parameterAt(
        recipe: JustRecipe,
        offset: Int,
    ): JustParameter? = recipe.parameters.firstOrNull { offset in it.nameRange }

    /** The dependency of [recipe] whose path holds [offset], or null. */
    public fun dependencyAt(
        recipe: JustRecipe,
        offset: Int,
    ): JustDependency? = recipe.dependencies.firstOrNull { offset in it.range }
}
