package su.kidoz.jetaprog.app.python

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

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

    fun load(): PythonAnalysisSettings =
        runCatching {
            if (!file.isFile) return PythonAnalysisSettings()
            json.decodeFromString(PythonAnalysisSettings.serializer(), file.readText())
        }.getOrDefault(PythonAnalysisSettings())

    fun save(settings: PythonAnalysisSettings): Boolean =
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "python-analysis.json.tmp")
            temp.writeText(json.encodeToString(PythonAnalysisSettings.serializer(), settings))
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        }.getOrDefault(false)
}
