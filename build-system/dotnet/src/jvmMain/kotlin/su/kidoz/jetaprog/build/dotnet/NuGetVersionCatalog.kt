package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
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

/** NuGet package metadata summary from the NuGet v3 flat container feed. */
public data class NuGetPackageVersions(
    val id: String,
    val versions: List<String>,
)

/** Async NuGet version lookup against the flat container API, with in-memory caching. */
public class NuGetVersionCatalog(
    private val baseUrl: String = "https://api.nuget.org/v3-flatcontainer",
    private val httpClient: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build(),
) {
    private val cache = ConcurrentHashMap<String, Pair<Long, List<String>>>()

    /** Fetch published package versions (newest first), optionally including prerelease versions. */
    public suspend fun versions(
        packageId: String,
        prerelease: Boolean = false,
    ): List<String> {
        val clean = packageId.trim()
        if (!Regex("""^[A-Za-z0-9][A-Za-z0-9._-]*$""").matches(clean)) return emptyList()
        val key = clean.lowercase() + if (prerelease) "?" else ""
        val now = System.currentTimeMillis()
        cache[key]?.let { (at, values) -> if (now - at < CACHE_TTL_MS) return values }

        val request =
            HttpRequest
                .newBuilder(URI.create("$baseUrl/${clean.lowercase()}/index.json"))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .GET()
                .build()
        val response = sendAsync(request) ?: return emptyList()
        if (response.statusCode() != 200) return emptyList()
        val parsed = parseVersionIndex(response.body(), prerelease)
        cache[key] = now to parsed
        return parsed
    }

    private suspend fun sendAsync(request: HttpRequest): HttpResponse<String>? =
        suspendCancellableCoroutine { continuation ->
            val future: CompletableFuture<HttpResponse<String>> =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
            continuation.invokeOnCancellation { future.cancel(true) }
            future.whenComplete { result, error ->
                if (continuation.isActive) {
                    continuation.resume(if (error != null) null else result)
                }
            }
        }

    private companion object {
        const val CACHE_TTL_MS: Long = 5 * 60 * 1000L
    }
}

internal fun parseVersionIndex(
    body: String,
    prerelease: Boolean,
): List<String> =
    runCatching {
        val root = Json.parseToJsonElement(body).jsonObject
        root["versions"]
            ?.jsonArray
            .orEmpty()
            .mapNotNull { it.jsonPrimitive.content }
            .filter { prerelease || '-' !in it }
            .reversed()
    }.getOrDefault(emptyList())
