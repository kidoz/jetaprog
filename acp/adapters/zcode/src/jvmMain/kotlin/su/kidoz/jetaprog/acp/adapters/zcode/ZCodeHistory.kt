package su.kidoz.jetaprog.acp.adapters.zcode

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.ListSessionsResponse
import su.kidoz.jetaprog.acp.protocol.SessionInfo
import su.kidoz.jetaprog.acp.protocol.SessionMode
import su.kidoz.jetaprog.acp.protocol.SessionModeState
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import java.io.File
import java.time.Instant

internal val buildMode = SessionModeState("build", listOf(SessionMode("build", "Build", "Use ZCode's approval policy")))

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.inWorkspace(directory: File): Boolean {
    val cwd = obj("workspace")?.string("workspacePath") ?: return false
    return File(cwd).isAbsolute && File(cwd).canonicalFile == directory
}

internal fun JsonObject.verifySession(
    directory: File,
    expected: String?,
): String {
    val protocol = obj("protocol")
    check(protocol?.string("name") == "ZCode Protocol" && protocol.string("version") == "1") {
        "Unsupported ZCode Protocol. Check your CLI version."
    }
    val session = requireNotNull(obj("session"))
    val id = requireNotNull(session.string("sessionId"))
    require(id.isNotBlank() && (expected == null || id == expected) && session.inWorkspace(directory)) {
        "ZCode returned a different session or checkout"
    }
    // session.mode can report build even when the effective permission mode allows writes.
    val settings = obj("settings")
    check(
        settings?.obj("permission")?.string("mode") == "build" && settings.obj("mode")?.string("current") == "build",
    ) {
        "ZCode must use Build permissions. Start a new chat or change the session mode in ZCode."
    }
    return id
}

internal fun JsonObject.history(directory: File): ListSessionsResponse {
    val entries = requireNotNull(this["sessions"] as? JsonArray) { "Invalid ZCode session list" }
    return ListSessionsResponse(
        entries.filterIsInstance<JsonObject>().mapNotNull { item ->
            if (!item.inWorkspace(directory)) return@mapNotNull null
            val id = item.string("sessionId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val updated = item.string("updatedAt")?.toLongOrNull()?.let { Instant.ofEpochMilli(it).toString() }
            SessionInfo(id, directory.path, item.string("title"), updated)
        },
    )
}

internal suspend fun JsonObject.replay(session: AcpAgentSession) {
    val messages = requireNotNull(this["messages"] as? JsonArray) { "Missing ZCode transcript" }
    for (message in messages.filterIsInstance<JsonObject>()) {
        val info = message.obj("info") ?: continue
        val semantics = info.obj("semantics") ?: continue
        if (semantics.string("transcriptVisibility") != "visible" ||
            semantics.string("uiVisibility") == "hidden"
        ) {
            continue
        }
        val id = info.string("messageId")
        val parts = message["parts"] as? JsonArray ?: continue
        for (part in parts.filterIsInstance<JsonObject>()) {
            if (part.string("type") != "text") continue
            val content = ContentBlock.Text(part.string("text") ?: continue)
            when (info.string("role")) {
                "user" -> session.update(SessionUpdate.UserMessageChunk(content, id))
                "assistant" -> session.update(SessionUpdate.AgentMessageChunk(content, id))
            }
        }
    }
}
