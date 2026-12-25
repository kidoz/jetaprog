package su.kidoz.jetaprog.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.mcp.MCP_STDIO_FLAG
import su.kidoz.jetaprog.app.mcp.dirtyEditor
import su.kidoz.jetaprog.app.notification.Notification
import su.kidoz.jetaprog.app.notification.NotificationAction
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.editor.syntax.json.JsonLexer
import su.kidoz.jetaprog.editor.syntax.json.JsonSyntax
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

private const val MAX_CONFIG_BYTES = 256 * 1024
private const val TOKEN_REFERENCE = "\${JETA_TOKEN}"

@OptIn(ExperimentalSerializationApi::class)
private val configJson =
    Json {
        prettyPrint = true
        maxNestingDepth = 64
    }

private fun httpEntry(
    endpoint: String,
    token: String?,
): JsonObject =
    buildJsonObject {
        put("type", "http")
        put("url", endpoint)
        if (token != null) putJsonObject("headers") { put("Authorization", "Bearer $token") }
    }

private fun JsonObject.withServer(server: JsonObject): JsonObject {
    val servers = get("mcpServers") ?: JsonObject(emptyMap())
    require(servers is JsonObject)
    return JsonObject(this + ("mcpServers" to JsonObject(servers + ("jetaprog" to server))))
}

private fun JsonObject.render(): String = configJson.encodeToString(JsonObject.serializer(), this) + "\n"

/** The credential-bearing version belongs exclusively in private user storage. */
internal fun mcpClientConfigJson(
    endpoint: String,
    authToken: String?,
): String = JsonObject(emptyMap()).withServer(httpEntry(endpoint, authToken)).render()

// JsonObject collapses duplicate keys. Refuse to reserialize if that would lose any properties.
private fun JsonElement.propertyCount(): Int =
    when (this) {
        is JsonObject -> size + values.sumOf { it.propertyCount() }
        is JsonArray -> sumOf { it.propertyCount() }
        else -> 0
    }

private fun parseConfig(text: String): JsonObject {
    require(JsonSyntax.validate(text) == null)
    val root = configJson.parseToJsonElement(text)
    require(root is JsonObject)
    require(JsonLexer().tokenize(text).count { text[it.start] == ':' } == root.propertyCount())
    return root
}

/** A snapshot for a single explicit user decision. Never log the previous configuration. */
internal class McpProjectChange(
    val path: String,
    val before: String?,
    val after: String,
    val stdio: Boolean,
)

private fun bundledLauncher(): String? {
    val executable =
        ProcessHandle
            .current()
            .info()
            .command()
            .orElse(null) ?: return null
    val file = File(executable)
    return executable.takeIf { file.nameWithoutExtension.equals("JetaProg", ignoreCase = true) && file.canExecute() }
}

private fun readConfig(file: File): String? {
    val path = file.toPath()
    if (Files.notExists(path, NOFOLLOW_LINKS)) return null
    require(Files.isRegularFile(path, NOFOLLOW_LINKS))
    val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(MAX_CONFIG_BYTES + 1) }
    require(bytes.size <= MAX_CONFIG_BYTES)
    return bytes.decodeToString(throwOnInvalidSequence = true)
}

private fun bridgeEntry(launcher: String): JsonObject =
    buildJsonObject {
        put("type", "stdio")
        put("command", launcher)
        putJsonArray("args") { add(MCP_STDIO_FLAG) }
    }

// Preserve client-specific options such as tool filters. Never carry credentials between transports.
private val connectionFields =
    setOf("type", "command", "args", "env", "cwd", "url", "headers", "headersHelper", "bearerTokenEnvVar", "transport")

private fun JsonObject.withConnection(
    previous: JsonObject?,
    connection: JsonObject,
): JsonObject = withServer(JsonObject((previous.orEmpty() - connectionFields) + connection))

/** Inspect a project file without resolving or executing any of its configured servers. */
internal suspend fun projectMcpSuggestion(
    projectPath: String,
    endpoint: String,
    launcher: String? = bundledLauncher(),
    accept: (McpProjectChange) -> Unit,
): Notification? =
    withContext(Dispatchers.IO) {
        try {
            val file = File(projectPath).canonicalFile.resolve(".mcp.json")
            val before = readConfig(file)
            val root = before?.let(::parseConfig) ?: JsonObject(emptyMap())
            val entry = (root["mcpServers"] as? JsonObject)?.get("jetaprog")
            val previous = entry as? JsonObject
            val http = root.withConnection(previous, httpEntry(endpoint, TOKEN_REFERENCE))
            val bridge = launcher?.let { root.withConnection(previous, bridgeEntry(it)) }
            if (root == http || root == bridge) return@withContext null
            val (action, title) =
                when {
                    before == null -> "Create" to "Create .mcp.json for JetaProg?"
                    entry == null -> "Add" to "Add JetaProg to .mcp.json?"
                    else -> "Update" to "Update JetaProg in .mcp.json?"
                }

            fun option(
                label: String,
                document: JsonObject,
                stdio: Boolean,
            ): NotificationAction {
                val change = McpProjectChange(file.path, before, document.render(), stdio)
                return NotificationAction(label) { accept(change) }
            }
            Notification(
                severity = NotificationSeverity.INFO,
                title = title,
                message =
                    if (bridge != null) {
                        "Use the bundled stdio bridge for automatic reconnection. HTTP requires JETA_TOKEN."
                    } else {
                        "Use $endpoint and read the token from JETA_TOKEN in your client."
                    },
                actions =
                    buildList {
                        if (bridge != null) add(option("$action stdio", bridge, true))
                        add(option(if (bridge == null) action else "Use HTTP", http, false))
                        add(NotificationAction("Not now") {})
                    },
                autoDismissMs = null,
            )
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            Notification(
                severity = NotificationSeverity.WARNING,
                title = "Could not check .mcp.json",
                message = "Use a regular UTF-8 JSON file up to 256 KiB with unique keys and an mcpServers object.",
            )
        }
    }

internal suspend fun ProjectSession.applyProjectMcpChange(
    files: FileSystem,
    change: McpProjectChange,
    active: () -> Boolean,
) {
    val path = change.path
    editorViewModel.commitReviewedFiles(setOf(path)) {
        val written =
            files.writeReviewedText(path, change.after, change.before) {
                active() && !dirtyEditor(path) && File(projectPath).canonicalFile.resolve(".mcp.json").path == path
            }
        check(written.getOrThrow()) { "Project configuration changed" }
    }
    gitViewModel.refreshIfIdle()
}
