package su.kidoz.jetaprog.configuration

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Unique identifier for a run configuration.
 */
@JvmInline
@Serializable
public value class ConfigurationId(
    public val value: String,
) {
    public companion object {
        /**
         * Generate a new unique configuration ID.
         */
        public fun generate(): ConfigurationId = ConfigurationId(generateUuid())

        private fun generateUuid(): String {
            val chars = "0123456789abcdef"
            val sections = listOf(8, 4, 4, 4, 12)
            return sections.joinToString("-") { length ->
                (1..length).map { chars.random() }.joinToString("")
            }
        }
    }
}

/**
 * Run configuration type identifier.
 */
@Serializable
public enum class ConfigurationType(
    public val displayName: String,
    public val icon: String,
) {
    /** Gradle build task. */
    @SerialName("gradle")
    GRADLE("Gradle", "gradle"),

    /** Meson build. */
    @SerialName("meson_build")
    MESON_BUILD("Meson Build", "meson"),

    /** CMake build. */
    @SerialName("cmake_build")
    CMAKE_BUILD("CMake Build", "cmake"),

    /** Meson run executable. */
    @SerialName("meson_run")
    MESON_RUN("Meson Run", "meson"),

    /** Python script. */
    @SerialName("python")
    PYTHON("Python", "python"),

    /** Poetry command. */
    @SerialName("poetry")
    POETRY("Poetry", "poetry"),

    /** uv command. */
    @SerialName("uv")
    UV("uv", "uv"),

    /** Cargo build. */
    @SerialName("cargo_build")
    CARGO_BUILD("Cargo Build", "rust"),

    /** Cargo run. */
    @SerialName("cargo_run")
    CARGO_RUN("Cargo Run", "rust"),

    /** Cargo test. */
    @SerialName("cargo_test")
    CARGO_TEST("Cargo Test", "rust"),

    /** Cargo clippy. */
    @SerialName("cargo_clippy")
    CARGO_CLIPPY("Cargo Clippy", "rust"),

    /** Go build. */
    @SerialName("go_build")
    GO_BUILD("Go Build", "go"),

    /** Go run. */
    @SerialName("go_run")
    GO_RUN("Go Run", "go"),

    /** Go test. */
    @SerialName("go_test")
    GO_TEST("Go Test", "go"),

    /** Go debug session launched through Delve. */
    @SerialName("go_debug")
    GO_DEBUG("Go Debug", "go"),

    /** Node.js package run script. */
    @SerialName("node_run")
    NODE_RUN("Node.js Run", "javascript"),

    /** Node.js package build script. */
    @SerialName("node_build")
    NODE_BUILD("Node.js Build", "javascript"),

    /** Node.js package test script. */
    @SerialName("node_test")
    NODE_TEST("Node.js Test", "javascript"),

    /** Java application run. */
    @SerialName("java_run")
    JAVA_RUN("Java Run", "java"),

    /** Java application debug. */
    @SerialName("java_debug")
    JAVA_DEBUG("Java Debug", "java"),

    /** Java test execution. */
    @SerialName("java_test")
    JAVA_TEST("Java Test", "java"),

    /** .NET build. */
    @SerialName("dotnet_build")
    DOTNET_BUILD(".NET Build", "dotnet"),

    /** .NET run. */
    @SerialName("dotnet_run")
    DOTNET_RUN(".NET Run", "dotnet"),

    /** .NET test. */
    @SerialName("dotnet_test")
    DOTNET_TEST(".NET Test", "dotnet"),

    /** .NET debug. */
    @SerialName("dotnet_debug")
    DOTNET_DEBUG(".NET Debug", "dotnet"),

    /** Direct application/executable. */
    @SerialName("application")
    APPLICATION("Application", "application"),

    /** Shell script. */
    @SerialName("shell_script")
    SHELL_SCRIPT("Shell Script", "terminal"),

    /** Compound configuration (runs multiple). */
    @SerialName("compound")
    COMPOUND("Compound", "compound"),

    /** Local Tomcat server. */
    @SerialName("tomcat_local")
    TOMCAT_LOCAL("Tomcat Local", "tomcat"),

    /** Remote Tomcat server. */
    @SerialName("tomcat_remote")
    TOMCAT_REMOTE("Tomcat Remote", "tomcat"),

    /** Spring Boot application. */
    @SerialName("spring_boot")
    SPRING_BOOT("Spring Boot", "spring"),

    /** Docker build. */
    @SerialName("docker_build")
    DOCKER_BUILD("Docker Build", "docker"),

    /** Docker run. */
    @SerialName("docker_run")
    DOCKER_RUN("Docker Run", "docker"),

    /** Docker Compose. */
    @SerialName("docker_compose")
    DOCKER_COMPOSE("Docker Compose", "docker"),
    ;

    /** Why this configuration cannot be launched, or null when its execution is implemented. */
    public val unavailableReason: String?
        get() =
            when (this) {
                DOCKER_BUILD, DOCKER_RUN, DOCKER_COMPOSE -> "Docker execution is not available in this version."
                else -> null
            }
}

/**
 * A run/debug configuration.
 *
 * Similar to IntelliJ IDEA's run configurations, this defines how to
 * build, run, or test a project or specific target.
 */
@Serializable
public data class RunConfiguration(
    /** Unique identifier. */
    val id: ConfigurationId,
    /** Display name. */
    val name: String,
    /** Configuration type. */
    val type: ConfigurationType,
    /** Whether this is a temporary (auto-generated) configuration. */
    val isTemporary: Boolean = false,
    /** Type-specific settings. */
    val settings: ConfigurationSettings,
    /** Tasks to run before this configuration. */
    val beforeLaunch: List<BeforeLaunchTask> = emptyList(),
    /** Whether to allow running multiple instances in parallel. */
    val allowParallelRun: Boolean = false,
    /** Whether to store as project file (for VCS sharing). */
    val storeAsProjectFile: Boolean = true,
    /** Optional folder for grouping configurations. */
    val folderName: String? = null,
    val useAsTemplate: Boolean = false,
)

/**
 * Type-specific configuration settings.
 */
@Serializable
public sealed interface ConfigurationSettings {
    /**
     * Gradle task configuration.
     */
    @Serializable
    @SerialName("gradle")
    public data class Gradle(
        /** Task path (e.g., ":app:desktop:run"). */
        val taskPath: String,
        /** Additional Gradle arguments. */
        val arguments: List<String> = emptyList(),
        /** JVM arguments for Gradle. */
        val jvmArguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory override. */
        val workingDirectory: String? = null,
    ) : ConfigurationSettings

    /**
     * Meson build configuration.
     */
    @Serializable
    @SerialName("meson_build")
    public data class MesonBuild(
        /** Build directory path. */
        val buildDirectory: String = "builddir",
        /** Specific target to build (null = all). */
        val target: String? = null,
        /** Build type. */
        val buildType: MesonBuildType = MesonBuildType.DEBUG,
        /** Additional meson compile arguments. */
        val arguments: List<String> = emptyList(),
        /** Meson executable override; empty uses the configured default. */
        val mesonExecutable: String = "",
    ) : ConfigurationSettings

    /**
     * CMake build configuration. Builds via `cmake --build`, configuring the
     * build directory first when it has no cache yet.
     */
    @Serializable
    @SerialName("cmake_build")
    public data class CMakeBuild(
        /** Build configuration type passed as CMAKE_BUILD_TYPE. */
        val buildType: String = "Debug",
        /** Targets to build; empty builds the default target. */
        val targets: List<String> = emptyList(),
        /** Build directory (relative to the project root). */
        val buildDirectory: String = "build",
        /** Environment variables for the build. */
        val environment: Map<String, String> = emptyMap(),
        /** CMake executable override; empty uses the configured default. */
        val cmakeExecutable: String = "",
        /** Configure preset name; when set, builds use [buildPreset] or this name. */
        val preset: String? = null,
        /** Build preset name used with `cmake --build --preset`. */
        val buildPreset: String? = null,
    ) : ConfigurationSettings

    /**
     * Meson run executable configuration.
     */
    @Serializable
    @SerialName("meson_run")
    public data class MesonRun(
        /** Build directory path. */
        val buildDirectory: String = "builddir",
        /** Executable target name. */
        val executable: String,
        /** Program arguments. */
        val programArguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory override. */
        val workingDirectory: String? = null,
        /** Exact executable path discovered from Meson introspection. */
        val executablePath: String? = null,
        /** Meson executable override; empty uses the configured default. */
        val mesonExecutable: String = "",
    ) : ConfigurationSettings

    /**
     * Python script configuration.
     */
    @Serializable
    @SerialName("python")
    public data class Python(
        /** Path to the Python script to run. */
        val scriptPath: String,
        /** Python interpreter path (e.g., "python3", "python", "/usr/bin/python"). */
        val pythonInterpreter: String = defaultPythonInterpreter(),
        /** Script arguments. */
        val scriptArguments: List<String> = emptyList(),
        /** Python interpreter arguments (before script). */
        val interpreterArguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** PYTHONPATH additions. */
        val pythonPath: List<String> = emptyList(),
        /** Module run mode (-m module). */
        val module: String? = null,
        /** Installed console entry point, resolved inside the selected environment. */
        val consoleScript: String? = null,
        /** Optional `.env` file path; defaults to `.env` in working or project directory when present. */
        val envFile: String? = null,
        /** Host of a running debugpy server for direct attach (when set with attachPort). */
        val attachHost: String? = null,
        /** Port of a running debugpy server for direct DAP-over-TCP attach. */
        val attachPort: Int? = null,
    ) : ConfigurationSettings

    /**
     * Poetry command configuration.
     */
    @Serializable
    @SerialName("poetry")
    public data class Poetry(
        /** Poetry command (e.g., "run", "install", "build"). */
        val command: PoetryCommand,
        /** Command arguments. */
        val arguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
    ) : ConfigurationSettings

    /**
     * uv command configuration.
     */
    @Serializable
    @SerialName("uv")
    public data class Uv(
        /** uv command (e.g., "run", "sync", "pip install"). */
        val command: UvCommand,
        /** Command arguments. */
        val arguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
    ) : ConfigurationSettings

    /**
     * Cargo build configuration.
     */
    @Serializable
    @SerialName("cargo_build")
    public data class CargoBuild(
        /** Build profile (debug, release). */
        val profile: CargoProfileType = CargoProfileType.DEBUG,
        /** Target triple for cross-compilation. */
        val target: String? = null,
        /** Features to enable. */
        val features: List<String> = emptyList(),
        /** Enable all features. */
        val allFeatures: Boolean = false,
        /** Disable default features. */
        val noDefaultFeatures: Boolean = false,
        /** Specific package in workspace. */
        @SerialName("package_")
        val packageName: String? = null,
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Select every workspace member, including non-default packages. */
        val workspace: Boolean = false,
        /** Use cargo check to type-check without producing the final executable. */
        val checkOnly: Boolean = false,
    ) : ConfigurationSettings

    /**
     * Cargo run configuration.
     */
    @Serializable
    @SerialName("cargo_run")
    public data class CargoRun(
        /** Build profile (debug, release). */
        val profile: CargoProfileType = CargoProfileType.DEBUG,
        /** Binary to run (for multi-binary projects). */
        val bin: String? = null,
        /** Example to run. */
        val example: String? = null,
        /** Program arguments (passed after --). */
        val programArguments: List<String> = emptyList(),
        /** Features to enable. */
        val features: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Package owning the binary or example. */
        @SerialName("package_")
        val packageName: String? = null,
    ) : ConfigurationSettings

    /**
     * Cargo test configuration.
     */
    @Serializable
    @SerialName("cargo_test")
    public data class CargoTest(
        /** Specific test name or pattern. */
        val testName: String? = null,
        /** Build profile. */
        val profile: CargoProfileType = CargoProfileType.DEBUG,
        /** Specific package in workspace. */
        @SerialName("package_")
        val packageName: String? = null,
        /** Only run library tests. */
        val lib: Boolean = false,
        /** Only run doc tests. */
        val doc: Boolean = false,
        /** Don't capture stdout/stderr. */
        val nocapture: Boolean = false,
        /** Additional test arguments. */
        val testArguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Named integration test target, distinct from a test name filter. */
        val integrationTest: String? = null,
        /** Features enabled for the test build. */
        val features: List<String> = emptyList(),
        /** Select every workspace member, including non-default packages. */
        val workspace: Boolean = false,
        /** Run unit tests for one binary target. */
        val bin: String? = null,
    ) : ConfigurationSettings

    /**
     * Cargo clippy configuration.
     */
    @Serializable
    @SerialName("cargo_clippy")
    public data class CargoClippy(
        /** Automatically apply suggestions. */
        val fix: Boolean = false,
        /** Specific package in workspace. */
        @SerialName("package_")
        val packageName: String? = null,
        /** Check all targets. */
        val allTargets: Boolean = true,
        /** Treat warnings as errors. */
        val denyWarnings: Boolean = false,
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Features enabled for linting. */
        val features: List<String> = emptyList(),
        /** Select every workspace member, including non-default packages. */
        val workspace: Boolean = false,
    ) : ConfigurationSettings

    /**
     * Go command configuration.
     */
    @Serializable
    @SerialName("go")
    public data class Go(
        /** Go command to execute. */
        val command: GoCommand,
        /** Package or package pattern to build, run, or test. */
        val packagePattern: String = ".",
        /** Additional arguments placed before the package pattern. */
        val arguments: List<String> = emptyList(),
        /** Program arguments used by run configurations. */
        val programArguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
    ) : ConfigurationSettings

    /**
     * Delve debug configuration.
     *
     * The adapter is `dlv dap`. [mode] selects Delve's launch mode, and [program] is the
     * package, directory, or binary Delve builds or executes.
     */
    @Serializable
    @SerialName("go_debug")
    public data class GoDebug(
        /** Delve launch mode. */
        val mode: GoDebugMode = GoDebugMode.DEBUG,
        /** Package path, directory, or executable. */
        val program: String = ".",
        /** Extra flags passed to the Go compiler by Delve. */
        val buildFlags: String = "",
        /** Arguments forwarded to the debugged program. */
        val programArguments: List<String> = emptyList(),
        /** Environment variables passed to the debuggee. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Debug adapter executable. */
        val adapterCommand: String = "dlv",
        /** Arguments that start the adapter in DAP mode. */
        val adapterArguments: List<String> = listOf("dap"),
        /** Stop at the program entry point. */
        val stopOnEntry: Boolean = false,
    ) : ConfigurationSettings

    /**
     * Node.js package script configuration.
     */
    @Serializable
    @SerialName("node")
    public data class Node(
        /** Package manager used to execute the script. */
        val packageManager: NodePackageManager = NodePackageManager.NPM,
        /** Script name from package.json. */
        val script: String,
        /** Arguments forwarded to the package script. */
        val arguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
    ) : ConfigurationSettings

    /**
     * Java build-tool configuration used for running, debugging, or testing.
     */
    @Serializable
    @SerialName("java")
    public data class Java(
        /** Operation performed by this configuration. */
        val command: JavaCommand,
        /** Build tool that owns compilation and launch. */
        val buildTool: JavaBuildTool,
        /** Gradle task or Maven goal used for the operation. */
        val task: String,
        /** Optional build-tool executable override. */
        val executable: String? = null,
        /** Main class override, primarily used by Maven exec configurations. */
        val mainClass: String? = null,
        /** Arguments forwarded to the Java application. */
        val programArguments: List<String> = emptyList(),
        /** Additional build-tool arguments. */
        val buildArguments: List<String> = emptyList(),
        /** JVM arguments forwarded where supported by the selected build tool. */
        val jvmArguments: List<String> = emptyList(),
        /** Optional test class or method filter. */
        val testFilter: String? = null,
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
    ) : ConfigurationSettings

    /**
     * .NET build configuration.
     */
    @Serializable
    @SerialName("dotnet_build")
    public data class DotNetBuild(
        /** Solution, project, or directory target. */
        val targetPath: String? = null,
        /** Build configuration. */
        val configuration: DotNetConfigurationType = DotNetConfigurationType.DEBUG,
        /** Skip package restore. */
        val noRestore: Boolean = false,
        /** Additional dotnet build arguments. */
        val arguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Optional framework for a single-target invocation. */
        val targetFramework: String? = null,
    ) : ConfigurationSettings

    /**
     * .NET run configuration.
     */
    @Serializable
    @SerialName("dotnet_run")
    public data class DotNetRun(
        /** Project file to run. */
        val projectPath: String? = null,
        /** Build configuration. */
        val configuration: DotNetConfigurationType = DotNetConfigurationType.DEBUG,
        /** Skip package restore. */
        val noRestore: Boolean = false,
        /** Program arguments passed after --. */
        val programArguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Launch profile from `Properties/launchSettings.json` (ASP.NET Core). */
        val launchProfile: String? = null,
        /** Optional framework for a single-target invocation. */
        val targetFramework: String? = null,
    ) : ConfigurationSettings

    /**
     * .NET test configuration.
     */
    @Serializable
    @SerialName("dotnet_test")
    public data class DotNetTest(
        /** Solution, project, or directory target. */
        val targetPath: String? = null,
        /** Build configuration. */
        val configuration: DotNetConfigurationType = DotNetConfigurationType.DEBUG,
        /** Test filter expression. */
        val filter: String? = null,
        /** Skip build before testing. */
        val noBuild: Boolean = false,
        /** Additional dotnet test arguments. */
        val arguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Optional framework for a single-target invocation. */
        val targetFramework: String? = null,
    ) : ConfigurationSettings

    /**
     * .NET debug configuration using NetCoreDbg-compatible DAP.
     */
    @Serializable
    @SerialName("dotnet_debug")
    public data class DotNetDebug(
        /** Project file used to infer the debug target. */
        val projectPath: String? = null,
        /** Explicit DLL or executable to debug. */
        val programPath: String? = null,
        /** Target framework moniker used when inferring the DLL path. */
        val targetFramework: String? = null,
        /** Output assembly name used when it differs from the project file name. */
        val assemblyName: String? = null,
        /** Build configuration. */
        val configuration: DotNetConfigurationType = DotNetConfigurationType.DEBUG,
        /** Program arguments. */
        val programArguments: List<String> = emptyList(),
        /** Environment variables passed to the debuggee. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Debug adapter executable. */
        val adapterCommand: String = "netcoredbg",
        /** Debug adapter arguments. */
        val adapterArguments: List<String> = listOf("--interpreter=vscode"),
        /** Stop at the program entry point. */
        val stopAtEntry: Boolean = false,
        /** Launch profile from `Properties/launchSettings.json` applied to debug environment and arguments. */
        val launchProfile: String? = null,
        /** Build the project before debugging when the output assembly is missing (temporary configs always build). */
        val buildBeforeDebug: Boolean = true,
        /** Attach to an already running .NET process by OS PID instead of launching a program. */
        val attachProcessId: Int? = null,
        /** Debug console mode: `internalConsole`, `integratedTerminal` or `externalTerminal`. */
        val console: String = "internalConsole",
        /** Launch Prolog sources via dotprolog-lsp, leaving managed assembly debugging available separately. */
        val dotPrologSource: Boolean = false,
    ) : ConfigurationSettings

    /**
     * Direct application/executable configuration.
     */
    @Serializable
    @SerialName("application")
    public data class Application(
        /** Path to executable. */
        val executablePath: String,
        /** Program arguments. */
        val programArguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
        /** Optional build system owning this target: `cmake` or `meson`. */
        val nativeBuildKind: String? = null,
        /** Target name in the owning build system. */
        val nativeTarget: String? = null,
        /** Build directory of the owning build. */
        val nativeBuildDirectory: String? = null,
        /** Source directory of the owning CMake/Meson project. */
        val nativeProjectDir: String? = null,
        /** Build configuration name, e.g. Debug. */
        val nativeBuildType: String? = null,
        /** CMake configure preset used to resolve the target. */
        val nativePreset: String? = null,
        /** Attach debugger to an already running process instead of launching. */
        val attachProcessId: Int? = null,
    ) : ConfigurationSettings

    /**
     * Shell script configuration.
     */
    @Serializable
    @SerialName("shell_script")
    public data class ShellScript(
        /** Script path or inline script. */
        val script: String,
        /** Whether script is a file path (true) or inline content (false). */
        val isFile: Boolean = true,
        /** Script interpreter (e.g., "/bin/bash", "/bin/sh"). */
        val interpreter: String? = null,
        /** Script arguments. */
        val arguments: List<String> = emptyList(),
        /** Environment variables. */
        val environment: Map<String, String> = emptyMap(),
        /** Working directory. */
        val workingDirectory: String? = null,
    ) : ConfigurationSettings

    /**
     * Compound configuration that runs multiple configurations.
     */
    @Serializable
    @SerialName("compound")
    public data class Compound(
        /** IDs of configurations to run. */
        val configurationIds: List<ConfigurationId>,
        /** Whether to run in parallel or sequentially. */
        val parallel: Boolean = false,
    ) : ConfigurationSettings
}

/**
 * Go tool command used by a run configuration.
 */
@Serializable
public enum class GoCommand(
    public val value: String,
) {
    /** Compile the selected packages. */
    @SerialName("build")
    BUILD("build"),

    /** Compile and run the selected main package. */
    @SerialName("run")
    RUN("run"),

    /** Run tests for the selected packages. */
    @SerialName("test")
    TEST("test"),
}

/**
 * Delve launch mode.
 *
 * @property value Value sent as the DAP `mode` field.
 */
@Serializable
public enum class GoDebugMode(
    public val value: String,
) {
    /** Compile and debug the current package. */
    @SerialName("debug")
    DEBUG("debug"),

    /** Debug a test binary. */
    @SerialName("test")
    TEST("test"),

    /** Debug a prebuilt executable. */
    @SerialName("exec")
    EXEC("exec"),
}

/**
 * Package manager used to run Node.js project scripts.
 */
@Serializable
public enum class NodePackageManager(
    public val executable: String,
    public val displayName: String,
) {
    /** npm package manager. */
    @SerialName("npm")
    NPM("npm", "npm"),

    /** pnpm package manager. */
    @SerialName("pnpm")
    PNPM("pnpm", "pnpm"),

    /** Yarn package manager. */
    @SerialName("yarn")
    YARN("yarn", "Yarn"),

    /** Bun package manager and runtime. */
    @SerialName("bun")
    BUN("bun", "Bun"),
}

/**
 * Operation performed by a Java run configuration.
 */
@Serializable
public enum class JavaCommand {
    /** Compile and run the configured application. */
    @SerialName("run")
    RUN,

    /** Compile and launch the application under the JVM debugger. */
    @SerialName("debug")
    DEBUG,

    /** Compile and execute Java tests. */
    @SerialName("test")
    TEST,
}

/**
 * Build tool used by a Java run configuration.
 */
@Serializable
public enum class JavaBuildTool(
    public val displayName: String,
    public val defaultExecutable: String,
) {
    /** Gradle build. */
    @SerialName("gradle")
    GRADLE("Gradle", "gradle"),

    /** Maven build. */
    @SerialName("maven")
    MAVEN("Maven", "mvn"),
}

/**
 * .NET build configuration type.
 */
@Serializable
public enum class DotNetConfigurationType(
    public val value: String,
    public val displayName: String,
) {
    /** Debug configuration. */
    @SerialName("debug")
    DEBUG("Debug", "Debug"),

    /** Release configuration. */
    @SerialName("release")
    RELEASE("Release", "Release"),
}

/**
 * Meson build type.
 */
@Serializable
public enum class MesonBuildType(
    public val value: String,
) {
    @SerialName("debug")
    DEBUG("debug"),

    @SerialName("release")
    RELEASE("release"),

    @SerialName("debugoptimized")
    DEBUG_OPTIMIZED("debugoptimized"),

    @SerialName("minsize")
    MIN_SIZE("minsize"),
}

/**
 * Poetry command type.
 */
@Serializable
public enum class PoetryCommand(
    public val value: String,
    public val displayName: String,
) {
    /** Run a script or command in the virtual environment. */
    @SerialName("run")
    RUN("run", "Run"),

    /** Install dependencies. */
    @SerialName("install")
    INSTALL("install", "Install"),

    /** Update dependencies. */
    @SerialName("update")
    UPDATE("update", "Update"),

    /** Add a dependency. */
    @SerialName("add")
    ADD("add", "Add"),

    /** Remove a dependency. */
    @SerialName("remove")
    REMOVE("remove", "Remove"),

    /** Build the package. */
    @SerialName("build")
    BUILD("build", "Build"),

    /** Show dependency tree. */
    @SerialName("show")
    SHOW("show", "Show"),

    /** Update lock file. */
    @SerialName("lock")
    LOCK("lock", "Lock"),

    /** Export to requirements.txt. */
    @SerialName("export")
    EXPORT("export", "Export"),

    /** Synchronize the environment to the lock. */
    @SerialName("sync")
    SYNC("sync", "Sync"),

    /** Validate the manifest and lock. */
    @SerialName("check")
    CHECK("check", "Check"),

    /** Open shell in virtual environment. */
    @SerialName("shell")
    SHELL("shell", "Shell"),
}

/**
 * uv command type.
 */
@Serializable
public enum class UvCommand(
    public val value: String,
    public val displayName: String,
) {
    /** Run a command in the project environment. */
    @SerialName("run")
    RUN("run", "Run"),

    /** Sync dependencies from lock file. */
    @SerialName("sync")
    SYNC("sync", "Sync"),

    /** Update lock file. */
    @SerialName("lock")
    LOCK("lock", "Lock"),

    /** Add a dependency. */
    @SerialName("add")
    ADD("add", "Add"),

    /** Remove a dependency. */
    @SerialName("remove")
    REMOVE("remove", "Remove"),

    /** Install packages (pip). */
    @SerialName("pip_install")
    PIP_INSTALL("pip install", "Pip Install"),

    /** Uninstall packages (pip). */
    @SerialName("pip_uninstall")
    PIP_UNINSTALL("pip uninstall", "Pip Uninstall"),

    /** Compile requirements. */
    @SerialName("pip_compile")
    PIP_COMPILE("pip compile", "Pip Compile"),

    /** Sync with requirements. */
    @SerialName("pip_sync")
    PIP_SYNC("pip sync", "Pip Sync"),

    /** Create virtual environment. */
    @SerialName("venv")
    VENV("venv", "Create Venv"),
}

/**
 * Task to run before launching a configuration.
 */
@Serializable
public sealed interface BeforeLaunchTask {
    /**
     * Run another configuration first.
     */
    @Serializable
    @SerialName("run_configuration")
    public data class RunConfiguration(
        val configurationId: ConfigurationId,
    ) : BeforeLaunchTask

    /**
     * Run a Gradle task.
     */
    @Serializable
    @SerialName("gradle_task")
    public data class GradleTask(
        val taskPath: String,
    ) : BeforeLaunchTask

    /**
     * Run a Poetry command.
     */
    @Serializable
    @SerialName("poetry_command")
    public data class PoetryTask(
        val command: PoetryCommand,
        val arguments: List<String> = emptyList(),
    ) : BeforeLaunchTask

    /**
     * Run a uv command.
     */
    @Serializable
    @SerialName("uv_command")
    public data class UvTask(
        val command: UvCommand,
        val arguments: List<String> = emptyList(),
    ) : BeforeLaunchTask

    /**
     * Build the project.
     */
    @Serializable
    @SerialName("build")
    public data object Build : BeforeLaunchTask

    /**
     * Run a shell command.
     */
    @Serializable
    @SerialName("shell_command")
    public data class ShellCommand(
        val command: String,
    ) : BeforeLaunchTask

    /**
     * Run cargo build.
     */
    @Serializable
    @SerialName("cargo_build")
    public data class CargoBuild(
        val profile: CargoProfileType = CargoProfileType.DEBUG,
    ) : BeforeLaunchTask

    /**
     * Run cargo clippy.
     */
    @Serializable
    @SerialName("cargo_clippy")
    public data object CargoClippy : BeforeLaunchTask

    /** Configure (when needed) and build a native CMake or Meson target. */
    @Serializable
    @SerialName("native_build")
    public data class NativeBuild(
        val buildSystem: String,
        val sourceDirectory: String? = null,
        val buildDirectory: String = "build",
        val configuration: String = "Debug",
        val target: String? = null,
        val preset: String? = null,
        val buildPreset: String? = null,
    ) : BeforeLaunchTask
}

/**
 * Cargo build profile.
 */
@Serializable
public enum class CargoProfileType(
    public val value: String,
    public val displayName: String,
) {
    /** Debug build (default, fast compile, no optimizations). */
    @SerialName("debug")
    DEBUG("debug", "Debug"),

    /** Release build (slow compile, optimized). */
    @SerialName("release")
    RELEASE("release", "Release"),
}
