package su.kidoz.jetaprog.configuration.discovery

import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.GoCommand
import su.kidoz.jetaprog.configuration.GoDebugMode
import su.kidoz.jetaprog.configuration.JavaBuildTool
import su.kidoz.jetaprog.configuration.JavaCommand
import su.kidoz.jetaprog.configuration.NodePackageManager
import su.kidoz.jetaprog.configuration.PoetryCommand
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.UvCommand

/**
 * Creates run configurations based on detected projects.
 */
public class ConfigurationDiscovery(
    private val projectDetector: ProjectDetector,
    private val nativeTargets: NativeTargetCatalog? = null,
) {
    /**
     * Discover and create configurations for a project.
     *
     * @param projectPath The root path of the project.
     * @param existingNames Names of existing configurations to avoid duplicates.
     * @return List of recommended configurations to create.
     */
    public suspend fun discoverConfigurations(
        projectPath: String,
        existingNames: Set<String> = emptySet(),
        includePython: Boolean = true,
    ): List<RunConfiguration> {
        val detectedProjects = projectDetector.detectProjects(projectPath, includePython)
        val configurations = mutableListOf<RunConfiguration>()

        for (project in detectedProjects) {
            val projectConfigs = createConfigurationsForProject(project, existingNames)
            configurations.addAll(projectConfigs)
        }

        if (nativeTargets != null &&
            detectedProjects.any { it.type == ProjectType.CMAKE || it.type == ProjectType.MESON }
        ) {
            val names = (existingNames + configurations.map { it.name }).toMutableSet()
            configurations += nativeTargets.discover(projectPath, names)
        }

        return configurations
    }

    /**
     * Create configurations for a specific detected project.
     */
    public fun createConfigurationsForProject(
        project: DetectedProject,
        existingNames: Set<String> = emptySet(),
    ): List<RunConfiguration> =
        when (project.type) {
            ProjectType.GRADLE -> {
                if (project.metadata[JAVA_PROJECT_METADATA_KEY] == "true") {
                    createJavaConfigurations(project, existingNames, JavaBuildTool.GRADLE)
                } else {
                    createGradleConfigurations(project, existingNames)
                }
            }

            ProjectType.MAVEN -> {
                createJavaConfigurations(project, existingNames, JavaBuildTool.MAVEN)
            }

            ProjectType.CARGO -> {
                createCargoConfigurations(project, existingNames)
            }

            ProjectType.MESON -> {
                createMesonConfigurations(project, existingNames)
            }

            ProjectType.DOTNET -> {
                createDotNetConfigurations(project, existingNames)
            }

            ProjectType.UV,
            ProjectType.POETRY,
            ProjectType.PYTHON_PYPROJECT,
            ProjectType.PYTHON_SETUP,
            -> {
                createPythonConfigurations(project, existingNames)
            }

            ProjectType.CMAKE -> {
                createCMakeConfigurations(project, existingNames)
            }

            ProjectType.NODEJS -> {
                createNodeConfigurations(project, existingNames)
            }

            ProjectType.GO -> {
                createGoConfigurations(project, existingNames)
            }

            ProjectType.UNKNOWN -> {
                emptyList()
            }
        }

    private fun createGradleConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
    ): List<RunConfiguration> {
        val configs = mutableListOf<RunConfiguration>()
        val baseName = project.projectName ?: "Gradle"

        // Create build configuration
        val buildName = "$baseName Build"
        if (buildName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = buildName,
                    type = ConfigurationType.GRADLE,
                    isTemporary = false,
                    settings = ConfigurationSettings.Gradle(taskPath = "build"),
                ),
            )
        }

        // Create run configuration if application plugin is likely used
        val runName = "$baseName Run"
        if (runName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = runName,
                    type = ConfigurationType.GRADLE,
                    isTemporary = true,
                    settings = ConfigurationSettings.Gradle(taskPath = "run"),
                ),
            )
        }

        // Create test configuration
        val testName = "$baseName Test"
        if (testName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = testName,
                    type = ConfigurationType.GRADLE,
                    isTemporary = true,
                    settings = ConfigurationSettings.Gradle(taskPath = "test"),
                ),
            )
        }

        return configs
    }

    private fun createJavaConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
        buildTool: JavaBuildTool,
    ): List<RunConfiguration> {
        if (project.metadata[JAVA_PROJECT_METADATA_KEY] != "true") return emptyList()

        val configs = mutableListOf<RunConfiguration>()
        val baseName = project.projectName ?: "Java"
        val executable = project.metadata[JAVA_EXECUTABLE_METADATA_KEY]
        val mainClass = project.metadata[JAVA_MAIN_CLASS_METADATA_KEY]
        val isRunnable = project.metadata[JAVA_RUNNABLE_METADATA_KEY] == "true"

        if (isRunnable) {
            addJavaConfiguration(
                target = configs,
                existingNames = existingNames,
                name = "$baseName Run",
                type = ConfigurationType.JAVA_RUN,
                command = JavaCommand.RUN,
                buildTool = buildTool,
                task = project.metadata[MAVEN_GOAL_METADATA_KEY] ?: buildTool.runTask,
                executable = executable,
                mainClass = mainClass,
                workingDirectory = project.rootPath,
                isTemporary = false,
            )
            addJavaConfiguration(
                target = configs,
                existingNames = existingNames,
                name = "$baseName Debug",
                type = ConfigurationType.JAVA_DEBUG,
                command = JavaCommand.DEBUG,
                buildTool = buildTool,
                task = project.metadata[MAVEN_GOAL_METADATA_KEY] ?: buildTool.runTask,
                executable = executable,
                mainClass = mainClass,
                workingDirectory = project.rootPath,
                isTemporary = true,
            )
        }

        addJavaConfiguration(
            target = configs,
            existingNames = existingNames,
            name = "$baseName Test",
            type = ConfigurationType.JAVA_TEST,
            command = JavaCommand.TEST,
            buildTool = buildTool,
            task = "test",
            executable = executable,
            mainClass = mainClass,
            workingDirectory = project.rootPath,
            isTemporary = true,
        )

        return configs
    }

    private fun addJavaConfiguration(
        target: MutableList<RunConfiguration>,
        existingNames: Set<String>,
        name: String,
        type: ConfigurationType,
        command: JavaCommand,
        buildTool: JavaBuildTool,
        task: String,
        executable: String?,
        mainClass: String?,
        workingDirectory: String,
        isTemporary: Boolean,
    ) {
        if (name in existingNames) return
        target.add(
            RunConfiguration(
                id = ConfigurationId.generate(),
                name = name,
                type = type,
                isTemporary = isTemporary,
                settings =
                    ConfigurationSettings.Java(
                        command = command,
                        buildTool = buildTool,
                        task = task,
                        executable = executable,
                        mainClass = mainClass,
                        workingDirectory = workingDirectory,
                    ),
            ),
        )
    }

    private val JavaBuildTool.runTask: String
        get() = if (this == JavaBuildTool.GRADLE) "run" else "compile exec:java"

    private fun createCargoConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
    ): List<RunConfiguration> {
        val configs = mutableListOf<RunConfiguration>()
        val baseName = project.projectName ?: "Cargo"

        // Create cargo build configuration
        val buildName = "$baseName Build"
        if (buildName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = buildName,
                    type = ConfigurationType.CARGO_BUILD,
                    isTemporary = false,
                    settings =
                        ConfigurationSettings.CargoBuild(
                            workingDirectory = project.rootPath,
                        ),
                ),
            )
        }

        // Create cargo run configuration if there's a binary target
        if (project.mainEntry != null) {
            val runName = "$baseName Run"
            if (runName !in existingNames) {
                configs.add(
                    RunConfiguration(
                        id = ConfigurationId.generate(),
                        name = runName,
                        type = ConfigurationType.CARGO_RUN,
                        isTemporary = false,
                        settings =
                            ConfigurationSettings.CargoRun(
                                workingDirectory = project.rootPath,
                            ),
                    ),
                )
            }
        }

        // Create cargo test configuration
        val testName = "$baseName Test"
        if (testName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = testName,
                    type = ConfigurationType.CARGO_TEST,
                    isTemporary = true,
                    settings =
                        ConfigurationSettings.CargoTest(
                            workingDirectory = project.rootPath,
                        ),
                ),
            )
        }

        // Create cargo clippy configuration
        val clippyName = "$baseName Clippy"
        if (clippyName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = clippyName,
                    type = ConfigurationType.CARGO_CLIPPY,
                    isTemporary = true,
                    settings =
                        ConfigurationSettings.CargoClippy(
                            workingDirectory = project.rootPath,
                        ),
                ),
            )
        }

        return configs
    }

    private fun createGoConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
    ): List<RunConfiguration> {
        val configs = mutableListOf<RunConfiguration>()
        val baseName = project.projectName ?: "Go"

        val buildName = "$baseName Build"
        if (buildName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = buildName,
                    type = ConfigurationType.GO_BUILD,
                    isTemporary = false,
                    settings =
                        ConfigurationSettings.Go(
                            command = GoCommand.BUILD,
                            packagePattern = "./...",
                            workingDirectory = project.rootPath,
                        ),
                ),
            )
        }

        if (project.mainEntry != null) {
            val runName = "$baseName Run"
            if (runName !in existingNames) {
                configs.add(
                    RunConfiguration(
                        id = ConfigurationId.generate(),
                        name = runName,
                        type = ConfigurationType.GO_RUN,
                        isTemporary = false,
                        settings =
                            ConfigurationSettings.Go(
                                command = GoCommand.RUN,
                                workingDirectory = project.rootPath,
                            ),
                    ),
                )
            }

            val debugName = "$baseName Debug"
            if (debugName !in existingNames) {
                configs.add(
                    RunConfiguration(
                        id = ConfigurationId.generate(),
                        name = debugName,
                        type = ConfigurationType.GO_DEBUG,
                        isTemporary = false,
                        settings =
                            ConfigurationSettings.GoDebug(
                                mode = GoDebugMode.DEBUG,
                                program = ".",
                                workingDirectory = project.rootPath,
                            ),
                    ),
                )
            }
        }

        val testName = "$baseName Test"
        if (testName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = testName,
                    type = ConfigurationType.GO_TEST,
                    isTemporary = true,
                    settings =
                        ConfigurationSettings.Go(
                            command = GoCommand.TEST,
                            packagePattern = "./...",
                            arguments = listOf("-json"),
                            workingDirectory = project.rootPath,
                        ),
                ),
            )
        }

        return configs
    }

    private fun createNodeConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
    ): List<RunConfiguration> {
        val configs = mutableListOf<RunConfiguration>()
        val baseName = project.projectName ?: "Node.js"
        val packageManager =
            project.metadata[NODE_PACKAGE_MANAGER_METADATA_KEY]
                ?.let { executable -> NodePackageManager.entries.firstOrNull { it.executable == executable } }
                ?: NodePackageManager.NPM
        val scripts =
            project.metadata.keys
                .filter { it.startsWith(NODE_SCRIPT_METADATA_PREFIX) }
                .mapTo(mutableSetOf()) { it.removePrefix(NODE_SCRIPT_METADATA_PREFIX) }

        val runScript = listOf("start", "dev", "serve").firstOrNull { it in scripts }
        if (runScript != null) {
            addNodeConfiguration(
                target = configs,
                existingNames = existingNames,
                name = "$baseName Run",
                type = ConfigurationType.NODE_RUN,
                packageManager = packageManager,
                script = runScript,
                workingDirectory = project.rootPath,
                isTemporary = false,
            )
        }

        if ("build" in scripts) {
            addNodeConfiguration(
                target = configs,
                existingNames = existingNames,
                name = "$baseName Build",
                type = ConfigurationType.NODE_BUILD,
                packageManager = packageManager,
                script = "build",
                workingDirectory = project.rootPath,
                isTemporary = false,
            )
        }

        if ("test" in scripts) {
            addNodeConfiguration(
                target = configs,
                existingNames = existingNames,
                name = "$baseName Test",
                type = ConfigurationType.NODE_TEST,
                packageManager = packageManager,
                script = "test",
                workingDirectory = project.rootPath,
                isTemporary = true,
            )
        }

        return configs
    }

    private fun addNodeConfiguration(
        target: MutableList<RunConfiguration>,
        existingNames: Set<String>,
        name: String,
        type: ConfigurationType,
        packageManager: NodePackageManager,
        script: String,
        workingDirectory: String,
        isTemporary: Boolean,
    ) {
        if (name in existingNames) return
        target.add(
            RunConfiguration(
                id = ConfigurationId.generate(),
                name = name,
                type = type,
                isTemporary = isTemporary,
                settings =
                    ConfigurationSettings.Node(
                        packageManager = packageManager,
                        script = script,
                        workingDirectory = workingDirectory,
                    ),
            ),
        )
    }

    private fun createCMakeConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
    ): List<RunConfiguration> {
        val configs = mutableListOf<RunConfiguration>()
        val baseName = project.projectName ?: "CMake"

        val buildName = "$baseName Build"
        if (buildName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = buildName,
                    type = ConfigurationType.CMAKE_BUILD,
                    isTemporary = false,
                    settings =
                        ConfigurationSettings.CMakeBuild(
                            buildDirectory = "build",
                        ),
                ),
            )
        }

        return configs
    }

    private fun createMesonConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
    ): List<RunConfiguration> {
        val configs = mutableListOf<RunConfiguration>()
        val baseName = project.projectName ?: "Meson"

        // Create meson build configuration
        val buildName = "$baseName Build"
        if (buildName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = buildName,
                    type = ConfigurationType.MESON_BUILD,
                    isTemporary = false,
                    settings =
                        ConfigurationSettings.MesonBuild(
                            buildDirectory = "builddir",
                        ),
                ),
            )
        }

        return configs
    }

    /** Recompute the transient actions for the current .NET selection. */
    public suspend fun dotNetConfigurations(root: String): List<RunConfiguration> =
        projectDetector.detectDotNet(root)?.let { createDotNetConfigurations(it, emptySet()) }.orEmpty()

    private fun createDotNetConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
    ): List<RunConfiguration> {
        val configs = mutableListOf<RunConfiguration>()
        val baseName = project.projectName ?: ".NET"
        val targetPath = project.metadata[DOTNET_TARGET_PATH_METADATA_KEY] ?: project.detectionFile
        val testTargetPath = project.metadata[DOTNET_TEST_TARGET_PATH_METADATA_KEY] ?: targetPath
        val projectPath = project.metadata[DOTNET_PROJECT_PATH_METADATA_KEY] ?: project.mainEntry
        val isRunnable = project.metadata[DOTNET_RUNNABLE_METADATA_KEY] == "true"
        val targetFramework = project.metadata[DOTNET_TARGET_FRAMEWORK_METADATA_KEY]
        val assemblyName = project.metadata[DOTNET_ASSEMBLY_NAME_METADATA_KEY]

        val buildName = "$baseName Build"
        if (buildName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = buildName,
                    type = ConfigurationType.DOTNET_BUILD,
                    isTemporary = false,
                    settings =
                        ConfigurationSettings.DotNetBuild(
                            targetPath = targetPath,
                            workingDirectory = project.rootPath,
                        ),
                ),
            )
        }

        if (projectPath != null && isRunnable) {
            val runName = "$baseName Run"
            if (runName !in existingNames) {
                configs.add(
                    RunConfiguration(
                        id = ConfigurationId.generate(),
                        name = runName,
                        type = ConfigurationType.DOTNET_RUN,
                        isTemporary = false,
                        settings =
                            ConfigurationSettings.DotNetRun(
                                targetFramework = targetFramework,
                                projectPath = projectPath,
                                workingDirectory = project.rootPath,
                            ),
                    ),
                )
            }

            // One configuration per launchSettings.json profile (ASP.NET Core projects)
            val launchProfiles =
                project.metadata[DOTNET_LAUNCH_PROFILES_METADATA_KEY]
                    ?.split('\n')
                    ?.filter { it.isNotBlank() }
                    .orEmpty()
            for (profile in launchProfiles) {
                val profileName = "$baseName Run ($profile)"
                if (profileName in existingNames) continue
                configs.add(
                    RunConfiguration(
                        id = ConfigurationId.generate(),
                        name = profileName,
                        type = ConfigurationType.DOTNET_RUN,
                        isTemporary = false,
                        settings =
                            ConfigurationSettings.DotNetRun(
                                targetFramework = targetFramework,
                                projectPath = projectPath,
                                workingDirectory = project.rootPath,
                                launchProfile = profile,
                            ),
                    ),
                )
            }

            val debugName = "$baseName Debug"
            if (debugName !in existingNames) {
                configs.add(
                    RunConfiguration(
                        id = ConfigurationId.generate(),
                        name = debugName,
                        type = ConfigurationType.DOTNET_DEBUG,
                        isTemporary = false,
                        settings =
                            ConfigurationSettings.DotNetDebug(
                                projectPath = projectPath,
                                targetFramework = targetFramework,
                                assemblyName = assemblyName,
                                workingDirectory = project.rootPath,
                            ),
                    ),
                )
            }
        }

        val testName = "$baseName Test"
        if (testName !in existingNames) {
            configs.add(
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = testName,
                    type = ConfigurationType.DOTNET_TEST,
                    isTemporary = true,
                    settings =
                        ConfigurationSettings.DotNetTest(
                            targetPath = testTargetPath,
                            workingDirectory = project.rootPath,
                        ),
                ),
            )
        }

        return configs.map { config ->
            val owner =
                if (config.settings is ConfigurationSettings.DotNetRun ||
                    config.settings is ConfigurationSettings.DotNetDebug
                ) {
                    "$projectPath:$targetFramework"
                } else {
                    ""
                }
            config.copy(id = ConfigurationId("dotnet:$targetPath:$owner:${config.name}"))
        }
    }

    /** Refreshes only Python targets, leaving other project types unchanged. */
    public suspend fun pythonConfigurations(
        root: String,
        existing: Set<String> = emptySet(),
    ): List<RunConfiguration> = projectDetector.detectPython(root).flatMap { createPythonConfigurations(it, existing) }

    private fun createPythonConfigurations(
        project: DetectedProject,
        existingNames: Set<String>,
    ): List<RunConfiguration> =
        buildList {
            val root = project.rootPath
            val manifest = project.python
            val base = project.projectName ?: "Python"
            val options =
                buildList {
                    if (manifest?.locked == true) add("--locked")
                    manifest?.member?.let { addAll(listOf("--package", it)) }
                }

            fun target(
                label: String,
                settings: ConfigurationSettings,
            ) {
                val name = "$base $label"
                if (name in existingNames || any { it.name == name }) return
                val type =
                    when (settings) {
                        is ConfigurationSettings.Uv -> ConfigurationType.UV
                        is ConfigurationSettings.Poetry -> ConfigurationType.POETRY
                        else -> ConfigurationType.PYTHON
                    }
                add(
                    RunConfiguration(
                        id = ConfigurationId("python:$root:$label"),
                        name = name,
                        type = type,
                        settings = settings,
                        storeAsProjectFile = false,
                    ),
                )
            }

            fun run(
                label: String,
                args: List<String>,
                direct: ConfigurationSettings.Python,
            ) {
                val settings =
                    when (project.type) {
                        ProjectType.UV -> {
                            ConfigurationSettings.Uv(
                                UvCommand.RUN,
                                options + args,
                                workingDirectory = root,
                            )
                        }

                        ProjectType.POETRY -> {
                            ConfigurationSettings.Poetry(
                                PoetryCommand.RUN,
                                args,
                                workingDirectory = root,
                            )
                        }

                        else -> {
                            direct
                        }
                    }
                target(label, settings)
            }

            project.mainEntry?.let { path ->
                run("Run", listOf("python", path), ConfigurationSettings.Python(path, workingDirectory = root))
            }
            project.metadata["module"]?.let { module ->
                target(
                    "Run -m $module",
                    ConfigurationSettings.Python(
                        scriptPath = "",
                        module = module,
                        workingDirectory = root,
                        pythonPath = listOfNotNull(project.metadata["source"]),
                    ),
                )
            }
            for (script in manifest?.project?.scripts.orEmpty()) {
                if (script.name.startsWith("-") || script.name.isBlank() || manifest?.packageMode == false) continue
                run(
                    "Run ${script.name}",
                    listOf(script.name),
                    ConfigurationSettings.Python(
                        scriptPath = "",
                        consoleScript = script.name,
                        workingDirectory = root,
                    ),
                )
            }
            if ("pytest" in project.metadata) {
                target("pytest", ConfigurationSettings.Python("", module = "pytest", workingDirectory = root))
            }
            if (project.type == ProjectType.UV) {
                target("Sync", ConfigurationSettings.Uv(UvCommand.SYNC, options, workingDirectory = root))
            }
            if (project.type == ProjectType.POETRY) {
                target("Install", ConfigurationSettings.Poetry(PoetryCommand.INSTALL, workingDirectory = root))
            }
        }
}
