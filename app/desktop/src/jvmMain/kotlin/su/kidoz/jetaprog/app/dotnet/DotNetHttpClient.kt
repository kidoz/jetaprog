package su.kidoz.jetaprog.app.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64

/** HTTP request specification for the JVM HTTP runner. */
internal data class DotNetHttpSpec(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
    val timeoutSeconds: Int = 30,
    val bearerToken: String = "",
    val basicUser: String? = null,
    val basicPassword: String? = null,
)

/** HTTP response summary returned to the .NET workbench. */
internal data class DotNetHttpResponse(
    val status: Int,
    val headersText: String,
    val body: String,
)

/** Pure-JVM HTTP runner using `java.net.http.HttpClient` (no Python runtime required). */
internal class DotNetHttpEngine(
    private val client: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build(),
) {
    suspend fun send(spec: DotNetHttpSpec): Result<DotNetHttpResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(spec.url.startsWith("http://") || spec.url.startsWith("https://")) {
                    "URL must start with http:// or https://"
                }
                val timeout = spec.timeoutSeconds.coerceIn(1, 300).toLong()
                val builder =
                    HttpRequest
                        .newBuilder(URI.create(spec.url.trim()))
                        .timeout(Duration.ofSeconds(timeout))
                val headers = spec.headers.toMutableMap()
                val hasAuthHeader = headers.keys.any { it.equals("Authorization", ignoreCase = true) }
                if (spec.bearerToken.isNotBlank() && !hasAuthHeader) {
                    headers["Authorization"] = "Bearer ${spec.bearerToken.trim()}"
                }
                val basicUser = spec.basicUser
                val basicPassword = spec.basicPassword
                if (!basicUser.isNullOrBlank() && basicPassword != null && !hasAuthHeader) {
                    val credentials = "$basicUser:$basicPassword"
                    val token =
                        Base64
                            .getEncoder()
                            .encodeToString(credentials.toByteArray(Charsets.UTF_8))
                    headers["Authorization"] = "Basic $token"
                }
                for ((key, value) in headers) {
                    if (key.isNotBlank() && value.isNotBlank() && !key.equals("Content-Length", ignoreCase = true)) {
                        builder.header(key.trim(), value)
                    }
                }
                val bodyPublisher =
                    if (spec.body.isNotEmpty()) {
                        HttpRequest.BodyPublishers.ofString(spec.body)
                    } else {
                        HttpRequest.BodyPublishers.noBody()
                    }
                val method =
                    spec.method
                        .trim()
                        .ifBlank { "GET" }
                        .uppercase()
                builder.method(method, bodyPublisher)
                val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
                val headersText =
                    response
                        .headers()
                        .map()
                        .entries
                        .joinToString(
                            separator = "\n",
                        ) { (key, values) ->
                            "$key: ${values.joinToString(", ")}"
                        }
                DotNetHttpResponse(response.statusCode(), headersText, response.body())
            }
        }
}

/** Parse an `.http` file's first request block (or block at [blockIndex] separated by `###`) with `@var` substitution. */
internal fun parseDotNetHttpFile(
    text: String,
    blockIndex: Int = 0,
): DotNetHttpSpec? {
    val variables = mutableMapOf<String, String>()
    for (line in text.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("@") && '=' in trimmed) {
            val name = trimmed.removePrefix("@").substringBefore('=').trim()
            val value = trimmed.substringAfter('=').trim()
            if (name.isNotBlank()) variables[name] = value
        }
    }
    val blocks =
        text
            .split(Regex("(?m)^\\s*###.*$"))
            .map { block ->
                block
                    .lineSequence()
                    .filterNot { line ->
                        val trimmed = line.trim()
                        trimmed.startsWith("#") && !trimmed.startsWith("##")
                    }.dropWhile { line ->
                        line.trim().isBlank() || line.trim().startsWith("@")
                    }.joinToString("\n")
            }.filter { block -> block.lineSequence().any { it.isNotBlank() } }
    val block = blocks.getOrNull(blockIndex.coerceAtLeast(0)) ?: return null

    fun substitute(value: String): String {
        var result = value
        for ((key, replacement) in variables) result = result.replace("{{$key}}", replacement)
        return result
    }

    val lines = block.lines().dropWhile { it.isBlank() }
    val requestLine = lines.firstOrNull { it.isNotBlank() }?.trim() ?: return null
    val firstToken = requestLine.substringBefore(' ')
    val (method, rawUrl) =
        if (firstToken.all { it.isUpperCase() || it == '-' } && ' ' in requestLine) {
            firstToken to requestLine.substringAfter(' ').trim()
        } else {
            "GET" to requestLine
        }
    val headers = linkedMapOf<String, String>()
    var bodyStart = -1
    for (i in 1 until lines.size) {
        val line = lines[i]
        if (line.isBlank()) {
            bodyStart = i + 1
            break
        }
        val colon = line.indexOf(':')
        if (colon > 0) headers[line.substring(0, colon).trim()] = substitute(line.substring(colon + 1).trim())
    }
    val body =
        if (bodyStart >= 0) {
            lines.drop(bodyStart).joinToString("\n").trimEnd()
        } else {
            ""
        }
    val url = substitute(rawUrl)
    if (!url.startsWith("http")) return null
    return DotNetHttpSpec(method = substitute(method), url = url, headers = headers, body = substitute(body))
}

/** Format headers map into one-per-line `Name: Value` text for the workbench editor. */
internal fun formatHttpHeaders(headers: Map<String, String>): String =
    headers.entries.joinToString("\n") { (key, value) -> "$key: $value" }

/** Parse `Name: Value` lines into a header map. */
internal fun parseHttpHeaderLines(text: String): Map<String, String> =
    text
        .lineSequence()
        .map { it.trim() }
        .filter { it.contains(':') && !it.startsWith("#") }
        .associate { line -> line.substringBefore(':').trim() to line.substringAfter(':').trim() }
        .filterKeys { it.isNotBlank() }
