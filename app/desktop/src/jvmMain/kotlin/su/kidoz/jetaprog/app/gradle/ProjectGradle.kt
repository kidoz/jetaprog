package su.kidoz.jetaprog.app.gradle

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.app.FeatureLifecycleManager
import su.kidoz.jetaprog.app.mcp.McpBuildHistory
import su.kidoz.jetaprog.app.viewmodel.GradleViewModel
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionEvent
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionService
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.build.gradle.state.GradleIntent
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import kotlin.time.Duration.Companion.minutes

/** Keep build history and the trust decision independent of the lifetime of the tooling backend. */
internal class ProjectGradle(
    scope: CoroutineScope,
    projectPath: String,
    fileSystem: FileSystem,
    approve: suspend () -> Boolean,
    saveBeforeBuild: suspend () -> Boolean = { true },
    create: () -> GradleExecutionService,
) : GradleExecutionService {
    val state = MutableStateFlow(GradleState())
    val history = McpBuildHistory()
    val syncState = MutableStateFlow<GradleSyncState>(GradleSyncState.Idle)
    private val trust by lazy { GradleTrust(projectPath, approve) }
    val tools =
        FeatureLifecycleManager(
            scope = scope,
            create = { _: Unit? ->
                Tools(
                    TrustedGradleExecutionService(create(), trust),
                    createPanel = { GradleViewModel(this, state, history, saveBeforeBuild) },
                    createSync = { GradleImportCoordinator(projectPath, fileSystem, this, syncState) },
                )
            },
            save = { Unit },
            changes = { merge(state.map { it.isRunning }.distinctUntilChanged(), syncState) },
            busy = { state.value.isRunning || syncState.value == GradleSyncState.Syncing },
            idleDelay = 5.minutes,
        )

    fun imported(model: GradleImportModel) {
        state.update { current ->
            val project = current.project ?: return@update current
            val tasks = model.tasks.ifEmpty { project.tasks }
            val subprojects =
                tasks
                    .mapNotNull { task ->
                        task.path
                            .removePrefix(":")
                            .substringBeforeLast(':', "")
                            .takeIf { it.isNotEmpty() }
                            ?.replace(':', '/')
                    }.distinct()
                    .sorted()
            current.copy(
                project = project.copy(name = model.rootName, tasks = tasks, subprojects = subprojects),
                tasksDiscovered = current.tasksDiscovered || model.tasks.isNotEmpty(),
            )
        }
    }

    fun showPanel() {
        if (state.value.project == null) return
        val active = tools.activate(showPanel = true) ?: return
        state.update { it.copy(isVisible = true) }
        active.panel.dispatch(GradleIntent.LoadTasks)
    }

    fun hidePanel() {
        state.update { it.copy(isVisible = false) }
        tools.hidePanel()
    }

    class Tools(
        val backend: GradleExecutionService,
        createPanel: () -> GradleViewModel,
        createSync: () -> GradleImportCoordinator,
    ) : Disposable {
        private val panelModel = lazy(createPanel)
        private val coordinator = lazy(createSync)
        private var disposed = false

        val panelInitialized: Boolean get() = panelModel.isInitialized()
        val syncInitialized: Boolean get() = coordinator.isInitialized()
        val panel: GradleViewModel get() = active(panelModel)
        val sync: GradleImportCoordinator get() = active(coordinator)

        // Project shutdown and idle unloading must not race a first request.
        @Synchronized
        private fun <T> active(component: Lazy<T>): T {
            check(!disposed) { "Gradle tools already released" }
            return component.value
        }

        @Synchronized
        override fun dispose() {
            if (disposed) return
            disposed = true
            if (panelInitialized) panelModel.value.dispose()
            backend.cancel()
        }
    }

    override val isRunning: Boolean get() =
        tools.current.value
            ?.backend
            ?.isRunning == true

    override fun cancel() {
        tools.current.value
            ?.backend
            ?.cancel()
    }

    override fun runTask(
        project: GradleProject,
        taskPath: String,
        args: List<String>,
        environment: Map<String, String>,
    ): Flow<GradleExecutionEvent> =
        flow {
            tools.withFeature { emitAll(it.backend.runTask(project, taskPath, args, environment)) }
        }

    override suspend fun discoverTasks(project: GradleProject) = tools.withFeature { it.backend.discoverTasks(project) }

    override suspend fun importModel(projectRoot: String) = tools.withFeature { it.backend.importModel(projectRoot) }
}
