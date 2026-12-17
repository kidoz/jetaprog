package su.kidoz.jetaprog.build.python

import org.tomlj.Toml
import org.tomlj.TomlArray
import org.tomlj.TomlTable

/** Saved project metadata. Package backend and environment manager are independent choices. */
public data class PythonManifest(
    val project: PythonProject,
    val backend: String? = null,
    val versionRequest: String? = null,
    val groups: Map<String, List<String>> = emptyMap(),
    val extras: Map<String, List<String>> = emptyMap(),
    val requirements: List<String> = emptyList(),
    val members: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val warning: String? = null,
    val isProject: Boolean = false,
    val workspaceRoot: String = project.rootPath,
    val locked: Boolean = false,
    val packageMode: Boolean = true,
    val sources: Set<String> = emptySet(),
) {
    /** Name of the selected workspace member, if distinct from its owning root. */
    public val member: String? get() = project.name.takeIf { workspaceRoot != project.rootPath && it.isNotBlank() }
}

/** Parses an in-memory TOML buffer without importing project code or executing tools. */
public fun parsePythonManifest(
    text: String,
    root: String = "",
    uvLock: Boolean = false,
    poetryLock: Boolean = false,
    preferred: PythonBuildTool? = null,
): PythonManifest {
    val doc = Toml.parse(text)
    val errors = doc.errors().map { it.toString() }.toMutableList()
    val uv = doc.get("tool.uv") is TomlTable && doc.get("tool.uv.managed") != false
    for (key in listOf("project.name", "project.version", "project.requires-python", "build-system.build-backend")) {
        if (doc.get(key) != null && doc.get(key) !is String) {
            errors.add("$key must be a string at line ${doc.inputPositionOf(key)?.line() ?: 1}")
        }
    }
    val dependencies = doc.get("project.dependencies")
    if (dependencies != null && (dependencies !is TomlArray || dependencies.toList().any { it !is String })) {
        val line = doc.inputPositionOf("project.dependencies")?.line() ?: 1
        errors.add("project.dependencies must be an array of requirement strings at line $line")
    }
    val poetry = doc.get("tool.poetry") is TomlTable
    val ambiguous = (uvLock && poetryLock) || (!uvLock && !poetryLock && uv && poetry)
    val tool =
        when {
            preferred != null -> preferred
            ambiguous -> PythonBuildTool.UNKNOWN
            uvLock && doc.get("tool.uv.managed") != false -> PythonBuildTool.UV
            poetryLock -> PythonBuildTool.POETRY
            uv -> PythonBuildTool.UV
            poetry -> PythonBuildTool.POETRY
            else -> PythonBuildTool.UNKNOWN
        }
    val scripts =
        listOf("tool.poetry.scripts", "project.scripts", "project.gui-scripts")
            .flatMap { path ->
                doc.entriesAt(path).mapNotNull { (name, value) ->
                    when (value) {
                        is String -> PythonScript(name, entryPoint = value)
                        is TomlTable -> PythonScript(name, command = value.get("reference") as? String)
                        else -> null
                    }
                }
            }.associateBy { it.name }
            .values
            .toList()
    val requirements = doc.strings("project.dependencies") + doc.poetryRequirements("tool.poetry.dependencies")
    val groups = doc.dependencyGroups(errors)
    val version = doc.get("project.requires-python") ?: doc.get("tool.poetry.dependencies.python")
    val project =
        PythonProject(
            rootPath = root,
            name = (doc.get("project.name") ?: doc.get("tool.poetry.name")) as? String ?: "",
            version = (doc.get("project.version") ?: doc.get("tool.poetry.version")) as? String ?: "",
            pythonVersion = version as? String,
            scripts = scripts,
            buildTool = tool,
            dependencies = requirements.map(::requirement),
            devDependencies =
                groups.flatMap { (group, entries) ->
                    entries.map { requirement(it).copy(group = group) }
                },
        )
    return PythonManifest(
        project = project,
        requirements = requirements,
        backend = doc.get("build-system.build-backend") as? String,
        groups = groups,
        extras =
            (doc.entriesAt("tool.poetry.extras") + doc.entriesAt("project.optional-dependencies"))
                .mapValues { (_, value) -> value.strings() },
        members = doc.strings("tool.uv.workspace.members"),
        excludes = doc.strings("tool.uv.workspace.exclude"),
        errors = errors,
        warning = if (ambiguous && preferred == null) "Both uv and Poetry detected. Choose a manager." else null,
        isProject =
            doc.get("project") is TomlTable || poetry || uvLock || poetryLock || doc.get("tool.uv.workspace") != null,
        locked = (tool == PythonBuildTool.UV && uvLock) || (tool == PythonBuildTool.POETRY && poetryLock),
        packageMode = doc.get("tool.poetry.package-mode") != false && doc.get("tool.uv.package") != false,
        sources = doc.entriesAt("tool.uv.sources").keys,
    )
}

private fun requirement(text: String): PythonDependency {
    val name = text.takeWhile { it.isLetterOrDigit() || it in "._-" }
    return PythonDependency(name, text.removePrefix(name).trim().ifBlank { null })
}

private fun TomlTable.entriesAt(path: String): Map<String, Any> =
    (get(path) as? TomlTable)?.entrySet()?.associate { it.key to it.value }.orEmpty()

private fun Any?.strings(): List<String> = (this as? TomlArray)?.toList()?.filterIsInstance<String>().orEmpty()

private fun TomlTable.strings(path: String): List<String> = get(path).strings()

private fun TomlTable.poetryRequirements(path: String): List<String> =
    entriesAt(path).filterKeys { it != "python" }.map { (key, value) ->
        val constraint =
            when (value) {
                is TomlTable -> value.get("version") ?: value.get("path") ?: value.get("git") ?: ""
                is String -> value
                else -> ""
            }
        "$key $constraint".trim()
    }

private fun TomlTable.dependencyGroups(errors: MutableList<String>): Map<String, List<String>> {
    val raw = entriesAt("dependency-groups")
    val groups = mutableMapOf<String, List<String>>()
    val resolving = mutableSetOf<String>()
    // Bound recursive include chains and repeated includes when reading untrusted manifests.
    var remaining = 100_000

    fun expand(name: String): List<String> {
        groups[name]?.let { return it }
        if (resolving.size >= 100 || remaining <= 0) {
            if (remaining >= 0) errors.add("Dependency groups are too large or deeply nested to display.")
            remaining = -1
            return emptyList()
        }
        val values = raw[name] as? TomlArray
        if (values == null || !resolving.add(name)) {
            errors.add(if (values == null) "Unknown dependency group $name" else "Cyclic dependency group $name")
            return emptyList()
        }
        val items = mutableListOf<String>()
        for (value in values.toList()) {
            val include = (value as? TomlTable)?.get("include-group") as? String
            val dependencies =
                when {
                    value is String -> {
                        listOf(value)
                    }

                    include != null -> {
                        expand(include)
                    }

                    else -> {
                        errors.add("Expected a requirement or include-group in $name")
                        emptyList()
                    }
                }
            if (dependencies.size > remaining) {
                if (remaining >= 0) errors.add("Dependency groups are too large to display.")
                remaining = -1
                break
            }
            remaining -= dependencies.size
            items.addAll(dependencies)
        }
        resolving.remove(name)
        groups[name] = items
        return items
    }
    raw.keys.forEach { expand(it) }
    entriesAt("tool.poetry.group").forEach { (key, value) ->
        if (value is TomlTable) groups[key] = groups[key].orEmpty() + value.poetryRequirements("dependencies")
    }
    val dev = strings("tool.uv.dev-dependencies") + poetryRequirements("tool.poetry.dev-dependencies")
    if (dev.isNotEmpty()) groups["dev"] = groups["dev"].orEmpty() + dev
    return groups
}
