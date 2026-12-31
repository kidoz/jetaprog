package su.kidoz.jetaprog.lsp.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** The signature help trigger characters a server advertises were not modelled at all. */
class SignatureHelpOptionsTest {
    @Test
    fun firstInvocationIncludesRequiredFalseRetriggerFlag() {
        val json = Json { encodeDefaults = false }
        val context = json.encodeToJsonElement(SignatureHelpContext(triggerKind = 1)).jsonObject
        assertEquals(JsonPrimitive(false), context["isRetrigger"])
    }

    @Test
    fun signatureHelpTriggersAreDecodedFromServerCapabilities() {
        val json = Json { ignoreUnknownKeys = true }
        val capabilities =
            json.decodeFromJsonElement<ServerCapabilities>(
                json.parseToJsonElement(
                    """{"signatureHelpProvider": {"triggerCharacters": ["(", ","], "retriggerCharacters": [")"]}}""",
                ),
            )

        assertEquals(listOf("(", ","), capabilities.signatureHelpProvider?.triggerCharacters)
        assertEquals(listOf(")"), capabilities.signatureHelpProvider?.retriggerCharacters)
    }
}
