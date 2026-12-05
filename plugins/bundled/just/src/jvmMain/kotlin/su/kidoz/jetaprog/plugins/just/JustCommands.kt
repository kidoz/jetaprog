package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.ExecuteInTerminalOptions
import su.kidoz.jetaprog.plugins.api.services.InputBoxOptions
import su.kidoz.jetaprog.plugins.api.services.QuickPickOptions
import su.kidoz.jetaprog.plugins.api.services.SimpleQuickPickItem

/** The commands of the just plugin, which run `just` in a terminal next to a justfile. */
internal class JustCommands(
    private val context: PluginContext,
    private val fileSystem: FileSystem,
    private val justCommand: String,
) {
    private val loader = JustProjectLoader(fileSystem)

    /** Registers the commands; returns what unregisters each of them. */
    fun register(): List<Disposable> =
        listOf(
            command(JustPlugin.COMMAND_RUN) { args -> run(args) },
            command(JustPlugin.COMMAND_LIST) { list() },
            command(JustPlugin.COMMAND_SUMMARY) { executeInProject(listOf("--summary")) },
            command(JustPlugin.COMMAND_EVALUATE) { args -> evaluate(args) },
            command(JustPlugin.COMMAND_INIT) { init() },
        )

    private fun command(
        id: String,
        handler: suspend (List<Any?>) -> Unit,
    ): Disposable = context.commands.registerCommand(id, handler)

    /**
     * Runs a recipe. The arguments name it when it is given any; otherwise the recipes of the
     * project are offered, and the arguments of the one picked are asked for.
     */
    private suspend fun run(args: List<Any?>) {
        val project = currentProject() ?: return missingJustfile()
        var words = arguments(args)
        if (words.isEmpty()) {
            val offer = pickRecipe(project) ?: return
            val arguments = argumentsFor(offer) ?: return
            words = listOf(offer.invocation) + arguments
        }
        execute(project, words)
    }

    private suspend fun list() = executeInProject(listOf("--list"))

    /** Evaluates a variable and prints its value, as `just --evaluate` does. */
    private suspend fun evaluate(args: List<Any?>) {
        val project = currentProject() ?: return missingJustfile()
        val named = arguments(args).firstOrNull()
        val name =
            named
                ?: context.notifications
                    .showInputBox(InputBoxOptions(title = "Variable to evaluate", placeHolder = "name"))
                    ?.trim()
                    ?.takeUnless { it.isEmpty() }
                ?: return
        execute(project, listOf("--evaluate", name))
    }

    private suspend fun executeInProject(flags: List<String>) {
        val project = currentProject() ?: return missingJustfile()
        execute(project, flags)
    }

    /** Creates a justfile at the root of the workspace, or opens the one that is there. */
    private suspend fun init() {
        val root = context.workspace.rootPath
        if (root == null) {
            context.notifications.showWarningMessage("Open a folder to create a justfile in it.")
            return
        }
        val path = fileSystem.resolve(root, "justfile")
        if (fileSystem.isFile(path)) {
            context.notifications.showInformationMessage("The workspace already has a justfile.")
            context.editor.openFile(path)
            return
        }
        context.workspace.writeFile(path, DEFAULT_JUSTFILE).exceptionOrNull()?.let { error ->
            context.notifications.showErrorMessage("The justfile could not be written: ${error.message}")
            return
        }
        context.editor.openFile(path)
    }

    /**
     * The project the commands run in: the one of the open document, or the one at the root of
     * the workspace. The open document stands in for its file, so that a recipe just typed can
     * be run before it is saved.
     */
    private suspend fun currentProject(): JustProject? {
        val document = context.editor.activeEditor?.document
        val open = document?.let { pathOf(it.uri.value) }
        val root = context.workspace.rootPath?.let { fileSystem.resolve(it, "justfile") }
        val candidate = open ?: root ?: return null
        return loader.load(candidate, document?.getText())
    }

    private suspend fun pickRecipe(project: JustProject): JustRecipeOffer? {
        val offers = JustRecipes.offers(project)
        if (offers.isEmpty()) {
            context.notifications.showInformationMessage("The justfile has no recipe to run.")
            return null
        }
        val items =
            offers.map { offer ->
                SimpleQuickPickItem(
                    label = offer.invocation,
                    description =
                        offer.recipe.doc
                            ?.lineSequence()
                            ?.firstOrNull(),
                    detail = offer.recipe.signature.ifEmpty { null },
                )
            }
        val picked =
            context.notifications.showQuickPick(
                items,
                QuickPickOptions(title = "Run a recipe", placeHolder = "Type the name of a recipe"),
            ) ?: return null
        return offers[items.indexOf(picked)]
    }

    /** The arguments the user typed for [offer]'s recipe; null when the recipe is not to be run after all. */
    private suspend fun argumentsFor(offer: JustRecipeOffer): List<String>? {
        if (!offer.recipe.takesArguments) return emptyList()
        val typed =
            context.notifications.showInputBox(
                InputBoxOptions(title = "Arguments for `${offer.recipe.name}`", prompt = offer.recipe.signature),
            ) ?: return null
        return splitArguments(typed)
    }

    /** Runs `just` with [words] in the directory of the project's justfile, which is how `just` finds it. */
    private suspend fun execute(
        project: JustProject,
        words: List<String>,
    ) {
        val justfile = project.root.main.path ?: return
        val directory = fileSystem.parent(justfile) ?: return
        val command = (listOf(justCommand) + words).joinToString(" ") { shellQuote(it) }
        context.terminal.executeCommand(command, ExecuteInTerminalOptions(name = TERMINAL_NAME, cwd = directory))
    }

    private suspend fun missingJustfile() {
        context.notifications.showWarningMessage(
            "No justfile was found. Open one, or create one with just: Create Justfile.",
        )
    }

    /** The strings among [args], each split as a command line is. */
    private fun arguments(args: List<Any?>): List<String> = args.filterIsInstance<String>()

    private companion object {
        /** What the terminal `just` runs in is called. */
        const val TERMINAL_NAME = "just"

        /** What a new justfile says. */
        const val DEFAULT_JUSTFILE =
            "# List the recipes with `just`, or run one with `just <recipe>`.\n" + "default:\n    @just --list\n"
    }
}

/** Characters that need no quoting in a word given to a shell. */
private const val SAFE_WORD_CHARACTERS =
    "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789" + "_@%+=:,./-"

/** Quotes [text] for a shell: as it is when it is a plain word, and in single quotes otherwise. */
internal fun shellQuote(text: String): String =
    if (text.isNotEmpty() && text.all { it in SAFE_WORD_CHARACTERS }) text else "'" + text.replace("'", "'\\''") + "'"
