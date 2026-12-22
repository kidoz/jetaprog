package su.kidoz.jetaprog.build.dotnet

import su.kidoz.jetaprog.platform.filesystem.FileSystem

/** A project in one compilation context. Null SDK version denotes a passive estimate. */
public data class DotNetTarget(
    val path: String,
    val framework: String?,
    val executable: Boolean,
    val test: Boolean,
    val assembly: String,
    val language: String?,
    val sdkVersion: String? = null,
    val output: String? = null,
    val sources: Set<String> = emptySet(),
    val packages: List<PackageReference> = emptyList(),
    val references: List<String> = emptyList(),
    val sdk: String = "",
    val frameworkReferences: List<String> = emptyList(),
    val assemblyReferences: List<String> = emptyList(),
    /** Logical paths for linked Compile items, keyed by their physical path. */
    val sourceLinks: Map<String, String> = emptyMap(),
    /** Version ownership and shared package pins from MSBuild. */
    val nuGet: NuGetPolicy = NuGetPolicy(),
    /** Fully qualified type selected by the C# compiler when several Main methods exist. */
    val startupObject: String? = null,
) {
    /** True for an application the IDE can start directly. */
    public val runnable: Boolean get() =
        executable && !test &&
            path.substringAfterLast('.').lowercase() in setOf("csproj", "vbproj", "fsproj", "dplproj")
}

/** Optional one-based source location from the SDK console logger. */
public data class MsBuildDiagnostic(
    val path: String,
    val line: Int?,
    val column: Int?,
    val warning: Boolean,
    val message: String,
)

/** A single solution or standalone project with a user-selectable startup compilation. */
public data class DotNetWorkspace(
    val entries: List<String> = emptyList(),
    val entry: String? = null,
    val targets: List<DotNetTarget> = emptyList(),
    val startup: DotNetTarget? = null,
    val problem: String? = null,
    val evaluated: Boolean = false,
    val loading: Boolean = false,
    /** Logical solution folders keyed by normalized project path, including unreadable members. */
    val solutionFolders: Map<String, List<String>> = emptyMap(),
    val diagnostics: List<MsBuildDiagnostic> = emptyList(),
) {
    /** Select only an unambiguous runnable compilation. */
    public fun select(
        path: String?,
        framework: String?,
    ): DotNetWorkspace {
        val candidates = targets.filter { it.runnable }
        val project = candidates.filter { it.path == path }
        val selected =
            project.singleOrNull { it.framework == framework } ?: project.singleOrNull() ?: candidates.singleOrNull()
        return copy(startup = selected)
    }

    /** CLI context shared by commands and generated configurations. */
    public fun project(root: String): DotNetProject? {
        val file = entry ?: return null
        val solution = file.takeIf { it.isSolution() }
        return DotNetProject(
            file.substringBeforeLast('/', file.substringBeforeLast('\\', root)),
            solution,
            startup?.path ?: file.takeIf { solution == null },
            startup?.framework,
        )
    }

    /** Find a source's selected compilation, leaving ambiguous linked files unresolved. */
    public fun compilation(file: String): DotNetTarget? {
        val matches = targets.filter { file in it.sources }
        val candidates =
            if (evaluated) {
                matches
            } else {
                val owners = targets.groupBy { it.path.replace('\\', '/').substringBeforeLast('/') }
                val normalized = file.replace('\\', '/')
                owners
                    .filterKeys { normalized.startsWith("$it/") }
                    .maxByOrNull { it.key.length }
                    ?.value
                    .orEmpty()
            }
        return startup?.takeIf { it in candidates }
            ?: candidates.singleOrNull { it.framework == startup?.framework }
            ?: candidates.singleOrNull()
    }
}

/** Project and solution file types handled by .NET workspace discovery. */
public fun String.isDotNetEntry(): Boolean = isSolution() || substringAfterLast('.').lowercase() in PROJECT_EXTENSIONS

internal fun String.isSolution(): Boolean = substringAfterLast('.').lowercase() in setOf("sln", "slnx")

/** Read-only discovery. Does not launch SDK tools or expand MSBuild imports. */
public class DotNetDiscovery(
    private val files: FileSystem,
) {
    /** Scan once and restrict the startup candidates to members of the selected solution. */
    public suspend fun scan(
        root: String,
        preferred: String? = null,
    ): DotNetWorkspace {
        val entries = mutableListOf<String>()
        visit(root, 0, entries)
        val sorted = entries.sorted()
        val solutions = sorted.filter { it.isSolution() }
        val entry = preferred?.takeIf { it in sorted } ?: solutions.ifEmpty { sorted }.singleOrNull()
        val workspace = DotNetWorkspace(sorted, entry)
        if (entry == null) return workspace
        val members =
            if (entry.isSolution()) {
                val text = files.readText(entry).getOrNull()
                val paths =
                    text?.let { solutionMembers(entry, it) }
                        ?: return workspace.copy(problem = "Cannot read solution $entry")
                val parent = files.parent(entry) ?: root
                paths
                    .filterKeys { it.substringAfterLast('.').lowercase() in PROJECT_EXTENSIONS }
                    .mapKeys { (path, _) -> files.resolve(parent, path.replace('\\', '/')) }
            } else {
                mapOf(entry to emptyList())
            }
        val targets =
            members.keys.flatMap { path ->
                val text = files.readText(path).getOrNull()
                if (text == null) emptyList() else passiveTargets(path, text)
            }
        return workspace.copy(targets = targets, solutionFolders = members).select(null, null)
    }

    private suspend fun visit(
        root: String,
        depth: Int,
        entries: MutableList<String>,
    ) {
        for (entry in files.listDirectory(root).getOrNull().orEmpty()) {
            if (entry.isFile && entry.path.isDotNetEntry()) entries.add(entry.path)
            if (entry.isDirectory && !entry.isSymbolicLink && depth < SCAN_DEPTH &&
                !entry.name.startsWith('.') && entry.name.lowercase() !in EXCLUDED
            ) {
                visit(entry.path, depth + 1, entries)
            }
        }
    }

    private companion object {
        const val SCAN_DEPTH = 5
        val EXCLUDED = setOf("bin", "obj", "build", "node_modules", "out", "target")
    }
}

internal expect fun solutionMembers(
    path: String,
    text: String,
): Map<String, List<String>>?

internal expect fun passiveTargets(
    path: String,
    text: String,
): List<DotNetTarget>

private val PROJECT_EXTENSIONS = setOf("csproj", "fsproj", "vbproj", "dplproj")
