package su.kidoz.jetaprog.mcp.server.resources

import kotlinx.serialization.json.JsonObject

/**
 * A resource exposed by the MCP server.
 */
public data class Resource(
    /**
     * The resource URI.
     */
    val uri: String,
    /**
     * Human-readable name.
     */
    val name: String,
    /**
     * Description of the resource.
     */
    val description: String,
    /**
     * The MIME type of the resource content.
     */
    val mimeType: String,
    /**
     * Handler that provides the resource content.
     */
    val handler: suspend () -> ResourceContent,
)

/**
 * Content of a resource.
 */
public sealed interface ResourceContent {
    /**
     * Text content.
     */
    public data class Text(
        val text: String,
    ) : ResourceContent

    /**
     * Binary content.
     */
    public data class Binary(
        val data: ByteArray,
        val mimeType: String,
    ) : ResourceContent {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Binary) return false
            return data.contentEquals(other.data) && mimeType == other.mimeType
        }

        override fun hashCode(): Int {
            var result = data.contentHashCode()
            result = 31 * result + mimeType.hashCode()
            return result
        }
    }
}

/**
 * Manages MCP resources.
 */
public class ResourcesManager(
    private val allowed: (String) -> Boolean = { true },
) {
    private val revisions = mutableMapOf<String, () -> Any?>()

    /** Supply a cheap revision for subscribers without reading the resource contents. */
    public fun observe(
        uri: String,
        revision: () -> Any?,
    ) {
        require(uri in resources)
        revisions[uri] = revision
    }

    internal fun revision(uri: String): Any? = if (get(uri) == null) null else revisions[uri]?.invoke()

    private val entries = mutableMapOf<String, JsonObject>()

    /** Associate an integrity manifest with a registered skill resource. */
    public fun registerSkill(
        resource: Resource,
        manifest: JsonObject,
    ) {
        register(resource)
        entries[resource.uri] = manifest
    }

    internal fun skills(): Map<String, JsonObject> = entries.filterKeys { get(it) != null }

    private val resources = mutableMapOf<String, Resource>()

    /**
     * Registers a resource.
     */
    public fun register(resource: Resource) {
        revisions.remove(resource.uri)
        entries.remove(resource.uri)
        resources[resource.uri] = resource
    }

    /**
     * Unregisters a resource.
     */
    public fun unregister(uri: String) {
        revisions.remove(uri)
        entries.remove(uri)
        resources.remove(uri)
    }

    /** Release all registered callbacks, including entries currently hidden by policy. */
    public fun clear() {
        revisions.clear()
        entries.clear()
        resources.clear()
    }

    /**
     * Gets a resource by URI.
     */
    public fun get(uri: String): Resource? = resources[uri]?.takeIf { allowed(uri) }

    /**
     * Lists all registered resources.
     */
    public fun list(): List<Resource> = resources.values.filter { allowed(it.uri) }

    /**
     * Reads a resource's content.
     */
    public suspend fun read(uri: String): Result<ResourceContent> {
        val resource =
            get(uri) ?: return Result.failure(
                IllegalArgumentException("Resource not found: $uri"),
            )
        return try {
            Result.success(resource.handler())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
