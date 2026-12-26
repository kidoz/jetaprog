package su.kidoz.jetaprog.build.gradle.importer

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.gradle.tooling.CancellationTokenSource
import org.gradle.tooling.GradleConnector
import org.gradle.tooling.model.idea.IdeaContentRoot
import org.gradle.tooling.model.idea.IdeaModule
import org.gradle.tooling.model.idea.IdeaModuleDependency
import org.gradle.tooling.model.idea.IdeaProject
import org.gradle.tooling.model.idea.IdeaSingleEntryLibraryDependency
import org.gradle.tooling.model.idea.IdeaSourceDirectory
import su.kidoz.jetaprog.build.gradle.GradleDaemonJavaHome
import su.kidoz.jetaprog.build.gradle.GradleTask
import su.kidoz.jetaprog.build.gradle.GradleTaskPath
import su.kidoz.jetaprog.build.gradle.withGradleConnection
import java.io.File
import kotlin.io.path.createTempDirectory

private val logger = KotlinLogging.logger {}

/**
 * Imports a project's module structure from Gradle using the Tooling API.
 *
 * The importer connects to the build (using the project's own wrapper
 * distribution), fetches the [IdeaProject] model, and maps it into a
 * [GradleImportModel] of modules, source/test/resource roots, generated roots
 * and inter-module dependencies — the editor-neutral source of truth that
 * replaces hand-maintained `.jetaprog` metadata.
 */
public class GradleProjectImporter(
    private val openScripts: () -> List<String> = { emptyList() },
) : GradleModelImporter {
    private val cancellationLock = Any()

    @Volatile
    private var activeCancellation: CancellationTokenSource? = null

    /**
     * Imports the model for the Gradle build rooted at [projectRoot].
     *
     * Runs on [Dispatchers.IO] because the Tooling API performs blocking I/O and
     * may start a Gradle daemon. Failures (no wrapper, configuration errors,
     * daemon problems) are captured in the returned [Result].
     */
    override suspend fun import(projectRoot: String): Result<GradleImportModel> =
        withContext(Dispatchers.IO) {
            val cancellation = GradleConnector.newCancellationTokenSource()
            synchronized(cancellationLock) { activeCancellation = cancellation }
            try {
                val rootDir = File(projectRoot).canonicalFile
                withGradleConnection(rootDir) { connection ->
                    val request = connection.model(IdeaProject::class.java).withCancellationToken(cancellation.token())
                    // The packaged app runs on a runtime that cannot host a daemon, so an installed JDK is
                    // picked for it; in development the current JVM keeps hosting the daemon.
                    GradleDaemonJavaHome.resolve(rootDir)?.let { request.setJavaHome(it) }
                    val temp = createTempDirectory("jetaprog-import").toFile()
                    try {
                        val script = File(temp, "java-levels.gradle")
                        val output = File(temp, "levels.json")
                        javaClass.getResourceAsStream("/jetaprog-java-levels.gradle")?.use { input ->
                            script.outputStream().use { input.copyTo(it) }
                            request.withArguments("--init-script", script.path, "-PjetaprogJavaLevels=${output.path}")
                        }
                        val ideaProject = request.get()
                        val model = mapModel(ideaProject, rootDir, readCompilations(output))
                        val scripts =
                            connection.scriptModels(rootDir, model.buildFiles, openScripts(), cancellation.token())
                        Result.success(model.copy(scripts = scripts))
                    } finally {
                        temp.deleteRecursively()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logger.warn(error) { "Gradle import failed for $projectRoot" }
                Result.failure(error)
            } finally {
                synchronized(cancellationLock) {
                    if (activeCancellation === cancellation) activeCancellation = null
                }
            }
        }

    override fun cancel() {
        synchronized(cancellationLock) { activeCancellation }?.cancel()
    }

    private fun readCompilations(output: File): List<GradleJavaCompilation> =
        try {
            if (output.isFile) Json.decodeFromString(output.readText()) else emptyList()
        } catch (error: Exception) {
            logger.info(error) { "Java compiler options unavailable" }
            emptyList()
        }

    private fun mapModel(
        ideaProject: IdeaProject,
        rootDir: File,
        compilations: List<GradleJavaCompilation>,
    ): GradleImportModel {
        val byProject = compilations.groupBy { it.project }
        val modules =
            ideaProject.modules
                .mapNotNull { module -> mapModule(module, rootDir, byProject[module.gradleProject.path].orEmpty()) }
                .sortedBy { it.path }

        return GradleImportModel(
            rootName = ideaProject.name,
            modules = modules,
            jdkName = ideaProject.jdkName,
            languageLevel = ideaProject.languageLevel?.level,
            buildFiles =
                ideaProject.modules
                    .mapNotNull {
                        it.gradleProject.buildScript.sourceFile
                            ?.takeIf(File::isFile)
                            ?.absolutePath
                    }.distinct(),
            tasks =
                ideaProject.modules
                    .flatMap { module ->
                        module.gradleProject.tasks.filter { GradleTaskPath.isValid(it.path) }.map {
                            GradleTask(it.path, it.name, it.group, it.description)
                        }
                    }.distinctBy { it.path }
                    .sortedBy { it.path },
        )
    }

    private fun mapModule(
        module: IdeaModule,
        rootDir: File,
        compilations: List<GradleJavaCompilation>,
    ): GradleModuleModel? {
        val moduleDir = module.gradleProject.projectDirectory
        val relativePath = moduleDir.relativeToOrNull(rootDir)?.invariantSeparatorsPath?.ifEmpty { "." } ?: return null
        val sourceRoots = mutableListOf<String>()
        val testRoots = mutableListOf<String>()
        val resourceRoots = mutableListOf<String>()
        val generatedRoots = mutableListOf<String>()

        for (contentRoot in module.contentRoots) {
            collectRoots(contentRoot, moduleDir, sourceRoots, testRoots, resourceRoots, generatedRoots)
        }

        if (relativePath == "." && sourceRoots.isEmpty() && testRoots.isEmpty() && generatedRoots.isEmpty() &&
            compilations.none { set -> set.roots.any { File(it).isDirectory } }
        ) {
            return null
        }

        val dependencies =
            module.dependencies
                .filterIsInstance<IdeaModuleDependency>()
                .mapNotNull { it.targetModuleName }
                .distinct()
                .sorted()

        val libraryDependencies =
            module.dependencies
                .filterIsInstance<IdeaSingleEntryLibraryDependency>()

        val classpath =
            libraryDependencies
                .mapNotNull { it.file?.absolutePath }
                .distinct()
                .sorted()

        val externalDependencies =
            libraryDependencies
                .mapNotNull { dependency ->
                    val coordinates = dependency.gradleModuleVersion ?: return@mapNotNull null
                    ExternalDependency(
                        group = coordinates.group,
                        name = coordinates.name,
                        version = coordinates.version,
                    )
                }.distinct()
                .sortedWith(compareBy({ it.group }, { it.name }))

        return GradleModuleModel(
            path = relativePath,
            name = module.name,
            sourceRoots = sourceRoots.distinct().sorted(),
            testRoots = testRoots.distinct().sorted(),
            resourceRoots = resourceRoots.distinct().sorted(),
            generatedRoots = generatedRoots.distinct().sorted(),
            moduleDependencies = dependencies,
            classpath = classpath,
            externalDependencies = externalDependencies,
            languageLevel = module.javaLanguageSettings?.languageLevel?.majorVersion,
            javaCompilations = compilations,
        )
    }

    private fun collectRoots(
        contentRoot: IdeaContentRoot,
        moduleDir: File,
        sourceRoots: MutableList<String>,
        testRoots: MutableList<String>,
        resourceRoots: MutableList<String>,
        generatedRoots: MutableList<String>,
    ) {
        for (dir in contentRoot.sourceDirectories) {
            if (dir.isGenerated) {
                generatedRoots += dir.relativeTo(moduleDir)
            } else {
                sourceRoots +=
                    dir.relativeTo(moduleDir)
            }
        }
        for (dir in contentRoot.testDirectories) {
            if (dir.isGenerated) generatedRoots += dir.relativeTo(moduleDir) else testRoots += dir.relativeTo(moduleDir)
        }
        for (dir in contentRoot.resourceDirectories) {
            resourceRoots += dir.relativeTo(moduleDir)
        }
    }

    private fun IdeaSourceDirectory.relativeTo(moduleDir: File): String =
        runCatching { directory.relativeTo(moduleDir).invariantSeparatorsPath }
            .getOrDefault(directory.invariantSeparatorsPath)
}
