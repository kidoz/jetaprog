package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.plugins.just.JustIssueKind.ARG_ATTRIBUTE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.ATTRIBUTE_ARGUMENT_COUNT
import su.kidoz.jetaprog.plugins.just.JustIssueKind.ATTRIBUTE_KEY_VALUE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.CONFLICTING_ATTRIBUTES
import su.kidoz.jetaprog.plugins.just.JustIssueKind.DUPLICATE_ATTRIBUTE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.DUPLICATE_PARAMETER
import su.kidoz.jetaprog.plugins.just.JustIssueKind.EXTRANEOUS_ATTRIBUTES
import su.kidoz.jetaprog.plugins.just.JustIssueKind.EXTRA_LEADING_WHITESPACE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.INVALID_ATTRIBUTE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.PARAMETER_FOLLOWS_VARIADIC
import su.kidoz.jetaprog.plugins.just.JustIssueKind.REQUIRED_PARAMETER_FOLLOWS_DEFAULT
import su.kidoz.jetaprog.plugins.just.JustIssueKind.SETTING_VALUE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.UNDEFINED_ARG_ATTRIBUTE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.UNKNOWN_ATTRIBUTE
import su.kidoz.jetaprog.plugins.just.JustIssueKind.UNKNOWN_ATTRIBUTE_KEY
import su.kidoz.jetaprog.plugins.just.JustIssueKind.UNKNOWN_SETTING
import su.kidoz.jetaprog.plugins.just.JustKeyArity.NO_VALUE
import su.kidoz.jetaprog.plugins.just.JustKeyArity.VALUE_REQUIRED
import su.kidoz.jetaprog.plugins.just.JustSettingKind.FLAG
import su.kidoz.jetaprog.plugins.just.JustSettingKind.INTERPRETER
import su.kidoz.jetaprog.plugins.just.JustSettingKind.VALUE

/** Values `set dry-run` takes. */
private val DRY_RUN_VALUES = listOf("all", "recipes")

/** Versions `set minimum-version` takes: three numbers, as `1.59.0`. */
private val VERSION = Regex("""\d+\.\d+\.\d+""")

/** Checks that need one item alone, which `just` makes while reading the item. */
internal object JustItemChecks {
    /**
     * Finds the problems in [source] and adds them to [issues].
     *
     * @param defaultScript Whether `set default-script` is on for the file, which makes the lines
     * of a recipe without `[shell]` a script, where indentation means something.
     */
    fun check(
        source: JustSource,
        issues: MutableList<JustIssue>,
        defaultScript: Boolean,
    ) {
        val justfile = source.justfile
        val report = JustReporter(source, issues)
        justfile.danglingAttributes.firstOrNull()?.let { first ->
            val attributes = justfile.danglingAttributes
            report.add(
                EXTRANEOUS_ATTRIBUTES,
                "extraneous ${if (attributes.size == 1) "attribute" else "attributes"}",
                first.nameRange,
            )
        }
        for (item in justfile.items) {
            checkAttributes(report, item)
            when (item) {
                is JustSetting -> {
                    checkSetting(report, item)
                }

                is JustRecipe -> {
                    checkParameters(report, item)
                    checkArguments(report, item)
                    checkConflicts(report, item)
                    if (!item.isScript(defaultScript)) checkBody(report, item)
                }

                is JustFunction -> {
                    checkFunction(report, item)
                }

                else -> {}
            }
        }
    }

    /** A function's parameters are bound to its arguments by position, so two may not share a name. */
    private fun checkFunction(
        report: JustReporter,
        function: JustFunction,
    ) {
        val seen = mutableSetOf<String>()
        for (parameter in function.parameters) {
            if (!seen.add(parameter.name)) {
                report.add(
                    JustIssueKind.REDEFINITION,
                    "function `${function.name}` has duplicate parameter `${parameter.name}`",
                    parameter.nameRange,
                )
            }
        }
    }

    private fun checkAttributes(
        report: JustReporter,
        item: JustItem,
    ) {
        val kind = item.kind()
        for (attribute in item.attributes) {
            val info = JustAttributes.find(attribute.name)
            if (info == null) {
                report.add(UNKNOWN_ATTRIBUTE, "unknown attribute `${attribute.name}`", attribute.nameRange)
                continue
            }
            if (!JustAttributes.appliesTo(info, kind)) {
                report.add(
                    INVALID_ATTRIBUTE,
                    "${kind.label} `${item.label}` has invalid attribute `${attribute.name}`",
                    item.labelRange,
                )
            }
            val found = attribute.arguments.size
            if (found < info.minArguments || found > info.maxArguments) {
                val takes =
                    when {
                        info.minArguments == info.maxArguments -> counted("argument", info.minArguments)
                        found < info.minArguments -> "at least ${counted("argument", info.minArguments)}"
                        else -> "at most ${counted("argument", info.maxArguments)}"
                    }
                report.add(
                    ATTRIBUTE_ARGUMENT_COUNT,
                    "attribute `${attribute.name}` got ${counted("argument", found)} but takes $takes",
                    attribute.nameRange,
                )
            }
            val keys = mutableSetOf<String>()
            for (key in attribute.keys) {
                val keyInfo = info.key(key.name)
                if (keyInfo == null) {
                    report.add(
                        UNKNOWN_ATTRIBUTE_KEY,
                        "unknown key `${key.name}` for `${attribute.name}` attribute",
                        key.nameRange,
                    )
                } else if (!keys.add(key.name)) {
                    report.add(
                        DUPLICATE_ATTRIBUTE,
                        "duplicate key `${key.name}` for `${attribute.name}` attribute",
                        key.nameRange,
                    )
                } else if (keyInfo.arity == VALUE_REQUIRED && key.value == null) {
                    report.add(ATTRIBUTE_KEY_VALUE, "attribute key `${key.name}` requires value", key.nameRange)
                } else if (keyInfo.arity == NO_VALUE && key.value != null) {
                    report.add(ATTRIBUTE_KEY_VALUE, "attribute key `${key.name}` takes no value", key.nameRange)
                }
            }
        }
        checkRepetitions(report, item)
    }

    /** Attributes that may be written once, as `just` counts them for the item. */
    private fun checkRepetitions(
        report: JustReporter,
        item: JustItem,
    ) {
        val byName = item.attributes.groupBy { it.name }
        for ((name, attributes) in byName) {
            val info = JustAttributes.find(name) ?: continue
            if (!info.repeatable) repeated(report, "attribute `$name`", attributes)
        }
        // Each `[arg(…)]` describes one parameter, and each `[group(…)]` names one group.
        item.attributes
            .filter { it.name == JustAttributes.ARG }
            .groupBy { it.argument?.value.orEmpty() }
            .filterKeys { it.isNotEmpty() }
            .forEach { (argument, attributes) -> repeated(report, "attribute for argument `$argument`", attributes) }
        item.attributes
            .filter { it.name == JustAttributes.GROUP && it.argument != null }
            .groupBy { it.argument?.text.orEmpty() }
            .forEach { (_, attributes) ->
                repeated(
                    report,
                    "`[${attributes.first().name}(${attributes.first().argument?.text})]` attribute",
                    attributes,
                )
            }
    }

    /** Reports every attribute but the first as a repetition of the one before it. */
    private fun repeated(
        report: JustReporter,
        what: String,
        attributes: List<JustAttribute>,
    ) {
        val first = report.line(attributes.first().nameRange.startOffset)
        for (attribute in attributes.drop(1)) {
            val again = report.line(attribute.nameRange.startOffset)
            report.add(
                DUPLICATE_ATTRIBUTE,
                "$what first used on line $first is duplicated on line $again",
                attribute.nameRange,
            )
        }
    }

    private fun checkSetting(
        report: JustReporter,
        setting: JustSetting,
    ) {
        val info = JustSettings.find(setting.name)
        if (info == null) {
            report.add(UNKNOWN_SETTING, "unknown setting `${setting.name}`", setting.nameRange)
            return
        }
        val value = setting.value ?: return
        val invalid: String? =
            when (info.kind) {
                FLAG -> {
                    value.text.takeIf { it != "true" && it != "false" }?.let { found ->
                        val kind = if (IDENTIFIER.matches(found)) "identifier" else "value"
                        "expected keyword `true` or `false` but found $kind `$found`"
                    }
                }

                INTERPRETER -> {
                    value.text
                        .takeIf {
                            !it.startsWith(
                                "[",
                            )
                        }?.let { "`${setting.name}` setting must be a list, as ['sh', '-c']" }
                }

                // A setting that decides between a few values takes one plain string literal.
                VALUE -> {
                    when {
                        value.stringValue == null && setting.name in STRICT_VALUES -> {
                            "`${setting.name}` setting must be a plain string literal"
                        }

                        setting.name == "dry-run" && value.value !in DRY_RUN_VALUES -> {
                            "`dry-run` setting has invalid value `${value.value}`"
                        }

                        setting.name == "minimum-version" && !VERSION.matches(value.value) -> {
                            "`minimum-version` setting has invalid version `${value.value}`"
                        }

                        setting.name == "indentation" -> {
                            indentationProblem(value.value)
                        }

                        else -> {
                            null
                        }
                    }
                }
            }
        if (invalid != null) report.add(SETTING_VALUE, invalid, value.range)
    }

    /** Settings whose value has to be a string literal, not an expression. */
    private val STRICT_VALUES = setOf("dry-run", "indentation", "minimum-version")

    private val IDENTIFIER = Regex("""[A-Za-z_][A-Za-z0-9_-]*""")

    /** What is wrong with an `indentation` value, which is spaces only or tabs only. */
    private fun indentationProblem(value: String): String? =
        when {
            value.isEmpty() -> "indentation must not be empty"
            value.all { it == ' ' } || value.all { it == '\t' } -> null
            value.all { it == ' ' || it == '\t' } -> "indentation may not be mixed"
            else -> "indentation must be spaces or tabs"
        }

    private fun checkParameters(
        report: JustReporter,
        recipe: JustRecipe,
    ) {
        val seen = mutableSetOf<String>()
        var passedDefault = false
        var variadic = false
        for (parameter in recipe.parameters) {
            if (!seen.add(parameter.name)) {
                report.add(
                    DUPLICATE_PARAMETER,
                    "recipe `${recipe.name}` has duplicate parameter `${parameter.name}`",
                    parameter.nameRange,
                )
            }
            // A parameter with an `arg` attribute is passed as an option, so its default does not count.
            val option = parameter.name in recipe.optionAttributes
            if (parameter.default != null && !option) {
                passedDefault = true
            } else if (passedDefault && !option && recipe.requires(parameter)) {
                report.add(
                    REQUIRED_PARAMETER_FOLLOWS_DEFAULT,
                    "non-default parameter `${parameter.name}` follows default parameter",
                    parameter.nameRange,
                )
            }
            if (variadic) {
                report.add(
                    PARAMETER_FOLLOWS_VARIADIC,
                    "parameter `${parameter.name}` follows variadic parameter",
                    parameter.nameRange,
                )
            }
            variadic = variadic || parameter.variadic
        }
    }

    /** The `[arg(…)]` attributes of the recipe, and whether each fits the parameter it describes. */
    private fun checkArguments(
        report: JustReporter,
        recipe: JustRecipe,
    ) {
        val longs = mutableSetOf<String>()
        val shorts = mutableSetOf<String>()
        for (attribute in recipe.attributes.filter { it.name == JustAttributes.ARG }) {
            val name = attribute.argument?.value.orEmpty()
            val parameter = recipe.parameters.firstOrNull { it.name == name }
            if (parameter == null) {
                report.add(
                    UNDEFINED_ARG_ATTRIBUTE,
                    "argument attribute for undefined argument `$name`",
                    attribute.nameRange,
                )
                continue
            }
            val option = attribute.hasKey(JustAttributes.KEY_LONG) || attribute.hasKey(JustAttributes.KEY_SHORT)

            fun requiresOption(key: JustKeyArgument) {
                report.add(
                    ARG_ATTRIBUTE,
                    "argument attribute `${key.name}` only valid with `long` or `short`",
                    key.nameRange,
                )
            }

            if (attribute.hasKey(JustAttributes.KEY_FLAG) && parameter.default != null) {
                report.add(ARG_ATTRIBUTE, "flag parameter `$name` may not have a default", parameter.nameRange)
            }
            for (keyName in listOf(JustAttributes.KEY_MIN, JustAttributes.KEY_MAX)) {
                val key = attribute.keys.firstOrNull { it.name == keyName } ?: continue
                if (!attribute.hasKey(JustAttributes.KEY_MULTIPLE) && !parameter.variadic) requiresOption(key)
            }
            for (keyName in listOf(JustAttributes.KEY_VALUE, JustAttributes.KEY_FLAG, JustAttributes.KEY_MULTIPLE)) {
                attribute.keys.firstOrNull { it.name == keyName && !option }?.let { requiresOption(it) }
            }
            attribute.keys.firstOrNull { it.name == JustAttributes.KEY_FLAG }?.let { flag ->
                if (flag.value !=
                    null
                ) {
                    report.add(
                        ARG_ATTRIBUTE,
                        "`flag` attribute for argument `$name` takes no value",
                        flag.nameRange,
                    )
                }
                if (attribute.hasKey(JustAttributes.KEY_VALUE)) {
                    report.add(
                        ARG_ATTRIBUTE,
                        "argument `$name` may not have both `flag` and `value` attributes",
                        parameter.nameRange,
                    )
                }
                if (attribute.hasKey(JustAttributes.KEY_PATTERN)) {
                    report.add(
                        ARG_ATTRIBUTE,
                        "argument `$name` may not have both `flag` and `pattern` attributes",
                        parameter.nameRange,
                    )
                }
            }
            checkCount(report, attribute.key(JustAttributes.KEY_MIN), attribute.key(JustAttributes.KEY_MAX))
            checkOptionName(report, recipe, name, attribute.keyArgument(JustAttributes.KEY_LONG), longs, "--")
            checkOptionName(
                report,
                recipe,
                name,
                attribute.keyArgument(JustAttributes.KEY_SHORT),
                shorts,
                "-",
                single = true,
            )
        }
    }

    /** `min` and `max`, which take whole numbers with `min` no greater than `max`. */
    private fun checkCount(
        report: JustReporter,
        min: JustExpression?,
        max: JustExpression?,
    ) {
        for ((key, expression) in listOf(JustAttributes.KEY_MIN to min, JustAttributes.KEY_MAX to max)) {
            if (expression != null && expression.value.toIntOrNull() == null) {
                report.add(ARG_ATTRIBUTE, "invalid `$key` value `${expression.value}`", expression.range)
            }
        }
        if (min == null || max == null) return
        val low = min.value.toIntOrNull() ?: return
        val high = max.value.toIntOrNull() ?: return
        if (low > high) report.add(ARG_ATTRIBUTE, "argument attribute `min` `$low` exceeds `max` `$high`", max.range)
    }

    /** A long or short option: its name is well-formed, and no other parameter of the recipe uses it. */
    private fun checkOptionName(
        report: JustReporter,
        recipe: JustRecipe,
        parameter: String,
        key: JustKeyArgument?,
        seen: MutableSet<String>,
        prefix: String,
        single: Boolean = false,
    ) {
        if (key == null) return
        val value = key.value
        // A key that stands alone names the option after the parameter, which is always well-formed.
        val problem =
            when {
                value == null -> {
                    null
                }

                value.value.isEmpty() -> {
                    "option name for parameter `$parameter` is empty"
                }

                value.value.contains('=') -> {
                    "option name for parameter `$parameter` contains equal sign"
                }

                value.value.startsWith("-") -> {
                    "option name for parameter `$parameter` starts with dash"
                }

                single && value.value.length != 1 -> {
                    "short option name for parameter `$parameter` contains multiple characters"
                }

                else -> {
                    null
                }
            }
        if (problem != null && value != null) {
            report.add(ARG_ATTRIBUTE, problem, value.range)
        } else if (problem == null && !seen.add(prefix + (value?.value ?: parameter))) {
            report.add(
                ARG_ATTRIBUTE,
                "recipe `${recipe.name}` defines option `$prefix${value?.value ?: parameter}` multiple times",
                key.nameRange,
            )
        }
    }

    private fun checkConflicts(
        report: JustReporter,
        recipe: JustRecipe,
    ) {
        fun both(
            first: String,
            second: String,
        ) {
            if (recipe.hasAttribute(first) && recipe.hasAttribute(second)) {
                report.add(
                    CONFLICTING_ATTRIBUTES,
                    "recipe `${recipe.name}` has both `[$first]` and `[$second]` attributes",
                    recipe.nameRange,
                )
            }
        }
        both("no-cd", "working-directory")
        both("exit-message", "no-exit-message")
        both(JustAttributes.SCRIPT, JustAttributes.SHELL)
    }

    /**
     * Lines of a shell recipe that are indented deeper than the recipe's first line. A shell
     * would run them as separate commands, which is almost never what was meant.
     */
    private fun checkBody(
        report: JustReporter,
        recipe: JustRecipe,
    ) {
        val text = report.source.justfile.content
        var offset = recipe.body.startOffset
        var indentation: String? = null
        var continued = false
        while (offset < recipe.body.endOffset) {
            val lineEnd = lineEndIn(text, offset, recipe.body.endOffset)
            val line = text.substring(offset, lineEnd)
            val leading = line.takeWhile { it == ' ' || it == '\t' }
            val unit = indentation
            if (line.isNotBlank()) {
                when {
                    // The first line sets the indentation of the recipe.
                    unit == null -> {
                        indentation = leading
                    }

                    // A line ending in a backslash continues on the next, which may be indented freely.
                    !continued && leading.length > unit.length && leading.startsWith(unit) -> {
                        report.add(
                            EXTRA_LEADING_WHITESPACE,
                            "recipe line has extra leading whitespace",
                            OffsetRange(
                                offset,
                                offset + leading.length,
                            ),
                        )
                    }
                }
            }
            // An even number of backslashes escapes them; an odd one continues the line.
            var slashes = 0
            var index = line.length - 1
            while (index >= 0 && line[index] == '\\') {
                slashes++
                index--
            }
            continued = slashes % 2 == 1
            offset = lineEnd + 1
        }
    }
}

/** The kind of item an attribute may be written above, for this item. */
internal fun JustItem.kind(): JustItemKind =
    when (this) {
        is JustRecipe -> JustItemKind.RECIPE
        is JustModule -> JustItemKind.MODULE
        is JustAlias -> JustItemKind.ALIAS
        is JustVariable -> JustItemKind.VARIABLE
        is JustSetting -> JustItemKind.SETTING
        is JustImport -> JustItemKind.IMPORT
        is JustFunction -> JustItemKind.FUNCTION
    }

/** The word `just` uses for a kind of item in its messages. */
internal val JustItemKind.label: String get() = name.lowercase()

/** The name `just` names an item by in its messages. */
internal val JustItem.label: String
    get() = (this as? JustNamedItem)?.name ?: "'${(this as JustImport).path}'"

/** Where an item's name is written. */
internal val JustItem.labelRange: OffsetRange
    get() = (this as? JustNamedItem)?.nameRange ?: (this as JustImport).pathRange
