package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.platform.filesystem.FileSystem

/** One module of a justfile project: its own file, and the files it imports. */
public class JustModuleScope(
    /** The module's own file. */
    public val main: JustSource,
    /** The files the module imports, directly or through other imports. */
    public val imported: List<JustSource>,
    /** The modules this module defines and whose file was found, keyed by name. */
    public val modules: Map<String, JustModuleScope>,
    /** Names of optional modules whose file is missing. Depending on them is not an error. */
    public val absentModules: Set<String>,
    /** The module statements of the module and its imports whose file was found, in order. */
    public val declared: List<JustModule> = emptyList(),
    /** Imports whose file is missing, which `just` refuses to run without. */
    public val missingImports: List<Pair<JustSource, JustImport>> = emptyList(),
    /** Modules whose file is missing, although they are not optional. */
    public val missingModules: List<Pair<JustSource, JustModule>> = emptyList(),
    /** The `mod` statement that introduces the module; null for the root module. */
    public val declaration: JustModule? = null,
) {
    /** The module's own file, then the files it imports. */
    public val files: List<JustSource> = listOf(main) + imported

    /** The recipe named [name], whether the module or one of its imports defines it. */
    public fun recipe(name: String): JustRecipe? = findRecipe(name)?.second

    /** The recipe named [name] with the file that defines it, or null. */
    public fun findRecipe(name: String): Pair<JustSource, JustRecipe>? =
        files.firstNotNullOfOrNull { source ->
            source.justfile.recipe(name)?.let { source to it }
        }

    /** The variable named [name], whether the module or one of its imports defines it. */
    public fun variable(name: String): JustVariable? = findVariable(name)?.second

    /** The variable named [name] with the file that defines it, or null. */
    public fun findVariable(name: String): Pair<JustSource, JustVariable>? =
        files.firstNotNullOfOrNull { source ->
            source.justfile.variable(name)?.let { source to it }
        }

    /** The user-defined function named [name] with the file that defines it, or null. */
    public fun findFunction(name: String): Pair<JustSource, JustFunction>? =
        files.firstNotNullOfOrNull { source ->
            source.justfile.function(name)?.let { source to it }
        }

    /** Whether [name] is a setting of the module that is on: it has no value, or not `false`. */
    public fun settingEnabled(name: String): Boolean =
        files.firstNotNullOfOrNull { it.justfile.setting(name) }?.enabled == true

    /** This module, each followed by the modules it defines. */
    public fun walk(): List<JustModuleScope> =
        buildList {
            add(this@JustModuleScope)
            modules.values.forEach { addAll(it.walk()) }
        }
}

/** The justfiles a project is made of. */
public class JustProject(
    /** The module the root justfile defines. */
    public val root: JustModuleScope,
) {
    /** Every module of the project, starting with the root. */
    public val modules: List<JustModuleScope> = root.walk()

    /** The modules whose own file, or one of their imports, is the file at [path]. */
    public fun scopesOf(path: String): List<JustModuleScope> =
        modules.filter { module ->
            module.files.any {
                it.path ==
                    path
            }
        }
}

/**
 * Reads the justfiles a project is made of. When supplied, [workspaceRoot] is the last
 * directory searched for files inside that workspace.
 *
 * Each file is read once per [load]. Imports and modules are resolved the way `just` resolves
 * them: an import's path is relative to the importing file, and a module named `foo` is `foo.just`
 * or `foo/mod.just` next to the file that declares it.
 */
public class JustProjectLoader(
    private val fileSystem: FileSystem,
    workspaceRoot: String? = null,
) {
    private val boundary = workspaceRoot?.let { fileSystem.resolve(it, ".") }

    /**
     * Loads the project whose root justfile is nearest to the file at [path]: the file itself
     * when it is a justfile, and otherwise the first justfile in the directories above it.
     *
     * [content] stands in for the text of the file at [path] when it is not saved to disk.
     * Returns null when no justfile is found.
     */
    public suspend fun load(
        path: String,
        content: String? = null,
    ): JustProject? {
        val root = rootFor(path) ?: return null
        return JustProject(loadModule(root, path, content, mutableSetOf(), declaration = null) ?: return null)
    }

    /** Find a project without parsing its recipes, imports or modules. */
    internal suspend fun rootIn(directory: String): Result<String?> =
        fileSystem.listDirectory(directory).map { entries ->
            val root =
                entries.firstOrNull { it.isFile && it.name.equals("justfile", ignoreCase = true) }
                    ?: entries.firstOrNull { it.isFile && it.name.equals(".justfile", ignoreCase = true) }
            root?.let { fileSystem.resolve(directory, it.name) }
        }

    internal suspend fun rootFor(path: String): String? {
        if (isRootName(fileSystem.fileName(path))) return path
        var current = fileSystem.parent(path)
        var remaining = MAX_SEARCH_DEPTH
        while (current != null && remaining-- > 0) {
            rootIn(current).getOrNull()?.let { return it }
            if (current == boundary) break
            current = fileSystem.parent(current)
        }
        return null
    }

    /** Reads the module whose file is at [path], with its imports and submodules. */
    private suspend fun loadModule(
        path: String,
        overridePath: String?,
        overrideContent: String?,
        loading: MutableSet<String>,
        declaration: JustModule?,
    ): JustModuleScope? {
        // A module whose file declares itself, directly or through its submodules, is not loaded again.
        if (!loading.add(path)) return null
        val main = read(path, overridePath, overrideContent) ?: return null
        val directory = fileSystem.parent(path)

        val imported = mutableListOf<JustSource>()
        val missingImports = mutableListOf<Pair<JustSource, JustImport>>()
        val seen = mutableSetOf(path)
        val queue = ArrayDeque<JustSource>()
        queue.addLast(main)
        while (queue.isNotEmpty()) {
            val source = queue.removeFirst()
            // An import is relative to the file that writes it.
            val sourceDirectory = source.path?.let { fileSystem.parent(it) } ?: directory ?: continue
            for (item in source.justfile.imports) {
                val importedPath = fileSystem.resolve(sourceDirectory, item.path)
                val file = read(importedPath, overridePath, overrideContent)
                if (file == null) {
                    // An import made optional with `?` adds nothing when its file is missing.
                    if (!item.optional) missingImports += source to item
                } else if (seen.add(importedPath)) {
                    // An import read before, as when two files import a third, adds nothing new.
                    imported += file
                    queue += file
                }
            }
        }

        val modules = mutableMapOf<String, JustModuleScope>()
        val absent = mutableSetOf<String>()
        val declared = mutableListOf<JustModule>()
        val missingModules = mutableListOf<Pair<JustSource, JustModule>>()
        // An import's module is looked for next to the import, like any other.
        for ((source, module) in (listOf(main) + imported).flatMap { file ->
            file.justfile.modules.map { file to it }
        }) {
            val declaredIn = source.path?.let { fileSystem.parent(it) } ?: continue
            val modulePath = moduleFile(declaredIn, module)
            if (modulePath == null) {
                // Its recipes are missing with it, which one problem reports.
                absent += module.name
                if (!module.optional) missingModules += source to module
                continue
            }
            loadModule(modulePath, overridePath, overrideContent, loading, module)?.let {
                modules[module.name] = it
                declared += module
            }
        }
        loading.remove(path)
        return JustModuleScope(main, imported, modules, absent, declared, missingImports, missingModules, declaration)
    }

    /**
     * The file that the [import] of [source] names, when the module [scope] loaded it. An import's
     * path is relative to the importing file.
     */
    internal fun importedFile(
        scope: JustModuleScope,
        source: JustSource,
        import: JustImport,
    ): String? {
        val directory = source.path?.let { fileSystem.parent(it) } ?: return null
        val path = fileSystem.resolve(directory, import.path)
        return path.takeIf { scope.files.any { it.path == path } }
    }

    /**
     * The file of a module declared in [directory]: its path when it has one, `name.just` or
     * `name/mod.just` otherwise. A path may also name a directory that holds the module.
     */
    private suspend fun moduleFile(
        directory: String?,
        module: JustModule,
    ): String? {
        if (directory == null) return null
        val path = module.path
        if (path == null) {
            return findFile(
                directory,
                listOf("${module.name}.just", "${module.name}/mod.just"),
                listOf("${module.name}/justfile", "${module.name}/.justfile"),
            )
        }
        // A home directory depends on the user, which the plugin does not know.
        if (path.startsWith("~/")) return null
        val target = fileSystem.resolve(directory, path)
        if (fileSystem.isFile(target)) return target
        if (fileSystem.isDirectory(target)) return findFile(target, listOf("mod.just"), listOf("justfile", ".justfile"))
        return null
    }

    /**
     * The first of the [exact] paths, relative to [directory], that is a file. Failing that, a
     * file in the directory of one of the [folded] paths whose name differs from it only in case,
     * as `Justfile` differs from `justfile`.
     */
    private suspend fun findFile(
        directory: String,
        exact: List<String>,
        folded: List<String>,
    ): String? {
        for (relative in exact) {
            val candidate = fileSystem.resolve(directory, relative)
            if (fileSystem.isFile(candidate)) return candidate
        }
        for (relative in folded) {
            val candidate = fileSystem.resolve(directory, relative)
            val name = fileSystem.fileName(candidate)
            val parent = fileSystem.parent(candidate) ?: continue
            val entries = fileSystem.listDirectory(parent).getOrNull() ?: continue
            val entry = entries.firstOrNull { it.isFile && it.name.lowercase() == name.lowercase() } ?: continue
            return fileSystem.resolve(parent, entry.name)
        }
        return null
    }

    /** The parsed justfile at [path], or [overrideContent] when [path] is the file being edited. */
    private suspend fun read(
        path: String,
        overridePath: String?,
        overrideContent: String?,
    ): JustSource? {
        // The file being edited stands in for the one on disk.
        if (path == overridePath && overrideContent != null) {
            return JustSource(path, JustfileParser.parse(overrideContent))
        }
        val text = fileSystem.readText(path).getOrNull() ?: return null
        return JustSource(path, JustfileParser.parse(text))
    }

    private companion object {
        /** Directories a search for the root justfile goes up before it gives up. */
        const val MAX_SEARCH_DEPTH = 64
    }
}

/** Whether [name] is that of a root justfile, in any capitalization. */
private fun isRootName(name: String): Boolean = name.lowercase() == "justfile" || name.lowercase() == ".justfile"

/** The problems `just` would report in a justfile, found before it runs. */
public object JustLinter {
    /**
     * Checks the justfile at [path] with the text [content].
     *
     * The file is checked within the project [loader] finds for it, so that a dependency on a
     * recipe of an imported file or a submodule is not mistaken for an unknown one. A file that
     * belongs to no project is checked on its own, without its references to other files.
     */
    public suspend fun lint(
        loader: JustProjectLoader,
        path: String?,
        content: String,
        platform: JustPlatform = JustPlatform.UNKNOWN,
    ): List<JustIssue> {
        val justfile = JustfileParser.parse(content)
        if (path == null) return standalone(justfile)
        val project = loader.load(path, content) ?: return standalone(justfile)
        val scopes = project.scopesOf(path)
        if (scopes.isEmpty()) return standalone(justfile)
        val issues = scopes.flatMap { JustScopeChecks(it, platform).check() }
        // A file imported by several modules is checked in each, and its problems are the same ones.
        return issues.filter { it.source.path == path }.distinctBy { Triple(it.kind, it.range, it.message) }
    }

    /** Checks a file that belongs to no project as far as it can be checked alone. */
    private fun standalone(justfile: Justfile): List<JustIssue> {
        val issues = mutableListOf<JustIssue>()
        JustItemChecks.check(JustSource(null, justfile), issues, justfile.setting("default-script")?.enabled == true)
        return issues
    }
}
