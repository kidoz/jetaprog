package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.build.maven.MavenProject
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.project.config.ModuleConfig
import java.io.File

/** A passive snapshot for the UI, with one checkout-owned scan shared by the first Java consumers. */
internal class SessionJavaLevels(
    private val scope: CoroutineScope,
    projectPath: String,
    private val debounceMillis: Long,
    onReady: () -> Unit = {},
    modules: suspend () -> List<ModuleConfig> = { emptyList() },
) {
    private val current =
        MutableStateFlow(JavaLevels(File(projectPath).absoluteFile.normalize().invariantSeparatorsPath))
    val levels = current.asStateFlow()

    private val lock = Mutex()
    private var index: JavaLevelIndex? = null
    private var refresh: Job? = null

    // A Kotlin or Groovy import can finish before the first Java request.
    @Volatile
    private var pending: GradleImportModel? = null
    private var stale = false

    private val initial =
        lazy {
            scope.async(start = CoroutineStart.LAZY) {
                val created = JavaLevelIndex(projectPath, modules)
                created.refresh()
                lock.withLock {
                    pending?.let { model ->
                        created.imported(Result.success(model))
                        if (stale) created.gradleChanged()
                        pending = null
                    }
                    index = created
                    current.value = created.levels.value
                }
                onReady()
            }
        }

    val started: Boolean get() = initial.isInitialized()

    /** Start in the background for synchronous editor and plugin lookups. */
    fun request() {
        initial.value.start()
    }

    /** Validation and agent prompts need the first complete snapshot before proceeding. */
    suspend fun awaitLevels(): JavaLevels {
        initial.value.await()
        return current.value
    }

    fun buildLevel(path: String): LanguageLevel? {
        request()
        return current.value.buildLevelFor(path)
    }

    suspend fun forContext(
        files: List<String>,
        javaProject: Boolean,
    ): JavaLevels {
        val needed =
            if (files.isEmpty()) {
                started || javaProject
            } else {
                files.any { LanguageDefinitionRegistry.detect(it) == LanguageId.JAVA }
            }
        return if (needed) awaitLevels() else current.value
    }

    suspend fun imported(result: Result<GradleImportModel>) {
        lock.withLock {
            val active = index
            if (active == null) {
                result.onSuccess { pending = it }
                stale = result.isFailure
            } else {
                active.imported(result)
                current.value = active.levels.value
            }
        }
    }

    suspend fun mavenImported(project: MavenProject?) {
        if (project == null && !started) return
        awaitLevels()
        lock.withLock {
            val active = checkNotNull(index)
            active.mavenImported(project)
            current.value = active.levels.value
        }
    }

    suspend fun fileChanged(path: String) {
        if (!started && pending == null) return
        if (!isJavaBuildFile(path)) return
        lock.withLock {
            if (!path.endsWith("pom.xml")) {
                stale = true
                index?.let { active ->
                    active.gradleChanged()
                    current.value = active.levels.value
                }
            }
            if (!started) return
            refresh?.cancel()
            refresh =
                scope.launch {
                    delay(debounceMillis)
                    awaitLevels()
                    lock.withLock {
                        val active = checkNotNull(index)
                        active.refresh()
                        current.value = active.levels.value
                    }
                }
        }
    }
}
