package su.kidoz.jetaprog.build.dotnet

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A profile from `Properties/launchSettings.json`. */
public data class DotNetLaunchProfile(
    val name: String,
    val commandName: String,
    val executablePath: String?,
    val workingDirectory: String?,
    val applicationUrl: String?,
    val commandLineArgs: String?,
    val environmentVariables: Map<String, String>,
    val launchBrowser: Boolean,
) {
    /** True for profiles that `dotnet run --launch-profile` can execute directly. */
    public val runsViaProjectCommand: Boolean get() = commandName.equals("Project", ignoreCase = true)
}

@OptIn(ExperimentalSerializationApi::class)
private val launchJson =
    Json {
        allowComments = true
        allowTrailingComma = true
        ignoreUnknownKeys = true
    }

/** Reads ASP.NET Core launch profiles and translates them to environment and arguments. */
public object DotNetLaunchSettings {
    /** Parse profiles from launchSettings.json content, keyed by profile name in declaration order. */
    public fun parse(text: String): Map<String, DotNetLaunchProfile> =
        runCatching {
            val root = launchJson.parseToJsonElement(text).jsonObject
            val profiles = root["profiles"]?.jsonObject ?: return emptyMap()
            profiles.entries
                .mapNotNull { (name, value) ->
                    val obj = value as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                    val env =
                        obj["environmentVariables"]?.jsonObject?.entries?.associate { (key, entry) ->
                            key to (entry.jsonPrimitive.contentOrNull.orEmpty())
                        } ?: emptyMap()
                    val commandName = obj["commandName"]?.jsonPrimitive?.contentOrNull ?: "Project"
                    name to
                        DotNetLaunchProfile(
                            name = name,
                            commandName = commandName,
                            executablePath = obj["executablePath"]?.jsonPrimitive?.contentOrNull,
                            workingDirectory = obj["workingDirectory"]?.jsonPrimitive?.contentOrNull,
                            applicationUrl = obj["applicationUrl"]?.jsonPrimitive?.contentOrNull,
                            commandLineArgs = obj["commandLineArgs"]?.jsonPrimitive?.contentOrNull,
                            environmentVariables = env,
                            launchBrowser = obj["launchBrowser"]?.jsonPrimitive?.booleanOrNull ?: false,
                        )
                }.toMap()
        }.getOrDefault(emptyMap())

    /** Environment variables for a profile, including ASPNETCORE_URLS from applicationUrl. */
    public fun environmentFor(profile: DotNetLaunchProfile?): Map<String, String> {
        if (profile == null) return emptyMap()
        val result = LinkedHashMap(profile.environmentVariables)
        val url = profile.applicationUrl?.trim()?.takeIf { it.isNotBlank() }
        if (url != null && result["ASPNETCORE_URLS"].isNullOrBlank() && result["DOTNET_URLS"].isNullOrBlank()) {
            result["ASPNETCORE_URLS"] = url
        }
        return result
    }

    /** Command-line arguments from profile commandLineArgs when the configuration supplies none. */
    public fun argumentsFor(
        profile: DotNetLaunchProfile?,
        configuredArgs: List<String>,
    ): List<String> {
        if (configuredArgs.isNotEmpty() || profile == null) return configuredArgs
        return splitArguments(profile.commandLineArgs.orEmpty())
    }

    /** Split a command line string on whitespace outside single or double quotes. */
    public fun splitArguments(commandLine: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        for (char in commandLine) {
            when {
                quote != null && char == quote -> {
                    quote = null
                }

                quote == null && (char == '"' || char == '\'') -> {
                    quote = char
                }

                quote == null && char.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        result += current.toString()
                        current.clear()
                    }
                }

                else -> {
                    current.append(char)
                }
            }
        }
        if (current.isNotEmpty()) result += current.toString()
        return result
    }
}
