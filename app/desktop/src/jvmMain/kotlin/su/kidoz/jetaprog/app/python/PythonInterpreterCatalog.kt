package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File

/** A Python interpreter candidate discovered on this machine. */
internal data class PythonInterpreterCandidate(
    val path: String,
    val origin: String,
    val version: String?,
    val isCurrent: Boolean,
    val matchesVersionRequest: Boolean,
) {
    val label: String
        get() =
            buildString {
                append(if (version.isNullOrBlank()) "Python" else "Python $version")
                append(" · ").append(origin)
                if (matchesVersionRequest) append(" · matches .python-version")
            }
}

internal data class PythonPackageInfo(
    val name: String,
    val version: String,
)

private val packageJson = Json { ignoreUnknownKeys = true }

internal fun parseCondaEnvPaths(jsonText: String): List<String> =
    runCatching {
        packageJson
            .parseToJsonElement(jsonText)
            .jsonObject["envs"]
            ?.jsonArray
            .orEmpty()
            .mapNotNull { it.jsonPrimitive.contentOrNull }
            .filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

internal fun parsePackageListJson(jsonText: String): List<PythonPackageInfo> =
    runCatching {
        packageJson
            .parseToJsonElement(jsonText)
            .jsonArray
            .mapNotNull { element ->
                val obj = element.jsonObject
                val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val version = obj["version"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                PythonPackageInfo(name, version)
            }
    }.getOrDefault(emptyList())

internal fun packageNameOnly(spec: String): String {
    val trimmed = spec.trim()
    val cut = Regex("""[=<>!~\[]""").find(trimmed)?.range?.first ?: trimmed.length
    return trimmed.substring(0, cut)
}

internal fun isSafePackageSpec(spec: String): Boolean =
    Regex("""^[A-Za-z0-9][A-Za-z0-9._-]*(\[[A-Za-z0-9,._-]+\])?([=<>!~]=?[^\s=<>!~]+)?$""").matches(spec.trim())

internal fun pythonExecutableIn(
    envDir: File,
    windows: Boolean = File.separatorChar == '\\',
): File =
    if (windows) {
        File(File(envDir, "Scripts"), "python.exe")
    } else {
        File(File(envDir, "bin"), "python")
    }

/**
 * Discovers virtualenvs, pyenv, Poetry, Conda and system Python interpreters, and
 * manages virtual environments and packages for a project interpreter.
 */
internal class PythonInterpreterCatalog(
    private val executor: ProcessExecutor,
    private val home: File = File(System.getProperty("user.home")),
    private val environment: Map<String, String> = System.getenv(),
) {
    suspend fun discover(
        root: String,
        currentOverride: String? = null,
        versionRequest: String? = null,
    ): List<PythonInterpreterCandidate> =
        withContext(Dispatchers.IO) {
            val raw = linkedMapOf<String, String>()

            fun addDir(
                dir: File,
                origin: String,
            ) {
                val py = pythonExecutableIn(dir)
                if (py.isFile) raw.putIfAbsent(canonical(py.path), origin)
            }

            addDir(File(root, ".venv"), "project .venv")
            addDir(File(root, "venv"), "project venv")
            environment["UV_PROJECT_ENVIRONMENT"]?.let { uvEnv ->
                val folder = File(uvEnv)
                addDir(if (folder.isAbsolute) folder else File(root, uvEnv), "UV_PROJECT_ENVIRONMENT")
            }

            subdirs(File(home, ".pyenv/versions")).forEach { addDir(it, "pyenv") }
            subdirs(File(home, ".cache/pypoetry/virtualenvs")).forEach { addDir(it, "poetry") }
            subdirs(File(home, "Library/Caches/pypoetry/virtualenvs")).forEach { addDir(it, "poetry") }
            subdirs(File(home, ".local/share/virtualenvs")).forEach { addDir(it, "pipenv") }
            subdirs(File(home, ".virtualenvs")).forEach { addDir(it, "virtualenv") }

            val condaBases =
                listOf(
                    File(home, ".conda/envs"),
                    File(home, "miniconda3/envs"),
                    File(home, "opt/miniconda3/envs"),
                    File(home, "anaconda3/envs"),
                    File(home, "opt/anaconda3/envs"),
                    File("/opt/conda/envs"),
                )
            condaBases.forEach { base -> subdirs(base).forEach { addDir(it, "conda") } }

            val condaExe = findOnPath("conda")
            if (condaExe != null) {
                val condaJson =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(condaExe, "env", "list", "--json"),
                                timeoutMillis = 8_000L,
                                standardInput = "",
                            ),
                        ).getOrNull()
                if (condaJson != null && condaJson.exitCode == 0) {
                    for (envPath in parseCondaEnvPaths(condaJson.stdout)) {
                        addDir(File(envPath), "conda")
                    }
                }
            }

            val pathDirs =
                (
                    environment["PATH"].orEmpty().split(File.pathSeparator) +
                        listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin")
                ).map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map(::File)
            for (dir in pathDirs.distinctBy { canonical(it.path) }) {
                val names =
                    if (File.separatorChar == '\\') {
                        listOf("python.exe", "python3.exe")
                    } else {
                        val versioned = dir.list()?.filter { it.matches(Regex("""python3\.\d+""")) }.orEmpty()
                        listOf("python3", "python") + versioned
                    }
                for (name in names) {
                    val candidate = File(dir, name)
                    if (candidate.isFile && candidate.canExecute()) {
                        raw.putIfAbsent(canonical(candidate.path), "system")
                    }
                }
            }

            val capped = raw.entries.take(48).toList()
            coroutineScope {
                val deferred =
                    capped.map { (path, origin) ->
                        async(Dispatchers.IO) {
                            val version = probeVersion(path)
                            PythonInterpreterCandidate(
                                path = path,
                                origin = origin,
                                version = version,
                                isCurrent =
                                    currentOverride != null &&
                                        (path == currentOverride || canonical(path) == currentOverride),
                                matchesVersionRequest = matchesRequest(version, versionRequest),
                            )
                        }
                    }
                deferred.map { it.await() }.sortedWith(
                    compareByDescending<PythonInterpreterCandidate> { it.isCurrent }
                        .thenByDescending { it.origin.startsWith("project") }
                        .thenByDescending { it.matchesVersionRequest }
                        .thenBy { it.origin }
                        .thenBy { it.path },
                )
            }
        }

    private suspend fun probeVersion(path: String): String? {
        val result =
            executor
                .executeRaw(
                    ProcessConfig(
                        listOf(path, "-c", "import sys; print('.'.join(map(str, sys.version_info[:3])))"),
                        timeoutMillis = 5_000L,
                        standardInput = "",
                    ),
                ).getOrNull() ?: return null
        return result.stdout.trim().takeIf { result.exitCode == 0 && Regex("""\d+\.\d+\.\d+""").matches(it) }
    }

    suspend fun createVenv(
        root: String,
        basePython: String,
        useUv: Boolean = true,
        folderName: String = ".venv",
    ): Result<String> =
        withContext(Dispatchers.IO) {
            val rootDir = File(root).normalize()
            val target = File(rootDir, folderName).normalize()
            val rootPath = rootDir.toPath()
            val targetPath = target.toPath()
            if (!targetPath.startsWith(rootPath) || targetPath == rootPath) {
                return@withContext Result.failure(
                    IllegalArgumentException("Virtual environment must be a subfolder inside the project."),
                )
            }
            if (target.isDirectory && !File(target, "pyvenv.cfg").isFile && target.listFiles().orEmpty().isNotEmpty()) {
                return@withContext Result.failure(
                    IllegalArgumentException("${target.name} exists and is not a virtual environment."),
                )
            }

            val uvResult =
                if (useUv) {
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf("uv", "venv", target.path, "--python", basePython),
                                workingDirectory = root,
                                timeoutMillis = 120_000L,
                                standardInput = "",
                            ),
                        ).getOrNull()
                } else {
                    null
                }
            val createdByUv = uvResult != null && uvResult.exitCode == 0 && File(target, "pyvenv.cfg").isFile
            if (!createdByUv) {
                val venvResult =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(basePython, "-m", "venv", target.path),
                                workingDirectory = root,
                                timeoutMillis = 120_000L,
                                standardInput = "",
                            ),
                        ).getOrElse { return@withContext Result.failure(it) }
                if (venvResult.exitCode != 0 || !File(target, "pyvenv.cfg").isFile) {
                    return@withContext Result.failure(
                        IllegalStateException(venvResult.stderr.ifBlank { venvResult.stdout }.take(800)),
                    )
                }
            }
            val python = pythonExecutableIn(target)
            if (!python.isFile) {
                return@withContext Result.failure(
                    IllegalStateException("Created venv has no python binary."),
                )
            }
            Result.success(python.absolutePath)
        }

    suspend fun listPackages(pythonExe: String): List<PythonPackageInfo> {
        val uvResult =
            executor
                .executeRaw(
                    ProcessConfig(
                        listOf("uv", "pip", "list", "--python", pythonExe, "--format=json"),
                        timeoutMillis = 45_000L,
                        standardInput = "",
                    ),
                ).getOrNull()
        if (uvResult != null && uvResult.exitCode == 0) {
            val parsed = parsePackageListJson(uvResult.stdout)
            if (parsed.isNotEmpty()) return parsed.sortedBy { it.name.lowercase() }
        }
        val pipResult =
            executor
                .executeRaw(
                    ProcessConfig(
                        listOf(pythonExe, "-m", "pip", "list", "--format=json", "--disable-pip-version-check"),
                        timeoutMillis = 45_000L,
                        standardInput = "",
                    ),
                ).getOrNull()
        return parsePackageListJson(pipResult?.stdout.orEmpty()).sortedBy { it.name.lowercase() }
    }

    suspend fun changePackage(
        pythonExe: String,
        spec: String,
        install: Boolean,
        useUv: Boolean = true,
    ): Result<String> {
        if (!isSafePackageSpec(
                spec,
            )
        ) {
            return Result.failure(IllegalArgumentException("Invalid package name or version specifier."))
        }
        val trimmed = spec.trim()
        val uvArgs =
            if (install) {
                listOf("uv", "pip", "install", "--python", pythonExe, trimmed)
            } else {
                listOf("uv", "pip", "uninstall", "--python", pythonExe, packageNameOnly(trimmed))
            }
        val pipArgs =
            if (install) {
                listOf(pythonExe, "-m", "pip", "install", trimmed)
            } else {
                listOf(pythonExe, "-m", "pip", "uninstall", "-y", packageNameOnly(trimmed))
            }

        val uvResult =
            if (useUv) {
                executor.executeRaw(ProcessConfig(uvArgs, timeoutMillis = 180_000L, standardInput = "")).getOrNull()
            } else {
                null
            }
        if (uvResult != null && uvResult.exitCode == 0) {
            return Result.success((uvResult.stdout + "\n" + uvResult.stderr).trim().takeLast(4000))
        }
        val pipResult =
            executor
                .executeRaw(ProcessConfig(pipArgs, timeoutMillis = 180_000L, standardInput = ""))
                .getOrElse { return Result.failure(it) }
        return if (pipResult.exitCode == 0) {
            Result.success((pipResult.stdout + "\n" + pipResult.stderr).trim().takeLast(4000))
        } else {
            Result.failure(IllegalStateException(pipResult.stderr.ifBlank { pipResult.stdout }.take(1200)))
        }
    }

    private fun findOnPath(name: String): String? {
        val suffix = if (File.separatorChar == '\\') ".exe" else ""
        val raw = environment["PATH"].orEmpty()
        return raw
            .split(File.pathSeparator)
            .map { File(it, name + suffix) }
            .firstOrNull { it.isFile && it.canExecute() }
            ?.path
    }

    private fun subdirs(parent: File): List<File> =
        parent.listFiles { file -> file.isDirectory && !file.name.startsWith('.') }.orEmpty().sortedBy { it.name }

    private fun canonical(path: String): String =
        runCatching {
            File(path).canonicalPath
        }.getOrDefault(File(path).absolutePath)

    private fun matchesRequest(
        version: String?,
        request: String?,
    ): Boolean {
        if (version.isNullOrBlank() || request.isNullOrBlank()) return false
        val cleanRequest = request.trim().removePrefix("python")
        return version == cleanRequest || version.startsWith("$cleanRequest.")
    }
}
