package su.kidoz.jetaprog.build.dotnet

/** Evaluated NuGet version ownership for one compilation. Keys are lowercase package IDs. */
public data class NuGetPolicy(
    val central: Boolean = false,
    val centralFile: String? = null,
    val versions: Map<String, String> = emptyMap(),
    val readOnly: Set<String> = emptySet(),
)

/** A package advertised by one or more configured sources. */
public data class NuGetHit(
    val id: String,
    val version: String,
    val source: String,
)

/** Sources can return individual errors alongside useful results from other feeds. */
public data class NuGetResults(
    val packages: List<NuGetHit>,
    val problems: List<String>,
)

/** Scope and effect of a project-wide package operation. A null version means removal. */
@ConsistentCopyVisibility
public data class NuGetChange internal constructor(
    val entry: String,
    val project: String,
    val id: String,
    val previous: String?,
    val version: String?,
    val centralFile: String?,
    val sharedVersion: String?,
    val consumers: List<String>,
    val installed: Boolean,
) {
    /** Operation displayed to the user before invoking the SDK. */
    public val action: String get() =
        when {
            version == null -> "Remove"
            installed -> "Update"
            else -> "Install"
        }

    /** Files which may be rewritten by the SDK. Removal keeps shared pins. */
    public val files: List<String> get() = listOfNotNull(project, centralFile?.takeIf { version != null })
}

private val packageId = Regex("""[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}""")
private val packageVersion = Regex("""\d+(?:\.\d+){0,3}(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")

/** Require a concrete version when installing or updating through the SDK. */
public fun validNuGetVersion(value: String): Boolean = packageVersion.matches(value)

/** Build a reviewable change from the evaluated solution, refusing ambiguous or inherited declarations. */
public fun DotNetWorkspace.nuGetChange(
    project: String,
    id: String,
    version: String?,
): NuGetChange {
    val solution = requireNotNull(entry) { "Select a .NET project." }
    require(evaluated && !loading && problem == null) { "Sync .NET before changing packages." }
    require(packageId.matches(id)) { "Invalid NuGet package ID." }
    require(version == null || validNuGetVersion(version)) { "Enter a concrete NuGet version." }
    val members = targets.filter { it.path == project }
    require(members.isNotEmpty()) { "Select a project in the current solution." }
    val key = id.lowercase()
    val policies = members.map { it.nuGet }
    val shared = policies.map { it.centralFile }.distinct().singleOrNull()
    require(policies.none { it.central } || (shared != null && policies.all { it.central })) {
        "Cannot determine a single Directory.Packages.props for this project."
    }
    val pins = policies.map { it.versions[key] }.distinct()
    val references = members.map { target -> target.packages.filter { it.id.equals(id, true) } }
    val installed = references.any { it.isNotEmpty() }
    val versions = references.flatten().map { it.version }.distinct()
    require(
        policies.none { key in it.readOnly } && pins.size == 1 && versions.size <= 1 &&
            (!installed || references.all { it.size == 1 }),
    ) {
        "This package has imported, overridden or framework-specific settings. Edit its declaration directly."
    }
    require(installed || version != null) { "This package is no longer installed." }
    require(version == null || version != versions.singleOrNull()) { "This version is already requested." }
    val consumers =
        targets
            .filter { target ->
                shared != null && target.nuGet.centralFile == shared && target.packages.any { it.id.equals(id, true) }
            }.map { it.path }
            .distinct()
            .sorted()
    return NuGetChange(
        solution,
        project,
        id,
        versions.singleOrNull(),
        version,
        shared,
        pins.single(),
        consumers,
        installed,
    )
}
