package su.kidoz.jetaprog.plugins.just

/** A recipe `just` can be told to run from the root of a project, and how to name it there. */
public class JustRecipeOffer(
    /** What is written after `just`: the recipe's name, or its path through its modules, as `tools::build`. */
    public val invocation: String,
    public val recipe: JustRecipe,
)

/** The recipes of a project as the command line offers them. */
public object JustRecipes {
    /**
     * The recipes [project] defines, private ones left out, each once. A submodule's recipes are
     * named by their path into it, as `just` names them.
     */
    public fun offers(project: JustProject): List<JustRecipeOffer> {
        val offers = mutableListOf<JustRecipeOffer>()

        fun offer(
            scope: JustModuleScope,
            path: String,
        ) {
            val offered = mutableSetOf<String>()
            for (source in scope.files) {
                for (recipe in source.justfile.recipes) {
                    if (recipe.private || !offered.add(recipe.name)) continue
                    offers += JustRecipeOffer("$path${recipe.name}", recipe)
                }
            }
            for ((name, module) in scope.modules) offer(module, "$path$name::")
        }
        offer(project.root, "")
        return offers
    }
}

/**
 * The arguments a user typed for a recipe, split the way a shell splits them: on whitespace,
 * with quotes keeping their contents together, and a backslash escaping the next character.
 */
internal fun splitArguments(text: String): List<String> {
    val arguments = mutableListOf<String>()
    val current = StringBuilder()
    var started = false
    var quote: Char? = null
    var index = 0
    while (index < text.length) {
        val char = text[index]
        when {
            quote == null && char.isWhitespace() -> {
                if (started) arguments += current.toString()
                current.setLength(0)
                started = false
            }

            quote == null && (char == '\'' || char == '"') -> {
                quote = char
                started = true
            }

            char == '\\' && quote != '\'' && index + 1 < text.length -> {
                current.append(text[index + 1])
                started = true
                index++
            }

            quote != null && char == quote -> {
                quote = null
            }

            else -> {
                current.append(char)
                started = true
            }
        }
        index++
    }
    // What is being typed when the line ends is an argument too.
    if (started || quote != null) arguments += current.toString()
    return arguments
}
