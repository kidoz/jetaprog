package su.kidoz.jetaprog.configuration.execution

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.configuration.CargoProfileType
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File

/** Explain conflicting selectors in the settings dialog and for stored launch configurations. */
public val ConfigurationSettings.cargoProblem: String?
    get() =
        when {
            this is ConfigurationSettings.CargoRun && bin != null && example != null -> {
                "Select either a binary or an example."
            }

            this is ConfigurationSettings.CargoTest &&
                listOf(lib, doc, integrationTest != null, bin != null).count { it } > 1 -> {
                "Choose one test target."
            }

            else -> {
                null
            }
        }

private fun cargo(
    project: String,
    directory: String?,
    environment: Map<String, String>,
    command: String,
    pkg: String?,
    features: List<String>,
    profile: CargoProfileType = CargoProfileType.DEBUG,
    options: MutableList<String>.() -> Unit,
): ProcessConfig =
    ProcessConfig(
        command =
            buildList {
                add("cargo")
                add(command)
                if (profile == CargoProfileType.RELEASE) add("--release")
                pkg?.let { add("--package=$it") }
                if (features.isNotEmpty()) add("--features=${features.joinToString(",")}")
                options()
            },
        workingDirectory = File(project).resolve(directory.orEmpty()).normalize().path,
        environment = environment,
    )

internal fun ConfigurationSettings.CargoBuild.cargoProcess(project: String): ProcessConfig =
    cargo(project, workingDirectory, environment, if (checkOnly) "check" else "build", packageName, features, profile) {
        if (workspace) add("--workspace")
        target?.let { add("--target=$it") }
        if (allFeatures) add("--all-features")
        if (noDefaultFeatures) add("--no-default-features")
    }

internal fun ConfigurationSettings.CargoClippy.cargoProcess(project: String): ProcessConfig =
    cargo(project, workingDirectory, environment, "clippy", packageName, features) {
        if (workspace) add("--workspace")
        if (fix) add("--fix")
        if (allTargets) add("--all-targets")
        if (denyWarnings) addAll(listOf("--", "-D", "warnings"))
    }

internal fun ConfigurationSettings.CargoRun.cargoProcess(
    project: String,
    debug: Boolean = false,
): ProcessConfig =
    cargo(project, workingDirectory, environment, if (debug) "build" else "run", packageName, features, profile) {
        cargoProblem?.let { throw IllegalArgumentException(it) }
        bin?.let { add("--bin=$it") }
        example?.let { add("--example=$it") }
        if (debug) {
            add("--message-format=json-render-diagnostics")
        } else if (programArguments.isNotEmpty()) {
            add("--")
            addAll(programArguments)
        }
    }

private fun ConfigurationSettings.CargoTest.harnessArgs(): List<String> =
    buildList {
        testName?.let { add(it) }
        if (nocapture) add("--nocapture")
        addAll(testArguments)
    }

internal fun ConfigurationSettings.CargoTest.cargoProcess(
    project: String,
    debug: Boolean = false,
): ProcessConfig =
    cargo(project, workingDirectory, environment, "test", packageName, features, profile) {
        cargoProblem?.let { throw IllegalArgumentException(it) }
        if (workspace) add("--workspace")
        bin?.let { add("--bin=$it") }
        if (lib) add("--lib")
        if (doc) add("--doc")
        integrationTest?.let { add("--test=$it") }
        if (debug) {
            require(!doc) { "Run documentation tests without the debugger." }
            add("--no-run")
            add("--message-format=json-render-diagnostics")
        } else {
            val args = harnessArgs()
            if (args.isNotEmpty()) {
                add("--")
                addAll(args)
            }
        }
    }

@Serializable
private data class Artifact(
    val reason: String,
    val executable: String? = null,
    val target: Target? = null,
    val profile: Profile? = null,
) {
    @Serializable
    data class Target(
        val kind: List<String>,
    )

    @Serializable
    data class Profile(
        val test: Boolean,
    )
}

private val cargoJson = Json { ignoreUnknownKeys = true }

internal fun cargoExecutable(
    output: String,
    tests: Boolean,
): String {
    val paths =
        output
            .lineSequence()
            .filter { it.startsWith("{") }
            .map { cargoJson.decodeFromString<Artifact>(it) }
            .filter { it.reason == "compiler-artifact" && it.executable != null }
            .filter { artifact ->
                if (tests) {
                    artifact.profile?.test == true
                } else {
                    artifact.target?.kind?.any { it == "bin" || it == "example" } == true
                }
            }.mapNotNull { it.executable }
            .distinct()
            .toList()
    check(paths.isNotEmpty()) { "Cargo produced no debuggable executable." }
    return requireNotNull(paths.singleOrNull()) {
        "Cargo built multiple executables. Select one binary, example, library or integration test."
    }
}

/** Build the selected target and resolve its actual host executable before starting a native DAP adapter. */
public suspend fun ProcessExecutor.prepareCargoDebug(
    settings: ConfigurationSettings,
    project: String,
): Result<ConfigurationSettings.Application> =
    try {
        val (build, args) =
            when (settings) {
                is ConfigurationSettings.CargoRun -> settings.cargoProcess(project, true) to settings.programArguments
                is ConfigurationSettings.CargoTest -> settings.cargoProcess(project, true) to settings.harnessArgs()
                else -> error("Choose a Cargo run or test configuration for debugging.")
            }
        val result = executeRaw(build).getOrThrow()
        check(result.isSuccess) { result.stderr.ifBlank { "Cargo build failed (${result.exitCode})" } }
        val executable = cargoExecutable(result.stdout, settings is ConfigurationSettings.CargoTest)
        Result.success(ConfigurationSettings.Application(executable, args, build.environment, build.workingDirectory))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }
