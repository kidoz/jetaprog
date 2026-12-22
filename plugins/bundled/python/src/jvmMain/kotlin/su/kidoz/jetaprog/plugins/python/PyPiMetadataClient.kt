package su.kidoz.jetaprog.plugins.python

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** Package metadata from PyPI JSON API. */
public data class PyPiPackageInfo(
    val name: String,
    val latestVersion: String,
    val summary: String,
    val versions: List<String>,
)

internal fun parsePyPiJson(jsonText: String): PyPiPackageInfo? =
    runCatching {
        val root = Json.parseToJsonElement(jsonText).jsonObject
        val info = root["info"]?.jsonObject ?: return null
        val name = info["name"]?.jsonPrimitive?.contentOrNull ?: return null
        val version = info["version"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val summary = info["summary"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val releases = root["releases"]?.jsonObject?.keys.orEmpty()
        val sortedVersions =
            releases
                .filter { it.isNotBlank() }
                .sortedWith { a, b -> compareVersionStringsDescending(a, b) }
                .take(80)
                .let { list -> if (version.isNotBlank() && version !in list) listOf(version) + list else list }
        PyPiPackageInfo(name, version, summary, sortedVersions)
    }.getOrNull()

internal fun compareVersionStringsDescending(
    a: String,
    b: String,
): Int {
    fun tokens(v: String): List<Int> =
        v.split('.', '-', '+', '_').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
    val ta = tokens(a)
    val tb = tokens(b)
    val max = maxOf(ta.size, tb.size)
    for (i in 0 until max) {
        val diff = (tb.getOrElse(i) { 0 }).compareTo(ta.getOrElse(i) { 0 })
        if (diff != 0) return diff
    }
    return a.compareTo(b)
}

/** Async PyPI JSON client with in-memory caching and request timeouts. */
public class PyPiMetadataClient(
    private val baseUrl: String = "https://pypi.org/pypi",
    private val timeout: Duration = Duration.ofSeconds(6),
    private val httpClient: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build(),
) {
    private val cache = ConcurrentHashMap<String, Pair<Long, PyPiPackageInfo>>()

    /** Fetch package info and recent release versions, or null when unavailable. */
    public suspend fun info(packageName: String): PyPiPackageInfo? {
        if (!Regex("""^[A-Za-z0-9][A-Za-z0-9._-]*$""").matches(packageName)) return null
        val key = packageName.lowercase()
        val now = System.currentTimeMillis()
        cache[key]?.let { (at, info) -> if (now - at < CACHE_TTL_MS) return info }

        val request =
            HttpRequest
                .newBuilder(URI.create("$baseUrl/$packageName/json"))
                .timeout(timeout)
                .header("Accept", "application/json")
                .GET()
                .build()
        val response = sendAsync(request) ?: return null
        if (response.statusCode() != 200) return null
        val parsed = parsePyPiJson(response.body()) ?: return null
        cache[key] = now to parsed
        return parsed
    }

    private suspend fun sendAsync(request: HttpRequest): HttpResponse<String>? =
        suspendCancellableCoroutine { continuation ->
            val future: CompletableFuture<HttpResponse<String>> =
                httpClient.sendAsync(
                    request,
                    HttpResponse.BodyHandlers.ofString(),
                )
            continuation.invokeOnCancellation { future.cancel(true) }
            future.whenComplete { result, error ->
                if (error != null) {
                    if (continuation.isActive) continuation.resume(null)
                } else if (continuation.isActive) {
                    continuation.resume(result)
                }
            }
        }

    private companion object {
        const val CACHE_TTL_MS: Long = 30 * 60 * 1000L
    }
}
