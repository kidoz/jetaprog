package su.kidoz.jetaprog.app.python

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.defaultPythonInterpreter
import java.io.File

/**
 * Parser for VS Code `.vscode/launch.json` (JSONC) Python debug configurations.
 * Supports `python` and `debugpy` launch (`program` / `module`) and socket `attach` configs.
 */
internal object LaunchJsonImport {
    private val variableRegex = Regex("""\$\{([^}]+)\}""")
    private val json = Json { ignoreUnknownKeys = true }

    /** Strip `//` and `/* */` comments plus trailing commas while preserving string literals. */
    fun stripJsonc(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        var inString = false
        var quote = '"'
        while (i < text.length) {
            val ch = text[i]
            if (inString) {
                out.append(ch)
                if (ch == '\\' && i + 1 < text.length) {
                    out.append(text[i + 1])
                    i += 2
                    continue
                }
                if (ch == quote) inString = false
                i++
                continue
            }
            when {
                ch == '"' || ch == '\'' -> {
                    inString = true
                    quote = ch
                    out.append(ch)
                    i++
                }

                ch == '/' && text.getOrNull(i + 1) == '/' -> {
                    while (i < text.length && text[i] != '\n') i++
                }

                ch == '/' && text.getOrNull(i + 1) == '*' -> {
                    i += 2
                    while (i + 1 < text.length && !(text[i] == '*' && text[i + 1] == '/')) i++
                    i = (i + 2).coerceAtMost(text.length)
                }

                ch == ',' -> {
                    var j = i + 1
                    while (j < text.length && text[j].isWhitespace()) j++
                    if (j < text.length && (text[j] == ']' || text[j] == '}')) {
                        // Drop trailing comma.
                    } else {
                        out.append(ch)
                    }
                    i++
                }

                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    /** Expand VS Code `${workspaceFolder}`, `${env:NAME}`, `${userHome}` variables in strings. */
    fun substituteVariables(
        raw: String,
        workspaceFolder: String,
        environment: Map<String, String> = System.getenv(),
    ): String {
        var value = raw
        repeat(3) {
            value =
                variableRegex.replace(value) { match ->
                    when (val key = match.groupValues[1]) {
                        "workspaceFolder", "workspaceRoot" -> {
                            workspaceFolder
                        }

                        "userHome" -> {
                            System.getProperty("user.home") ?: ""
                        }

                        "pathSeparator" -> {
                            File.pathSeparator
                        }

                        else -> {
                            if (key.startsWith("env:")) {
                                environment[key.removePrefix("env:")].orEmpty()
                            } else {
                                match.value
                            }
                        }
                    }
                }
        }
        return value
    }

    fun parse(
        text: String,
        workspaceFolder: String,
        environment: Map<String, String> = System.getenv(),
    ): List<RunConfiguration> {
        val root = json.parseToJsonElement(stripJsonc(text)) as? JsonObject ?: return emptyList()
        val configs = (root["configurations"] as? JsonArray).orEmpty()
        return configs.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val type = obj.string("type") ?: return@mapNotNull null
            if (type != "python" && type != "debugpy") return@mapNotNull null
            val request = obj.string("request") ?: return@mapNotNull null
            val name = obj.string("name") ?: if (request == "attach") "Python: Remote Attach" else "Python: Imported"
            val interpreter =
                obj.string("python")?.let { substituteVariables(it, workspaceFolder, environment) }
                    ?: obj.string("pythonPath")?.let { substituteVariables(it, workspaceFolder, environment) }
                    ?: defaultPythonInterpreter()

            if (request == "attach") {
                val connect = obj["connect"] as? JsonObject
                val port =
                    connect?.get("port")?.jsonPrimitive?.intOrNull ?: obj["port"]?.jsonPrimitive?.intOrNull
                        ?: return@mapNotNull null
                val host =
                    (connect?.string("host") ?: obj.string("host") ?: "127.0.0.1").let {
                        substituteVariables(it, workspaceFolder, environment)
                    }
                return@mapNotNull RunConfiguration(
                    ConfigurationId.generate(),
                    name,
                    ConfigurationType.PYTHON,
                    settings =
                        ConfigurationSettings.Python(
                            scriptPath = "",
                            pythonInterpreter = interpreter,
                            attachHost = host,
                            attachPort = port,
                        ),
                )
            }

            if (request != "launch") return@mapNotNull null
            val program = obj.string("program")?.let { substituteVariables(it, workspaceFolder, environment) }
            val module = obj.string("module")?.let { substituteVariables(it, workspaceFolder, environment) }
            if (program.isNullOrBlank() && module.isNullOrBlank()) return@mapNotNull null
            val args =
                (obj["args"] as? JsonArray)
                    .orEmpty()
                    .mapNotNull { it.jsonPrimitive.contentOrNull }
                    .map { substituteVariables(it, workspaceFolder, environment) }
            val envMap =
                (obj["env"] as? JsonObject)
                    .orEmpty()
                    .entries
                    .mapNotNull { (k, v) ->
                        v.jsonPrimitive.contentOrNull?.let {
                            k to
                                substituteVariables(
                                    it,
                                    workspaceFolder,
                                    environment,
                                )
                        }
                    }.toMap()
            val cwd = obj.string("cwd")?.let { substituteVariables(it, workspaceFolder, environment) }
            val scriptPath =
                program.orEmpty().let {
                    if (it.isBlank() || it.startsWith("/") ||
                        File(it).isAbsolute
                    ) {
                        it
                    } else {
                        File(workspaceFolder, it).path
                    }
                }
            RunConfiguration(
                ConfigurationId.generate(),
                name,
                ConfigurationType.PYTHON,
                settings =
                    ConfigurationSettings.Python(
                        scriptPath = scriptPath,
                        pythonInterpreter = interpreter,
                        scriptArguments = args,
                        environment = envMap,
                        workingDirectory = cwd,
                        module = module,
                    ),
            )
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
