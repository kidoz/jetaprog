package su.kidoz.jetaprog.acp.adapters.claude

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.ListSessionsRequest
import su.kidoz.jetaprog.acp.protocol.ListSessionsResponse
import su.kidoz.jetaprog.acp.protocol.SessionInfo
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.readAcpFrame
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

private val sessionId = Regex("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")
private const val PAGE_SIZE = 30

/** Only Claude Code's user/assistant records in the exact checkout are conversation history.
 * The same file also contains request bodies, attachments and other internal records. */
internal class ClaudeHistory(
    config: StdioAgentConfig,
) {
    private val checkout = File(config.workingDirectory ?: ".").canonicalFile
    private val home = config.environment["CLAUDE_CONFIG_DIR"] ?: System.getenv("CLAUDE_CONFIG_DIR")
    private val root = home?.let(::File) ?: File(System.getProperty("user.home"), ".claude")
    private val projects = root.resolve("projects")
    private val directory = projects.resolve(checkout.path.replace(Regex("[^a-zA-Z0-9]"), "-"))

    private data class Snapshot(
        val key: Any?,
        val modified: FileTime,
        val size: Long,
    )

    private val listed = ConcurrentHashMap<String, Snapshot>()

    private fun snapshot(file: File): Snapshot {
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        return Snapshot(attributes.fileKey(), attributes.lastModifiedTime(), attributes.size())
    }

    fun checkWorkspace(cwd: String) {
        val path = File(cwd)
        require(path.isAbsolute && path.canonicalFile == checkout) { "The session must belong to this checkout" }
    }

    fun exists(id: String): Boolean = sessionId.matches(id) && valid(directory.resolve("$id.jsonl"))

    private fun valid(file: File): Boolean =
        file.extension == "jsonl" && sessionId.matches(file.nameWithoutExtension) &&
            !Files.isSymbolicLink(projects.toPath()) && !Files.isSymbolicLink(directory.toPath()) &&
            Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    suspend fun list(request: ListSessionsRequest): ListSessionsResponse =
        withContext(Dispatchers.IO) {
            checkWorkspace(request.cwd)
            val offset = request.cursor?.let { it.toInt().also { n -> require(n >= 0) } } ?: 0
            if (!directory.isDirectory ||
                Files.isSymbolicLink(directory.toPath())
            ) {
                return@withContext ListSessionsResponse(emptyList())
            }
            val files =
                directory
                    .listFiles()
                    .orEmpty()
                    .filter(::valid)
                    .sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.name })
            val rows =
                files.drop(offset).take(PAGE_SIZE).mapNotNull { file ->
                    val title =
                        try {
                            val before = snapshot(file)
                            firstMessage(file)?.let {
                                listed[file.nameWithoutExtension] = before
                                firstTitle(it) ?: "Claude session"
                            }
                        } catch (_: IOException) {
                            null
                        } ?: return@mapNotNull null
                    SessionInfo(
                        file.nameWithoutExtension,
                        request.cwd,
                        title,
                        Instant.ofEpochMilli(file.lastModified()).toString(),
                    )
                }
            ListSessionsResponse(rows, (offset + PAGE_SIZE).takeIf { it < files.size }?.toString())
        }

    /** Only the unchanged transcript returned by this connection's listing may be removed. */
    suspend fun delete(id: String) =
        withContext(Dispatchers.IO) {
            val expected = requireNotNull(listed[id]) { "Refresh Claude history before deleting a session" }
            val file = directory.resolve("$id.jsonl")
            require(valid(file) && snapshot(file) == expected) { "Claude session changed" }
            Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).bufferedReader().use { reader ->
                var found = false
                while (true) {
                    val row = visibleMessage(reader.readAcpFrame() ?: break) ?: continue
                    require(belongs(row, id)) { "Claude session workspace changed" }
                    found = true
                }
                require(found) { "Empty Claude session" }
            }
            require(valid(file) && snapshot(file) == expected) { "Claude session changed" }
            Files.delete(file.toPath())
            listed.remove(id, expected)
            Unit
        }

    private fun firstTitle(message: JsonObject): String? {
        val content = message["message"]?.jsonObject?.get("content")
        val text =
            if (content is JsonArray) {
                content.firstNotNullOfOrNull { (it as? JsonObject)?.string("text") }
            } else {
                (content as? JsonPrimitive)?.contentOrNull
            }
        return text?.lineSequence()?.firstOrNull()?.take(120)
    }

    private fun firstMessage(file: File): JsonObject? =
        Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).bufferedReader().use { reader ->
            generateSequence { reader.readAcpFrame() }
                .mapNotNull(::visibleMessage)
                .firstOrNull()
                ?.takeIf { belongs(it, file.nameWithoutExtension) }
        }

    private fun belongs(
        message: JsonObject,
        id: String,
    ): Boolean = message.string("sessionId") == id && message.string("cwd") == checkout.path

    private fun visibleMessage(line: String): JsonObject? {
        val message =
            try {
                Json.parseToJsonElement(line) as? JsonObject ?: return null
            } catch (_: SerializationException) {
                return null
            }
        return message.takeIf {
            it.string("type") in setOf("user", "assistant") && it.string("isMeta") != "true" &&
                it.string("isSidechain") != "true" && it["message"] is JsonObject
        }
    }

    suspend fun replay(
        id: String,
        session: AcpAgentSession,
    ) = withContext(Dispatchers.IO) {
        require(sessionId.matches(id)) { "Invalid Claude session ID" }
        val file = directory.resolve("$id.jsonl")
        require(valid(file)) { "Claude Code’s session file is unavailable for this conversation" }
        require(firstMessage(file) != null) { "The Claude session has no matching messages for this checkout" }
        val tools = ClaudeTools(session)
        Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).bufferedReader().use { reader ->
            while (true) {
                val row = visibleMessage(reader.readAcpFrame() ?: break) ?: continue
                require(belongs(row, id)) { "Claude session workspace changed" }
                val author = row.string("type")
                val content = row.getValue("message").jsonObject["content"]
                if (content is JsonArray) {
                    for (entry in content) {
                        val block = entry as? JsonObject ?: continue
                        when (block.string("type")) {
                            "text" -> replayText(session, author, block.string("text"), row.string("uuid"))
                            "tool_use" -> tools.startBlock(block)
                            "tool_result" -> tools.finish(block)
                        }
                    }
                } else {
                    replayText(session, author, (content as? JsonPrimitive)?.contentOrNull, row.string("uuid"))
                }
            }
        }
    }

    private suspend fun replayText(
        session: AcpAgentSession,
        author: String?,
        text: String?,
        id: String?,
    ) {
        if (text.isNullOrEmpty()) return
        val block = ContentBlock.Text(text)
        session.update(
            if (author ==
                "user"
            ) {
                SessionUpdate.UserMessageChunk(block, id)
            } else {
                SessionUpdate.AgentMessageChunk(block, id)
            },
        )
    }
}
