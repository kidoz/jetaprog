package su.kidoz.jetaprog.build.maven

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import java.io.File
import java.nio.file.Files
import java.util.UUID

public fun mavenWrapperName(os: String = System.getProperty("os.name").orEmpty()): String =
    if (os.startsWith("win", true)) "mvnw.cmd" else "mvnw"

public fun mavenLauncher(
    root: File,
    executable: String? = null,
    os: String = System.getProperty("os.name").orEmpty(),
): String =
    executable?.takeIf { it.isNotBlank() }
        ?: root.resolve(mavenWrapperName(os)).takeIf { it.isFile }?.absolutePath
        ?: "mvn"

public data class MavenOptions(
    val profiles: String = "",
    val offline: Boolean = false,
    val settings: String = "",
    val executable: String = "",
) {
    public fun launcher(root: File): String {
        val path = File(executable)
        val command = if (path.parent == null || path.isAbsolute) executable else root.resolve(path).absolutePath
        return mavenLauncher(root, command)
    }

    public fun arguments(root: File): List<String> =
        buildList {
            add("-B")
            add("-ntp")
            if (offline) add("-o")
            if (profiles.isNotBlank()) add("-P${profiles.trim()}")
            if (settings.isNotBlank()) {
                add("-s")
                add(root.resolve(settings).absolutePath)
            }
        }
}

public class MavenCli(
    private val executor: ProcessExecutor,
    private val root: File,
    private val options: MavenOptions = MavenOptions(),
    private val output: (String) -> Unit = {},
) {
    public suspend fun run(
        goals: List<String>,
        module: File = root,
    ): Int {
        require(root.resolve("pom.xml").isFile) { "Open a Maven project containing pom.xml." }
        require(module.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
        val command =
            buildList {
                add(options.launcher(root))
                addAll(options.arguments(root))
                if (module != root) {
                    add("-pl")
                    add(module.relativeTo(root).invariantSeparatorsPath)
                    add("-am")
                }
                addAll(goals)
            }
        val process = executor.start(ProcessConfig(command, root.path, killDescendants = true)).getOrThrow()
        try {
            process.closeStdin()
            process.output.collect {
                when (it) {
                    is ProcessOutput.Stdout -> output(it.line)
                    is ProcessOutput.Stderr -> output(it.line)
                    is ProcessOutput.Exited -> Unit
                }
            }
            return process.waitFor()
        } finally {
            if (process.isAlive) process.kill()
        }
    }

    /** Each invocation writes distinct files, including when a previous import was cancelled. */
    public suspend fun sync(compile: Boolean = false): MavenProject =
        withContext(Dispatchers.IO) {
            val effective = Files.createTempFile("jetaprog-effective-", ".xml").toFile()
            val problems = mutableListOf<String>()
            val project =
                try {
                    val status =
                        run(
                            listOf(
                                "org.apache.maven.plugins:maven-help-plugin:3.5.1:effective-pom",
                                "-Dverbose=true",
                                "-Doutput=${effective.absolutePath}",
                            ),
                        )
                    if (status != 0) {
                        problems += "Effective POM unavailable. Showing local declarations."
                        return@withContext readMavenProject(root).copy(problems = problems)
                    }
                    readMavenProject(root, effective.readText())
                } finally {
                    effective.delete()
                }
            val prefix = "target/.jetaprog-${UUID.randomUUID()}"
            val plugin = "org.apache.maven.plugins:maven-dependency-plugin:3.8.1"
            val scopes = listOf("runtime", "compile", "test")
            val files = mutableListOf<File>()

            fun report(
                module: MavenModule,
                suffix: String,
            ): File {
                val path = module.directory.resolve("$prefix.$suffix")
                require(path.canonicalFile.toPath().startsWith(module.directory.toPath()))
                files += path
                return path
            }
            val reports =
                project.modules.associateWith { module ->
                    (scopes + "json").associateWith { report(module, it) }
                }
            try {
                ensureActive()
                val treeStatus = run(listOf("$plugin:tree", "-DoutputType=json", "-DoutputFile=$prefix.json"))
                if (treeStatus != 0) problems += "Dependency tree incomplete"
                val beforeGoal = if (compile) listOf("compile") else emptyList<String>()
                for (scope in scopes) {
                    ensureActive()
                    val code =
                        run(
                            beforeGoal +
                                listOf(
                                    "$plugin:build-classpath",
                                    "-DincludeScope=$scope",
                                    "-Dmdep.outputFile=$prefix.$scope",
                                ),
                        )
                    if (code != 0) {
                        problems += "Classpath incomplete. For missing reactor artifacts try Compile and sync."
                        if (!compile) break
                    }
                }
                val modules =
                    project.modules.map { module ->
                        val outputs = reports.getValue(module)
                        val tree =
                            outputs
                                .getValue("json")
                                .takeIf { it.isFile }
                                ?.readText()
                                ?.let(::dependencyTree)
                        val paths =
                            scopes
                                .mapNotNull { scope ->
                                    val file = outputs.getValue(scope)
                                    if (!file.isFile) return@mapNotNull null
                                    scope to
                                        file
                                            .readText()
                                            .trim()
                                            .split(File.pathSeparatorChar)
                                            .filter(String::isNotBlank)
                                }.toMap()
                        if (tree == null || paths.size != scopes.size) problems += "Partial import: ${module.artifact}"
                        module.copy(tree = tree, classpaths = paths)
                    }
                MavenProject(modules, project.problems + problems)
            } finally {
                files.forEach { it.delete() }
            }
        }
}
