package su.kidoz.jetaprog.app.build

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.ProjectFileParser
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.build.maven.MavenProject
import su.kidoz.jetaprog.build.maven.readMavenModule
import su.kidoz.jetaprog.plugins.api.services.BuildDependency
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import su.kidoz.jetaprog.plugins.api.services.JvmModule
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import java.io.File
import java.io.IOException

/**
 * [BuildModelService] over the workspace's build tooling.
 *
 * Structured sources: the imported Gradle model (Maven coordinates per module) and
 * MSBuild project files (`PackageReference` items). When neither is available yet —
 * e.g. before the Gradle import finishes — [hasDependency] falls back to scanning build
 * files for the literal prefix so framework detection still works at plugin activation.
 */
public class WorkspaceBuildModelService(
    private val workspacePath: String,
    private val javaLevelProvider: (String) -> LanguageLevel? = { null },
    private val dotNet: () -> DotNetWorkspace = { DotNetWorkspace() },
    private val maven: () -> MavenProject? = { null },
    private val gradleModelProvider: () -> GradleImportModel?,
) : BuildModelService {
    override fun languageLevel(
        filePath: String,
        languageId: String,
    ): LanguageLevel? {
        if (languageId == "java") return javaLevelProvider(filePath)
        if (languageId != "csharp") return null
        val context = dotNet()
        val target = context.compilation(File(workspacePath).resolve(filePath).normalize().path) ?: return null
        val version = target.language ?: return null
        return LanguageLevel(
            version = version,
            preview = version.equals("preview", true),
            origin = target.sdkVersion?.let { "MSBuild (.NET SDK $it)" } ?: "Project file estimate",
            module = File(target.path).relativeToOrSelf(File(workspacePath)).path,
            sourceSet = target.framework.orEmpty(),
            estimated = !context.evaluated,
            stale = context.problem != null || context.loading,
        )
    }

    override suspend fun jvmModule(filePath: String): JvmModule? =
        withContext(Dispatchers.IO) {
            val root = File(workspacePath).canonicalFile
            val file = root.resolve(filePath).canonicalFile
            if (!file.toPath().startsWith(root.toPath())) return@withContext null
            val dir =
                generateSequence(file.parentFile) { if (it == root) null else it.parentFile }
                    .firstOrNull { candidate -> JVM_BUILD_FILE_NAMES.any { candidate.resolve(it).isFile } }
                    ?: return@withContext null
            val standardTest = file.toPath().startsWith(dir.resolve("src/test").toPath())
            if (dir.resolve("pom.xml").isFile) {
                val module =
                    maven()?.modules?.firstOrNull { it.directory == dir }
                        ?: runCatching { readMavenModule(dir) }.getOrNull() ?: return@withContext null
                val test = standardTest || file.toPath().startsWith(module.sources[1].toPath())
                val dependencies =
                    module.dependencies.filter {
                        test || it.scope == "compile" || it.scope == "runtime"
                    }
                return@withContext JvmModule(
                    dir.path,
                    dependencies.map { BuildDependency(it.group, it.artifact, it.version) },
                    module.classpaths[if (test) "test" else "runtime"].orEmpty(),
                    module.outputs.take(if (test) 2 else 1).map { it.path },
                    test,
                    module.tree == null,
                )
            }
            val model = gradleModelProvider()?.modules?.firstOrNull { root.resolve(it.path).normalize() == dir }
            val dependencies =
                model?.externalDependencies?.map { BuildDependency(it.group, it.name, it.version) }
                    ?: dir.gradleHints()
            JvmModule(
                dir.path,
                dependencies,
                model?.classpath.orEmpty(),
                listOf("java", "kotlin").map { dir.resolve("build/classes/$it/main").path },
                standardTest,
                model == null,
            )
        }

    private fun File.gradleHints(): List<BuildDependency> {
        val script = listOf("build.gradle.kts", "build.gradle").map(::resolve).firstOrNull { it.isFile }
        return GRADLE_DEPENDENCY
            .findAll(script?.readTextOrEmpty().orEmpty())
            .map {
                BuildDependency(it.groupValues[1], it.groupValues[2])
            }.toList()
    }

    private fun mavenDependencies(): List<BuildDependency> =
        maven()
            ?.modules
            .orEmpty()
            .flatMap { module ->
                module.dependencies.map { BuildDependency(it.group, it.artifact, it.version) }
            }.distinct()

    override suspend fun dependencies(): List<BuildDependency> =
        withContext(Dispatchers.IO) {
            gradleDependencies() + mavenDependencies() + nugetDependencies()
        }

    override suspend fun hasDependency(prefix: String): Boolean =
        withContext(Dispatchers.IO) {
            val structured = gradleDependencies() + mavenDependencies() + nugetDependencies()
            if (structured.isNotEmpty()) {
                structured.any { it.matches(prefix) } || buildFilesMention(prefix)
            } else {
                buildFilesMention(prefix)
            }
        }

    override suspend fun classpathJars(): List<String> =
        withContext(Dispatchers.IO) {
            val gradle =
                gradleModelProvider()
                    ?.modules
                    ?.flatMap { it.classpath }
                    ?.distinct()
                    .orEmpty()
            (gradle + maven()?.modules.orEmpty().flatMap { it.classpaths["runtime"].orEmpty() }).distinct()
        }

    private fun BuildDependency.matches(prefix: String): Boolean =
        group == prefix || group.startsWith("$prefix.") || name.startsWith(prefix)

    private fun gradleDependencies(): List<BuildDependency> =
        gradleModelProvider()
            ?.modules
            ?.flatMap { module -> module.externalDependencies }
            ?.map { BuildDependency(group = it.group, name = it.name, version = it.version) }
            ?.distinct()
            .orEmpty()

    private fun nugetDependencies(): List<BuildDependency> {
        val workspace = dotNet()
        if (workspace.evaluated) {
            return workspace.targets
                .flatMap { it.packages }
                .map {
                    BuildDependency(it.id, it.id, it.version ?: it.restoredVersion)
                }.distinct()
        }
        val files =
            if (workspace.entries.isEmpty()) {
                buildFiles { it.extension in MSBUILD_PROJECT_EXTENSIONS }
            } else {
                workspace.targets.map { File(it.path) }.distinct()
            }
        return files
            .flatMap { file ->
                ProjectFileParser.parsePackageReferences(file.readTextOrEmpty())
            }.map { BuildDependency(group = it.id, name = it.id, version = it.version) }
            .distinct()
    }

    private fun buildFilesMention(prefix: String): Boolean =
        buildFiles { it.name in JVM_BUILD_FILE_NAMES }
            .any { file -> file.readTextOrEmpty().contains(prefix) }

    private fun buildFiles(filter: (File) -> Boolean): List<File> {
        val root = File(workspacePath)
        if (!root.isDirectory) return emptyList()
        return root
            .walkTopDown()
            .maxDepth(BUILD_FILE_SCAN_DEPTH)
            .onEnter { dir -> !dir.name.startsWith(".") && dir.name !in EXCLUDED_DIRECTORIES }
            .filter { it.isFile && filter(it) }
            .toList()
    }

    private fun File.readTextOrEmpty(): String =
        try {
            readText()
        } catch (_: IOException) {
            ""
        }

    private companion object {
        val GRADLE_DEPENDENCY = Regex("""["']([\w.-]+):([\w.-]+)""")
        val MSBUILD_PROJECT_EXTENSIONS = setOf("csproj", "fsproj", "vbproj", "dplproj")
        val JVM_BUILD_FILE_NAMES = setOf("build.gradle", "build.gradle.kts", "pom.xml")
        val EXCLUDED_DIRECTORIES = setOf("build", "out", "dist", "node_modules", "target", "bin", "obj")
        const val BUILD_FILE_SCAN_DEPTH = 4
    }
}
