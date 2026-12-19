package su.kidoz.jetaprog.lsp.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Hierarchy items are sent back to the server, which expects a numeric SymbolKind. */
internal object HierarchyKindSerializer : KSerializer<LspSymbolKind> {
    override val descriptor = PrimitiveSerialDescriptor("HierarchyKind", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): LspSymbolKind =
        LspSymbolKind.entries.getOrNull(decoder.decodeInt() - 1)
            ?: throw SerializationException("Unknown hierarchy symbol kind")

    override fun serialize(
        encoder: Encoder,
        value: LspSymbolKind,
    ) {
        encoder.encodeInt(value.ordinal + 1)
    }
}
