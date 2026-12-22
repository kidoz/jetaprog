package su.kidoz.jetaprog.configuration.discovery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.build.dotnet.DotNetDiscovery
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.maven.mavenWrapperName
import su.kidoz.jetaprog.build.maven.readMavenModule
import su.kidoz.jetaprog.build.python.PythonBuildTool
import su.kidoz.jetaprog.build.python.PythonProjects
import su.kidoz.jetaprog.configuration.NodePackageManager
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File

/**
 * Detects project type based on files present in the project directory.
 */
public class ProjectDetector(
    private val fileSystem: FileSystem,
    pythonProjects: PythonProjects? = null,
    pythonFactory: () -> PythonProjects = { PythonProjects(fileSystem) },
    private val dotNetWorkspace: (() -> DotNetWorkspace)? = null,
) {
    private val pythonProjects by lazy { pythonProjects ?: pythonFactory() }

    /**
     * Detect all project types in the given directory.
     *
     * @param projectPath The root path to scan.
     * @return List of detected projects (a directory may contain multiple project types).
     */
    public suspend fun detectProjects(
        projectPath: String,
        includePython: Boolean = true,
    ): List<DetectedProject> {
        val detected = mutableListOf<DetectedProject>()

        // Check for Gradle project
        detectGradle(projectPath)?.let { detected.add(it) }

        // Check for Maven project
        detectMaven(projectPath)?.let { detected.add(it) }

        // Check for Cargo/Rust project
        detectCargo(projectPath)?.let { detected.add(it) }

        // Check for Meson project
        detectMeson(projectPath)?.let { detected.add(it) }

        // Check for Python projects (Poetry, UV, pyproject.toml, setup.py)
        if (includePython) detected.addAll(detectPython(projectPath))

        // Check for .NET projects (solution or project file)
        detectDotNet(projectPath)?.let { detected.add(it) }

        // Check for CMake project
        detectCMake(projectPath)?.let { detected.add(it) }

        // Check for Node.js project
        detectNodeJs(projectPath)?.let { detected.add(it) }

        // Check for Go project
        detectGo(projectPath)?.let { detected.add(it) }

        return detected
    }

    /**
     * Detect the primary project type (first detected).
     */
    public suspend fun detectPrimaryProject(projectPath: String): DetectedProject? =
        detectProjects(projectPath).firstOrNull()

    private suspend fun detectGradle(projectPath: String): DetectedProject? {
        val gradleKts = "$projectPath/build.gradle.kts"
        val gradleGroovy = "$projectPath/build.gradle"
        val settingsKts = "$projectPath/settings.gradle.kts"
        val settingsGroovy = "$projectPath/settings.gradle"

        val detectionFile =
            when {
                fileSystem.exists(gradleKts) -> gradleKts
                fileSystem.exists(gradleGroovy) -> gradleGroovy
                fileSystem.exists(settingsKts) -> settingsKts
                fileSystem.exists(settingsGroovy) -> settingsGroovy
                else -> return null
            }

        val projectName = extractGradleProjectName(projectPath)
        val buildContent = fileSystem.readText(detectionFile).getOrNull().orEmpty()
        val isJavaProject =
            fileSystem.exists("$projectPath/src/main/java") ||
                JAVA_GRADLE_PLUGIN_PATTERN.containsMatchIn(buildContent)
        val mainClass = JAVA_GRADLE_MAIN_CLASS_PATTERN.find(buildContent)?.groupValues?.get(1)
        val isRunnable = mainClass != null || JAVA_GRADLE_APPLICATION_PATTERN.containsMatchIn(buildContent)

        return DetectedProject(
            type = ProjectType.GRADLE,
            rootPath = projectPath,
            detectionFile = detectionFile,
            projectName = projectName,
            mainEntry = mainClass,
            metadata =
                buildMap {
                    if (isJavaProject) put(JAVA_PROJECT_METADATA_KEY, "true")
                    if (isRunnable) put(JAVA_RUNNABLE_METADATA_KEY, "true")
                    mainClass?.let { put(JAVA_MAIN_CLASS_METADATA_KEY, it) }
                },
        )
    }

    private suspend fun detectMaven(projectPath: String): DetectedProject? {
        val pom = "$projectPath/pom.xml"
        if (!fileSystem.exists(pom)) return null

        val content = fileSystem.readText(pom).getOrNull().orEmpty()
        val projectContent = content.replace(MAVEN_PARENT_BLOCK_PATTERN, "")
        val module = runCatching { readMavenModule(File(projectPath), content) }.getOrNull()
        val frameworkGoal = module?.runGoals()?.firstOrNull { it.endsWith(":run") }
        val projectName =
            MAVEN_ARTIFACT_PATTERN
                .find(projectContent)
                ?.groupValues
                ?.get(1)
                ?.trim()
        val mainClass =
            MAVEN_MAIN_CLASS_PATTERN
                .find(content)
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.takeUnless { it.contains('$') || module?.packaging == "pom" }
        val isJavaProject =
            fileSystem.exists("$projectPath/src/main/java") ||
                fileSystem.exists("$projectPath/src/main/kotlin") ||
                content.contains("maven-compiler-plugin") ||
                content.contains("maven.compiler.source")
        val wrapper = "$projectPath/${mavenWrapperName()}"
        val executable = if (fileSystem.exists(wrapper)) wrapper else "mvn"

        return DetectedProject(
            type = ProjectType.MAVEN,
            rootPath = projectPath,
            detectionFile = pom,
            projectName = projectName,
            mainEntry = mainClass,
            metadata =
                buildMap {
                    if (isJavaProject) put(JAVA_PROJECT_METADATA_KEY, "true")
                    if (mainClass != null || frameworkGoal != null) put(JAVA_RUNNABLE_METADATA_KEY, "true")
                    frameworkGoal?.let { put(MAVEN_GOAL_METADATA_KEY, it) }
                    mainClass?.let { put(JAVA_MAIN_CLASS_METADATA_KEY, it) }
                    put(JAVA_EXECUTABLE_METADATA_KEY, executable)
                },
        )
    }

    private suspend fun detectCargo(projectPath: String): DetectedProject? {
        val cargoToml = "$projectPath/Cargo.toml"
        if (!fileSystem.exists(cargoToml)) return null

        // Try to extract project name and binary target
        val (projectName, mainEntry) = extractCargoInfo(projectPath)

        return DetectedProject(
            type = ProjectType.CARGO,
            rootPath = projectPath,
            detectionFile = cargoToml,
            projectName = projectName,
            mainEntry = mainEntry,
        )
    }

    private suspend fun detectMeson(projectPath: String): DetectedProject? {
        val mesonBuild = "$projectPath/meson.build"
        if (!fileSystem.exists(mesonBuild)) return null

        val projectName = extractMesonProjectName(projectPath)

        return DetectedProject(
            type = ProjectType.MESON,
            rootPath = projectPath,
            detectionFile = mesonBuild,
            projectName = projectName,
        )
    }

    /** Python discovery is also used by the desktop recommendation and refresh actions. */
    public suspend fun detectPython(projectPath: String): List<DetectedProject> =
        pythonProjects.workspace(projectPath).mapNotNull { manifest ->
            if (manifest.errors.isNotEmpty()) return@mapNotNull null
            val root = manifest.project.rootPath
            val setup = fileSystem.exists("$root/setup.py")
            val main = findPythonMainEntry(root)
            if (!manifest.isProject && !setup && main == null) return@mapNotNull null
            val type =
                when (manifest.project.buildTool) {
                    PythonBuildTool.UV -> ProjectType.UV
                    PythonBuildTool.POETRY -> ProjectType.POETRY
                    else -> if (setup && !manifest.isProject) ProjectType.PYTHON_SETUP else ProjectType.PYTHON_PYPROJECT
                }
            val module = manifest.project.name.replace('-', '_')
            val metadata =
                buildMap {
                    if (module.matches(Regex("[a-zA-Z_][a-zA-Z_0-9]*"))) {
                        if (fileSystem.exists("$root/$module/__main__.py")) put("module", module)
                        if (fileSystem.exists("$root/src/$module/__main__.py")) {
                            put("module", module)
                            put("source", "$root/src")
                        }
                    }
                    if (fileSystem.exists("$root/tests") || fileSystem.exists("$root/pytest.ini") ||
                        (manifest.project.dependencies + manifest.project.devDependencies).any { it.name == "pytest" }
                    ) {
                        put("pytest", "true")
                    }
                }
            DetectedProject(
                type = type,
                rootPath = root,
                detectionFile =
                    when {
                        manifest.locked -> {
                            if (type ==
                                ProjectType.UV
                            ) {
                                "${manifest.workspaceRoot}/uv.lock"
                            } else {
                                "$root/poetry.lock"
                            }
                        }

                        manifest.isProject -> {
                            "$root/pyproject.toml"
                        }

                        setup -> {
                            "$root/setup.py"
                        }

                        else -> {
                            main.orEmpty()
                        }
                    },
                projectName = manifest.project.name.ifBlank { null },
                mainEntry = main,
                python = manifest,
                metadata = metadata,
            )
        }

    /** Return only the selected .NET entry and its eligible startup project. */
    public suspend fun detectDotNet(projectPath: String): DetectedProject? {
        val workspace = dotNetWorkspace?.invoke() ?: DotNetDiscovery(fileSystem).scan(projectPath)
        val entry = workspace.entry ?: return null
        val main = workspace.startup
        val profiles = main?.let { readDotNetLaunchProfiles(it.path) }.orEmpty()
        return DetectedProject(
            type = ProjectType.DOTNET,
            rootPath = fileSystem.parent(entry) ?: projectPath,
            detectionFile = entry,
            projectName = fileSystem.fileName(entry).substringBeforeLast('.'),
            mainEntry = main?.path,
            metadata =
                buildMap {
                    put(DOTNET_TARGET_PATH_METADATA_KEY, entry)
                    put(DOTNET_TEST_TARGET_PATH_METADATA_KEY, entry)
                    if (main != null) {
                        put(DOTNET_PROJECT_PATH_METADATA_KEY, main.path)
                        put(DOTNET_RUNNABLE_METADATA_KEY, "true")
                        main.framework?.let { put(DOTNET_TARGET_FRAMEWORK_METADATA_KEY, it) }
                        put(DOTNET_ASSEMBLY_NAME_METADATA_KEY, main.assembly)
                        put(DOTNET_SDK_METADATA_KEY, main.sdk)
                        if (profiles.isNotEmpty()) put(DOTNET_LAUNCH_PROFILES_METADATA_KEY, profiles.joinToString("\n"))
                    }
                },
        )
    }

    /**
     * Reads runnable launch profile names from `Properties/launchSettings.json` next to
     * the project file. Only `"commandName": "Project"` profiles run via `dotnet run`.
     */
    private suspend fun readDotNetLaunchProfiles(projectFilePath: String): List<String> {
        val projectDir = fileSystem.parent(projectFilePath) ?: return emptyList()
        val launchSettingsPath = "$projectDir/Properties/launchSettings.json"
        val content = fileSystem.readText(launchSettingsPath).getOrNull() ?: return emptyList()
        val root = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: return emptyList()
        val profiles =
            root["profiles"]?.let { element -> runCatching { element.jsonObject }.getOrNull() }
                ?: return emptyList()
        return profiles.mapNotNull { (name, value) ->
            val profile = runCatching { value.jsonObject }.getOrNull() ?: return@mapNotNull null
            name.takeIf { profile.stringValue("commandName").equals("Project", ignoreCase = true) }
        }
    }

    private suspend fun detectCMake(projectPath: String): DetectedProject? {
        val cmakeLists = "$projectPath/CMakeLists.txt"
        if (!fileSystem.exists(cmakeLists)) return null

        val projectName =
            fileSystem
                .readText(cmakeLists)
                .getOrNull()
                ?.let { content -> PROJECT_NAME_REGEX.find(content)?.groupValues?.get(1) }

        return DetectedProject(
            type = ProjectType.CMAKE,
            rootPath = projectPath,
            detectionFile = cmakeLists,
            projectName = projectName,
        )
    }

    private suspend fun detectNodeJs(projectPath: String): DetectedProject? {
        val packageJson = "$projectPath/package.json"
        if (!fileSystem.exists(packageJson)) return null

        val packageObject =
            fileSystem
                .readText(packageJson)
                .getOrNull()
                ?.let { content -> runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() }
        val projectName = packageObject?.stringValue("name")
        val mainEntry = packageObject?.stringValue("main")
        val scripts =
            packageObject
                ?.get("scripts")
                ?.let { scriptsElement -> runCatching { scriptsElement.jsonObject }.getOrNull() }
                .orEmpty()
        val packageManager = detectNodePackageManager(projectPath, packageObject?.stringValue("packageManager"))

        return DetectedProject(
            type = ProjectType.NODEJS,
            rootPath = projectPath,
            detectionFile = packageJson,
            projectName = projectName,
            mainEntry = mainEntry,
            metadata =
                buildMap {
                    put(NODE_PACKAGE_MANAGER_METADATA_KEY, packageManager.executable)
                    scripts.forEach { (name, command) ->
                        runCatching { command.jsonPrimitive.contentOrNull }
                            .getOrNull()
                            ?.let { put("$NODE_SCRIPT_METADATA_PREFIX$name", it) }
                    }
                },
        )
    }

    private suspend fun detectNodePackageManager(
        projectPath: String,
        declaredPackageManager: String?,
    ): NodePackageManager {
        val declaredExecutable = declaredPackageManager?.substringBefore('@')?.lowercase()
        NodePackageManager.entries
            .firstOrNull { it.executable == declaredExecutable }
            ?.let { return it }

        return when {
            fileSystem.exists("$projectPath/pnpm-lock.yaml") -> {
                NodePackageManager.PNPM
            }

            fileSystem.exists("$projectPath/yarn.lock") -> {
                NodePackageManager.YARN
            }

            fileSystem.exists("$projectPath/bun.lock") || fileSystem.exists("$projectPath/bun.lockb") -> {
                NodePackageManager.BUN
            }

            else -> {
                NodePackageManager.NPM
            }
        }
    }

    private fun JsonObject.stringValue(key: String): String? =
        get(key)?.let { element -> runCatching { element.jsonPrimitive.contentOrNull }.getOrNull() }

    private suspend fun detectGo(projectPath: String): DetectedProject? {
        val goMod = "$projectPath/go.mod"
        if (!fileSystem.exists(goMod)) return null

        val modulePath =
            fileSystem
                .readText(goMod)
                .getOrNull()
                ?.let { content -> GO_MODULE_PATTERN.find(content)?.groupValues?.get(1) }
        val mainEntry = findGoMainEntry(projectPath)

        return DetectedProject(
            type = ProjectType.GO,
            rootPath = projectPath,
            detectionFile = goMod,
            projectName = modulePath?.substringAfterLast('/'),
            mainEntry = mainEntry,
            metadata = modulePath?.let { mapOf("modulePath" to it) }.orEmpty(),
        )
    }

    private suspend fun findGoMainEntry(projectPath: String): String? {
        val entries = fileSystem.listDirectory(projectPath).getOrNull() ?: return null
        return entries
            .asSequence()
            .filter { entry -> entry.isFile && entry.name.endsWith(".go") && !entry.name.endsWith("_test.go") }
            .map { it.path }
            .firstOrNull { path ->
                fileSystem
                    .readText(path)
                    .getOrNull()
                    ?.let(GO_MAIN_PACKAGE_PATTERN::containsMatchIn) == true
            }
    }

    private suspend fun extractGradleProjectName(projectPath: String): String? {
        val settingsKts = "$projectPath/settings.gradle.kts"
        val settingsGroovy = "$projectPath/settings.gradle"

        val settingsPath =
            when {
                fileSystem.exists(settingsKts) -> settingsKts
                fileSystem.exists(settingsGroovy) -> settingsGroovy
                else -> return null
            }

        val content = fileSystem.readText(settingsPath).getOrNull() ?: return null

        // Match rootProject.name = "..." or rootProject.name = '...'
        val pattern = """rootProject\.name\s*=\s*["']([^"']+)["']""".toRegex()
        return pattern.find(content)?.groupValues?.get(1)
    }

    private suspend fun extractCargoInfo(projectPath: String): Pair<String?, String?> {
        val cargoToml = "$projectPath/Cargo.toml"
        val content = fileSystem.readText(cargoToml).getOrNull() ?: return null to null

        // Extract package name
        val namePattern = """\[package\][^\[]*name\s*=\s*["']([^"']+)["']""".toRegex(RegexOption.DOT_MATCHES_ALL)
        val projectName = namePattern.find(content)?.groupValues?.get(1)

        // Check for [[bin]] targets
        val binPattern = """\[\[bin\]\][^\[]*name\s*=\s*["']([^"']+)["']""".toRegex(RegexOption.DOT_MATCHES_ALL)
        val binName = binPattern.find(content)?.groupValues?.get(1)

        // If no explicit bin target, check for src/main.rs
        val mainEntry =
            binName ?: if (fileSystem.exists("$projectPath/src/main.rs")) {
                projectName
            } else {
                null
            }

        return projectName to mainEntry
    }

    private suspend fun extractMesonProjectName(projectPath: String): String? {
        val mesonBuild = "$projectPath/meson.build"
        val content = fileSystem.readText(mesonBuild).getOrNull() ?: return null

        // Match project('name', ...) or project("name", ...)
        val pattern = """project\s*\(\s*['"]([^'"]+)['"]""".toRegex()
        return pattern.find(content)?.groupValues?.get(1)
    }

    private suspend fun findPythonMainEntry(projectPath: String): String? {
        // Look for common Python entry points
        val candidates =
            listOf(
                "$projectPath/main.py",
                "$projectPath/app.py",
                "$projectPath/__main__.py",
                "$projectPath/src/main.py",
                "$projectPath/src/__main__.py",
            )

        return candidates.firstOrNull { fileSystem.exists(it) }
    }

    private companion object {
        val GO_MODULE_PATTERN: Regex = """(?m)^\s*module\s+(\S+)""".toRegex()
        val GO_MAIN_PACKAGE_PATTERN: Regex = """(?m)^\s*package\s+main\b""".toRegex()
        val JAVA_GRADLE_PLUGIN_PATTERN: Regex =
            """(?m)(\bjava\b|id\s*\(\s*["']java(?:-library)?["']\s*\)|id\s+["']java(?:-library)?["'])""".toRegex()
        val JAVA_GRADLE_APPLICATION_PATTERN: Regex =
            """(?m)(\bapplication\b|id\s*\(\s*["']application["']\s*\)|id\s+["']application["'])""".toRegex()
        val JAVA_GRADLE_MAIN_CLASS_PATTERN: Regex =
            """mainClass(?:\.set\s*\(|\s*=\s*)["']([^"']+)["']""".toRegex()
        val MAVEN_PARENT_BLOCK_PATTERN: Regex = """(?s)<parent\b[^>]*>.*?</parent>""".toRegex()
        val MAVEN_ARTIFACT_PATTERN: Regex = """<artifactId>\s*([^<]+)\s*</artifactId>""".toRegex()
        val MAVEN_MAIN_CLASS_PATTERN: Regex = """<mainClass>\s*([^<]+)\s*</mainClass>""".toRegex()
    }
}

/** First `project(<name> ...)` declaration in a CMakeLists.txt. */
private val PROJECT_NAME_REGEX = Regex("""\bproject\s*\(\s*([A-Za-z0-9_.+-]+)""")
