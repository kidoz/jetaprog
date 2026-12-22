package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.build.maven.MavenProject
import su.kidoz.jetaprog.project.config.ModuleConfig
import java.io.File

/** Serializes file refreshes and imports so a late passive scan cannot replace task data. */
internal class JavaLevelIndex(
    projectPath: String,
    private val modules: suspend () -> List<ModuleConfig> = { emptyList() },
) {
    private val root = File(projectPath).absoluteFile.normalize()
    private val lock = Mutex()
    private var passive = emptyList<JavaScope>()
    private var synced = emptyList<JavaScope>()
    private var maven = emptyList<JavaScope>()
    private val current = MutableStateFlow(JavaLevels(root.invariantSeparatorsPath))
    val levels = current.asStateFlow()

    suspend fun gradleChanged() =
        lock.withLock {
            markStale()
            publish()
        }

    suspend fun refresh() =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val hints = readJavaBuildFiles(root)
                val managed = hints.mapTo(mutableSetOf()) { it.module }
                val unmanaged =
                    modules().filter {
                        it.path !in managed && (it.language == null || it.language == "java")
                    }
                passive = hints + unmanaged.flatMap { it.javaScopes() }
                publish()
            }
        }

    suspend fun imported(result: Result<GradleImportModel>) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                result.onSuccess { synced = importedScopes(root.canonicalFile, it) }.onFailure { markStale() }
                publish()
            }
        }

    suspend fun mavenImported(project: MavenProject?) =
        lock.withLock {
            maven = project?.modules?.flatMap { module ->
                val path =
                    module.directory
                        .relativeTo(root)
                        .invariantSeparatorsPath
                        .ifEmpty { "." }
                val release = module.release.javaRelease()
                val version = release ?: module.source.javaRelease() ?: return@flatMap emptyList()
                listOf("main", "test").mapIndexed { index, name ->
                    val hint = passive.firstOrNull { it.module == path && it.name == name } ?: standardScope(path, name)
                    val source = module.sources[index].relativeToOrNull(root)?.invariantSeparatorsPath
                    val testOverride =
                        name == "test" && hint.version != null &&
                            hint.version != passive.firstOrNull { it.module == path && it.name == "main" }?.version
                    if (testOverride) {
                        hint
                    } else {
                        hint.copy(
                            roots = (hint.roots + listOfNotNull(source)).distinct(),
                            version = version,
                            api = release,
                            origin = "Maven effective POM",
                            estimated = false,
                        )
                    }
                }
            } ?: maven.map { it.copy(stale = true) }
            publish()
        }

    private fun markStale() {
        synced = synced.map { it.copy(stale = true) }
    }

    private fun publish() {
        val hints = passive.associateBy { it.module to it.name }
        val scopes = hints.toMutableMap()
        for (scope in synced + maven) {
            val key = scope.module to scope.name
            val hint = hints[key]
            scopes[key] =
                if (scope.estimated && hint?.version != null) {
                    hint.copy(roots = (scope.roots + hint.roots).distinct())
                } else {
                    scope
                }
        }
        current.value = JavaLevels(root.invariantSeparatorsPath, scopes.values.sortedBy { it.label })
    }
}

private fun ModuleConfig.javaScopes(): List<JavaScope> {
    val directory = path.trim('/').ifEmpty { "." }
    return listOf("main" to sourceRoots, "test" to testRoots).map { (name, paths) ->
        val scope = standardScope(directory, name)
        scope.copy(roots = scope.roots + paths.map { File(directory, it).normalize().invariantSeparatorsPath })
    }
}
