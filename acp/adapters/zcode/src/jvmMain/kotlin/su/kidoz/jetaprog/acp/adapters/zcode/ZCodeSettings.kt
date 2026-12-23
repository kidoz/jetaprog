package su.kidoz.jetaprog.acp.adapters.zcode

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.acp.adapters.common.sessionControls
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.adapters.common.validateChoice
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.protocol.AvailableCommand
import su.kidoz.jetaprog.acp.protocol.ModelInfo
import su.kidoz.jetaprog.acp.protocol.SessionModelState
import su.kidoz.jetaprog.acp.protocol.SessionUpdate

internal fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private fun JsonObject.modelKey(): String? {
    val provider = string("providerId")?.takeIf { it.isNotBlank() } ?: return null
    val model = string("modelId")?.takeIf { it.isNotBlank() } ?: return null
    return provider.replace("%", "%25").replace("/", "%2F") + "/" + model
}

internal class ZCodeSettings(
    state: JsonObject,
    previous: ZCodeSettings? = null,
) {
    val id = requireNotNull(state.obj("session")?.string("sessionId"))
    private val settings = requireNotNull(state.obj("settings"))
    private val model = settings.obj("model")
    private val current = model?.obj("current")?.modelKey()
    private val thought = settings.obj("thoughtLevel")
    private val effort = thought?.string("current")
    private val levels =
        thought
            ?.objects("available")
            .orEmpty()
            .mapNotNull { item ->
                val key = item.string("value") ?: return@mapNotNull null
                key to (item.string("label") ?: key)
            }.toMap()

    // Only create and resume return the full catalog. Reads and mutations usually return one entry.
    private val catalog: Map<String, JsonObject> =
        previous?.catalog.orEmpty() +
            model?.objects("available").orEmpty().mapNotNull { entry ->
                entry.obj("ref")?.modelKey()?.let { it to entry }
            }

    val supportsImages = catalog[current]?.obj("properties")?.obj("inputFormat")?.string("supportsImage") == "true"
    val models =
        current?.takeIf { it in catalog }?.let { selected ->
            val entries =
                catalog.map { (key, entry) ->
                    val name = entry.string("label") ?: key
                    val provider = entry.string("providerLabel") ?: key.substringBefore('/')
                    ModelInfo(key, "$name · $provider")
                }
            SessionModelState(entries, selected)
        }
    val options = models?.let { sessionControls(it, buildMode, levels, effort?.takeIf(levels::containsKey)) }
    private val commands =
        state
            .objects("slashCommands")
            .mapNotNull { item ->
                val name = item.string("name")?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                if (name == "goal") return@mapNotNull null // JetaProg owns the /goal command.
                AvailableCommand(name, item.string("description"))
            }.distinctBy { it.name }

    suspend fun publish(session: AcpAgentSession) {
        if (commands.isNotEmpty()) session.update(SessionUpdate.AvailableCommandsUpdate(commands))
    }

    fun mutation(
        key: String,
        value: String,
        revision: Long?,
    ): JsonObject {
        options.orEmpty().validateChoice(key, value)
        return buildJsonObject {
            put("sessionId", id)
            put("persistAsWorkspaceLastUsed", false)
            revision?.let { put("expectedRevision", it) }
            when (key) {
                "model" -> {
                    val target = catalog.getValue(value)
                    val ref = requireNotNull(target.obj("ref"))
                    val reasoning = target.obj("reasoning")
                    val supported = reasoning?.objects("levels").orEmpty().mapNotNull { it.string("value") }
                    val level = effort?.takeIf { it in supported } ?: reasoning?.string("defaultLevel")
                    putJsonObject("model") {
                        put("providerId", ref.getValue("providerId"))
                        put("modelId", ref.getValue("modelId"))
                        if (level != null) putJsonObject("options") { put("reasoningLevel", level) }
                    }
                }

                "effort" -> {
                    put("thoughtLevel", value)
                }

                else -> {
                    error("Unsupported ZCode setting")
                }
            }
        }
    }

    fun verifySelection(
        key: String,
        value: String,
    ) {
        check((if (key == "model") current else effort) == value) { "ZCode did not apply the requested setting" }
    }
}

internal fun JsonObject.revision(): Long? = obj("runtime")?.string("stateRevision")?.toLongOrNull()
