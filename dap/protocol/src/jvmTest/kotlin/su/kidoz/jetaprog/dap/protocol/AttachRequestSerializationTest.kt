package su.kidoz.jetaprog.dap.protocol

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertTrue

class AttachRequestSerializationTest {
    @Test
    fun processIdSerializesAsStandardDapPidField() {
        val json = Json { encodeDefaults = false }
        val encoded = json.encodeToString(AttachRequestArguments.serializer(), AttachRequestArguments(processId = 4242))
        assertTrue("\"pid\":4242" in encoded, encoded)
    }
}
