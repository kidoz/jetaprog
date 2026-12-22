package su.kidoz.jetaprog.app.maven

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.gradle.GradleTrust
import su.kidoz.jetaprog.build.maven.MavenCli
import su.kidoz.jetaprog.build.maven.MavenModule
import su.kidoz.jetaprog.build.maven.MavenOptions
import su.kidoz.jetaprog.build.maven.MavenProject
import su.kidoz.jetaprog.build.maven.PomEdit
import su.kidoz.jetaprog.build.maven.previewDependency
import su.kidoz.jetaprog.build.maven.readMavenModule
import su.kidoz.jetaprog.build.maven.readMavenProject
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.JavaBuildTool
import su.kidoz.jetaprog.configuration.JavaCommand
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.SpringBootSettings
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File

internal data class MavenState(
    val visible: Boolean = false,
    val busy: Boolean = false,
    val options: MavenOptions = MavenOptions(),
    val project: MavenProject? = null,
    val selected: File? = null,
    val stale: Boolean = false,
    val status: String = "",
    val output: List<String> = emptyList(),
    val preview: PomEdit? = null,
    val changes: Map<File, List<String>> = emptyMap(),
) {
    val resolved: MavenProject?
        get() = project?.takeIf { !stale && it.modules.any { module -> module.tree != null } }

    val module: MavenModule? get() = project?.modules?.firstOrNull { it.directory == selected }
}

internal class ProjectMaven(
    private val scope: CoroutineScope,
    workspace: String,
    private val executor: ProcessExecutor,
    approve: suspend () -> Boolean,
    private val refreshed: () -> Unit,
    private val edited: (String) -> Unit,
    private val dirty: (File) -> Boolean,
    private val saveBeforeBuild: suspend () -> Boolean = { true },
) {
    val root = File(workspace).canonicalFile
    private val trust = GradleTrust(root.path, approve)
    private val mutable = MutableStateFlow(MavenState())
    val state = mutable.asStateFlow()
    private var job: Job? = null

    suspend fun requireTrust() {
        check(trust.allowed(root.path)) { "Maven is disabled. Reopen this project to review build permissions." }
    }

    suspend fun prepareBoot(
        config: RunConfiguration,
        settings: SpringBootSettings,
        debug: Boolean,
        classpath: suspend () -> List<String>,
    ): RunConfiguration =
        withContext(Dispatchers.IO) {
            if (settings.useGradleTask) return@withContext config
            val dir = root.resolve(settings.modulePath).canonicalFile
            if (!dir.resolve("pom.xml").isFile) {
                return@withContext config.copy(settings = settings.copy(runtimeClasspath = classpath()))
            }
            require(dir.toPath().startsWith(root.toPath())) { "Select a module inside the project." }
            requireTrust()
            val module =
                state.value.resolved
                    ?.modules
                    ?.firstOrNull { it.directory == dir } ?: readMavenModule(dir)
            val launch =
                module.launch(
                    root,
                    state.value.options,
                    "spring-boot:run",
                    settings.activeProfiles.joinToString(","),
                    settings.mainClass,
                    debug,
                )
            val target = launch.settings as ConfigurationSettings.Java
            val arguments =
                buildList {
                    if (settings.serverPort > 0) add("--server.port=${settings.serverPort}")
                    settings.configFile?.let { add("--spring.config.location=$it") }
                    settings.springProperties.forEach { (key, value) -> add("--$key=$value") }
                    if (settings.programArguments.isNotBlank()) add(settings.programArguments)
                }
            config.copy(
                settings =
                    target.copy(
                        programArguments = arguments,
                        jvmArguments =
                            listOf(
                                settings.vmOptions,
                                if (debug) "" else settings.buildDebugArgs(),
                            ).filter(String::isNotBlank),
                        environment = settings.environment,
                        workingDirectory = settings.workingDirectory ?: dir.path,
                    ),
            )
        }

    fun open() {
        mutable.update { it.copy(visible = true) }
        if (state.value.project != null) return
        work("Reading local POMs") {
            val model = readMavenProject(root)
            mutable.update {
                it.copy(
                    project = model,
                    selected = root,
                    status = "Local declarations · Sync to resolve",
                )
            }
        }
    }

    fun close() {
        mutable.update { it.copy(visible = false, preview = null) }
    }

    fun select(module: MavenModule) {
        mutable.update { it.copy(selected = module.directory, preview = null) }
    }

    fun configure(options: MavenOptions) {
        val current = state.value
        mutable.update { it.copy(options = options, stale = it.project != null, preview = null) }
        if (current.project != null && !current.stale) refreshed()
    }

    fun invalidate(path: File) {
        if (path.name == "pom.xml" || path.name in inputs ||
            path.absoluteFile.normalize() == root.resolve(state.value.options.settings).normalize()
        ) {
            if (state.value.project == null || state.value.stale) return
            mutable.update { it.copy(stale = true, preview = null) }
            refreshed()
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun sync() = work("Syncing Maven") { importModel() }

    fun compileAndSync() =
        work("Compiling reactor and syncing Maven") {
            check(saveBeforeBuild()) { "Build cancelled" }
            importModel(compile = true)
        }

    fun build(goals: String) =
        work("Running $goals") {
            requireTrust()
            val args = goals.trim().split(Regex("\\s+"))
            require(args.all { it.matches(Regex("[A-Za-z0-9_.:+-]+")) && !it.startsWith('-') }) {
                "Enter lifecycle phases or plugin goals separated by spaces."
            }
            check(saveBeforeBuild()) { "Build cancelled" }
            val selection = state.value.selected ?: root
            val code = cli().run(args, selection)
            mutable.update { it.copy(status = "Maven exited with code $code") }
        }

    fun preview(
        coordinate: String,
        remove: Boolean,
    ) = work("Reading declaration") {
        val change = requireNotNull(state.value.module).previewDependency(coordinate, remove)
        mutable.update { it.copy(preview = change, status = "Review ${change.file.path}") }
    }

    fun discardPreview() {
        mutable.update { it.copy(preview = null, status = "") }
    }

    fun applyPreview() =
        work("Updating POM") {
            val change = requireNotNull(state.value.preview)
            requireTrust()
            check(!dirty(change.file)) { "Save the POM in the editor first." }
            change.apply()
            edited(change.file.path)
            mutable.update { it.copy(preview = null, stale = true, status = "Saved. Syncing Maven") }
            importModel()
        }

    private fun cli() =
        MavenCli(executor, root, state.value.options) { line ->
            mutable.update { it.copy(output = it.output.takeLast(399) + line.take(4096)) }
        }

    private suspend fun importModel(compile: Boolean = false) {
        require(root.resolve("pom.xml").isFile) { "Open a Maven project containing pom.xml." }
        requireTrust()
        val result =
            try {
                cli().sync(compile)
            } catch (failure: Exception) {
                mutable.update { it.copy(stale = it.project != null) }
                refreshed()
                throw failure
            }
        mutable.update { current ->
            val selected = current.selected?.takeIf { path -> result.modules.any { it.directory == path } } ?: root
            val partial = result.problems.isNotEmpty()
            val old = current.project
            val keep =
                partial && old != null && old.modules.any { it.tree != null } && result.modules.all { it.tree == null }
            current.copy(
                changes = if (keep) current.changes else result.changesFrom(old),
                project = if (keep) old else result,
                selected = if (keep) current.selected else selected,
                stale = keep,
                status = result.problems.joinToString(" · ").ifEmpty { "Synced ${result.modules.size} modules" },
                preview = null,
            )
        }
        refreshed()
    }

    private fun work(
        message: String,
        action: suspend () -> Unit,
    ) {
        if (job?.isActive == true) return
        mutable.update { it.copy(busy = true, status = message, output = emptyList()) }
        job =
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { action() }
                } catch (cancelled: CancellationException) {
                    mutable.update { it.copy(status = "Cancelled") }
                    throw cancelled
                } catch (failure: Exception) {
                    mutable.update { it.copy(status = failure.message ?: "Maven failed") }
                } finally {
                    mutable.update { it.copy(busy = false) }
                }
            }
    }

    private companion object {
        val inputs =
            setOf("maven.config", "jvm.config", "extensions.xml", "maven-wrapper.properties", "mvnw", "mvnw.cmd")
    }
}

private fun MavenProject.changesFrom(previous: MavenProject?): Map<File, List<String>> {
    fun MavenModule.entries() = dependencies.map { "${it.id}:${it.version} (${it.scope})" }.toSet()

    val old = previous?.modules?.associateBy { it.directory } ?: return emptyMap()
    return modules.associate { module ->
        val before = old[module.directory]
        val changes =
            if (module.tree == null || before?.tree == null) {
                emptyList()
            } else {
                val current = module.entries()
                val prior = before.entries()
                (current - prior).map { "+ $it" } + (prior - current).map { "- $it" }
            }
        module.directory to changes
    }
}

internal fun MavenModule.launch(
    root: File,
    options: MavenOptions,
    goal: String,
    active: String,
    main: String,
    debug: Boolean,
): RunConfiguration {
    val args =
        buildList {
            addAll(options.arguments(root))
            add("-f")
            add(directory.resolve("pom.xml").absolutePath)
            if (active.isNotBlank()) {
                when (goal) {
                    "spring-boot:run" -> add("-Dspring-boot.run.profiles=$active")
                    "mn:run" -> add("-Dmicronaut.environments=$active")
                }
            }
        }
    return RunConfiguration(
        id = ConfigurationId.generate(),
        name = "$artifact · $goal",
        type = if (debug) ConfigurationType.JAVA_DEBUG else ConfigurationType.JAVA_RUN,
        isTemporary = true,
        storeAsProjectFile = false,
        settings =
            ConfigurationSettings.Java(
                if (debug) JavaCommand.DEBUG else JavaCommand.RUN,
                JavaBuildTool.MAVEN,
                goal,
                executable = options.launcher(root),
                mainClass = main.ifBlank { null },
                buildArguments = args,
                workingDirectory = directory.path,
            ),
    )
}
