package su.kidoz.jetaprog.app.gradle

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionEvent
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionService
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import java.io.File

/** Discovery, synchronization and explicit builds share one user decision per project session. */
internal class GradleTrust(
    projectPath: String,
    private val approve: suspend () -> Boolean,
) {
    private val root = File(projectPath).canonicalFile
    private val mutex = Mutex()
    private var decision: Boolean? = null

    suspend fun allowed(path: String): Boolean =
        File(path).canonicalFile == root &&
            mutex.withLock {
                decision ?: approve().also { decision = it }
            }
}

internal class TrustedGradleExecutionService(
    private val delegate: GradleExecutionService,
    private val trust: GradleTrust,
) : GradleExecutionService by delegate {
    constructor(delegate: GradleExecutionService, projectPath: String, approve: suspend () -> Boolean) :
        this(delegate, GradleTrust(projectPath, approve))

    private fun denied(): IllegalStateException =
        IllegalStateException("Gradle is disabled. Reopen this project to review build permissions.")

    override suspend fun discoverTasks(project: GradleProject): Result<GradleProject> =
        if (trust.allowed(project.rootPath)) delegate.discoverTasks(project) else Result.failure(denied())

    override suspend fun importModel(projectRoot: String): Result<GradleImportModel> =
        if (trust.allowed(projectRoot)) delegate.importModel(projectRoot) else Result.failure(denied())

    override fun runTask(
        project: GradleProject,
        taskPath: String,
        args: List<String>,
        environment: Map<String, String>,
    ): Flow<GradleExecutionEvent> =
        flow {
            if (!trust.allowed(project.rootPath)) throw denied()
            emitAll(delegate.runTask(project, taskPath, args, environment))
        }
}
