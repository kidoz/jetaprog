package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.text.OffsetRange

/** A justfile as the plugin holds it: parsed, with the path it was read from. */
public class JustSource(
    /** Path of the file, or null for a buffer that is not saved to disk. */
    public val path: String?,
    /** The items parsed from the file. */
    public val justfile: Justfile,
)

/**
 * A problem `just` reports when it loads a justfile, as far as the plugin can see it.
 *
 * Each kind is one lint rule, so that a rule can be turned off on its own.
 */
public enum class JustIssueKind(
    /** The name of the lint rule that reports the problem. */
    public val label: String,
    /** What the rule reports, for the list of lint rules. */
    public val description: String,
) {
    /** A recipe depends on one that is not defined. */
    UNKNOWN_DEPENDENCY(
        "Unknown dependency",
        "A recipe depends on one that is not defined.",
    ),

    /** Recipes depend on each other in a circle. */
    CIRCULAR_RECIPE_DEPENDENCY(
        "Circular recipe dependency",
        "Recipes depend on each other in a circle.",
    ),

    /** A dependency is passed a number of arguments its recipe does not take. */
    DEPENDENCY_ARGUMENT_COUNT(
        "Dependency argument count",
        "A dependency is passed a number of arguments its recipe does not take.",
    ),

    /** An alias points at a recipe or module that is not defined. */
    UNKNOWN_ALIAS_TARGET(
        "Unknown alias target",
        "An alias points at a recipe or module that is not defined.",
    ),

    /** A setting `just` does not know. */
    UNKNOWN_SETTING(
        "Unknown setting",
        "A setting `just` does not know.",
    ),

    /** A setting is written twice in one module. */
    DUPLICATE_SET(
        "Setting set twice",
        "A setting is written twice in one module.",
    ),

    /** Two settings that cannot be combined are both on. */
    INCOMPATIBLE_SETTINGS(
        "Incompatible settings",
        "Two settings that cannot be combined are both on.",
    ),

    /** A setting has a value of the wrong kind. */
    SETTING_VALUE(
        "Setting value",
        "A setting has a value of the wrong kind.",
    ),

    /** A recipe, alias, module, or function is defined twice under one name. */
    REDEFINITION(
        "Redefinition",
        "A recipe, alias, module, or function is defined twice under one name.",
    ),

    /** A variable is defined twice. */
    DUPLICATE_VARIABLE(
        "Variable defined twice",
        "A variable is defined twice.",
    ),

    /** A recipe has two parameters with one name. */
    DUPLICATE_PARAMETER(
        "Parameter defined twice",
        "A recipe has two parameters with one name.",
    ),

    /** A parameter without a default follows one with a default. */
    REQUIRED_PARAMETER_FOLLOWS_DEFAULT(
        "Parameter without default follows one with a default",
        "A parameter without a default follows one with a default.",
    ),

    /** A parameter follows a `+name` or `*name` parameter, which must come last. */
    PARAMETER_FOLLOWS_VARIADIC(
        "Parameter follows a variadic parameter",
        "A parameter follows a `+name` or `*name` parameter, which must come last.",
    ),

    /** Two recipes of one module are marked as the default. */
    DUPLICATE_DEFAULT(
        "Default recipe defined twice",
        "Two recipes of one module are marked as the default.",
    ),

    /** An expression names a variable that is not defined. */
    UNDEFINED_VARIABLE(
        "Undefined variable",
        "An expression names a variable that is not defined.",
    ),

    /** An expression calls a function that is not defined. */
    UNDEFINED_FUNCTION(
        "Undefined function",
        "An expression calls a function that is not defined.",
    ),

    /** A function is called with a number of arguments it does not take. */
    FUNCTION_ARGUMENT_COUNT(
        "Function argument count",
        "A function is called with a number of arguments it does not take.",
    ),

    /** Variables are defined in terms of each other in a circle. */
    CIRCULAR_VARIABLE_DEPENDENCY(
        "Circular variable dependency",
        "Variables are defined in terms of each other in a circle.",
    ),

    /** An attribute `just` does not know. */
    UNKNOWN_ATTRIBUTE(
        "Unknown attribute",
        "An attribute `just` does not know.",
    ),

    /** A keyword argument `just` does not know. */
    UNKNOWN_ATTRIBUTE_KEY(
        "Unknown attribute key",
        "A keyword argument `just` does not know.",
    ),

    /** An attribute has the wrong number of arguments. */
    ATTRIBUTE_ARGUMENT_COUNT(
        "Attribute argument count",
        "An attribute has the wrong number of arguments.",
    ),

    /** A keyword argument stands alone where a value is required, or has one where none is taken. */
    ATTRIBUTE_KEY_VALUE(
        "Attribute key value",
        "A keyword argument stands alone where a value is required, or has one where none is taken.",
    ),

    /** An attribute is written above an item it does not apply to. */
    INVALID_ATTRIBUTE(
        "Attribute above an item it does not apply to",
        "An attribute is written above an item it does not apply to.",
    ),

    /** An attribute, key, group, or parameter description is written twice. */
    DUPLICATE_ATTRIBUTE(
        "Attribute written twice",
        "An attribute, key, group, or parameter description is written twice.",
    ),

    /** Two attributes that cannot be combined are both written. */
    CONFLICTING_ATTRIBUTES(
        "Conflicting attributes",
        "Two attributes that cannot be combined are both written.",
    ),

    /** `[cache]` or `[extension]` is written above a recipe that is not a script. */
    SCRIPT_ATTRIBUTE_ON_SHELL_RECIPE(
        "Script attribute on a shell recipe",
        "`[cache]` or `[extension]` is written above a recipe that is not a script.",
    ),

    /** A keyword argument of `[arg]` does not fit the parameter it describes. */
    ARG_ATTRIBUTE(
        "Attribute does not fit its parameter",
        "A keyword argument of `[arg]` does not fit the parameter it describes.",
    ),

    /** `[arg]` describes a parameter the recipe does not have. */
    UNDEFINED_ARG_ATTRIBUTE(
        "Parameter description without a parameter",
        "`[arg]` describes a parameter the recipe does not have.",
    ),

    /** Attributes are written where no item follows. */
    EXTRANEOUS_ATTRIBUTES(
        "Attributes without an item",
        "Attributes are written where no item follows.",
    ),

    /** An import names a file that does not exist. */
    MISSING_IMPORT(
        "Import file not found",
        "An import names a file that does not exist.",
    ),

    /** A module has no file, although it is not optional. */
    MISSING_MODULE(
        "Module file not found",
        "A module has no file, although it is not optional.",
    ),

    /** A line of a recipe body is indented deeper than the recipe. */
    EXTRA_LEADING_WHITESPACE(
        "Extra leading whitespace",
        "A line of a recipe body is indented deeper than the recipe.",
    ),
}

/** One problem, the file it is in, and where. */
public class JustIssue(
    public val kind: JustIssueKind,
    public val message: String,
    /** The file the problem is in. */
    public val source: JustSource,
    /** Where the problem is, within the file's text. */
    public val range: OffsetRange,
)

/** Collects the problems found in one file. */
internal class JustReporter(
    val source: JustSource,
    private val issues: MutableList<JustIssue>,
) {
    /** The one-based line [offset] is on. */
    fun line(offset: Int): Int = source.justfile.lineOf(offset) + 1

    fun add(
        kind: JustIssueKind,
        message: String,
        range: OffsetRange,
    ) {
        issues += JustIssue(kind, message, source, range)
    }
}
