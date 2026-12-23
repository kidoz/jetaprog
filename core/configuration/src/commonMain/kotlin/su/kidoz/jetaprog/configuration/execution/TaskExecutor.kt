package su.kidoz.jetaprog.configuration.execution

import su.kidoz.jetaprog.configuration.BeforeLaunchTask
import su.kidoz.jetaprog.configuration.CargoProfileType
import su.kidoz.jetaprog.configuration.gradleCommand
import su.kidoz.jetaprog.configuration.managerProblem
import su.kidoz.jetaprog.configuration.mavenCommand
import su.kidoz.jetaprog.platform.process.ProcessExecutor

/**
 * Executes individual before-launch tasks.
 */
public class TaskExecutor(
    private val processExecutor: ProcessExecutor,
) {
    /**
     * Execute a before-launch task.
     *
     * @param task The task to execute.
     * @param workspacePath The workspace root path.
     * @return The result of the task execution.
     */
    public suspend fun execute(
        task: BeforeLaunchTask,
        workspacePath: String,
    ): TaskResult =
        when (task) {
            is BeforeLaunchTask.Build -> {
                executeBuild(workspacePath)
            }

            is BeforeLaunchTask.NativeBuild -> {
                executeNativeBuild(task, workspacePath)
            }

            is BeforeLaunchTask.GradleTask -> {
                executeGradleTask(task, workspacePath)
            }

            is BeforeLaunchTask.ShellCommand -> {
                executeShellCommand(task, workspacePath)
            }

            is BeforeLaunchTask.CargoBuild -> {
                executeCargoBuild(task, workspacePath)
            }

            is BeforeLaunchTask.CargoClippy -> {
                executeCargoClippy(workspacePath)
            }

            is BeforeLaunchTask.PoetryTask -> {
                managerProblem(task.command.value, task.arguments)?.let { TaskResult.Failure(it) }
                    ?: executePoetryTask(task, workspacePath)
            }

            is BeforeLaunchTask.UvTask -> {
                managerProblem(task.command.value, task.arguments)?.let { TaskResult.Failure(it) }
                    ?: executeUvTask(task, workspacePath)
            }

            is BeforeLaunchTask.RunConfiguration -> {
                // RunConfiguration tasks are handled by the orchestrator
                // as they require access to the configuration manager
                TaskResult.Success
            }
        }

    /**
     * Get a human-readable description of a task.
     */
    public fun getTaskDescription(task: BeforeLaunchTask): String =
        when (task) {
            is BeforeLaunchTask.Build -> "Build project"
            is BeforeLaunchTask.NativeBuild -> "Build ${task.buildSystem} ${task.target ?: "project"}"
            is BeforeLaunchTask.GradleTask -> "Run Gradle task: ${task.taskPath}"
            is BeforeLaunchTask.ShellCommand -> "Run command: ${task.command}"
            is BeforeLaunchTask.CargoBuild -> "Cargo build (${task.profile.displayName})"
            is BeforeLaunchTask.CargoClippy -> "Cargo clippy"
            is BeforeLaunchTask.PoetryTask -> "Poetry ${task.command.value}"
            is BeforeLaunchTask.UvTask -> "uv ${task.command.value}"
            is BeforeLaunchTask.RunConfiguration -> "Run configuration: ${task.configurationId.value}"
        }

    private suspend fun executeBuild(workspacePath: String): TaskResult {
        // Detect build system and run appropriate build command
        val buildFile =
            listOf(
                "build.gradle.kts",
                "build.gradle",
                "pom.xml",
                "Cargo.toml",
                "CMakeLists.txt",
                "meson.build",
                "pyproject.toml",
            ).firstOrNull { java.io.File(workspacePath, it).exists() }

        if (buildFile == "CMakeLists.txt") return executeCMakeBuild(workspacePath)

        val command =
            when (buildFile) {
                "build.gradle.kts", "build.gradle" -> {
                    listOf(gradleCommand(workspacePath), "build")
                }

                "pom.xml" -> {
                    listOf(mavenCommand(workspacePath), "package")
                }

                "Cargo.toml" -> {
                    listOf("cargo", "build")
                }

                "meson.build" -> {
                    if (!java.io.File(workspacePath, "builddir/meson-private/coredata.dat").isFile) {
                        val setup = executeCommand(listOf("meson", "setup", "builddir"), workspacePath)
                        if (setup is TaskResult.Failure) return setup
                    }
                    listOf("meson", "compile", "-C", "builddir")
                }

                "pyproject.toml" -> {
                    listOf("python", "-m", "build")
                }

                else -> {
                    return TaskResult.Failure("No supported build system found")
                }
            }

        return executeCommand(command, workspacePath)
    }

    private suspend fun executeNativeBuild(
        task: BeforeLaunchTask.NativeBuild,
        workspacePath: String,
    ): TaskResult {
        val sourceDir = task.sourceDirectory ?: workspacePath
        if (task.buildSystem.equals("meson", ignoreCase = true)) {
            val buildDir =
                java.io.File(sourceDir, task.buildDirectory).let {
                    if (it.isAbsolute) it else java.io.File(sourceDir, task.buildDirectory)
                }
            if (!java.io.File(buildDir, "meson-private/coredata.dat").isFile) {
                val setup =
                    executeCommand(
                        listOf("meson", "setup", task.buildDirectory, "--buildtype=${task.configuration.lowercase()}"),
                        sourceDir,
                    )
                if (setup is TaskResult.Failure) return setup
            }
            val compile =
                buildList {
                    add("meson")
                    add("compile")
                    add("-C")
                    add(task.buildDirectory)
                    task.target?.let { add(it) }
                }
            return executeCommand(compile, sourceDir)
        }
        if (task.preset != null) {
            val configure =
                executeCommand(
                    listOf("cmake", "--preset", task.preset, "-DCMAKE_EXPORT_COMPILE_COMMANDS=ON"),
                    sourceDir,
                )
            if (configure is TaskResult.Failure) return configure
        } else {
            val dir =
                java.io.File(task.buildDirectory).let {
                    if (it.isAbsolute) it else java.io.File(sourceDir, task.buildDirectory)
                }
            if (!java.io.File(dir, "CMakeCache.txt").isFile) {
                val configureCmd =
                    buildList {
                        addAll(listOf("cmake", "-S", sourceDir, "-B", dir.absolutePath))
                        if (NativeExecutablePaths.isNinjaAvailable()) {
                            add("-G")
                            add("Ninja")
                        }
                        add("-DCMAKE_BUILD_TYPE=${task.configuration}")
                        add("-DCMAKE_EXPORT_COMPILE_COMMANDS=ON")
                    }
                val configure = executeCommand(configureCmd, sourceDir)
                if (configure is TaskResult.Failure) return configure
            }
        }
        val build =
            buildList {
                add("cmake")
                add("--build")
                val buildPreset = task.buildPreset ?: task.preset
                if (buildPreset != null) {
                    add("--preset")
                    add(buildPreset)
                } else {
                    add(
                        java.io.File(task.buildDirectory).let {
                            if (it.isAbsolute) it.path else java.io.File(sourceDir, task.buildDirectory).absolutePath
                        },
                    )
                }
                add("--config")
                add(task.configuration)
                task.target?.let {
                    add("--target")
                    add(it)
                }
            }
        return executeCommand(build, sourceDir)
    }

    private suspend fun executeCMakeBuild(workspacePath: String): TaskResult {
        val cache = java.io.File(workspacePath, "build/CMakeCache.txt")
        if (!cache.isFile) {
            val configure =
                executeCommand(
                    listOf("cmake", "-S", workspacePath, "-B", "build", "-DCMAKE_EXPORT_COMPILE_COMMANDS=ON"),
                    workspacePath,
                )
            if (configure is TaskResult.Failure) return configure
        }
        return executeCommand(listOf("cmake", "--build", "build", "--config", "Debug"), workspacePath)
    }

    private suspend fun executeGradleTask(
        task: BeforeLaunchTask.GradleTask,
        workspacePath: String,
    ): TaskResult {
        val command = listOf(gradleCommand(workspacePath), task.taskPath)
        return executeCommand(command, workspacePath)
    }

    private suspend fun executeShellCommand(
        task: BeforeLaunchTask.ShellCommand,
        workspacePath: String,
    ): TaskResult =
        processExecutor
            .executeShell(task.command, workspacePath)
            .fold(
                onSuccess = { result ->
                    if (result.isSuccess) {
                        TaskResult.Success
                    } else {
                        TaskResult.Failure(
                            message = result.stderr.ifBlank { "Command failed with exit code ${result.exitCode}" },
                            exitCode = result.exitCode,
                        )
                    }
                },
                onFailure = { error ->
                    TaskResult.Failure(error.message ?: "Shell command failed")
                },
            )

    private suspend fun executeCargoBuild(
        task: BeforeLaunchTask.CargoBuild,
        workspacePath: String,
    ): TaskResult {
        val command =
            buildList {
                add("cargo")
                add("build")
                if (task.profile == CargoProfileType.RELEASE) {
                    add("--release")
                }
            }
        return executeCommand(command, workspacePath)
    }

    private suspend fun executeCargoClippy(workspacePath: String): TaskResult {
        val command = listOf("cargo", "clippy", "--all-targets")
        return executeCommand(command, workspacePath)
    }

    private suspend fun executePoetryTask(
        task: BeforeLaunchTask.PoetryTask,
        workspacePath: String,
    ): TaskResult {
        val command =
            buildList {
                add("poetry")
                add(task.command.value)
                addAll(task.arguments)
            }
        return executeCommand(command, workspacePath)
    }

    private suspend fun executeUvTask(
        task: BeforeLaunchTask.UvTask,
        workspacePath: String,
    ): TaskResult {
        val command =
            buildList {
                add("uv")
                task.command.value
                    .split(" ")
                    .forEach { add(it) }
                addAll(task.arguments)
            }
        return executeCommand(command, workspacePath)
    }

    private suspend fun executeCommand(
        command: List<String>,
        workspacePath: String,
    ): TaskResult =
        processExecutor
            .execute(command, workspacePath)
            .fold(
                onSuccess = { result ->
                    if (result.isSuccess) {
                        TaskResult.Success
                    } else {
                        TaskResult.Failure(
                            message = result.stderr.ifBlank { "Command failed with exit code ${result.exitCode}" },
                            exitCode = result.exitCode,
                        )
                    }
                },
                onFailure = { error ->
                    TaskResult.Failure(error.message ?: "Command execution failed")
                },
            )
}
