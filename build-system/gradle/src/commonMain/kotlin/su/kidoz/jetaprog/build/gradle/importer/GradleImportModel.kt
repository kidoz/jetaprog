package su.kidoz.jetaprog.build.gradle.importer

/**
 * A single module derived from the Gradle build model.
 *
 * Source/test/resource roots are expressed relative to the module directory
 * (for example `src/jvmMain/kotlin`) so they line up with `.jetaprog` metadata.
 */
public data class GradleModuleModel(
    /** Repository-relative module directory, or `.` for root sources. */
    val path: String,
    /** Gradle project name for the module. */
    val name: String,
    /** Production source roots, relative to the module directory. */
    val sourceRoots: List<String> = emptyList(),
    /** Test source roots, relative to the module directory. */
    val testRoots: List<String> = emptyList(),
    /** Resource roots, relative to the module directory. */
    val resourceRoots: List<String> = emptyList(),
    /** Generated source roots, relative to the module directory. */
    val generatedRoots: List<String> = emptyList(),
    /** Names of other Gradle modules this module depends on. */
    val moduleDependencies: List<String> = emptyList(),
    /** Absolute paths of resolved library dependencies (jars) on the module classpath. */
    val classpath: List<String> = emptyList(),
    /** Maven coordinates of the resolved external dependencies, when known. */
    val externalDependencies: List<ExternalDependency> = emptyList(),
    /** The IDEA module language level, when supplied separately from the project. */
    val languageLevel: String? = null,
    /** Java compile task options by source set, including test and custom sets. */
    val javaCompilations: List<GradleJavaCompilation> = emptyList(),
)

/**
 * Maven coordinates of a resolved external library dependency.
 */
public data class ExternalDependency(
    /** Group id, e.g. `org.springframework.boot`. */
    val group: String,
    /** Artifact name, e.g. `spring-boot-starter-web`. */
    val name: String,
    /** Resolved version, if reported by the build tool. */
    val version: String? = null,
)

/**
 * The project structure derived from Gradle via the Tooling API.
 */
public data class GradleImportModel(
    /** The root project name. */
    val rootName: String,
    /** All discovered modules, including the root when it owns sources. */
    val modules: List<GradleModuleModel> = emptyList(),
    /** The JDK name reported by Gradle, if available. */
    val jdkName: String? = null,
    /** The language level reported by Gradle, if available. */
    val languageLevel: String? = null,
)

/** Java compilation inputs reported during the existing trusted Gradle import. */
@kotlinx.serialization.Serializable
public data class GradleJavaCompilation(
    /** Gradle project path. */
    val project: String,
    /** Source set name. */
    val name: String,
    /** Absolute Java source directories. */
    val roots: List<String>,
    /** Effective --release, when set. */
    val release: String? = null,
    /** Java source compatibility. */
    val source: String? = null,
    /** Bytecode compatibility. */
    val target: String? = null,
    /** Requested project toolchain, which can differ from the source release. */
    val toolchain: String? = null,
    /** Whether the compiler enables preview features. */
    val preview: Boolean = false,
)
