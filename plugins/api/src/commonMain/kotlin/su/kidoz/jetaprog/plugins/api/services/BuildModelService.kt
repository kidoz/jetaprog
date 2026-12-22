package su.kidoz.jetaprog.plugins.api.services

/**
 * A resolved external dependency of the workspace.
 *
 * For JVM builds [group]/[name] are Maven coordinates; for NuGet packages, which have no
 * group concept, both fields carry the package id.
 */
public data class BuildDependency(
    /** Group id (Maven) or package id (NuGet). */
    val group: String,
    /** Artifact name (Maven) or package id (NuGet). */
    val name: String,
    /** Resolved or requested version, when known. */
    val version: String? = null,
)

/**
 * Read-only access to the workspace build model for plugins.
 *
 * This is the seam framework plugins use for detection ("does this project depend on
 * `org.springframework.boot`?") and for locating dependency artifacts (e.g. reading
 * configuration metadata out of jars on the classpath).
 */
public interface BuildModelService {
    /** Owning JVM module only. Unknown ownership must never expose unrelated workspace artifacts. */
    public suspend fun jvmModule(filePath: String): JvmModule? = null

    /** Editor language level for an absolute file path, or null when unknown. */
    public fun languageLevel(
        filePath: String,
        languageId: String,
    ): LanguageLevel? = null

    /**
     * All known external dependencies across workspace modules.
     *
     * Sourced from the imported build model when available (Gradle) and from project
     * files (`.csproj` package references). May be empty before a build import finishes.
     */
    public suspend fun dependencies(): List<BuildDependency>

    /**
     * Whether the workspace depends on anything matching [prefix].
     *
     * Matches a dependency whose group equals the prefix, starts with `"$prefix."`, or
     * whose name starts with the prefix. When no structured build model is available yet,
     * falls back to scanning build files (`build.gradle`, `build.gradle.kts`, `pom.xml`)
     * for the literal prefix, so framework detection works before an import completes.
     */
    public suspend fun hasDependency(prefix: String): Boolean

    /**
     * Absolute paths of resolved dependency jars on the workspace classpath, when the
     * build model provides them (Gradle). Empty for non-JVM builds.
     */
    public suspend fun classpathJars(): List<String>
}

/** Classpath visible to one document. Outputs include generated configuration metadata. */
public data class JvmModule(
    val directory: String,
    val dependencies: List<BuildDependency>,
    val classpath: List<String>,
    val outputs: List<String> = emptyList(),
    val test: Boolean = false,
    val estimated: Boolean = false,
)

/** A file's effective editor language level and the evidence behind it. */
public data class LanguageLevel(
    /** Normalized language version, for example "8" for Java 1.8. */
    val version: String,
    /** Whether release-specific preview features are enabled. */
    val preview: Boolean,
    /** Human-readable build setting or explicit editor override. */
    val origin: String,
    /** Workspace-relative module directory. */
    val module: String,
    /** Source set or compilation name. */
    val sourceSet: String,
    /** True for passive file hints and IDE model fallbacks. */
    val estimated: Boolean = false,
    /** True when a previously synced compilation needs a fresh import. */
    val stale: Boolean = false,
    /** Build-derived library compatibility, independent of editor syntax overrides. */
    val platformApi: PlatformApi? = null,
)

/** Platform libraries available to one compilation, or a suggested portability baseline. */
public data class PlatformApi(
    /** Java SE release used for platform symbol checks. */
    val release: Int,
    /** True when the build setting was read from passive hints. */
    val estimated: Boolean = false,
    /** A source level alone suggests portability but does not restrict platform symbols. */
    val inferredFromSource: Boolean = false,
)
