package su.kidoz.jetaprog.app.remote

import su.kidoz.jetaprog.app.launchProblem
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.execution.ExecutionOrchestrator
import java.io.File

/** The exact, single-line command reviewed in the dialog and passed to the remote POSIX shell. */
internal class RemoteCommand(
    val label: String,
    val directory: String,
    val arguments: List<String>,
    val agent: RemoteAgent? = null,
) {
    val preview: String

    init {
        require(directory.startsWith('/') && arguments.isNotEmpty() && arguments.first().isNotBlank()) {
            "Choose a command and an absolute remote directory."
        }
        require(!arguments.first().startsWith('-')) { "Enter an executable name or path." }
        require((arguments + directory + label).none { arg -> arg.any { it.isISOControl() } }) {
            "Remote arguments must be single lines without control characters."
        }
        preview = "cd ${directory.quoted()} && exec " + arguments.joinToString(" ") { it.quoted() }
    }
}

internal enum class RemoteBuild(
    val label: String,
    val arguments: List<String>,
) {
    WRAPPER("Gradle wrapper", listOf("./gradlew", "build")),
    GRADLE("Gradle", listOf("gradle", "build")),
    MAVEN_WRAPPER("Maven wrapper", listOf("./mvnw", "package")),
    MAVEN("Maven", listOf("mvn", "package")),
    NPM("npm", listOf("npm", "run", "build")),
    CARGO("Cargo", listOf("cargo", "build")),
    GO("Go", listOf("go", "build", "./...")),
    DOTNET(".NET", listOf("dotnet", "build")),
    CMAKE("CMake", listOf("cmake", "--build", "build")),
    MAKE("Make", listOf("make")),
}

internal enum class RemoteAgent(
    val label: String,
    val executable: String,
) {
    CODEX("Codex", "codex"),
    CLAUDE("Claude Code", "claude"),
    GEMINI("Gemini CLI", "gemini"),
    GROK("Grok", "grok"),
    KIMI("Kimi", "kimi"),
    CUSTOM("Other CLI", ""),
}

internal fun RemoteAgent.command(
    target: SshEndpoint,
    executable: String,
): RemoteCommand {
    require(
        executable.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9._-]*")) ||
            (executable.startsWith('/') && !executable.endsWith('/')),
    ) {
        "Enter the remote executable name or absolute path without arguments."
    }
    return RemoteCommand(label, target.folder, listOf(executable), agent = this)
}

private class WorkspacePaths(
    local: String,
    target: SshEndpoint,
) {
    private val root = File(local).absoluteFile.normalize()
    private val remote = target.folder.trimEnd('/')

    fun directory(value: String?): String {
        val path = root.resolve(value.orEmpty()).normalize()
        require(path.startsWith(root)) { "Choose a working directory inside the local copy." }
        val suffix = path.relativeTo(root).invariantSeparatorsPath
        return if (suffix.isEmpty()) remote else "$remote/$suffix"
    }

    // Only remap whole paths or the value of an option. Other arguments are literal data.
    fun argument(value: String): String {
        val index = if (value.startsWith("-") && '=' in value) value.indexOf('=') + 1 else 0
        val path = value.substring(index)
        val mapped = if (File(path).isAbsolute && File(path).startsWith(root)) directory(path) else path
        return value.take(index) + mapped
    }
}

internal fun ExecutionOrchestrator.remoteCommand(
    config: RunConfiguration,
    local: String,
    target: SshEndpoint,
): RemoteCommand {
    config.launchProblem?.let { throw IllegalArgumentException(it) }
    require(config.beforeLaunch.isEmpty()) {
        "Before-launch tasks require a local run. Choose a standalone configuration."
    }
    val settings = config.settings
    require(settings !is ConfigurationSettings.Python || settings.envFile.isNullOrBlank()) {
        "Remove the local Python environment file before running over SSH."
    }
    require(settings !is ConfigurationSettings.ShellScript || settings.isFile) {
        "Choose a script file. Inline shell scripts are local only."
    }
    val process =
        requireNotNull(portableProcess(config.settings, local)) {
            "This configuration needs local IDE services. Choose another configuration."
        }
    require(process.environment.isEmpty() && process.unsetEnvironment.isEmpty()) {
        "This configuration changes the environment. Configure variables on the host instead."
    }
    val paths = WorkspacePaths(local, target)
    return RemoteCommand(config.name, paths.directory(process.workingDirectory), process.command.map(paths::argument))
}
