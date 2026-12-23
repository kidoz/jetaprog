package su.kidoz.jetaprog.build.cmake

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File

/**
 * JVM implementation of [CMakeRunner] backed by the `cmake` and `ctest` executables.
 *
 * @property cmakePath Path or name of the `cmake` executable.
 * @property ctestPath Path or name of the `ctest` executable.
 */
public class JvmCMakeRunner(
    private val processExecutor: ProcessExecutor,
    private val cmakePath: String = "cmake",
    private val ctestPath: String = "ctest",
) : CMakeRunner {
    private var runningProcess: RunningProcess? = null

    private val json = Json { ignoreUnknownKeys = true }

    override val isRunning: Boolean
        get() = runningProcess?.isAlive == true

    override suspend fun configure(
        project: CMakeProject,
        args: List<String>,
    ): Result<Flow<CMakeOutput>> =
        runCatching {
            writeFileApiQuery(project)

            val command =
                buildList {
                    add(cmakePath)
                    if (project.preset != null) {
                        add("--preset")
                        add(project.preset)
                        project.cacheVariables().forEach { (key, value) -> add("-D$key=$value") }
                    } else {
                        add("-S")
                        add(project.rootPath)
                        add("-B")
                        add(buildDirectory(project).absolutePath)
                        val generator = project.customGenerator ?: project.generator?.generatorName
                        generator?.let {
                            add("-G")
                            add(it)
                        }
                        add("-D${CMakeCacheKeys.EXPORT_COMPILE_COMMANDS}=ON")
                        add("-D${CMakeCacheKeys.BUILD_TYPE}=${project.buildType.cmakeName}")
                        project.cacheEntries
                            .filterKeys {
                                it != CMakeCacheKeys.EXPORT_COMPILE_COMMANDS &&
                                    it != CMakeCacheKeys.BUILD_TYPE
                            }.forEach { (key, value) -> add("-D$key=$value") }
                    }
                    addAll(args)
                }

            runCommand(project, command)
        }

    override suspend fun build(
        project: CMakeProject,
        targets: List<String>,
        parallel: Int?,
        args: List<String>,
    ): Result<Flow<CMakeOutput>> =
        runCatching {
            val command =
                buildList {
                    add(cmakePath)
                    add("--build")
                    val preset = project.effectiveBuildPreset
                    if (preset != null) {
                        add("--preset")
                        add(preset)
                    } else {
                        add(buildDirectory(project).absolutePath)
                    }
                    add("--config")
                    add(project.buildType.cmakeName)
                    targets.forEach {
                        add("--target")
                        add(it)
                    }
                    parallel?.let {
                        add("--parallel")
                        add(it.toString())
                    }
                    if (args.isNotEmpty()) {
                        add("--")
                        addAll(args)
                    }
                }

            runCommand(project, command)
        }

    override suspend fun test(
        project: CMakeProject,
        filter: String?,
        args: List<String>,
    ): Result<Flow<CMakeOutput>> =
        runCatching {
            val command =
                buildList {
                    add(ctestPath)
                    val preset = project.effectiveTestPreset
                    if (preset != null) {
                        add("--preset")
                        add(preset)
                    } else {
                        add("--test-dir")
                        add(buildDirectory(project).absolutePath)
                        add("--build-config")
                        add(project.buildType.cmakeName)
                    }
                    add("--output-on-failure")
                    filter?.let {
                        add("-R")
                        add(it)
                    }
                    addAll(args)
                }

            runCommand(project, command)
        }

    override suspend fun clean(project: CMakeProject): Result<Flow<CMakeOutput>> =
        runCatching {
            val command =
                buildList {
                    add(cmakePath)
                    add("--build")
                    val preset = project.effectiveBuildPreset
                    if (preset != null) {
                        add("--preset")
                        add(preset)
                    } else {
                        add(buildDirectory(project).absolutePath)
                    }
                    add("--config")
                    add(project.buildType.cmakeName)
                    add("--target")
                    add("clean")
                }

            runCommand(project, command)
        }

    override suspend fun install(
        project: CMakeProject,
        prefix: String?,
    ): Result<Flow<CMakeOutput>> =
        runCatching {
            val command =
                buildList {
                    add(cmakePath)
                    add("--install")
                    add(buildDirectory(project).absolutePath)
                    add("--config")
                    add(project.buildType.cmakeName)
                    prefix?.let {
                        add("--prefix")
                        add(it)
                    }
                }

            runCommand(project, command)
        }

    override suspend fun introspect(project: CMakeProject): Result<CMakeProject> =
        runCatching {
            val replyDir = File(buildDirectory(project), "$FILE_API_DIR/reply")
            if (!replyDir.isDirectory) return@runCatching project

            val codemodel =
                replyDir
                    .listFiles { file -> file.name.startsWith("codemodel-v2") && file.name.endsWith(".json") }
                    ?.maxByOrNull { it.lastModified() }
                    ?: return@runCatching project.copy(cache = readCache(replyDir))

            val root = json.parseToJsonElement(codemodel.readText()).jsonObject
            val configuration =
                root["configurations"]
                    ?.jsonArray
                    ?.map { it.jsonObject }
                    ?.firstOrNull { config ->
                        config["name"]?.jsonPrimitive?.contentOrNull == project.buildType.cmakeName
                    }
                    ?: root["configurations"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?: return@runCatching project.copy(cache = readCache(replyDir))

            val projectName =
                configuration["projects"]
                    ?.jsonArray
                    ?.map { it.jsonObject }
                    ?.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull != null }
                    ?.get("name")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?: project.name

            val targets =
                configuration["targets"]?.jsonArray.orEmpty().mapNotNull { element ->
                    val jsonFile =
                        element.jsonObject["jsonFile"]?.jsonPrimitive?.contentOrNull
                            ?: return@mapNotNull null
                    parseTarget(File(replyDir, jsonFile))
                }

            project.copy(name = projectName, targets = targets, cache = readCache(replyDir))
        }

    override suspend fun discoverTests(project: CMakeProject): Result<List<String>> {
        val command =
            buildList {
                add(ctestPath)
                val preset = project.effectiveTestPreset
                if (preset != null) {
                    add("--preset")
                    add(preset)
                } else {
                    add("--test-dir")
                    add(buildDirectory(project).absolutePath)
                    add("-C")
                    add(project.buildType.cmakeName)
                }
                add("--show-only=json-v1")
            }
        val result =
            processExecutor
                .execute(command = command, workingDirectory = project.rootPath, timeoutMillis = 30_000)
                .getOrElse { return Result.failure(it) }
        if (result.exitCode != 0) return Result.failure(IllegalStateException(result.stderr.ifBlank { result.stdout }))
        return runCatching {
            val root = json.parseToJsonElement(result.stdout).jsonObject
            root["tests"]?.jsonArray.orEmpty().mapNotNull { item ->
                item.jsonObject["name"]?.jsonPrimitive?.contentOrNull
            }
        }
    }

    override fun compileCommandsDirectory(project: CMakeProject): String? {
        val buildDir = buildDirectory(project)
        return if (File(buildDir, COMPILE_COMMANDS).isFile) buildDir.absolutePath else null
    }

    override fun cancel() {
        runningProcess?.kill()
        runningProcess = null
    }

    private fun CMakeProject.cacheVariables(): Map<String, String> =
        if (cacheEntries.containsKey(CMakeCacheKeys.EXPORT_COMPILE_COMMANDS)) {
            cacheEntries
        } else {
            cacheEntries + (CMakeCacheKeys.EXPORT_COMPILE_COMMANDS to "ON")
        }

    private fun buildDirectory(project: CMakeProject): File {
        val configured = File(project.buildDir)
        return if (configured.isAbsolute) configured else File(project.rootPath, project.buildDir)
    }

    private fun writeFileApiQuery(project: CMakeProject) {
        val queryDir = File(buildDirectory(project), "$FILE_API_DIR/query")
        if (!queryDir.isDirectory && !queryDir.mkdirs()) return
        for (kind in listOf("codemodel-v2", "cache-v2")) {
            val query = File(queryDir, kind)
            try {
                if (!query.exists()) query.writeText("")
            } catch (_: java.io.IOException) {
            }
        }
    }

    private fun readCache(replyDir: File): Map<String, String> {
        val file =
            replyDir
                .listFiles { candidate -> candidate.name.startsWith("cache-v2") && candidate.name.endsWith(".json") }
                ?.maxByOrNull { it.lastModified() } ?: return emptyMap()
        return runCatching {
            json
                .parseToJsonElement(file.readText())
                .jsonObject["entries"]
                ?.jsonArray
                .orEmpty()
                .mapNotNull { entry ->
                    val obj = entry.jsonObject
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val value = obj["value"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    name to value
                }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun parseTarget(file: File): CMakeTarget? {
        if (!file.isFile) return null
        val target = json.parseToJsonElement(file.readText()).jsonObject
        val name = target["name"]?.jsonPrimitive?.contentOrNull ?: return null
        val type =
            when (target["type"]?.jsonPrimitive?.contentOrNull) {
                "EXECUTABLE" -> CMakeTargetType.EXECUTABLE
                "STATIC_LIBRARY" -> CMakeTargetType.STATIC_LIBRARY
                "SHARED_LIBRARY" -> CMakeTargetType.SHARED_LIBRARY
                "MODULE_LIBRARY" -> CMakeTargetType.MODULE_LIBRARY
                "OBJECT_LIBRARY" -> CMakeTargetType.OBJECT_LIBRARY
                "INTERFACE_LIBRARY" -> CMakeTargetType.INTERFACE_LIBRARY
                else -> CMakeTargetType.UTILITY
            }
        val topArtifacts = artifactPaths(target["artifacts"])
        val byConfig = linkedMapOf<String, String>()
        primaryArtifact(topArtifacts)?.let { byConfig[""] = it }
        target["configurations"]?.let { configs ->
            for (element in configs.jsonArray) {
                val config = element.jsonObject
                val configName = config["name"]?.jsonPrimitive?.contentOrNull ?: continue
                primaryArtifact(artifactPaths(config["artifacts"]))?.let { byConfig[configName] = it }
            }
        }
        return CMakeTarget(
            name = name,
            type = type,
            artifactPath = byConfig[""] ?: byConfig.values.firstOrNull(),
            artifactsByConfiguration = byConfig,
        )
    }

    private fun artifactPaths(element: Any?): List<String> {
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { it.jsonObject["path"]?.jsonPrimitive?.contentOrNull }
    }

    private fun primaryArtifact(paths: List<String>): String? =
        paths.firstOrNull { !it.endsWith(".pdb", ignoreCase = true) } ?: paths.firstOrNull()

    private suspend fun runCommand(
        project: CMakeProject,
        command: List<String>,
    ): Flow<CMakeOutput> {
        val config =
            ProcessConfig(
                command = command,
                workingDirectory = project.rootPath,
                environment = project.environment,
            )

        val process = processExecutor.start(config).getOrThrow()
        runningProcess = process

        return flow {
            emit(CMakeOutput.CommandStarted(command.first(), command.drop(1)))
            process.output.collect { output ->
                when (output) {
                    is ProcessOutput.Stdout -> {
                        emit(CMakeOutputParser.parseStdout(output.line))
                    }

                    is ProcessOutput.Stderr -> {
                        emit(CMakeOutputParser.parseStderr(output.line))
                    }

                    is ProcessOutput.Exited -> {
                        runningProcess = null
                        emit(
                            CMakeOutput.CommandFinished(
                                success = output.exitCode == 0,
                                exitCode = output.exitCode,
                            ),
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val FILE_API_DIR = ".cmake/api/v1"
        const val COMPILE_COMMANDS = "compile_commands.json"
    }
}
