package su.kidoz.jetaprog.plugins.just

/** The kinds of top-level item an attribute may be written above. */
public enum class JustItemKind {
    RECIPE,
    MODULE,
    ALIAS,
    VARIABLE,
    SETTING,
    IMPORT,
    FUNCTION,
}

/** How an attribute's keyword argument takes its value. */
public enum class JustKeyArity {
    /** The key must have a value, as `pattern='…'`. */
    VALUE_REQUIRED,

    /** The key may stand alone or take a value, as `long` or `long="name"`. */
    VALUE_OPTIONAL,

    /** The key takes no value, as `multiple`. */
    NO_VALUE,
}

/** A keyword argument an attribute takes. */
public data class JustAttributeKeyInfo(
    /** The key's name. */
    val name: String,
    /** What the key does. */
    val description: String,
    /** Whether the key takes a value. */
    val arity: JustKeyArity,
)

/** An attribute `just` understands, and the items it may be written above. */
public data class JustAttributeInfo(
    /** The attribute's name. */
    val name: String,
    /** What the attribute does. */
    val description: String,
    /** Fewest positional arguments the attribute takes. */
    val minArguments: Int,
    /** Most positional arguments the attribute takes; [Int.MAX_VALUE] leaves it open. */
    val maxArguments: Int,
    /** The keyword arguments the attribute takes. */
    val keys: List<JustAttributeKeyInfo> = emptyList(),
    /** Whether one item may carry the attribute more than once. */
    val repeatable: Boolean = false,
    /** The kinds of item the attribute may be written above. */
    val targets: Set<JustItemKind>,
) {
    /** Whether the attribute only enables an item on some systems, as `[linux]` does. */
    public val conditional: Boolean get() = name in JustAttributes.CONDITIONAL

    /** The keyword argument named [name], or null. */
    public fun key(name: String): JustAttributeKeyInfo? = keys.firstOrNull { it.name == name }
}

/** The attributes `just` understands, keyed by name. */
public object JustAttributes {
    /** Names of the attributes that enable an item on one system, such as `[linux]`. */
    public val CONDITIONAL: Set<String> =
        setOf("android", "dragonfly", "freebsd", "linux", "macos", "netbsd", "openbsd", "unix", "windows")

    /** Name of the attribute that describes a recipe parameter. */
    public const val ARG: String = "arg"

    /** Name of the attribute that runs a recipe's body as a script. */
    public const val SCRIPT: String = "script"

    /** Name of the attribute that runs a recipe's body as shell lines. */
    public const val SHELL: String = "shell"

    /** Name of the attribute that lists an item under a group. */
    public const val GROUP: String = "group"

    /** Name of the attribute that runs a recipe by default. */
    public const val DEFAULT: String = "default"

    /** Name of the attribute that hides an item from `just --list`. */
    public const val PRIVATE: String = "private"

    /** Name of the attribute that sets, or removes, an item's documentation comment. */
    public const val DOC: String = "doc"

    /** Name of the `arg` key that makes a parameter a long option. */
    public const val KEY_LONG: String = "long"

    /** Name of the `arg` key that makes a parameter a short option. */
    public const val KEY_SHORT: String = "short"

    /** Name of the `arg` key that makes an option a flag, which takes no value. */
    public const val KEY_FLAG: String = "flag"

    /** Name of the `arg` key that lets an option repeat. */
    public const val KEY_MULTIPLE: String = "multiple"

    /** Name of the `arg` key with the fewest values a repeatable option accepts. */
    public const val KEY_MIN: String = "min"

    /** Name of the `arg` key with the most values a repeatable option accepts. */
    public const val KEY_MAX: String = "max"

    /** Name of the `arg` key with the value an option takes as a flag. */
    public const val KEY_VALUE: String = "value"

    /** Name of the `arg` key with a regular expression the values must match. */
    public const val KEY_PATTERN: String = "pattern"

    private val recipes = setOf(JustItemKind.RECIPE)
    private val recipesAndModules = setOf(JustItemKind.RECIPE, JustItemKind.MODULE)
    private val named = setOf(JustItemKind.RECIPE, JustItemKind.MODULE, JustItemKind.ALIAS, JustItemKind.VARIABLE)
    private val anyItem = JustItemKind.entries.toSet()

    private val argKeys =
        listOf(
            JustAttributeKeyInfo(
                "help",
                "Help string printed for the parameter in usage messages.",
                JustKeyArity.VALUE_REQUIRED,
            ),
            JustAttributeKeyInfo(
                KEY_LONG,
                "Pass the parameter as a --long option, named after it unless given a name.",
                JustKeyArity.VALUE_OPTIONAL,
            ),
            JustAttributeKeyInfo(
                KEY_SHORT,
                "Pass the parameter as a -s option, its first letter unless given one.",
                JustKeyArity.VALUE_OPTIONAL,
            ),
            JustAttributeKeyInfo(
                "value",
                "Value the parameter takes when its option is passed as a flag.",
                JustKeyArity.VALUE_REQUIRED,
            ),
            JustAttributeKeyInfo("flag", "Make the option a flag that takes no value.", JustKeyArity.NO_VALUE),
            JustAttributeKeyInfo("multiple", "Let a long or short option be repeatable.", JustKeyArity.NO_VALUE),
            JustAttributeKeyInfo(
                "min",
                "Fewest values a variadic parameter or repeatable option accepts.",
                JustKeyArity.VALUE_REQUIRED,
            ),
            JustAttributeKeyInfo(
                "max",
                "Most values a variadic parameter or repeatable option accepts.",
                JustKeyArity.VALUE_REQUIRED,
            ),
            JustAttributeKeyInfo(
                "pattern",
                "Regular expression the values must match, anchored at both ends.",
                JustKeyArity.VALUE_REQUIRED,
            ),
        )

    private val cacheKeys =
        listOf(
            JustAttributeKeyInfo(
                "inputs",
                "Files whose changes invalidate the cache entry.",
                JustKeyArity.VALUE_REQUIRED,
            ),
            JustAttributeKeyInfo(
                "outputs",
                "Files the recipe produces, which must exist to reuse the entry.",
                JustKeyArity.VALUE_REQUIRED,
            ),
            JustAttributeKeyInfo(
                "extra",
                "Further values, such as a tool version, that key the entry.",
                JustKeyArity.VALUE_REQUIRED,
            ),
            JustAttributeKeyInfo(
                "environment",
                "Environment variables that key the entry.",
                JustKeyArity.VALUE_REQUIRED,
            ),
        )

    /** Every attribute, keyed by name. */
    public val all: Map<String, JustAttributeInfo> =
        listOf(
            attribute(
                ARG,
                "Describe a recipe parameter: make it an option, constrain its values, or document it.",
                1,
                1,
                argKeys,
                recipes,
                repeatable = true,
            ),
            attribute(
                "cache",
                "Skip the recipe when a matching entry is in the cache. Unstable; script recipes only.",
                0,
                0,
                cacheKeys,
                recipes,
            ),
            attribute(
                "confirm",
                "Ask for confirmation before running the recipe, with an optional prompt.",
                0,
                1,
                targets = recipes,
            ),
            attribute(
                "continue",
                "Keep running the recipe when a command is interrupted by one of the given signals.",
                0,
                Int.MAX_VALUE,
                targets = recipes,
            ),
            attribute(DEFAULT, "Run the recipe when just is invoked without naming one.", 0, 0, targets = recipes),
            attribute(
                "doc",
                "Set the item's documentation comment, or remove it when written alone.",
                0,
                1,
                targets = recipesAndModules,
            ),
            attribute("env", "Set an environment variable for the recipe.", 2, 2, targets = recipes, repeatable = true),
            attribute(
                "exit-message",
                "Print the exit message when the recipe fails, even with set no-exit-message.",
                0,
                0,
                targets = recipes,
            ),
            attribute(
                "extension",
                "File extension of a shebang recipe's script, period included.",
                1,
                1,
                targets = recipes,
            ),
            attribute(GROUP, "List the item under a group.", 1, 1, targets = recipesAndModules, repeatable = true),
            attribute(
                "metadata",
                "Attach metadata to the recipe.",
                1,
                Int.MAX_VALUE,
                targets = recipes,
                repeatable = true,
            ),
            attribute(
                "no-cd",
                "Run the recipe from the invocation directory instead of the justfile's.",
                0,
                0,
                targets = recipes,
            ),
            attribute("no-exit-message", "Print no error message when the recipe fails.", 0, 0, targets = recipes),
            attribute("no-quiet", "Echo the recipe's lines even when set quiet is on.", 0, 0, targets = recipes),
            attribute("parallel", "Run the recipe's dependencies in parallel.", 0, 0, targets = recipes),
            attribute(
                "positional-arguments",
                "Pass the recipe's arguments as positional arguments, $0, $1, and so on.",
                0,
                0,
                targets = recipes,
            ),
            attribute("private", "Hide the item from just --list.", 0, 0, targets = named),
            attribute(
                SCRIPT,
                "Run the body as a script interpreted by the given command, or by sh -eu when none is given.",
                0,
                Int.MAX_VALUE,
                targets = recipes,
            ),
            attribute("shell", "Run the body as shell lines, overriding set default-script.", 0, 0, targets = recipes),
            attribute(
                "timestamp",
                "Print a timestamp before each line, in the optional format.",
                0,
                1,
                targets = recipes,
            ),
            attribute(
                "working-directory",
                "Directory the recipe runs in, relative to the default working directory.",
                1,
                1,
                targets = recipes,
            ),
            conditional("android", "Android"),
            conditional("dragonfly", "DragonFly BSD"),
            conditional("freebsd", "FreeBSD"),
            conditional("linux", "Linux"),
            conditional("macos", "macOS"),
            conditional("netbsd", "NetBSD"),
            conditional("openbsd", "OpenBSD"),
            conditional("unix", "Unix systems, macOS included"),
            conditional("windows", "Windows"),
        ).associateBy { it.name }

    /** The attribute named [name], or null when `just` does not know it. */
    public fun find(name: String): JustAttributeInfo? = all[name]

    /** Whether the item of kind [kind] may carry [attribute]. Recipes may carry any attribute. */
    public fun appliesTo(
        attribute: JustAttributeInfo,
        kind: JustItemKind,
    ): Boolean = kind == JustItemKind.RECIPE || kind in attribute.targets

    private fun attribute(
        name: String,
        description: String,
        minArguments: Int,
        maxArguments: Int,
        keys: List<JustAttributeKeyInfo> = emptyList(),
        targets: Set<JustItemKind>,
        repeatable: Boolean = false,
    ): JustAttributeInfo = JustAttributeInfo(name, description, minArguments, maxArguments, keys, repeatable, targets)

    private fun conditional(
        name: String,
        system: String,
    ): JustAttributeInfo = JustAttributeInfo(name, "Enable the item on $system.", 0, 0, targets = anyItem)
}

/** How a setting's value is written. */
public enum class JustSettingKind {
    /** Written alone for `true`, or as `:= true` or `:= false`. */
    FLAG,

    /** Written as `:= value`. */
    VALUE,

    /** Written as `:= [command, argument…]`. */
    INTERPRETER,
}

/** A setting `just` understands. */
public data class JustSettingInfo(
    /** The setting's name. */
    val name: String,
    /** What the setting does. */
    val description: String,
    /** How the setting's value is written. */
    val kind: JustSettingKind,
    /** Values offered for the setting, when only a few make sense. */
    val values: List<String> = emptyList(),
    /** Settings that must not be combined with this one. */
    val conflicts: List<String> = emptyList(),
    /** Whether the setting needs `set unstable`. */
    val unstable: Boolean = false,
    /** Whether a newer setting replaces this one. */
    val deprecated: Boolean = false,
)

/** The settings `just` understands, keyed by name. */
public object JustSettings {
    /** Name of the setting that allows a recipe to be defined twice. */
    public const val ALLOW_DUPLICATE_RECIPES: String = "allow-duplicate-recipes"

    /** Name of the setting that allows a variable to be defined twice. */
    public const val ALLOW_DUPLICATE_VARIABLES: String = "allow-duplicate-variables"

    private val dotenv = listOf("dotenv-filename", "dotenv-load", "dotenv-path", "dotenv-required")

    /** Every setting, keyed by name. */
    public val all: Map<String, JustSettingInfo> =
        listOf(
            flag(ALLOW_DUPLICATE_RECIPES, "Let a later recipe override an earlier one with the same name."),
            flag(ALLOW_DUPLICATE_VARIABLES, "Let a later variable override an earlier one with the same name."),
            flag("default-list", "List the recipes instead of running the default recipe."),
            flag("default-script", "Run recipes as scripts unless they have [shell]."),
            setting("dotenv-command", "Run a command and load its output as an environment file.", conflicts = dotenv),
            setting(
                "dotenv-filename",
                "Load a .env file with a custom name, when present.",
                conflicts = listOf("dotenv-command"),
            ),
            flag("dotenv-load", "Load a .env file, when present.", conflicts = listOf("dotenv-command")),
            flag("dotenv-override", "Let values from the .env file override existing environment variables."),
            setting(
                "dotenv-path",
                "Load a .env file from a custom path, and error when it is missing.",
                conflicts = listOf("dotenv-command"),
            ),
            flag("dotenv-required", "Error when no .env file is found.", conflicts = listOf("dotenv-command")),
            setting(
                "dry-run",
                "What --dry-run skips: everything, or only the recipes' lines.",
                values = listOf("all", "recipes"),
            ),
            flag("export", "Export every variable as an environment variable."),
            flag("fallback", "Search parent directories when the first recipe named is not found."),
            flag("guards", "Enable the ? sigil, which stops a recipe when a command exits with status 1."),
            flag("ignore-comments", "Ignore lines that start with # in shell recipes."),
            setting("indentation", "Indentation --fmt and --dump write recipe bodies with."),
            flag("lazy", "Skip evaluating variables that are unused."),
            flag("lists", "Let values be lists of strings.", unstable = true),
            setting("minimum-version", "Error when just is older than this version."),
            flag(
                "no-cd",
                "Run recipes from the invocation directory instead of the justfile's.",
                conflicts = listOf("working-directory"),
            ),
            flag("no-exit-message", "Print no error message when a recipe fails."),
            flag("positional-arguments", "Pass recipe arguments as positional arguments, $0, $1, and so on."),
            flag("quiet", "Stop echoing recipe lines before running them."),
            interpreter(
                "script-interpreter",
                "Interpreter for recipes with an empty [script]; ['sh', '-eu'] by default.",
            ),
            interpreter("shell", "Command that runs recipe lines and evaluates backticks, with its arguments."),
            setting("tempdir", "Directory for temporary files, instead of the system default."),
            flag("unstable", "Enable unstable features."),
            flag("windows-powershell", "Use PowerShell on Windows.", deprecated = true),
            interpreter("windows-shell", "Command that runs recipe lines on Windows.", deprecated = true),
            setting(
                "working-directory",
                "Directory recipes run in, relative to the default working directory.",
                conflicts = listOf("no-cd"),
            ),
        ).associateBy { it.name }

    /** The setting named [name], or null when `just` does not know it. */
    public fun find(name: String): JustSettingInfo? = all[name]

    private fun flag(
        name: String,
        description: String,
        unstable: Boolean = false,
        deprecated: Boolean = false,
        conflicts: List<String> = emptyList(),
    ): JustSettingInfo =
        JustSettingInfo(
            name,
            description,
            JustSettingKind.FLAG,
            conflicts = conflicts,
            unstable = unstable,
            deprecated = deprecated,
        )

    private fun setting(
        name: String,
        description: String,
        values: List<String> = emptyList(),
        conflicts: List<String> = emptyList(),
    ): JustSettingInfo = JustSettingInfo(name, description, JustSettingKind.VALUE, values, conflicts)

    private fun interpreter(
        name: String,
        description: String,
        deprecated: Boolean = false,
    ): JustSettingInfo = JustSettingInfo(name, description, JustSettingKind.INTERPRETER, deprecated = deprecated)
}

/** A built-in function of `just` expressions. */
public data class JustFunctionInfo(
    /** The function's name. */
    val name: String,
    /** The parameters, as written in a call. Overloads are joined with a bar. */
    val parameters: String,
    /** What the function returns. */
    val description: String,
    /** Whether the function needs `set lists`. */
    val requiresLists: Boolean = false,
    /** Fewest arguments a call may pass. */
    val minArguments: Int,
    /** Most arguments a call may pass; [Int.MAX_VALUE] when a call may pass any number. */
    val maxArguments: Int,
) {
    /** The function as written in a call, e.g. `env(key, default)`. */
    public val signature: String get() = "$name($parameters)"

    /** Whether a call with [count] arguments has the right number of them. */
    public fun takesArguments(count: Int): Boolean = count in minArguments..maxArguments

    /** How many arguments a call takes, for messages. */
    public val argumentCount: String
        get() =
            when {
                minArguments == maxArguments -> counted("argument", minArguments)
                maxArguments == Int.MAX_VALUE -> "at least ${counted("argument", minArguments)}"
                else -> "from ${counted("argument", minArguments)} to ${counted("argument", maxArguments)}"
            }
}

/** `1 argument`, `2 arguments`. */
internal fun counted(
    noun: String,
    amount: Int,
): String = if (amount == 1) "1 $noun" else "$amount ${noun}s"

/** The built-in functions of `just` expressions, keyed by name. */
public object JustFunctions {
    /** Every function, keyed by name. */
    public val all: Map<String, JustFunctionInfo> =
        listOf(
            function("arch", "", "Instruction set architecture, e.g. x86_64 or aarch64."),
            function("num_cpus", "", "Number of logical CPUs."),
            function("os", "", "Operating system, e.g. linux, macos, or windows."),
            function("os_family", "", "unix or windows."),
            function("shell", "command, args…", "Standard output of running a shell script.", minArguments = 1),
            function("env", "key", "Environment variable, aborting when it is unset."),
            function("env", "key, default", "Environment variable, or the default when it is unset."),
            function("env_var", "key", "Deprecated alias for env()."),
            function("env_var_or_default", "key, default", "Deprecated alias for env()."),
            function("require", "name", "Full path of an executable on the PATH, aborting when there is none."),
            function(
                "which",
                "name",
                "Full path of an executable on the PATH, or the empty list when there is none.",
                requiresLists = true,
            ),
            function("is_dependency", "", "true when the recipe runs as a dependency of another recipe."),
            function(
                "num_jobs",
                "",
                "The value of --jobs, or the empty list when it was not passed.",
                requiresLists = true,
            ),
            function("recipe_name", "", "Name of the current recipe."),
            function("invocation_directory", "", "Directory just was invoked from, before it changed directory."),
            function("invocation_directory_native", "", "Invocation directory in the shell's native path format."),
            function("justfile", "", "Path of the current justfile."),
            function("justfile_directory", "", "Directory of the current justfile."),
            function("source_file", "", "Path of the file the current item was written in."),
            function("source_directory", "", "Directory of the file the current item was written in."),
            function("module_file", "", "Path of the current module's file."),
            function("module_directory", "", "Directory of the current module's file."),
            function("module_path", "", "::-separated path to the current module."),
            function("just_executable", "", "Absolute path of the just executable."),
            function("just_pid", "", "Process ID of the just executable."),
            function("just_version", "", "Version of the just executable."),
            function("append", "suffix, s", "s with suffix appended to each whitespace-separated word."),
            function("prepend", "prefix, s", "s with prefix prepended to each whitespace-separated word."),
            function("encode_uri_component", "s", "s with its characters percent-encoded."),
            function("quote", "s", "s wrapped in single quotes, with inner quotes escaped."),
            function("replace", "s, from, to", "s with every occurrence of from replaced by to."),
            function("replace_regex", "s, regex, replacement", "s with every match of regex replaced."),
            function("trim", "s", "s without leading and trailing whitespace."),
            function("trim_end", "s", "s without trailing whitespace."),
            function("trim_end_match", "s, substring", "s without a suffix matching substring."),
            function("trim_end_matches", "s, substring", "s without every trailing occurrence of substring."),
            function("trim_start", "s", "s without leading whitespace."),
            function("trim_start_match", "s, substring", "s without a prefix matching substring."),
            function("trim_start_matches", "s, substring", "s without every leading occurrence of substring."),
            function("capitalize", "s", "s with its first letter uppercased."),
            function("kebabcase", "s", "s converted to kebab-case."),
            function("lowercamelcase", "s", "s converted to lowerCamelCase."),
            function("lowercase", "s", "s converted to lowercase."),
            function("shoutykebabcase", "s", "s converted to SHOUTY-KEBAB-CASE."),
            function("shoutysnakecase", "s", "s converted to SHOUTY_SNAKE_CASE."),
            function("snakecase", "s", "s converted to snake_case."),
            function("titlecase", "s", "s converted to Title Case."),
            function("uppercamelcase", "s", "s converted to UpperCamelCase."),
            function("uppercase", "s", "s converted to uppercase."),
            function("absolute_path", "path", "Absolute path of path in the working directory."),
            function("canonicalize", "path", "path with symlinks resolved and . and .. removed."),
            function("extension", "path", "Extension of path."),
            function("file_name", "path", "File name of path, without its directory."),
            function("file_stem", "path", "File name of path, without its extension."),
            function("parent_directory", "path", "Directory holding path."),
            function("without_extension", "path", "path without its extension."),
            function("clean", "path", "path with extra separators and . and .. removed."),
            function("join", "a, b…", "The paths joined with the system's separator."),
            function("path_exists", "path", "true when path points at an existing file or directory."),
            function("read", "path", "Contents of the file at path."),
            function(
                "assert",
                "CONDITION, EXPRESSION",
                "Abort with EXPRESSION as the message when CONDITION is false.",
            ),
            function("error", "message", "Abort with message."),
            function("blake3", "string", "BLAKE3 hash of string, as hexadecimal."),
            function("blake3_file", "path", "BLAKE3 hash of the file at path, as hexadecimal."),
            function("sha256", "string", "SHA-256 hash of string, as hexadecimal."),
            function("sha256_file", "path", "SHA-256 hash of the file at path, as hexadecimal."),
            function("uuid", "", "Random version 4 UUID."),
            function("choose", "n, alphabet", "Random string of n characters from alphabet."),
            function("datetime", "format", "Local time in the given format."),
            function("datetime_utc", "format", "UTC time in the given format."),
            function(
                "semver_matches",
                "version, requirement",
                "true when version satisfies the requirement, as >=0.1.0.",
            ),
            function("style", "styles", "Terminal escape sequence for the styles."),
            function("style", "styles, text", "text wrapped in the terminal escape sequences of the styles."),
            function(
                "bool",
                "value",
                "Canonical boolean of value; an error for any other value.",
                requiresLists = true,
            ),
            function("join_list", "value, separator", "The list joined into one string.", requiresLists = true),
            function("len", "value", "Number of elements in the list.", requiresLists = true),
            function("show", "value", "Literal form of the list, e.g. [\"foo\", \"bar\"].", requiresLists = true),
            function(
                "split",
                "string, separator",
                "The string split on every occurrence of separator.",
                requiresLists = true,
            ),
            function("cache_directory", "", "User-specific cache directory."),
            function("config_directory", "", "User-specific configuration directory."),
            function("config_local_directory", "", "Local user-specific configuration directory."),
            function("data_directory", "", "User-specific data directory."),
            function("data_local_directory", "", "Local user-specific data directory."),
            function("executable_directory", "", "User-specific executable directory."),
            function("home_directory", "", "The user's home directory."),
            function("runtime_directory", "", "User-specific runtime directory; unix only."),
        ).groupBy { it.name }.mapValues { (_, overloads) ->
            overloads.first().copy(
                parameters = overloads.joinToString(" | ") { it.parameters },
                minArguments = overloads.minOf { it.minArguments },
                maxArguments = overloads.maxOf { it.maxArguments },
            )
        }

    /** The functions named [name], or null when `just` does not know it. */
    public fun find(name: String): JustFunctionInfo? = all[name]

    /** Whether a built-in function is named [name]. */
    public fun isBuiltin(name: String): Boolean = name in all

    private fun function(
        name: String,
        parameters: String,
        description: String,
        requiresLists: Boolean = false,
        minArguments: Int? = null,
    ): JustFunctionInfo {
        val written = if (parameters.isEmpty()) 0 else parameters.split(", ").size
        return JustFunctionInfo(
            name,
            parameters,
            description,
            requiresLists,
            minArguments ?: written,
            // A parameter written with an ellipsis, as `args…`, may repeat.
            if (parameters.endsWith("…")) Int.MAX_VALUE else written,
        )
    }
}

/** A constant `just` defines in expressions. */
public data class JustConstantInfo(
    /** The constant's name. */
    val name: String,
    /** The constant's value on this system. */
    val value: String,
    /** What the constant is. */
    val description: String,
)

/** The constants `just` defines, keyed by name. */
public object JustConstants {
    /** Every constant, keyed by name. */
    public val all: Map<String, JustConstantInfo> =
        listOf(
            constant("HEX", "0123456789abcdef", "Lowercase hexadecimal digits."),
            constant("HEXLOWER", "0123456789abcdef", "Lowercase hexadecimal digits."),
            constant("HEXUPPER", "0123456789ABCDEF", "Uppercase hexadecimal digits."),
            constant("PATH_SEP", "/", "Path separator: / on Unix and \\ on Windows."),
            constant("PATH_VAR_SEP", ":", "Path list separator: : on Unix and ; on Windows."),
            constant("CLEAR", "\u001Bc", "Terminal escape: clear the screen."),
            constant("NORMAL", "\u001B[0m", "Terminal escape: normal style."),
            constant("BOLD", "\u001B[1m", "Terminal escape: bold."),
            constant("ITALIC", "\u001B[3m", "Terminal escape: italic."),
            constant("UNDERLINE", "\u001B[4m", "Terminal escape: underline."),
            constant("INVERT", "\u001B[7m", "Terminal escape: invert colors."),
            constant("HIDE", "\u001B[8m", "Terminal escape: hidden."),
            constant("STRIKETHROUGH", "\u001B[9m", "Terminal escape: strikethrough."),
            color("BLACK", 30),
            color("RED", 31),
            color("GREEN", 32),
            color("YELLOW", 33),
            color("BLUE", 34),
            color("MAGENTA", 35),
            color("CYAN", 36),
            color("WHITE", 37),
            color("BG_BLACK", 40),
            color("BG_RED", 41),
            color("BG_GREEN", 42),
            color("BG_YELLOW", 43),
            color("BG_BLUE", 44),
            color("BG_MAGENTA", 45),
            color("BG_CYAN", 46),
            color("BG_WHITE", 47),
        ).associateBy { it.name }

    /** Whether a built-in constant is named [name]. */
    public fun isBuiltin(name: String): Boolean = name in all

    private fun constant(
        name: String,
        value: String,
        description: String,
    ): JustConstantInfo = JustConstantInfo(name, value, description)

    private fun color(
        name: String,
        code: Int,
    ): JustConstantInfo =
        JustConstantInfo(name, "\u001B[${code}m", "Terminal escape: ${name.lowercase().replace('_', ' ')} color.")
}

/** The words that introduce a statement, offered as completions at the start of a line. */
public object JustKeywords {
    /** Statement keywords with the statement each one introduces. */
    public val statements: Map<String, String> =
        linkedMapOf(
            "set" to "set NAME",
            "import" to "import 'path'",
            "mod" to "mod NAME",
            "alias" to "alias NAME := RECIPE",
            "export" to "export NAME := VALUE",
            "unexport" to "unexport NAME",
            "eager" to "eager NAME := VALUE",
        )

    /** The words of conditional expressions. */
    public val expressions: Set<String> = setOf("if", "else", "true", "false")
}
