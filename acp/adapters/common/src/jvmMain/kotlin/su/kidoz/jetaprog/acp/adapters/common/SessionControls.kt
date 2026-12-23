package su.kidoz.jetaprog.acp.adapters.common

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.acp.protocol.AcpError
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.SessionConfigOption
import su.kidoz.jetaprog.acp.protocol.SessionModeState
import su.kidoz.jetaprog.acp.protocol.SessionModelState

/** Desktop clients prefer config options when present. Keep the legacy selectors in sync. */
public fun sessionControls(
    models: SessionModelState,
    modes: SessionModeState,
    efforts: Map<String, String> = emptyMap(),
    effort: String? = null,
): List<SessionConfigOption> =
    buildList {
        add(select("mode", "Permissions", modes.currentModeId, modes.availableModes.associate { it.id to it.name }))
        add(select("model", "Model", models.currentModelId, models.availableModels.associate { it.modelId to it.name }))
        if (effort != null) add(select("effort", "Reasoning effort", effort, efforts, "thought_level"))
    }

private fun select(
    id: String,
    label: String,
    value: String,
    choices: Map<String, String>,
    category: String = id,
): SessionConfigOption =
    SessionConfigOption(
        id = id,
        name = label,
        type = "select",
        category = category,
        currentValue = JsonPrimitive(value),
        options =
            JsonArray(
                choices.map { (key, name) ->
                    buildJsonObject {
                        put("value", key)
                        put("name", name)
                    }
                },
            ),
    )

public fun List<SessionConfigOption>.validateChoice(
    id: String,
    value: String,
) {
    val option = firstOrNull { it.id == id }
    val choices = option?.options as? JsonArray
    if (choices.orEmpty().none { (it as? JsonObject)?.string("value") == value }) {
        throw AcpRequestException(AcpError.INVALID_PARAMS, "Unknown session setting or value")
    }
}
