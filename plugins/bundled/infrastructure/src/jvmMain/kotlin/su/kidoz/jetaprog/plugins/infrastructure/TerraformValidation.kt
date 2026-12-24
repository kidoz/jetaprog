package su.kidoz.jetaprog.plugins.infrastructure

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.plugins.api.services.LanguageDiagnostic
import java.io.File

internal class TerraformValidation(
    val valid: Boolean,
    val messages: List<String>,
    val diagnostics: Map<String, List<LanguageDiagnostic>>,
)

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.content

/** Terraform byte offsets are zero-based UTF-8. The editor uses UTF-16 columns. */
private fun position(
    bytes: ByteArray,
    mark: JsonObject,
): TextPosition? {
    val offset = (mark["byte"] as? JsonPrimitive)?.intOrNull ?: return null
    if (offset !in 0..bytes.size) return null
    val prefix = bytes.decodeToString(0, offset)
    return TextPosition(prefix.count { it == '\n' }, prefix.substringAfterLast('\n').length)
}

internal fun validation(
    output: String,
    directory: File,
    files: Map<String, String>,
): TerraformValidation? {
    val root =
        try {
            Json.parseToJsonElement(output) as? JsonObject ?: return null
        } catch (_: SerializationException) {
            return null
        }
    val valid = root.string("valid")?.toBooleanStrictOrNull() ?: return null
    val messages = mutableListOf<String>()
    val results = mutableMapOf<String, MutableList<LanguageDiagnostic>>()
    for (entry in root["diagnostics"] as? JsonArray ?: return null) {
        val issue = entry as? JsonObject ?: continue
        val title = issue.string("summary") ?: continue
        messages.add(title)
        val range = issue["range"] as? JsonObject ?: continue
        val name = range.string("filename")?.removePrefix("./") ?: continue
        val bytes = files[name]?.encodeToByteArray() ?: continue
        val start = position(bytes, range["start"] as? JsonObject ?: continue) ?: continue
        val end = position(bytes, range["end"] as? JsonObject ?: continue) ?: continue
        if (start > end) continue
        val severity =
            if (issue.string("severity") ==
                "warning"
            ) {
                DiagnosticSeverity.WARNING
            } else {
                DiagnosticSeverity.ERROR
            }
        val uri = fileUri(directory.resolve(name).path)
        results
            .getOrPut(uri) {
                mutableListOf()
            }.add(LanguageDiagnostic(TextRange(start, end), title, severity, source = "terraform validate"))
    }
    return TerraformValidation(valid, messages, results)
}
