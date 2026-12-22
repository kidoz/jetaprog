package su.kidoz.jetaprog.lsp.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

/** Inlay hint kind constants defined by the LSP specification. */
public object InlayHintKinds {
    /** Type annotation hint. */
    public const val TYPE: Int = 1

    /** Parameter name hint. */
    public const val PARAMETER: Int = 2
}

/** Client capabilities for `textDocument/inlayHint`. */
@Serializable
public data class InlayHintClientCapabilities(
    val dynamicRegistration: Boolean = false,
)

/** Parameters for an `inlayHint` request over a document [range]. */
@Serializable
public data class InlayHintParams(
    val textDocument: TextDocumentIdentifier,
    val range: LspRange,
)

/** One element of an array-form inlay hint label. */
@Serializable
public data class InlayHintLabelPart(
    val value: String,
)

/** Flattens the LSP `string | InlayHintLabelPart[]` label union to plain text. */
public object InlayHintLabelSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("LspInlayHintLabel", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        val input = decoder as? JsonDecoder ?: return decoder.decodeString()
        return when (val element = input.decodeJsonElement()) {
            is JsonPrimitive -> {
                element.content
            }

            is JsonArray -> {
                element.joinToString("") { part ->
                    input.json.decodeFromJsonElement(InlayHintLabelPart.serializer(), part.jsonObject).value
                }
            }

            else -> {
                ""
            }
        }
    }

    override fun serialize(
        encoder: Encoder,
        value: String,
    ) {
        encoder.encodeString(value)
    }
}

/** An inline annotation shown inside a line of source text. */
@Serializable
public data class LspInlayHint(
    @Serializable(with = InlayHintLabelSerializer::class)
    val label: String,
    val position: LspPosition,
    val kind: Int? = null,
    val paddingLeft: Boolean? = null,
    val paddingRight: Boolean? = null,
)
