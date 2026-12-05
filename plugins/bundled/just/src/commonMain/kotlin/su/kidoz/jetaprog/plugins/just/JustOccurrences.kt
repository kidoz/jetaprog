package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.text.OffsetRange

/** The module a `::`-separated path of module names leads to, as `a::b` to `b` inside `a`. */
internal fun JustModuleScope.moduleThrough(names: List<String>): JustModuleScope? {
    var module = this
    for (name in names) module = module.modules[name] ?: return null
    return module
}

/** The recipe a `::`-separated path names from this module, with the file that defines it. */
internal fun JustModuleScope.resolveRecipe(path: List<String>): Pair<JustSource, JustRecipe>? =
    moduleThrough(path.dropLast(1))?.findRecipe(path.last())

/** What is written at an offset of a justfile, resolved the way `just` resolves names. */
internal sealed class JustAt {
    abstract val source: JustSource

    /** Where the name is written. */
    abstract val range: OffsetRange

    /** Whether the name is a definition, which references are looked up for. */
    open val isDefinition: Boolean get() = false

    class RecipeName(
        override val source: JustSource,
        val recipe: JustRecipe,
    ) : JustAt() {
        override val range: OffsetRange get() = recipe.nameRange
        override val isDefinition = true
    }

    class VariableName(
        override val source: JustSource,
        val variable: JustVariable,
    ) : JustAt() {
        override val range: OffsetRange get() = variable.nameRange
        override val isDefinition = true
    }

    class FunctionName(
        override val source: JustSource,
        val function: JustFunction,
    ) : JustAt() {
        override val range: OffsetRange get() = function.nameRange
        override val isDefinition = true
    }

    /** A parameter of a recipe, or of a user-defined function. */
    class ParameterName(
        override val source: JustSource,
        val owner: JustItem,
        val parameter: JustParameter,
    ) : JustAt() {
        override val range: OffsetRange get() = parameter.nameRange
        override val isDefinition = true
    }

    class SettingName(
        override val source: JustSource,
        val setting: JustSetting,
    ) : JustAt() {
        override val range: OffsetRange get() = setting.nameRange
        override val isDefinition = true
    }

    class AttributeName(
        override val source: JustSource,
        val attribute: JustAttribute,
    ) : JustAt() {
        override val range: OffsetRange get() = attribute.nameRange
    }

    class AttributeKey(
        override val source: JustSource,
        val attribute: JustAttribute,
        val key: JustKeyArgument,
    ) : JustAt() {
        override val range: OffsetRange get() = key.nameRange
    }

    class ModuleName(
        override val source: JustSource,
        val module: JustModule,
    ) : JustAt() {
        override val range: OffsetRange get() = module.nameRange
        override val isDefinition = true
    }

    class AliasName(
        override val source: JustSource,
        val alias: JustAlias,
    ) : JustAt() {
        override val range: OffsetRange get() = alias.nameRange
    }

    class ImportPath(
        override val source: JustSource,
        val item: JustImport,
    ) : JustAt() {
        override val range: OffsetRange get() = item.pathRange
    }

    class ModulePath(
        override val source: JustSource,
        val module: JustModule,
    ) : JustAt() {
        override val range: OffsetRange get() = module.pathRange ?: module.nameRange
    }

    /** A module named in a path, as the `foo` of `foo::bar`. [module] is null when its file is missing. */
    class ModuleUse(
        override val source: JustSource,
        val module: JustModuleScope?,
        override val range: OffsetRange,
    ) : JustAt()

    /** A recipe named in a path. [found] is null when no recipe of that name is defined. */
    class RecipeUse(
        override val source: JustSource,
        val found: Pair<JustSource, JustRecipe>?,
        override val range: OffsetRange,
    ) : JustAt()

    /** A variable named in an expression. [found] is null for a built-in constant, or an undefined name. */
    class VariableRef(
        override val source: JustSource,
        val name: String,
        val found: Pair<JustSource, JustVariable>?,
        override val range: OffsetRange,
    ) : JustAt()

    /** A parameter named in an expression of the recipe or function it belongs to. */
    class ParameterRef(
        override val source: JustSource,
        val owner: JustItem,
        val parameter: JustParameter,
        override val range: OffsetRange,
    ) : JustAt()

    /** A function called in an expression. [found] is null for a built-in function, or an undefined name. */
    class Call(
        override val source: JustSource,
        val found: Pair<JustSource, JustFunction>?,
        val name: String,
        override val range: OffsetRange,
    ) : JustAt()
}

/** Finds what is written at [offset] of the file. */
internal fun JustContext.at(offset: Int): JustAt? {
    // The lines of an attribute lie above the item it belongs to, so no item holds them.
    for (attribute in attributes) {
        if (offset in attribute.nameRange) return JustAt.AttributeName(source, attribute)
        attribute.keys.firstOrNull { offset in it.nameRange }?.let { return JustAt.AttributeKey(source, attribute, it) }
    }

    val item = justfile.itemAt(offset)
    when (item) {
        is JustRecipe -> {
            if (offset in item.nameRange) return JustAt.RecipeName(source, item)
            item.parameters.firstOrNull { offset in it.nameRange }?.let {
                return JustAt.ParameterName(
                    source,
                    item,
                    it,
                )
            }
            for (dependency in item.dependencies) {
                pathAt(
                    offset,
                    dependency.range,
                    moduleLast = false,
                )?.let { return it }
            }
        }

        is JustVariable -> {
            if (offset in item.nameRange) return JustAt.VariableName(source, item)
        }

        is JustFunction -> {
            if (offset in item.nameRange) return JustAt.FunctionName(source, item)
            item.parameters.firstOrNull { offset in it.nameRange }?.let {
                return JustAt.ParameterName(
                    source,
                    item,
                    it,
                )
            }
        }

        is JustSetting -> {
            if (offset in item.nameRange) return JustAt.SettingName(source, item)
        }

        is JustAlias -> {
            if (offset in item.nameRange) return JustAt.AliasName(source, item)
            // The target of an alias may name a module.
            pathAt(offset, item.targetRange, moduleLast = true)?.let { return it }
        }

        is JustImport -> {
            if (offset in item.pathRange) return JustAt.ImportPath(source, item)
        }

        is JustModule -> {
            if (offset in item.nameRange) return JustAt.ModuleName(source, item)
            if (item.pathRange != null && offset in item.pathRange) return JustAt.ModulePath(source, item)
        }

        // Every expression is written within an item.
        null -> {
            return null
        }
    }

    // An expression: a value, a default, a dependency's argument, or an interpolation of a recipe line.
    val site = source.expressionSites().firstOrNull { offset in it.range } ?: return null
    val references = references(content, site.range)
    references.variables.firstOrNull { offset in it.range }?.let { return variableAt(it, site.parameters) }
    references.calls.firstOrNull { offset in it.range }?.let {
        return JustAt.Call(source, scope.findFunction(it.name), it.name, it.range)
    }
    return null
}

/** The module or recipe a name of the `::`-separated path written in [range] names. */
private fun JustContext.pathAt(
    offset: Int,
    range: OffsetRange,
    moduleLast: Boolean,
): JustAt? {
    val tokens = JustScanner.scan(content, range.startOffset, range.endOffset).filter { it.isIdentifier }
    val index = tokens.indexOfFirst { offset in it.range }
    if (index < 0) return null
    val last = index == tokens.lastIndex
    // Every name but the last is a module on the way to the recipe, found through the names before it.
    if (!last) {
        val through = scope.moduleThrough(tokens.subList(0, index + 1).map { it.text })
        return JustAt.ModuleUse(source, through, tokens[index].range)
    }
    // The one name of an alias target may name a module, which the alias invokes as a subcommand.
    if (moduleLast && tokens.size == 1) {
        scope.modules[tokens[0].text]?.let { return JustAt.ModuleUse(source, it, tokens[0].range) }
    }
    return JustAt.RecipeUse(source, scope.resolveRecipe(tokens.map { it.text }), tokens[index].range)
}

/** Whether the variable named at [reference] is a parameter of the item the expression is written in. */
private fun JustContext.variableAt(
    reference: JustNameReference,
    parameters: Set<String>,
): JustAt {
    val owner = justfile.itemAt(reference.range.startOffset)
    val declared = (owner as? JustRecipe)?.parameters ?: (owner as? JustFunction)?.parameters ?: emptyList()
    val parameter = declared.firstOrNull { it.name == reference.name && it.name in parameters }
    if (owner != null && parameter != null) return JustAt.ParameterRef(source, owner, parameter, reference.range)
    return JustAt.VariableRef(source, reference.name, scope.findVariable(reference.name), reference.range)
}

/** What the editor shows for the name at the caret, or null when it explains nothing. */
internal fun JustAt.hover(context: JustContext): JustHover? =
    when (this) {
        is JustAt.RecipeName -> {
            recipeHover(source, recipe, context)
        }

        is JustAt.RecipeUse -> {
            found?.let { (file, recipe) -> recipeHover(file, recipe, context) }
        }

        is JustAt.VariableName -> {
            variableHover(source, variable, context)
        }

        is JustAt.VariableRef -> {
            found?.let { (file, variable) -> variableHover(file, variable, context) } ?: builtinConstant(name)
        }

        is JustAt.ParameterName -> {
            parameterHover(owner, parameter)
        }

        is JustAt.ParameterRef -> {
            parameterHover(owner, parameter)
        }

        is JustAt.FunctionName -> {
            functionHover(source, function, context)
        }

        is JustAt.Call -> {
            found?.let { (file, function) -> functionHover(file, function, context) }
                ?: builtinFunction(name)
        }

        is JustAt.SettingName -> {
            settingHover(source, setting)
        }

        is JustAt.AttributeName -> {
            attributeHover(source, attribute)
        }

        is JustAt.AttributeKey -> {
            attributeKeyHover(attribute, key)
        }

        is JustAt.ModuleName -> {
            JustHover(lineText(source, module.nameRange), module.doc)
        }

        is JustAt.ModuleUse -> {
            module?.let { moduleHover(it, context) }
        }

        is JustAt.AliasName -> {
            aliasHover(source, alias, context)
        }

        is JustAt.ImportPath -> {
            context.loader.importedFile(context.scope, source, item)?.let { JustHover(it, null) }
        }

        is JustAt.ModulePath -> {
            context.scope.modules[module.name]?.let { moduleHover(it, context) }
        }
    }

/** Where the name at the caret is defined. */
internal fun JustAt.definitions(context: JustContext): List<JustLocation> =
    when (this) {
        is JustAt.RecipeUse -> {
            found?.let { listOf(it.first.locate(it.second.nameRange)) }.orEmpty()
        }

        is JustAt.AliasName -> {
            context.aliasTarget(alias)
        }

        is JustAt.ModuleUse -> {
            module?.start()?.let { listOf(it) }.orEmpty()
        }

        is JustAt.VariableRef -> {
            found?.let { listOf(it.first.locate(it.second.nameRange)) }.orEmpty()
        }

        is JustAt.ParameterRef -> {
            listOf(source.locate(parameter.nameRange))
        }

        is JustAt.Call -> {
            found?.let { listOf(it.first.locate(it.second.nameRange)) }.orEmpty()
        }

        is JustAt.ImportPath -> {
            context.loader
                .importedFile(
                    context.scope,
                    source,
                    item,
                )?.let { listOf(start(it)) }
                .orEmpty()
        }

        is JustAt.ModulePath -> {
            context.scope.modules[module.name]
                ?.start()
                ?.let { listOf(it) }
                .orEmpty()
        }

        else -> {
            emptyList()
        }
    }

/** The recipe or module an alias invokes, which is where its name leads. */
private fun JustContext.aliasTarget(alias: JustAlias): List<JustLocation> {
    val path = alias.target.split("::")
    // An alias invokes a module as a subcommand, or a recipe by its path.
    if (path.size == 1) scope.modules[path[0]]?.start()?.let { return listOf(it) }
    val found = scope.resolveRecipe(path) ?: return emptyList()
    return listOf(found.first.locate(found.second.nameRange))
}

/** Where the definition at the caret is used, in its file and in every file of its project. */
internal fun JustAt.references(context: JustContext): List<JustLocation> {
    val uses = mutableListOf<JustLocation>()
    // A file that several modules import is read in the namespace of each.
    val files = context.project.flatMap { scope -> scope.files.map { scope to it } }
    when (this) {
        is JustAt.RecipeName -> {
            for ((scope, file) in files) {
                for (use in file.pathUses()) {
                    // An alias target that names a module is not a use of a recipe.
                    if (use.moduleLast && use.names.size == 1 && use.names[0] in scope.modules) continue
                    val found = scope.resolveRecipe(use.names) ?: continue
                    if (found.defines(source, recipe)) uses += file.locate(use.ranges.last())
                }
            }
        }

        is JustAt.VariableName -> {
            for ((scope, file) in files) {
                for (site in file.expressionSites()) {
                    for (reference in references(file.justfile.content, site.range).variables) {
                        // A parameter shadows a variable of the same name.
                        if (reference.name in site.parameters) continue
                        val found = scope.findVariable(reference.name) ?: continue
                        if (found.defines(source, variable)) uses += file.locate(reference.range)
                    }
                }
            }
        }

        is JustAt.FunctionName -> {
            for ((scope, file) in files) {
                for (site in file.expressionSites()) {
                    for (call in references(file.justfile.content, site.range).calls) {
                        val found = scope.findFunction(call.name) ?: continue
                        if (found.defines(source, function)) uses += file.locate(call.range)
                    }
                }
            }
        }

        is JustAt.ParameterName -> {
            for (site in source.parameterSites(owner)) {
                for (reference in references(source.justfile.content, site.range).variables) {
                    if (reference.name == parameter.name) uses += source.locate(reference.range)
                }
            }
        }

        is JustAt.ModuleName -> {
            val declaredIn = context.project.filter { scope -> scope.files.any { it.path == source.path } }
            val file = declaredIn.firstNotNullOfOrNull { it.modules[module.name]?.main?.path }
            for (scope in files.map { it.first }.distinct()) {
                for (owner in scope.files) {
                    for (use in owner.pathUses()) {
                        var reached = scope
                        for ((index, name) in use.names.withIndex()) {
                            reached = reached.modules[name] ?: break
                            if (name == module.name && reached.main.path == file) {
                                uses += owner.locate(use.ranges[index])
                            }
                        }
                    }
                }
            }
        }

        is JustAt.SettingName -> {
            for ((_, file) in files) {
                for (other in file.justfile.settings) {
                    val itself = file.path == source.path && other.nameRange == setting.nameRange
                    if (other.name == setting.name && !itself) uses += file.locate(other.nameRange)
                }
            }
        }

        // A use of nothing: an attribute, an import, or a name that is not a definition.
        else -> {}
    }
    // The same file read in two modules yields each use twice.
    val byPlace = compareBy<JustLocation>({ it.path }, { it.start.line }, { it.start.column })
    return uses.distinctBy { it.path to it.start }.sortedWith(byPlace)
}

/** Where [range] is in the file: its line and column, which is what the editor needs to go there. */
internal fun JustSource.locate(range: OffsetRange): JustLocation =
    JustLocation(
        path,
        JustPosition(justfile.lineOf(range.startOffset), justfile.columnOf(range.startOffset)),
        JustPosition(justfile.lineOf(range.endOffset), justfile.columnOf(range.endOffset)),
    )

/** Whether [this] file's item is [definition]: the same file, and the same place in it. */
private fun <T : JustNamedItem> Pair<JustSource, T>.defines(
    definition: JustSource,
    item: T,
): Boolean = first.path == definition.path && second.nameRange == item.nameRange

private fun JustModuleScope.start(): JustLocation? = main.path?.let { start(it) }

/** The beginning of the file at [path]. */
private fun start(path: String): JustLocation = JustLocation(path, JustPosition(0, 0), JustPosition(0, 0))

private fun recipeHover(
    file: JustSource,
    recipe: JustRecipe,
    context: JustContext,
): JustHover =
    JustHover(lineText(file, recipe.nameRange), documentation(listOfNotNull(recipe.doc, origin(file, context))))

private fun variableHover(
    file: JustSource,
    variable: JustVariable,
    context: JustContext,
): JustHover {
    val modifiers = listOfNotNull("export".takeIf { variable.export }, "eager".takeIf { variable.eager })
    val code = (modifiers + "${variable.name} := ${abbreviated(variable.value.text)}").joinToString(" ")
    return JustHover(code, documentation(listOfNotNull(origin(file, context))))
}

private fun parameterHover(
    owner: JustItem,
    parameter: JustParameter,
): JustHover {
    val prefix =
        when (parameter.kind) {
            JustParameterKind.SINGLE -> ""
            JustParameterKind.ONE_OR_MORE -> "+"
            JustParameterKind.ZERO_OR_MORE -> "*"
        }
    val of =
        when (owner) {
            is JustRecipe -> "recipe `${owner.name}`"
            is JustFunction -> "function `${owner.name}`"
            else -> "its item"
        }
    val takes =
        when (parameter.kind) {
            JustParameterKind.SINGLE -> "one argument"
            JustParameterKind.ONE_OR_MORE -> "one or more arguments"
            JustParameterKind.ZERO_OR_MORE -> "zero or more arguments"
        }
    val code = "${"$".takeIf {
        parameter.export
    }.orEmpty()}$prefix${parameter.name}${parameter.default?.let { "=${it.text}" }.orEmpty()}"
    return JustHover(code, "Parameter of $of, taking $takes.")
}

private fun functionHover(
    file: JustSource,
    function: JustFunction,
    context: JustContext,
): JustHover {
    val parameters = function.parameters.joinToString(", ") { it.name }
    val code = "${function.name}($parameters) := ${abbreviated(function.value.text)}"
    return JustHover(code, documentation(listOfNotNull(origin(file, context))))
}

private fun builtinFunction(name: String): JustHover? {
    val function = JustFunctions.find(name) ?: return null
    val notes = listOfNotNull(function.description, "Needs `set lists`.".takeIf { function.requiresLists })
    return JustHover(function.signature, documentation(notes))
}

private fun builtinConstant(name: String): JustHover? {
    val constant = JustConstants.all[name] ?: return null
    return JustHover(
        constant.name,
        documentation(listOfNotNull(constant.description, "Value: `${constant.value.replace("\u001B", "ESC")}`")),
    )
}

private fun settingHover(
    source: JustSource,
    setting: JustSetting,
): JustHover {
    val info = JustSettings.find(setting.name)
    val conflicts = info?.conflicts.orEmpty().let { if (it.isEmpty()) null else it.joinToString(", ") { "`$it`" } }
    val notes =
        listOfNotNull(
            info?.description,
            "Needs `set unstable`.".takeIf { info?.unstable == true },
            "Deprecated.".takeIf { info?.deprecated == true },
            "Cannot be combined with $conflicts.".takeIf { conflicts != null },
        )
    return JustHover(lineText(source, setting.nameRange), documentation(notes))
}

private fun attributeHover(
    source: JustSource,
    attribute: JustAttribute,
): JustHover {
    val info = JustAttributes.find(attribute.name)
    val notes =
        listOfNotNull(
            info?.description,
            "Enables the item on one system only.".takeIf { info?.conditional == true },
            info?.let { countedArguments(it) },
        )
    return JustHover(lineText(source, attribute.nameRange), documentation(notes))
}

/** How many positional arguments an attribute takes. */
private fun countedArguments(info: JustAttributeInfo): String =
    when {
        info.minArguments == 0 && info.maxArguments == 0 -> "Takes no arguments."
        info.maxArguments == Int.MAX_VALUE -> "Takes ${counted("argument", info.minArguments)} or more."
        info.minArguments == info.maxArguments -> "Takes ${counted("argument", info.minArguments)}."
        else -> "Takes from ${counted("argument", info.minArguments)} to ${counted("argument", info.maxArguments)}."
    }

private fun attributeKeyHover(
    attribute: JustAttribute,
    key: JustKeyArgument,
): JustHover {
    val info = JustAttributes.find(attribute.name)?.key(key.name)
    val arity =
        when (info?.arity) {
            JustKeyArity.VALUE_REQUIRED -> "A value is required."
            JustKeyArity.VALUE_OPTIONAL -> "It may stand alone or take a value."
            JustKeyArity.NO_VALUE -> "It takes no value."
            null -> null
        }
    val code = key.name + (key.value?.let { "=${it.text}" } ?: "")
    return JustHover(code, documentation(listOfNotNull(info?.description, arity)))
}

/** A module's `mod` statement, and the file it opens. */
private fun moduleHover(
    module: JustModuleScope,
    context: JustContext,
): JustHover? {
    val file = module.main.path ?: return null
    val declaration = module.declaration ?: return JustHover(file, "The root module.")
    // The `mod` statement is written in one of the files of the project.
    val declaring =
        context.project.firstNotNullOfOrNull { scope ->
            scope.files.firstOrNull {
                declaration in
                    it.justfile.items
            }
        }
    val code = declaring?.let { lineText(it, declaration.nameRange) } ?: declaration.name
    return JustHover(code, documentation(listOfNotNull(declaration.doc, "File `$file`.")))
}

private fun aliasHover(
    source: JustSource,
    alias: JustAlias,
    context: JustContext,
): JustHover {
    val path = alias.target.split("::")
    // An alias invokes a module as a subcommand, or a recipe by its path.
    val description =
        when {
            path.size == 1 && path[0] in context.scope.modules -> "Alias of the module `${path[0]}`."
            context.scope.resolveRecipe(path) != null -> "Alias of the recipe `${alias.target}`."
            else -> null
        }
    return JustHover(lineText(source, alias.nameRange), description)
}

/** The text of the line holding [range], without its line break or surrounding whitespace. */
private fun lineText(
    source: JustSource,
    range: OffsetRange,
): String =
    source.justfile.content
        .substring(
            source.justfile.lineStart(range.startOffset),
            source.justfile.lineEnd(range.startOffset),
        ).trim()

/** A value cut short when it is too long to be read at a glance. */
private fun abbreviated(text: String): String = if (text.length > MAX_SHOWN) text.take(MAX_SHOWN) + "…" else text

/** The paragraphs of a hover, or null when there is nothing to say beyond the code. */
private fun documentation(parts: List<String>): String? =
    parts.filter { it.isNotBlank() }.joinToString("\n\n").ifEmpty { null }

/** How a hover says that an item is defined in a file other than the one open. */
private fun origin(
    file: JustSource,
    context: JustContext,
): String? {
    val path = file.path ?: return null
    if (path == context.path) return null
    return "Defined in `${path.substringAfterLast('/')}`."
}

/** How much of a value a hover shows. */
private const val MAX_SHOWN = 80
