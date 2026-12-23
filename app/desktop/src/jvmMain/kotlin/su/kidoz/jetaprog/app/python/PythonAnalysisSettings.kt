package su.kidoz.jetaprog.app.python

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.agent.projectUserData
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
internal data class PythonAnalysisSettings(
    val pyrightTypeCheckingMode: String = "standard",
    val pyrightExtraPaths: String = "",
    val pyrightStubPath: String = "typings",
    val mypyEnabled: Boolean = false,
    val mypyExtraArgs: String = "",
    val inlayHintsEnabled: Boolean = true,
) {
    fun normalizedTypeCheckingMode(): String = pyrightTypeCheckingMode.takeIf { it in TYPE_CHECK_MODES } ?: "standard"

    companion object {
        val TYPE_CHECK_MODES = listOf("off", "basic", "standard", "strict")
    }
}

internal fun pythonSettingsMap(
    config: PythonAnalysisSettings,
    interpreter: String?,
): Map<String, Any?> {
    val extraPaths =
        config.pyrightExtraPaths
            .split(',', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    val analysis = mutableMapOf<String, Any?>("autoImportCompletions" to true)
    analysis["typeCheckingMode"] = config.normalizedTypeCheckingMode()
    if (extraPaths.isNotEmpty()) analysis["extraPaths"] = extraPaths
    if (config.pyrightStubPath.isNotBlank()) analysis["stubPath"] = config.pyrightStubPath.trim()

    val python = mutableMapOf<String, Any?>()
    if (interpreter != null) python["pythonPath"] = interpreter
    python["analysis"] = analysis
    return mapOf("python" to python)
}

internal fun mypyExtraArgsList(raw: String): List<String> =
    raw
        .trim()
        .split(Regex("""\s+"""))
        .filter { it.isNotEmpty() }

internal class PythonAnalysisSettingsStore(
    private val projectRoot: String,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val file: File get() = File(File(projectRoot, ".jetaprog"), "python-analysis.json")

    private val personal =
        projectUserData(projectRoot)
            .resolve("mypy.json")
            .canonicalFile
            .takeUnless { it.startsWith(File(projectRoot).canonicalFile) }

    fun load(ignored: () -> Unit = {}): PythonAnalysisSettings {
        val project = read(file)
        if (project.mypyEnabled || project.mypyExtraArgs.isNotEmpty()) ignored()
        val user = personal?.let(::read) ?: PythonAnalysisSettings()
        return project.copy(mypyEnabled = user.mypyEnabled, mypyExtraArgs = user.mypyExtraArgs)
    }

    private fun read(source: File): PythonAnalysisSettings =
        runCatching {
            if (!source.isFile) return PythonAnalysisSettings()
            json.decodeFromString(PythonAnalysisSettings.serializer(), source.readText())
        }.getOrDefault(PythonAnalysisSettings())

    fun save(settings: PythonAnalysisSettings): Boolean =
        runCatching {
            val user = requireNotNull(personal)
            write(
                user,
                PythonAnalysisSettings(mypyEnabled = settings.mypyEnabled, mypyExtraArgs = settings.mypyExtraArgs),
            )
            write(file, settings.copy(mypyEnabled = false, mypyExtraArgs = ""))
            true
        }.getOrDefault(false)

    private fun write(
        target: File,
        settings: PythonAnalysisSettings,
    ) {
        Files.createDirectories(target.parentFile.toPath())
        val temp = Files.createTempFile(target.parentFile.toPath(), "python-analysis-", ".tmp")
        try {
            Files.writeString(temp, json.encodeToString(PythonAnalysisSettings.serializer(), settings))
            Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
